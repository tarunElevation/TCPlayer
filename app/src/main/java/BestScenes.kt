package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.format.DateUtils
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.nio.ByteOrder
import kotlin.concurrent.thread

private const val CLIP = 30

private fun sceneButton(activity: Activity, title: String, action: () -> Unit): TextView {
    val density = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    return TextView(activity).apply {
        text = title
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#E8F4F1"))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#080B0E"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#246B63"))
        }
        setPadding(dp(14), dp(14), dp(14), dp(14))
        minHeight = dp(50)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }
}

private fun scenePanel(activity: Activity, buttons: List<Pair<String, () -> Unit>>): ScrollView {
    val density = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(8), dp(14), dp(8))
    }
    buttons.forEach { (title, action) ->
        panel.addView(sceneButton(activity, title, action), LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, dp(4), 0, dp(4))
        })
    }
    return ScrollView(activity).apply { addView(panel) }
}

fun showBestScenes(activity: Activity, uri: Uri, player: () -> ExoPlayer?) {
    val choices = listOf(
        "ACTION SCENES" to true,
        "CALM SCENES" to false
    )
    val buttons = choices.map { (label, action) ->
        label to {
            player()?.pause()
            var stop = false
            val wait = AlertDialog.Builder(activity).setTitle("SCANNING SCENES")
                .setMessage("0%").setCancelable(false)
                .setNegativeButton("CANCEL") { _, _ -> stop = true }.show()
            thread {
                val levels = try {
                    loudness(activity, uri, { stop || activity.isDestroyed }) { pct ->
                        activity.runOnUiThread { if (!activity.isDestroyed) wait.setMessage("$pct%") }
                    }
                } catch (_: Exception) { null }
                activity.runOnUiThread {
                    if (stop || activity.isDestroyed) return@runOnUiThread
                    wait.dismiss()
                    val scenes = if (levels == null) emptyList() else pick(levels, action)
                    if (scenes.isEmpty()) toast(activity, "Could not detect scenes in this video")
                    else showList(activity, uri, scenes, player)
                }
            }
            Unit
        }
    }
    val allButtons = buttons + ("VISUAL SCENE CHANGES" to {
        player()?.pause()
        val wait = AlertDialog.Builder(activity).setTitle("SCANNING VIDEO")
            .setMessage("Finding scene changes…").setCancelable(false)
            .setNegativeButton("CANCEL", null).show()
        thread {
            val scenes = mutableListOf<Int>()
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(activity, uri)
                val durationMs = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull() ?: 0L
                var previous: IntArray? = null
                var lastSceneMs = -10_000L
                var t = 1000L
                while (t < durationMs - 1000L && scenes.size < 12 && !activity.isDestroyed) {
                    val frame = retriever.getFrameAtTime(
                        t * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                    if (frame != null) {
                        val small = android.graphics.Bitmap.createScaledBitmap(frame, 24, 14, true)
                        val pixels = IntArray(24 * 14)
                        small.getPixels(pixels, 0, 24, 0, 0, 24, 14)
                        small.recycle()
                        if (!frame.isRecycled) frame.recycle()
                        previous?.let { old ->
                            var diff = 0L
                            for (i in pixels.indices) {
                                val a = pixels[i]; val b = old[i]
                                val la = ((a shr 16 and 255) * 30 + (a shr 8 and 255) * 59 + (a and 255) * 11) / 100
                                val lb = ((b shr 16 and 255) * 30 + (b shr 8 and 255) * 59 + (b and 255) * 11) / 100
                                diff += kotlin.math.abs(la - lb)
                            }
                            val change = diff.toFloat() / (pixels.size * 255f)
                            if (change > 0.24f && t - lastSceneMs >= 5000L) {
                                scenes.add((t / 1000L).toInt())
                                lastSceneMs = t
                            }
                        }
                        previous = pixels
                    }
                    t += 1000L
                }
            } catch (_: Exception) {
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                wait.dismiss()
                if (scenes.isEmpty()) toast(activity, "No clear scene changes found")
                else showList(activity, uri, scenes, player)
            }
        }
        Unit
    })
    AlertDialog.Builder(activity).setTitle("BEST SCENES")
        .setView(scenePanel(activity, allButtons))
        .setNegativeButton("CLOSE", null).show()
}

private fun toast(activity: Activity, s: String) = Toast.makeText(activity, s, Toast.LENGTH_LONG).show()

