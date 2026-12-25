package com.tarunchauhan.tcplayer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.URL
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream

class SpeechMuter(
    private val context: Context,
    private val uri: Uri,
    private val startMs: Long,
    private val isBad: (String) -> Boolean,
    private val status: (String) -> Unit
) {
    @Volatile var stopped = false
    private val ranges = CopyOnWriteArrayList<LongRange>()

    fun isBadAt(ms: Long) = ranges.any { ms in it }

    fun start() = Thread {
        try {
            val models = synchronized(cache) {
                listOf("vosk-model-small-en-us-0.15", "vosk-model-small-hi-0.22").map { name ->
                    cache.getOrPut(name) { Model(modelDir(name).absolutePath) }
                }
            }
            if (!stopped) scan(models)
        } catch (_: Throwable) {
            status("SPEECH SCAN FAILED")
        }
    }.start()

    private fun modelDir(name: String): File {
        val base = File(context.filesDir, "vosk")
        val done = File(base, name)
        if (done.isDirectory) return done
        status("DOWNLOADING SPEECH MODEL")
        val temp = File(base, "temp").apply { deleteRecursively(); mkdirs() }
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
        check(File(temp, name).renameTo(done))
        return done
    }

    private fun scan(models: List<Model>) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val listeners = models.map { Recognizer(it, 16000f).apply { setWords(true) } }
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var offsetMs = -1L
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            status("SPEECH SCAN STARTED")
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
                        if (offsetMs < 0) offsetMs = info.presentationTimeUs / 1000
                        val buffer = decoder.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val pcm = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = pcm.remaining() / channels
                        val mono = ShortArray((frames.toLong() * 16000 / rate).toInt()) { n ->
                            val at = (n.toLong() * rate / 16000).toInt() * channels
                            var sum = 0
                            for (c in 0 until channels) sum += pcm.get(at + c)
                            (sum / channels).toShort()
                        }
                        for (r in listeners) if (r.acceptWaveForm(mono, mono.size)) add(r.result, offsetMs)
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        for (r in listeners) add(r.finalResult, offsetMs.coerceAtLeast(0))
                        break
                    }
                }
            }
        } finally {
            listeners.forEach { it.close() }
            codec?.release()
            extractor.release()
        }
    }

    private fun add(json: String, offsetMs: Long) {
        val words = JSONObject(json).optJSONArray("result") ?: return
        for (i in 0 until words.length()) {
            val word = words.getJSONObject(i)
            if (isBad(word.getString("word"))) {
                val from = offsetMs + (word.getDouble("start") * 1000).toLong()
                val to = offsetMs + (word.getDouble("end") * 1000).toLong()
                ranges.add(from - 300..to + 300)
            }
        }
    }

    companion object {
        private val cache = HashMap<String, Model>()
    }
}
