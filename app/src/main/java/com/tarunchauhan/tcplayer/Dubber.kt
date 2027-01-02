package com.tarunchauhan.tcplayer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors

class Dubber(
    private val context: Context,
    private val player: Player,
    private val lang: String,
    private val status: (String) -> Unit
) : Player.Listener {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var translator: Translator? = null
    private var ready = false
    private var stopped = false
    private var gotCue = false
    private var female = false
    private var lastText = ""
    @Volatile private var seq = 0
    private var speakingId = ""
    private val duck = 0.15f
    private val tts: TextToSpeech = TextToSpeech(context) { code -> main.post { onReady(code) } }

    init {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(lang).build()
        player.addListener(this)
        status("MXTC AI STARTING")
        main.postDelayed({
            if (!stopped && !gotCue) status("NO SUBTITLES: LOAD AN SRT FILE")
        }, 15000)
    }

    private fun onReady(code: Int) {
        if (stopped) return
        if (code != TextToSpeech.SUCCESS || tts.setLanguage(Locale(lang, "IN")) < TextToSpeech.LANG_AVAILABLE) {
            status("INSTALL VOICE IN TEXT-TO-SPEECH SETTINGS")
            return
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { main.post { if (id == speakingId) restore() } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { main.post { if (id == speakingId) restore() } }
        })
        ready = true
    }

    override fun onCues(cueGroup: CueGroup) {
        val text = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString(" ")
            .replace(Regex("\\[[^\\]]*\\]|\\([^)]*\\)|<[^>]*>|♪"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (text.isNotEmpty()) gotCue = true
        if (!ready || stopped || text.isEmpty() || text == lastText) return
        lastText = text
        val mine = ++seq
        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return
        val position = player.currentPosition
        worker.execute {
            if (mine != seq) return@execute
            val pitch = if (uri.scheme == "content" || uri.scheme == "file") voicePitch(uri, position) else null
            main.post {
                if (!stopped && mine == seq) {
                    if (pitch != null) female = pitch > 165f
                    translate(text, mine)
                }
            }
        }
    }

    private fun translate(text: String, mine: Int) {
        val current = translator
        if (current != null) {
            current.translate(text).addOnSuccessListener { if (!stopped && mine == seq) speak(it) }
            return
        }
        LanguageIdentification.getClient().identifyLanguage(text).addOnCompleteListener { task ->
            if (stopped || translator != null) return@addOnCompleteListener
            val tag = if (task.isSuccessful) task.result else "en"
            val source = TranslateLanguage.fromLanguageTag(tag) ?: TranslateLanguage.ENGLISH
            if (source == lang) {
                speak(text)
                return@addOnCompleteListener
            }
            val created = Translation.getClient(TranslatorOptions.Builder()
                .setSourceLanguage(source).setTargetLanguage(lang).build())
            status("DOWNLOADING LANGUAGE MODEL (FIRST TIME)")
            created.downloadModelIfNeeded().addOnSuccessListener {
                if (stopped) created.close() else {
                    translator = created
                    status("MXTC AI READY")
                    created.translate(text)
                        .addOnSuccessListener { if (!stopped && mine == seq) speak(it) }
                        .addOnFailureListener { if (!stopped && mine == seq) status("HINDI TRANSLATION FAILED") }
                }
            }.addOnFailureListener {
                created.close()
                status("MODEL DOWNLOAD FAILED")
            }
        }
    }

    private fun speak(text: String) {
        if (!player.isPlaying) return
        tts.setPitch(if (female) 1.15f else 0.72f)
        tts.setSpeechRate(1.15f)
        speakingId = "dub$seq"
        if (player.volume > duck) player.volume = duck
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, speakingId)
    }

    private fun restore() {
        if (player.volume == duck) player.volume = 1f
    }

    private fun silence() {
        seq++
        lastText = ""
        tts.stop()
        restore()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) silence()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        silence()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        silence()
        translator?.close()
        translator = null
    }

    fun stop() {
        if (stopped) return
        silence()
        stopped = true
        player.removeListener(this)
        worker.shutdown()
        translator?.close()
        tts.shutdown()
    }

    private fun voicePitch(uri: Uri, fromMs: Long): Float? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val samples = ArrayList<Float>(16000)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var effective = 8000
            var turns = 0
            while (turns++ < 600) {
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(5000)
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
                val o = decoder.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    if (info.size > 0 && info.presentationTimeUs >= fromMs * 1000) {
                        val buffer = decoder.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val pcm = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val step = maxOf(1, rate / 8000)
                        effective = rate / step
                        val voice = if (channels >= 6) 2 else 0
                        var at = 0
                        while (at + step * channels <= pcm.remaining()) {
                            var sum = 0f
                            for (k in 0 until step) sum += pcm.get(at + k * channels + voice)
                            samples.add(sum / step)
                            at += step * channels
                        }
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.presentationTimeUs > (fromMs + 1500) * 1000 ||
                        info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return median(samples.toFloatArray(), effective)
        } catch (_: Exception) {
            return null
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    private fun median(x: FloatArray, rate: Int): Float? {
        val size = rate / 25
        val low = rate / 320
        val high = rate / 70
        val found = ArrayList<Float>()
        var start = 0
        while (start + size + high < x.size) {
            var energy = 0f
            for (i in start until start + size) energy += x[i] * x[i]
            if (energy / size > 250f * 250f) {
                val scores = FloatArray(high + 1)
                for (lag in low..high) {
                    var cross = 0f
                    var other = 0f
                    for (i in start until start + size) {
                        cross += x[i] * x[i + lag]
                        other += x[i + lag] * x[i + lag]
                    }
                    if (other > 0f) scores[lag] = cross / kotlin.math.sqrt(energy * other)
                }
                var best = 0f
                for (v in scores) if (v > best) best = v
                if (best > 0.6f) {
                    var lag = low
                    while (lag < high && scores[lag] < best * 0.9f) lag++
                    while (lag < high && scores[lag + 1] > scores[lag]) lag++
                    found.add(rate.toFloat() / lag)
                }
            }
            start += size
        }
        if (found.size < 5) return null
        found.sort()
        return found[found.size / 2]
    }
}