private fun loudness(activity: Activity, uri: Uri, stopped: () -> Boolean, progress: (Int) -> Unit): FloatArray? {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        ex.setDataSource(activity, uri, null)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        } ?: return null
        val format = ex.getTrackFormat(track)
        ex.selectTrack(track)
        val seconds = (format.getLong(MediaFormat.KEY_DURATION) / 1_000_000).toInt() + 1
        val sum = DoubleArray(seconds)
        val count = IntArray(seconds)
        val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = dec
        dec.configure(format, null, null, 0)
        dec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var float = false
        var last = -1
        while (!stopped()) {
            if (!inputDone) {
                val i = dec.dequeueInputBuffer(5000)
                if (i >= 0) {
                    val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = dec.dequeueOutputBuffer(info, 5000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = dec.outputFormat
                float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            } else if (o >= 0) {
                val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                val sec = (info.presentationTimeUs / 1_000_000).toInt()
                if (sec in 0 until seconds) {
                    val size = if (float) 4 else 2
                    var p = info.offset
                    while (p + size <= info.offset + info.size) {
                        val v = if (float) buf.getFloat(p).toDouble() else buf.getShort(p) / 32768.0
                        sum[sec] += v * v
                        count[sec]++
                        p += size * 8
                    }
                    val pct = sec * 100 / seconds
                    if (pct > last) {
                        last = pct
                        progress(pct)
                    }
                }
                dec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        return FloatArray(seconds) { if (count[it] == 0) 0f else Math.sqrt(sum[it] / count[it]).toFloat() }
    } finally {
        codec?.release()
        ex.release()
    }
}

private fun pick(levels: FloatArray, loud: Boolean): List<Int> {
    if (levels.size < CLIP) return emptyList()
    val average = levels.average()
    val windows = (0..levels.size - CLIP step 5).map { start ->
        start to levels.copyOfRange(start, start + CLIP).average()
    }.filter { it.second > average * 0.3 }
    val sorted = if (loud) windows.sortedByDescending { it.second } else windows.sortedBy { it.second }
    val chosen = mutableListOf<Int>()
    for ((start, _) in sorted) {
        if (chosen.all { Math.abs(it - start) >= 90 }) chosen.add(start)
        if (chosen.size == 5) break
    }
    return chosen.sorted()
}

private fun showList(activity: Activity, uri: Uri, scenes: List<Int>, player: () -> ExoPlayer?) {
    val names = scenes.mapIndexed { i, s ->
        "SCENE ${i + 1}  •  ${DateUtils.formatElapsedTime(s.toLong())}"
    }
    val actions = names.mapIndexed { i, name ->
        name to {
            val detail = listOf(
                "PLAY SCENE" to {
                    player()?.let { it.seekTo(scenes[i] * 1000L); it.play() }
                    Unit
                },
                "SAVE 30-SECOND CLIP" to {
                    saveClip(activity, uri, scenes[i] * 1000L)
                    Unit
                }
            )
            AlertDialog.Builder(activity).setTitle(name)
                .setView(scenePanel(activity, detail))
                .setNegativeButton("BACK") { _, _ -> showList(activity, uri, scenes, player) }
                .show()
            Unit
        }
    }
    AlertDialog.Builder(activity).setTitle("SELECT A SCENE")
        .setView(scenePanel(activity, actions))
        .setNegativeButton("CLOSE", null).show()
}

private fun saveClip(activity: Activity, uri: Uri, startMs: Long) {
    val name = "MXTC_clip_${System.currentTimeMillis()}.mp4"
    val temp = File(activity.cacheDir, name)
    val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs).setEndPositionMs(startMs + CLIP * 1000L).build()
    ).build()
    var wait: AlertDialog? = null
    val transformer = Transformer.Builder(activity).addListener(object : Transformer.Listener {
        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
            wait?.dismiss()
            thread {
                val message = try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        val values = ContentValues().apply {
                            put(MediaStore.Video.Media.DISPLAY_NAME, name)
                            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MXTC Clips")
                        }
                        val out = activity.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
                        activity.contentResolver.openOutputStream(out)!!.use { o -> temp.inputStream().use { it.copyTo(o) } }
                        "Clip saved: Movies/MXTC Clips"
                    } else {
                        val dest = File(activity.getExternalFilesDir(null), name)
                        temp.copyTo(dest)
                        "Clip saved: ${dest.path}"
                    }
                } catch (_: Exception) {
                    "Could not save clip"
                }
                temp.delete()
                activity.runOnUiThread { toast(activity, message) }
            }
        }
        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
            wait?.dismiss()
            temp.delete()
            AlertDialog.Builder(activity).setTitle("CLIP ERROR")
                .setMessage("${exportException.errorCodeName}\n${exportException.cause?.message}")
                .setPositiveButton("OK", null).show()
        }
    }).build()
    wait = AlertDialog.Builder(activity).setTitle("SAVING CLIP…").setCancelable(false)
        .setNegativeButton("Cancel") { _, _ -> transformer.cancel(); temp.delete() }.show()
    transformer.start(item, temp.path)
}
