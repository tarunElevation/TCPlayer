package com.tarunchauhan.tcplayer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.URL
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipInputStream

class SubMaker(
    private val context: Context,
    private val uri: Uri,
    private val speech: String,
    private val translateTo: String?,
    private val status: (String) -> Unit,
    private val karaoke: Boolean = false,
    private val done: (File) -> Unit
) {
    @Volatile private var stopped = false
    class Word(val text: String, val from: Long, val to: Long)
    private class Line(val from: Long, val to: Long, var text: String)

    fun cancel() { stopped = true }

    fun start() = Thread {
        try {
            val folder = File(context.filesDir, "autosubs").apply { mkdirs() }
            val target = File(folder, "${uri.toString().hashCode()}_${speech}_${translateTo ?: "same"}_${if (karaoke) "karaoke.ass" else "captions.srt"}")
            if (!target.exists()) {
                val words = recognize()
                if (stopped) return@Thread
                if (words.isEmpty()) {
                    status("NO SPEECH FOUND")
                    return@Thread
                }
                val lines = group(words)
                if (translateTo != null) translate(lines, translateTo)
                if (stopped) return@Thread
                if (karaoke) target.writeText(karaokeAss(words)) else {
                    target.writeText(lines.mapIndexed { i, l ->
                        "${i + 1}\n${stamp(l.from)} --> ${stamp(l.to)}\n${l.text}\n"
                    }.joinToString("\n"))
                }
            }
            if (!stopped) done(target)
        } catch (_: Throwable) {
            status("AUTO SUBTITLE FAILED")
        }
    }.start()

    private fun modelDir(): File {
        val name = if (speech == "hi") "vosk-model-small-hi-0.22" else "vosk-model-small-en-us-0.15"
        val base = File(context.filesDir, "vosk")
        val ready = File(base, name)
        if (ready.isDirectory) return ready
        status("DOWNLOADING SPEECH MODEL")
        val temp = File(base, "temp_sub").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(URL("https://alphacephei.com/vosk/models/$name.zip").openStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(temp, entry.name)
                require(out.canonicalPath.startsWith(temp.canonicalPath))
                if (entry.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        check(File(temp, name).renameTo(ready))
        return ready
    }

    fun recognize(): List<Word> {
        val words = ArrayList<Word>()
        val model = Model(modelDir().absolutePath)
        val recognizer = Recognizer(model, 16000f).apply { setWords(true) }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(track)
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            extractor.selectTrack(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var offset = -1L
            var seen = 0L
            var made = 0L
            var shown = -5
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            while (!stopped) {
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 10000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        if (offset < 0) offset = info.presentationTimeUs / 1000
                        val buffer = decoder.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val pcm = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = pcm.remaining() / channels
                        val total = (seen + frames) * 16000 / rate
                        val mono = ShortArray((total - made).toInt()) { n ->
                            val at = (((made + n) * rate / 16000) - seen).toInt().coerceIn(0, frames - 1) * channels
                            if (channels >= 6) pcm.get(at + 2) else {
                                var sum = 0
                                for (c in 0 until channels) sum += pcm.get(at + c)
                                (sum / channels).toShort()
                            }
                        }
                        seen += frames
                        made = total
                        if (recognizer.acceptWaveForm(mono, mono.size)) read(recognizer.result, offset, words)
                        if (duration > 0) {
                            val percent = (info.presentationTimeUs * 100 / duration).toInt()
                            if (percent >= shown + 5) {
                                shown = percent
                                status("AUTO SUBTITLE $percent%")
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        read(recognizer.finalResult, offset.coerceAtLeast(0), words)
                        break
                    }
                }
            }
        } finally {
            codec?.release()
            extractor.release()
            recognizer.close()
            model.close()
        }
        return words
    }

    private fun read(json: String, offset: Long, words: ArrayList<Word>) {
        val list = JSONObject(json).optJSONArray("result") ?: return
        for (i in 0 until list.length()) {
            val w = list.getJSONObject(i)
            words.add(Word(w.getString("word"), offset + (w.getDouble("start") * 1000).toLong(),
                offset + (w.getDouble("end") * 1000).toLong()))
        }
    }

    private fun group(words: List<Word>): List<Line> {
        val lines = ArrayList<Line>()
        var part = ArrayList<Word>()
        fun flush() {
            if (part.isNotEmpty()) lines.add(Line(part.first().from, part.last().to, part.joinToString(" ") { it.text }))
            part = ArrayList()
        }
        for (w in words) {
            if (part.isNotEmpty() && (w.from - part.last().to > 700 || part.size >= 8 || w.to - part.first().from > 4000)) flush()
            part.add(w)
        }
        flush()
        return lines
    }

    private fun translate(lines: List<Line>, to: String) {
        val translator = Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(speech).setTargetLanguage(to).build())
        try {
            status("DOWNLOADING LANGUAGE MODEL")
            Tasks.await(translator.downloadModelIfNeeded())
            status("TRANSLATING")
            for (line in lines) {
                if (stopped) break
                line.text = Tasks.await(translator.translate(line.text))
            }
        } finally {
            translator.close()
        }
    }


    private fun karaokeAss(words: List<Word>): String {
        val out = StringBuilder("""[Script Info]
ScriptType: v4.00+
PlayResX: 1920
PlayResY: 1080
[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Arial,54,&H00FFFFFF,&H0000D7FF,&H00101010,&H80000000,-1,0,1,3,1,2,80,80,60,1
[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
""")
        var part = ArrayList<Word>()
        fun flush() {
            if (part.isEmpty()) return
            val text = part.joinToString(" ") { w ->
                val cs = ((w.to - w.from).coerceAtLeast(100L) / 10L).coerceIn(1L, 6000L)
                "{\\k$cs}${w.text.replace("{", "(").replace("}", ")")}"
            }
            out.append("Dialogue: 0,${assStamp(part.first().from)},${assStamp(part.last().to)},Default,,0,0,0,,")
                .append(text).append('\n')
            part = ArrayList()
        }
        for (word in words) {
            if (part.isNotEmpty() && (word.from - part.last().to > 700 || part.size >= 8 || word.to - part.first().from > 4000)) flush()
            part.add(word)
        }
        flush()
        return out.toString()
    }

    private fun assStamp(ms: Long) = String.format(Locale.US, "%d:%02d:%02d.%02d",
        ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000 / 10)

    private fun stamp(ms: Long) = String.format(Locale.US, "%02d:%02d:%02d,%03d",
        ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
}
