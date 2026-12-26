package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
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

fun showBestScenes(activity: Activity, uri: Uri, player: () -> ExoPlayer?) {
    AlertDialog.Builder(activity).setTitle("Best Scenes")
        .setItems(arrayOf("🔥 Action / तेज़ सीन", "🌙 शांत सीन")) { _, type ->
            player()?.pause()
            var stop = false
            val wait = AlertDialog.Builder(activity).setTitle("Scan हो रहा है…")
                .setMessage("0%").setCancelable(false)
                .setNegativeButton("Cancel") { _, _ -> stop = true }.show()
            thread {
                val levels = try {
                    loudness(activity, uri, { stop || activity.isDestroyed }) { pct ->
                        activity.runOnUiThread { wait.setMessage("$pct%") }
                    }
                } catch (_: Exception) {
                    null
                }
                activity.runOnUiThread {
                    if (stop || activity.isDestroyed) return@runOnUiThread
                    wait.dismiss()
                    val scenes = if (levels == null) emptyList() else pick(levels, type == 0)
                    if (scenes.isEmpty()) toast(activity, "इस वीडियो से सीन नहीं निकल पाए")
                    else showList(activity, uri, scenes, player)
                }
            }
        }.show()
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
    val names = scenes.mapIndexed { i, s -> "Scene ${i + 1}  •  ${DateUtils.formatElapsedTime(s.toLong())}" }
    AlertDialog.Builder(activity).setTitle("सीन चुनें")
        .setItems(names.toTypedArray()) { _, i ->
            AlertDialog.Builder(activity).setTitle(names[i])
                .setPositiveButton("▶ देखें") { _, _ ->
                    player()?.let { it.seekTo(scenes[i] * 1000L); it.play() }
                }
                .setNeutralButton("✂ Clip save") { _, _ -> saveClip(activity, uri, scenes[i] * 1000L) }
                .setNegativeButton("Back") { _, _ -> showList(activity, uri, scenes, player) }
                .show()
        }
        .setNegativeButton("Close", null).show()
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
                        "Clip save हुई: Movies/MXTC Clips"
                    } else {
                        val dest = File(activity.getExternalFilesDir(null), name)
                        temp.copyTo(dest)
                        "Clip save हुई: ${dest.path}"
                    }
                } catch (_: Exception) {
                    "Clip save नहीं हो पाई"
                }
                temp.delete()
                activity.runOnUiThread { toast(activity, message) }
            }
        }
        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
            wait?.dismiss()
            temp.delete()
            AlertDialog.Builder(activity).setTitle("Clip Error")
                .setMessage("${exportException.errorCodeName}\n${exportException.cause?.message}")
                .setPositiveButton("OK", null).show()
        }
    }).build()
    wait = AlertDialog.Builder(activity).setTitle("Clip बन रही है…").setCancelable(false)
        .setNegativeButton("Cancel") { _, _ -> transformer.cancel(); temp.delete() }.show()
    transformer.start(item, temp.path)
}
