package com.tarunchauhan.tcplayer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.concurrent.Executors

private val pool = Executors.newFixedThreadPool(3)
private val cache = LruCache<String, Bitmap>(60)
private val platforms = listOf(
    "whatsapp" to "com.whatsapp", "instagram" to "com.instagram.android",
    "youtube" to "com.google.android.youtube", "shorts" to "com.google.android.youtube",
    "telegram" to "org.telegram.messenger", "snapchat" to "com.snapchat.android",
    "facebook" to "com.facebook.katana"
)

fun isSocial(path: String, name: String, ms: Long): Boolean {
    val text = "$path $name".lowercase()
    return ms < 10 * 60 * 1000 && !name.startsWith("screen", true) &&
        (platforms.any { it.first in text } || "snaptube" in text || "vidmate" in text)
}

private fun frame(activity: Activity, uri: Uri, ms: Long): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(activity, uri)
        r.getFrameAtTime(ms * 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
            Bitmap.createScaledBitmap(it, 480, maxOf(1, it.height * 480 / it.width), true)
        }
    } catch (_: Exception) {
        null
    } finally {
        r.release()
    }
}

private fun load(activity: Activity, image: ImageView, uri: Uri, ms: Long, movie: Boolean) {
    val key = "$uri$movie"
    cache.get(key)?.let { image.setImageBitmap(it); return }
    pool.execute {
        fun system(): Bitmap? = try {
            if (Build.VERSION.SDK_INT >= 29) activity.contentResolver.loadThumbnail(uri, Size(480, 480), null) else null
        } catch (_: Exception) {
            null
        }
        val bmp = if (movie) frame(activity, uri, ms) ?: system() else system() ?: frame(activity, uri, ms)
        if (bmp != null) {
            cache.put(key, bmp)
            image.post { image.setImageBitmap(bmp) }
        }
    }
}

fun fillStrips(
    activity: Activity,
    strips: Map<String, Pair<LinearLayout, Int>>,
    videos: (String) -> List<Pair<Uri, Long>>,
    paths: List<String>,
    play: (Uri) -> Unit
) {
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    fun image(uri: Uri, ms: Long, movie: Boolean) = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#111827"))
            cornerRadius = dp(14).toFloat()
        }
        clipToOutline = true
        setOnClickListener { play(uri) }
        load(activity, this, uri, ms, movie)
    }
    strips.forEach { (key, pair) ->
        val strip = pair.first
        val list = videos(key)
        strip.removeAllViews()
        if (key != "SOCIAL") {
            list.firstOrNull()?.let { (uri, ms) ->
                strip.addView(image(uri, ms, key == "MOVIES"), LinearLayout.LayoutParams(-1, -1))
            }
            return@forEach
        }
        val row = LinearLayout(activity)
        list.take(20).forEach { (uri, ms) ->
            row.addView(image(uri, ms, false), LinearLayout.LayoutParams(dp(50), -1).apply { rightMargin = dp(5) })
        }
        strip.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(row)
        }, LinearLayout.LayoutParams(-1, -1))

        val icons = LinearLayout(activity)
        platforms.filter { p -> paths.any { p.first in it } }.map { it.second }.distinct().forEach { app ->
            try {
                val icon = ImageView(activity)
                icon.setImageDrawable(activity.packageManager.getApplicationIcon(app))
                icons.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(4) })
            } catch (_: Exception) {
            }
        }
        val card = strip.parent as LinearLayout
        card.removeViewAt(0)
        card.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(icons)
        }, 0, LinearLayout.LayoutParams(-1, dp(56)))
    }
}
