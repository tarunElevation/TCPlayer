package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.Effect
import androidx.media3.transformer.Effects
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import java.io.File
import java.util.Locale

@OptIn(UnstableApi::class)
class VideoEditorActivity : Activity() {
    private lateinit var source: Uri
    private lateinit var timeline: SeekBar
    private lateinit var positionText: TextView
    private lateinit var rangeText: TextView
    private lateinit var startButton: Button
    private lateinit var endButton: Button
    private lateinit var nextButton: Button
    private lateinit var exportButton: Button
    private var durationMs = 0L
    private var startMs: Long? = null
    private val cuts = mutableListOf<Pair<Long, Long>>()
    private var busy = false
    private var outputAspect: Float? = null
    private var aspectLabel = "Original"
    private var editSpeed = 1f
    private var muteOriginalAudio = false
    private var musicUri: Uri? = null
    private var musicName = "No music selected"
    private var transformer: Transformer? = null
    private val pickedMergeUris = mutableListOf<Uri>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun time(ms: Long) = String.format(Locale.US, "%d:%02d", ms / 60000, (ms / 1000) % 60)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        source = Uri.parse(intent.getStringExtra("source_uri") ?: run { finish(); return })
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, source)
            durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) { durationMs = 0L } finally { try { retriever.release() } catch (_: Exception) {} }
        if (durationMs <= 0L) {
            Toast.makeText(this, "Video duration could not be read", Toast.LENGTH_LONG).show()
            finish(); return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(18))
            setBackgroundColor(Color.rgb(13, 17, 25))
        }
        root.addView(TextView(this).apply {
            text = "MXTC  •  VIDEO STUDIO"
            textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Cut the parts you want, then join them into one video."
            textSize = 13f; setTextColor(Color.LTGRAY)
            setPadding(0, dp(8), 0, dp(12))
        })
        // Keep automatic social-video tools visible immediately on opening Studio.
        root.addView(TextView(this).apply {
            text = "AUTO REELS & SHORTS"
            textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E8C47A"))
            setPadding(0, dp(6), 0, dp(6))
        })
        root.addView(actionButton("✂  Auto Cut Instagram Reels  •  9:16") {
            chooseAspect(9f / 16f, "Instagram Reels 9:16")
            chooseSplit()
        }, buttonParams())
        root.addView(actionButton("▶  Auto Cut YouTube Shorts  •  9:16") {
            chooseAspect(9f / 16f, "YouTube Shorts 9:16")
            chooseSplit()
        }, buttonParams())
        root.addView(actionButton("🎯  Smart Highlights → Reels") {
            chooseAspect(9f / 16f, "Smart Reels 9:16")
            analyzeHighlights()
        }, buttonParams())
        root.addView(TextView(this).apply {
            text = "Choose automatic clip length; MXTC exports vertical 9:16 videos to Movies/MXTC Studio."
            textSize = 11f; setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, dp(14))
        })
        positionText = TextView(this).apply {
            text = "00:00 / ${time(durationMs)}"; textSize = 17f
            setTextColor(Color.parseColor("#E8C47A")); typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(positionText)
        timeline = SeekBar(this).apply {
            max = 10000
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) positionText.text = "${time(durationMs * value / 10000)} / ${time(durationMs)}"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(timeline, LinearLayout.LayoutParams(-1, dp(48)))
        rangeText = TextView(this).apply {
            text = "No cut selected yet"; textSize = 14f; setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(16))
        }
        root.addView(rangeText)
        startButton = actionButton("①  Start Cut") { markStart() }
        endButton = actionButton("②  End Cut") { markEnd() }
        nextButton = actionButton("＋  Next Cut") { startMs = null; updateRange("Move the bar to the next section, then tap Start Cut.") }
        exportButton = actionButton("✂  Export Cut Video") { exportCuts() }
        root.addView(startButton, buttonParams())
        root.addView(endButton, buttonParams())
        root.addView(nextButton, buttonParams())
        root.addView(exportButton, buttonParams())
        root.addView(TextView(this).apply {
            text = "MERGE VIDEOS"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#28C7C7")); setPadding(0, dp(22), 0, dp(6))
        })
        root.addView(actionButton("＋  Choose Videos to Merge") { chooseVideosToMerge() }, buttonParams())
        root.addView(actionButton("⇄  Merge Selected Videos") { mergeSelected() }, buttonParams())
        root.addView(actionButton("📱  Instagram Reel  •  9:16") { chooseAspect(9f / 16f, "Reel / Shorts 9:16") }, buttonParams())
        root.addView(actionButton("▶  YouTube Shorts  •  9:16") { chooseAspect(9f / 16f, "YouTube Shorts 9:16") }, buttonParams())
        root.addView(actionButton("↔  Original Landscape") { reframeEffect = null; chooseAspect(null, "Original") }, buttonParams())
        root.addView(actionButton("✨  Smart Auto Highlights") { analyzeHighlights() }, buttonParams())
        root.addView(actionButton("✂  Auto Split for Shorts / Reels") { chooseSplit() }, buttonParams())
        root.addView(actionButton("🤫  Remove Silence") { removeSilence() }, buttonParams())
        root.addView(actionButton("🎙  Reduce Noise: On / Off") {
            cleanVoice = !cleanVoice
            if (cuts.isEmpty()) cuts.add(0L to durationMs)
            updateRange("Noise reduction ${if (cleanVoice) "ON" else "OFF"}. Tap Export Cut Video.")
        }, buttonParams())
        root.addView(actionButton("🖼  Make Thumbnail") { makeThumbnail() }, buttonParams())
        root.addView(actionButton("🎯  Auto Reframe 9:16 (Face)") { autoReframe() }, buttonParams())
        root.addView(actionButton("🎨  Color: Auto / Cinematic") { chooseColor() }, buttonParams())
        root.addView(actionButton("🌙  Low-Light Auto Enhance") { enhanceLowLight() }, buttonParams())
        root.addView(actionButton("✂  AI Background Remove (Frame PNG)") { removeBackgroundFromFrame() }, buttonParams())
        root.addView(actionButton("🗣  Remove Filler Words") { removeFillers() }, buttonParams())
        root.addView(TextView(this).apply {
            text = "SMART EDITING  •  FREE ON-DEVICE TOOLS"
            textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#28C7C7")); setPadding(0, dp(20), 0, dp(6))
        })
        root.addView(actionButton("⏱  Video Speed & Auto Pacing") { chooseSpeed() }, buttonParams())
        root.addView(actionButton("♫  Add Background Music") { chooseMusic() }, buttonParams())
        root.addView(actionButton("♪  Beat Sync Cut Suggestions") { suggestBeatCuts() }, buttonParams())
        root.addView(actionButton("🔇  Toggle Original Video Audio") {
            muteOriginalAudio = !muteOriginalAudio
            Toast.makeText(this, if (muteOriginalAudio) "Original audio will be muted" else "Original audio will be kept", Toast.LENGTH_SHORT).show()
        }, buttonParams())
        root.addView(TextView(this).apply {
            text = "Speed: 1.0×  •  $musicName"
            textSize = 12f; setTextColor(Color.parseColor("#E8C47A")); setPadding(0, dp(4), 0, dp(8))
        })
        root.addView(TextView(this).apply {
            text = "Export: same source frame detail where possible • $aspectLabel"
            textSize = 12f; setTextColor(Color.parseColor("#E8C47A")); setPadding(0, dp(8), 0, 0)
        })
        root.addView(TextView(this).apply {
            text = "Tip: Start Cut and End Cut create one segment. Use Next Cut to add another segment. Export joins all selected segments in order."
            textSize = 12f; setTextColor(Color.GRAY); setPadding(0, dp(14), 0, 0)
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(13, 17, 25))
            addView(root)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val i = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(scroll)
        // Actions launched from the playback More Tools panel.
        when (intent.getStringExtra("studio_action")) {
            "instagram_reels" -> {
                chooseAspect(9f / 16f, "Instagram Reels 9:16")
                chooseSplit()
            }
            "youtube_shorts" -> {
                chooseAspect(9f / 16f, "YouTube Shorts 9:16")
                chooseSplit()
            }
            "smart_highlights" -> {
                chooseAspect(9f / 16f, "Smart Highlights Reels 9:16")
                analyzeHighlights()
            }
        }
    }

    private fun buttonParams() = LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(8) }
    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 14f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(43, 37, 65))
        setOnClickListener { if (!busy) action() }
    }
    private fun currentPosition() = durationMs * timeline.progress / 10000L
    private fun updateRange(message: String? = null) {
        rangeText.text = message ?: buildString {
            append("Saved cuts: ")
            append(if (cuts.isEmpty()) "none" else cuts.joinToString("  •  ") { "${time(it.first)}–${time(it.second)}" })
            startMs?.let { append("\nNext cut starts at ${time(it)}") }
        }
        endButton.isEnabled = startMs != null
        exportButton.isEnabled = cuts.isNotEmpty() && !busy
    }
    private fun markStart() {
        startMs = currentPosition()
        updateRange("Start set at ${time(startMs!!)}. Move the bar to the end and tap End Cut.")
    }
    private fun markEnd() {
        val start = startMs ?: return
        val end = currentPosition()
        if (end <= start) {
            Toast.makeText(this, "End Cut must be after Start Cut", Toast.LENGTH_SHORT).show(); return
        }
        cuts.add(start to end)
        startMs = null
        updateRange("Cut ${cuts.size} saved: ${time(start)}–${time(end)}. Tap Next Cut to add another.")
    }
    private fun outputFile(prefix: String): File {
        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { File(it, "MXTC Studio") }
            ?: File(filesDir, "MXTC Studio")
        dir.mkdirs()
        return File(dir, "${prefix}_${System.currentTimeMillis()}.mp4")
    }
    private fun chooseAspect(ratio: Float?, label: String) {
        outputAspect = ratio
        aspectLabel = label
        Toast.makeText(this, "Output format: $label", Toast.LENGTH_SHORT).show()
    }

    private fun videoEffects(): Effects {
        val videoEffects = mutableListOf<Effect>()
        outputAspect?.let {
            videoEffects.add(Presentation.createForAspectRatio(it, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        }
        videoEffects.addAll(colorEffects)
        reframeEffect?.let { videoEffects.add(0, it) }
        val speedProvider = object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float = editSpeed
            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
        }
        val linked = Effects.createExperimentalSpeedChangingEffect(speedProvider)
        val allVideoEffects = videoEffects.toMutableList()
        allVideoEffects.add(linked.second)
        val audio = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
        if (cleanVoice) audio.add(VoiceCleaner())
        audio.add(linked.first)
        return Effects(audio, allVideoEffects)
    }

    private fun chooseSpeed() {
        val values = floatArrayOf(0.5f, 0.75f, 0.9f, 1f, 1.25f, 1.5f, 2f, 3f)
        val labels = values.map { "${it}×" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Video speed")
            .setItems(labels) { _, which ->
                editSpeed = values[which]
                Toast.makeText(this, "Export speed set to ${editSpeed}× with audio sync", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseMusic() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(pick, 78)
    }

    private fun autoPacingPreset(sceneCount: Int): Float {
        val minutes = (durationMs / 60000f).coerceAtLeast(0.5f)
        val density = sceneCount / minutes
        return when {
            density >= 10f -> 1.25f
            density <= 2.5f -> 0.9f
            else -> 1f
        }
    }

    private fun suggestBeatCuts() {
        if (musicUri == null) {
            Toast.makeText(this, "पहले Background Music चुनें", Toast.LENGTH_LONG).show()
            chooseMusic()
            return
        }
        val beatGrid = 2000L // 120 BPM guide; user can review and adjust these cuts.
        val suggested = mutableListOf<Pair<Long, Long>>()
        var start = 0L
        while (start < durationMs && suggested.size < 24) {
            val end = (start + beatGrid).coerceAtMost(durationMs)
            if (end - start >= 500L) suggested.add(start to end)
            start = end
        }
        cuts.clear()
        cuts.addAll(suggested)
        updateRange("Beat-grid draft: ${suggested.size} clips using a 120 BPM guide. Review before export.")
    }

    // Fully on-device scene-change scan. No upload, subscription or paid API.
    private fun analyzeHighlights() {
        if (busy) return
        rangeText.text = "Analyzing scenes on this device…"
        Thread {
            val found = mutableListOf<Pair<Long, Long>>()
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, source)
                var previous: IntArray? = null
                var lastChosen = -5000L
                var t = 1000L
                while (t < durationMs - 1800L && found.size < 8) {
                    val frame = retriever.getFrameAtTime(t * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frame != null) {
                        val small = android.graphics.Bitmap.createScaledBitmap(frame, 24, 14, true)
                        val pixels = IntArray(24 * 14)
                        small.getPixels(pixels, 0, 24, 0, 0, 24, 14)
                        small.recycle()
                        if (frame !== small && !frame.isRecycled) frame.recycle()
                        val old = previous
                        if (old != null) {
                            var diff = 0L
                            for (i in pixels.indices) {
                                val a = pixels[i]; val b = old[i]
                                val lumA = ((a shr 16 and 255) * 30 + (a shr 8 and 255) * 59 + (a and 255) * 11) / 100
                                val lumB = ((b shr 16 and 255) * 30 + (b shr 8 and 255) * 59 + (b and 255) * 11) / 100
                                diff += kotlin.math.abs(lumA - lumB)
                            }
                            val change = diff.toFloat() / (pixels.size * 255f)
                            if (change > 0.24f && t - lastChosen >= 3000L) {
                                val start = (t - 700L).coerceAtLeast(0L)
                                val end = (start + 1800L).coerceAtMost(durationMs)
                                if (end > start) { found.add(start to end); lastChosen = t }
                            }
                        }
                        previous = pixels
                    }
                    t += 1000L
                }
            } catch (_: Exception) {
            } finally { try { retriever.release() } catch (_: Exception) {} }
            runOnUiThread {
                if (found.isEmpty()) {
                    rangeText.text = "No clear scene changes found. Add cuts manually with Start Cut / End Cut."
                    Toast.makeText(this, "No highlights detected", Toast.LENGTH_LONG).show()
                } else {
                    cuts.clear()
                    cuts.addAll(found)
                    editSpeed = autoPacingPreset(found.size)
                    updateRange("Found ${found.size} scene changes. Suggested pacing: ${editSpeed}×. Review before export.")
                    Toast.makeText(this, "${found.size} scene highlights selected", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun exportCuts() {
        if (cuts.isEmpty() || busy) return
        val items = cuts.sortedBy { it.first }.map { (start, end) ->
            val clipped = MediaItem.Builder().setUri(source).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
            ).build()
            EditedMediaItem.Builder(clipped).setEffects(videoEffects()).setRemoveAudio(muteOriginalAudio).build()
        }
        exportComposition(compositionSequences(EditedMediaItemSequence(items)), "MXTC_Cut")
    }
    private fun chooseVideosToMerge() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(pick, 77)
    }
    @Deprecated("Legacy activity result for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 78 && resultCode == RESULT_OK && data?.data != null) {
            musicUri = data.data
            try { contentResolver.takePersistableUriPermission(musicUri!!, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            musicName = musicUri?.lastPathSegment?.substringAfterLast('/') ?: "Selected music"
            Toast.makeText(this, "Background music selected", Toast.LENGTH_SHORT).show()
            return
        }
        if (requestCode == 77 && resultCode == RESULT_OK && data != null) {
            pickedMergeUris.clear()
            data.clipData?.let { clip -> for (i in 0 until clip.itemCount) pickedMergeUris.add(clip.getItemAt(i).uri) }
                ?: data.data?.let { pickedMergeUris.add(it) }
            Toast.makeText(this, "${pickedMergeUris.size} video(s) selected", Toast.LENGTH_SHORT).show()
        }
    }
    private fun mergeSelected() {
        if (pickedMergeUris.size < 2) {
            Toast.makeText(this, "Choose at least two videos first", Toast.LENGTH_SHORT).show(); return
        }
        val items = pickedMergeUris.map { EditedMediaItem.Builder(MediaItem.fromUri(it)).setEffects(videoEffects()).setRemoveAudio(muteOriginalAudio).build() }
        exportComposition(compositionSequences(EditedMediaItemSequence(items)), "MXTC_Merged")
    }
    private fun compositionSequences(videoSequence: EditedMediaItemSequence, musicLimitMs: Long = durationMs): List<EditedMediaItemSequence> {
        val result = mutableListOf(videoSequence)
        val soundtrack = musicUri
        if (soundtrack != null) {
            val musicItem = EditedMediaItem.Builder(
                MediaItem.Builder().setUri(soundtrack).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setEndPositionMs(musicLimitMs).build()
                ).build()
            ).setRemoveVideo(true).build()
            result.add(EditedMediaItemSequence(listOf(musicItem)))
        }
        return result
    }

    private fun removeFillers() {
        if (busy) return
        AlertDialog.Builder(this).setTitle("Spoken language")
            .setItems(arrayOf("English (um, uh, hmm)", "हिंदी (मतलब, उम, हम्म)")) { _, which ->
                findFillers(if (which == 0) "en" else "hi")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun findFillers(language: String) {
        busy = true
        rangeText.text = "Listening for filler words…"
        val fillers = if (language == "en") setOf("um", "umm", "uh", "uhh", "hmm", "erm", "huh")
            else setOf("मतलब", "उम", "उम्म", "हम्म", "अं")
        Thread {
            val maker = SubMaker(applicationContext, source, language, null,
                { msg -> runOnUiThread { rangeText.text = msg } }) {}
            val words = try { maker.recognize() } catch (_: Throwable) { null }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (words == null) {
                    updateRange("Filler scan failed. Check internet for the first model download.")
                    return@runOnUiThread
                }
                val found = words.filter { it.text in fillers }
                if (found.isEmpty()) {
                    updateRange("No filler words detected.")
                    return@runOnUiThread
                }
                cuts.clear()
                var from = 0L
                for (word in found) {
                    if (word.from - from > 100L) cuts.add(from to word.from)
                    from = maxOf(from, word.to)
                }
                if (durationMs - from > 100L) cuts.add(from to durationMs)
                updateRange("${found.size} filler words marked for removal. Tap Export Cut Video.")
            }
        }.start()
    }

    private fun removeSilence() {
        if (busy) return
        busy = true
        rangeText.text = "Finding silence…"
        Thread {
            val levels = try { audioLevels() } catch (_: Throwable) { emptyList<Float>() }
            val keep = speechParts(levels)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (keep.isEmpty()) {
                    updateRange("No clear speech or sound found.")
                } else {
                    cuts.clear()
                    cuts.addAll(keep)
                    val removed = (durationMs - keep.sumOf { it.second - it.first }).coerceAtLeast(0L)
                    updateRange("${keep.size} parts kept, ${time(removed)} silence removed. Tap Export Cut Video.")
                }
            }
        }.start()
    }

    private fun speechParts(levels: List<Float>): List<Pair<Long, Long>> {
        if (levels.isEmpty()) return emptyList()
        val sorted = levels.sorted()
        val quiet = sorted[sorted.size / 10]
        val loud = sorted[sorted.size * 9 / 10]
        if (loud < 300f) return emptyList()
        val limit = maxOf(150f, quiet + (loud - quiet) * 0.1f)
        val found = mutableListOf<Pair<Long, Long>>()
        levels.forEachIndexed { i, level ->
            if (level > limit) {
                val from = i * 100L
                if (found.isNotEmpty() && from - found.last().second <= 700L) {
                    found[found.lastIndex] = found.last().first to from + 100L
                } else found.add(from to from + 100L)
            }
        }
        val padded = mutableListOf<Pair<Long, Long>>()
        for ((from, to) in found) {
            if (to - from < 300L) continue
            val start = (from - 200L).coerceAtLeast(0L)
            val end = (to + 200L).coerceAtMost(durationMs)
            if (end <= start) continue
            if (padded.isNotEmpty() && start <= padded.last().second) {
                padded[padded.lastIndex] = padded.last().first to end
            } else padded.add(start to end)
        }
        return padded
    }

    private fun audioLevels(): List<Float> {
        val levels = ArrayList<Float>()
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        try {
            extractor.setDataSource(this, source, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val decoder = android.media.MediaCodec.createDecoderByType(format.getString(android.media.MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            var sum = 0.0
            var count = 0
            var inputDone = false
            val info = android.media.MediaCodec.BufferInfo()
            while (!isDestroyed) {
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(i, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 10000)
                if (o == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = decoder.outputFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    channels = decoder.outputFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val buffer = decoder.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val pcm = buffer.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                        var at = 0
                        while (at + channels <= pcm.remaining()) {
                            var peak = 0
                            for (c in 0 until channels) peak = maxOf(peak, kotlin.math.abs(pcm.get(at + c).toInt()))
                            sum += peak.toDouble() * peak
                            count++
                            if (count >= rate / 10) {
                                levels.add(kotlin.math.sqrt(sum / count).toFloat())
                                sum = 0.0
                                count = 0
                            }
                            at += channels
                        }
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            codec?.release()
            extractor.release()
        }
        return levels
    }

    private var colorEffects: List<Effect> = emptyList()

    private fun rgb(r: Float, g: Float, b: Float): Effect = androidx.media3.effect.RgbAdjustment.Builder()
        .setRedScale(r).setGreenScale(g).setBlueScale(b).build()

    private fun saturation(value: Float): Effect = androidx.media3.effect.HslAdjustment.Builder()
        .adjustSaturation(value).build()

    private fun chooseColor() {
        if (busy) return
        AlertDialog.Builder(this).setTitle("Color look")
            .setItems(arrayOf("Auto fix", "Cinematic", "Warm", "Black & White", "Original")) { _, which ->
                when (which) {
                    0 -> autoColor()
                    1 -> applyColor("Cinematic", listOf(androidx.media3.effect.Contrast(0.12f), saturation(-8f), rgb(1.06f, 1f, 0.92f)))
                    2 -> applyColor("Warm", listOf(rgb(1.1f, 1.02f, 0.9f)))
                    3 -> applyColor("Black & White", listOf(saturation(-100f)))
                    else -> applyColor("Original", emptyList())
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun applyColor(name: String, effects: List<Effect>) {
        colorEffects = effects
        if (cuts.isEmpty()) cuts.add(0L to durationMs)
        updateRange("Color: $name. Tap Export Cut Video.")
    }

    private fun autoColor() {
        busy = true
        rangeText.text = "Checking colors…"
        Thread {
            var red = 0L
            var green = 0L
            var blue = 0L
            var count = 0L
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, source)
                for (i in 1..8) {
                    val frame = retriever.getFrameAtTime(durationMs * i / 9 * 1000,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    val small = android.graphics.Bitmap.createScaledBitmap(frame, 32, 32, true)
                    val pixels = IntArray(1024)
                    small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
                    for (p in pixels) {
                        red += Color.red(p)
                        green += Color.green(p)
                        blue += Color.blue(p)
                        count++
                    }
                }
            } catch (_: Exception) {
            } finally { try { retriever.release() } catch (_: Exception) {} }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (count == 0L) {
                    updateRange("Could not read video colors.")
                    return@runOnUiThread
                }
                val r = (red.toFloat() / count).coerceAtLeast(1f)
                val g = (green.toFloat() / count).coerceAtLeast(1f)
                val b = (blue.toFloat() / count).coerceAtLeast(1f)
                val gray = (r + g + b) / 3f
                val exposure = (115f / gray).coerceIn(0.85f, 1.4f)
                fun balance(v: Float) = (1f + (gray / v - 1f) * 0.6f).coerceIn(0.85f, 1.18f) * exposure
                applyColor("Auto fix", listOf(rgb(balance(r), balance(g), balance(b))))
            }
        }.start()
    }


    // Analyze several frames and apply a restrained exposure lift to dark footage.
    private fun enhanceLowLight() {
        if (busy) return
        busy = true
        rangeText.text = "Analyzing brightness and improving low-light footage…"
        Thread {
            var luminance = 0.0
            var samples = 0
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, source)
                for (i in 1..12) {
                    val frame = retriever.getFrameAtTime(
                        durationMs * i / 13 * 1000L,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    ) ?: continue
                    val small = android.graphics.Bitmap.createScaledBitmap(frame, 32, 32, true)
                    val pixels = IntArray(1024)
                    small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
                    for (pixel in pixels) {
                        luminance += (Color.red(pixel) * 0.2126 +
                            Color.green(pixel) * 0.7152 + Color.blue(pixel) * 0.0722)
                        samples++
                    }
                    if (small !== frame) small.recycle()
                    if (!frame.isRecycled) frame.recycle()
                }
            } catch (_: Exception) {
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (samples == 0) {
                    updateRange("Could not analyze this video's brightness.")
                    return@runOnUiThread
                }
                val average = (luminance / samples).toFloat()
                val gain = (112f / average.coerceAtLeast(1f)).coerceIn(1.0f, 1.75f)
                colorEffects = if (gain <= 1.03f) emptyList() else listOf(
                    rgb(gain, gain, gain),
                    androidx.media3.effect.Contrast(0.08f)
                )
                if (cuts.isEmpty()) cuts.add(0L to durationMs)
                updateRange("Low-light enhancement ready: exposure lift " + String.format(Locale.US, "%.2f", gain) + "×. Review and tap Export Cut Video.")
            }
        }.start()
    }


    // Creates a transparent PNG cutout from a representative frame using ML Kit's
    // on-device selfie segmentation. This is a still-frame tool, not video export.
    private fun removeBackgroundFromFrame() {
        if (busy) return
        busy = true
        rangeText.text = "Separating foreground subject on this device…"
        Thread {
            var output: android.graphics.Bitmap? = null
            var failure: String? = null
            val retriever = android.media.MediaMetadataRetriever()
            val segmenter = com.google.mlkit.vision.segmentation.Segmentation.getClient(
                com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.Builder()
                    .setDetectorMode(com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                    .build()
            )
            try {
                retriever.setDataSource(this, source)
                val frame = retriever.getFrameAtTime(
                    (durationMs / 2) * 1000L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: throw IllegalStateException("Could not read a frame from this video")
                val input = com.google.mlkit.vision.common.InputImage.fromBitmap(frame, 0)
                val mask = com.google.android.gms.tasks.Tasks.await(segmenter.process(input))
                val maskBuffer = mask.buffer
                maskBuffer.rewind()
                val maskWidth = mask.width
                val maskHeight = mask.height
                val sourcePixels = IntArray(frame.width * frame.height)
                frame.getPixels(sourcePixels, 0, frame.width, 0, 0, frame.width, frame.height)
                val resultPixels = IntArray(sourcePixels.size)
                val confidence = FloatArray(maskWidth * maskHeight)
                for (i in confidence.indices) confidence[i] = maskBuffer.float
                for (y in 0 until frame.height) {
                    val my = (y.toFloat() * maskHeight / frame.height).toInt().coerceIn(0, maskHeight - 1)
                    for (x in 0 until frame.width) {
                        val mx = (x.toFloat() * maskWidth / frame.width).toInt().coerceIn(0, maskWidth - 1)
                        val alpha = (confidence[my * maskWidth + mx] * 255f).toInt().coerceIn(0, 255)
                        resultPixels[y * frame.width + x] = (alpha shl 24) or (sourcePixels[y * frame.width + x] and 0x00FFFFFF)
                    }
                }
                output = android.graphics.Bitmap.createBitmap(frame.width, frame.height, android.graphics.Bitmap.Config.ARGB_8888)
                output!!.setPixels(resultPixels, 0, frame.width, 0, 0, frame.width, frame.height)
                frame.recycle()
            } catch (e: Exception) {
                failure = e.message ?: "Segmentation failed"
            } finally {
                try { segmenter.close() } catch (_: Exception) {}
                try { retriever.release() } catch (_: Exception) {}
            }
            val saved = output?.let { try { saveTransparentPng(it) } catch (e: Exception) { failure = e.message; null } }
            output?.recycle()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (saved == null) {
                    updateRange("Background cutout failed: " + (failure ?: "Unknown error"))
                } else {
                    updateRange("Transparent subject PNG saved: $saved")
                    Toast.makeText(this, "Background removed from selected frame", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun saveTransparentPng(bitmap: android.graphics.Bitmap): String {
        val name = "MXTC_Cutout_" + System.currentTimeMillis() + ".png"
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MXTC Studio")
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create image in Gallery")
            contentResolver.openOutputStream(uri)?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                ?: throw IllegalStateException("Could not write PNG")
            return "Gallery/Pictures/MXTC Studio/$name"
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "MXTC Studio")
        dir.mkdirs()
        val file = File(dir, name)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return file.absolutePath
    }

    private var reframeEffect: Effect? = null

    private fun autoReframe() {
        if (busy) return
        busy = true
        rangeText.text = "Looking for faces…"
        Thread {
            val centers = ArrayList<Float>()
            var aspect = 0f
            val retriever = android.media.MediaMetadataRetriever()
            val detector = com.google.mlkit.vision.face.FaceDetection.getClient()
            try {
                retriever.setDataSource(this, source)
                for (i in 1..20) {
                    val frame = retriever.getFrameAtTime(durationMs * i / 21 * 1000,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    aspect = frame.width.toFloat() / frame.height
                    val width = 640
                    val height = (width / aspect).toInt().coerceAtLeast(32)
                    val small = android.graphics.Bitmap.createScaledBitmap(frame, width, height, true)
                        .copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                    val faces = com.google.android.gms.tasks.Tasks.await(
                        detector.process(com.google.mlkit.vision.common.InputImage.fromBitmap(small, 0)))
                    faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                        ?.let { centers.add(it.boundingBox.exactCenterX() / width) }
                }
            } catch (_: Exception) {
            } finally {
                detector.close()
                try { retriever.release() } catch (_: Exception) {}
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                val part = if (aspect > 0f) (9f / 16f) / aspect else 1f
                if (part >= 1f) {
                    updateRange("Video is already vertical or could not be read.")
                    return@runOnUiThread
                }
                centers.sort()
                val center = if (centers.isEmpty()) 0.5f else centers[centers.size / 2]
                val left = (center - part / 2).coerceIn(0f, 1f - part)
                reframeEffect = androidx.media3.effect.Crop(left * 2 - 1, (left + part) * 2 - 1, -1f, 1f)
                outputAspect = null
                if (cuts.isEmpty()) cuts.add(0L to durationMs)
                val note = if (centers.isEmpty()) "No face found, using center." else "Face found."
                updateRange("$note Tap Export Cut Video.")
            }
        }.start()
    }

    private fun makeThumbnail() {
        if (busy) return
        busy = true
        rangeText.text = "Picking the best frame…"
        Thread {
            var best: android.graphics.Bitmap? = null
            var bestScore = -1.0
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, source)
                for (i in 1..24) {
                    val frame = retriever.getFrameAtTime(durationMs * i / 25 * 1000,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    val small = android.graphics.Bitmap.createScaledBitmap(frame, 64, 64, true)
                    val pixels = IntArray(4096)
                    small.getPixels(pixels, 0, 64, 0, 0, 64, 64)
                    val light = IntArray(4096) {
                        (Color.red(pixels[it]) * 30 + Color.green(pixels[it]) * 59 + Color.blue(pixels[it]) * 11) / 100
                    }
                    var edges = 0.0
                    for (p in 65 until 4096) edges += kotlin.math.abs(light[p] - light[p - 1]) + kotlin.math.abs(light[p] - light[p - 64])
                    val mean = light.average()
                    val score = edges * (1.0 - kotlin.math.abs(mean - 125.0) / 160.0)
                    if (score > bestScore) {
                        bestScore = score
                        best = frame
                    }
                }
            } catch (_: Exception) {
            } finally { try { retriever.release() } catch (_: Exception) {} }
            val place = best?.let { try { saveImage(it) } catch (_: Exception) { null } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                rangeText.text = if (place == null) "Thumbnail could not be saved." else "Thumbnail saved: $place"
            }
        }.start()
    }

    private fun saveImage(image: android.graphics.Bitmap): String {
        val name = "MXTC_Thumb_${System.currentTimeMillis()}.jpg"
        if (android.os.Build.VERSION.SDK_INT < 29) {
            val file = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), name)
            file.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
            return "MXTC app folder"
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MXTC Studio")
        }
        val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        contentResolver.openOutputStream(uri)!!.use { image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
        return "Gallery: Pictures/MXTC Studio"
    }

    private var cleanVoice = false

    private fun chooseSplit() {
        val lengths = intArrayOf(30, 60, 90)
        var chosen = 1
        AlertDialog.Builder(this).setTitle("Length of each clip (9:16)")
            .setSingleChoiceItems(arrayOf("30 seconds", "60 seconds", "90 seconds"), chosen) { _, which -> chosen = which }
            .setPositiveButton("Start") { _, _ -> startSplit(lengths[chosen]) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun startSplit(seconds: Int) {
        chooseAspect(9f / 16f, "Reel / Shorts 9:16")
        val maxSourceMs = (seconds * 1000L * editSpeed).toLong()
        val count = ((durationMs + maxSourceMs - 1) / maxSourceMs).toInt()
        exportPart(0, count)
    }

    private fun exportPart(index: Int, count: Int) {
        if (index >= count) {
            rangeText.text = "Done: $count clips saved."
            return
        }
        val start = durationMs * index / count
        val end = durationMs * (index + 1) / count
        val clipped = MediaItem.Builder().setUri(source).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
        ).build()
        val item = EditedMediaItem.Builder(clipped).setEffects(videoEffects()).setRemoveAudio(muteOriginalAudio).build()
        val outputMs = ((end - start) / editSpeed).toLong()
        exportComposition(compositionSequences(EditedMediaItemSequence(listOf(item)), outputMs),
            "MXTC_Part${index + 1}") { exportPart(index + 1, count) }
        if (busy) rangeText.text = "Exporting clip ${index + 1} of $count. Please keep MXTC open."
    }

    private fun saveToGallery(file: File): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/MXTC Studio")
            put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
        }
        var uri: Uri? = null
        return try {
            uri = contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri!!)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(android.provider.MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri!!, values, null, null)
            file.delete()
            true
        } catch (_: Exception) {
            uri?.let { contentResolver.delete(it, null, null) }
            false
        }
    }

    private fun exportComposition(sequences: List<EditedMediaItemSequence>, prefix: String, onDone: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        startButton.isEnabled = false; endButton.isEnabled = false; nextButton.isEnabled = false; exportButton.isEnabled = false
        val output = outputFile(prefix)
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                Thread {
                    val inGallery = saveToGallery(output)
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        busy = false
                        val place = if (inGallery) "Gallery: Movies/MXTC Studio" else "MXTC Studio app folder"
                        Toast.makeText(this@VideoEditorActivity, "Saved: ${output.name}", Toast.LENGTH_SHORT).show()
                        rangeText.text = "Finished! Saved in $place"
                        startButton.isEnabled = true; endButton.isEnabled = true; nextButton.isEnabled = true
                        exportButton.isEnabled = cuts.isNotEmpty()
                        onDone?.invoke()
                    }
                }.start()
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                busy = false
                startButton.isEnabled = true; endButton.isEnabled = true; nextButton.isEnabled = true
                exportButton.isEnabled = cuts.isNotEmpty()
                Toast.makeText(this@VideoEditorActivity, "Export failed: ${exportException.message}", Toast.LENGTH_LONG).show()
            }
        }
        try {
            transformer = Transformer.Builder(this).addListener(listener).build()
            transformer!!.start(Composition.Builder(sequences).build(), output.absolutePath)
            rangeText.text = "Exporting… Please keep MXTC Player open."
        } catch (e: Exception) {
            busy = false
            Toast.makeText(this, "Could not start export: ${e.message}", Toast.LENGTH_LONG).show()
            startButton.isEnabled = true; endButton.isEnabled = true; nextButton.isEnabled = true
            exportButton.isEnabled = cuts.isNotEmpty()
        }
    }
    override fun onDestroy() {
        transformer?.cancel(); transformer = null
        super.onDestroy()
    }
}
