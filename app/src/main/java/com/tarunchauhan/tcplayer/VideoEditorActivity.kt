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
import androidx.media3.common.Effects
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
            setPadding(0, dp(8), 0, dp(18))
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
        root.addView(actionButton("↔  Original Landscape") { chooseAspect(null, "Original") }, buttonParams())
        root.addView(actionButton("✨  Smart Auto Highlights") { analyzeHighlights() }, buttonParams())
        root.addView(TextView(this).apply {
            text = "Export: same source frame detail where possible • $aspectLabel"
            textSize = 12f; setTextColor(Color.parseColor("#E8C47A")); setPadding(0, dp(8), 0, 0)
        })
        root.addView(TextView(this).apply {
            text = "Tip: Start Cut and End Cut create one segment. Use Next Cut to add another segment. Export joins all selected segments in order."
            textSize = 12f; setTextColor(Color.GRAY); setPadding(0, dp(14), 0, 0)
        })
        setContentView(root)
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
        val ratio = outputAspect
        val effects = if (ratio == null) emptyList() else listOf(
            Presentation.createForAspectRatio(ratio, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        )
        return Effects(emptyList(), effects)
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
                    updateRange("Found ${found.size} highlight moments. Review the cuts, then Export Cut Video.")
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
            EditedMediaItem.Builder(clipped).setEffects(videoEffects()).build()
        }
        exportComposition(listOf(EditedMediaItemSequence(items)), "MXTC_Cut")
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
        val items = pickedMergeUris.map { EditedMediaItem.Builder(MediaItem.fromUri(it)).setEffects(videoEffects()).build() }
        exportComposition(listOf(EditedMediaItemSequence(items)), "MXTC_Merged")
    }
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun exportComposition(sequences: List<EditedMediaItemSequence>, prefix: String) {
        if (busy) return
        busy = true
        startButton.isEnabled = false; endButton.isEnabled = false; nextButton.isEnabled = false; exportButton.isEnabled = false
        val output = outputFile(prefix)
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                busy = false
                Toast.makeText(this@VideoEditorActivity, "Saved: ${output.name}", Toast.LENGTH_LONG).show()
                rangeText.text = "Finished! Saved in MXTC Studio app folder. You can share it from Files."
                startButton.isEnabled = true; endButton.isEnabled = true; nextButton.isEnabled = true
                exportButton.isEnabled = cuts.isNotEmpty()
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
