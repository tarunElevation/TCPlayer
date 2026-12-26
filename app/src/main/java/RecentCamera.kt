package com.tarunchauhan.tcplayer

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

private fun recentVideos(context: Context): List<Uri> {
    val weekAgo = System.currentTimeMillis() / 1000 - 7 * 24 * 60 * 60
    val hidden = context.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
        .getStringSet("private_videos", emptySet()) ?: emptySet()
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val found = mutableListOf<Uri>()
    try {
        context.contentResolver.query(
            base, arrayOf(MediaStore.Video.Media._ID),
            "${MediaStore.Video.Media.DATE_ADDED} >= ? AND ${MediaStore.Video.Media.DATA} LIKE ?",
            arrayOf(weekAgo.toString(), "%/DCIM/Camera/%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(base, c.getLong(0))
                if (uri.toString() !in hidden) found.add(uri)
            }
        }
    } catch (_: Exception) {
    }
    return found
}

fun myCameraCard(activity: Activity, onOpen: () -> Unit): View {
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    val title = TextView(activity).apply {
        textSize = 16f
        setTextColor(Color.WHITE)
    }
    val row = LinearLayout(activity)
    val card = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#14B8A6"), Color.parseColor("#8B5CF6"), Color.parseColor("#FB7185"))
        ).apply { cornerRadius = dp(22).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), 0) }
        addView(HomeIcon(activity, "CAM"), LinearLayout.LayoutParams(dp(60), dp(60)).apply { gravity = android.view.Gravity.END }); addView(title)
        addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(10), 0, 0)
            addView(row)
        })
    }

    fun refresh() = thread {
        val videos = recentVideos(activity)
        activity.runOnUiThread {
            card.visibility = if (videos.isEmpty()) View.GONE else View.VISIBLE
            title.text = "MY CAMERA  •  ${videos.size} Videos"
            row.removeAllViews()
            videos.take(10).forEach { uri ->
                val image = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply {
                        setColor(Color.DKGRAY)
                        cornerRadius = dp(12).toFloat()
                    }
                    clipToOutline = true
                    setOnClickListener {
                        onOpen()
                        activity.startActivity(Intent(activity, PlayerActivity::class.java).setData(uri))
                    }
                }
                row.addView(image, LinearLayout.LayoutParams(dp(84), dp(84)).apply { rightMargin = dp(8) })
                if (Build.VERSION.SDK_INT >= 29) thread {
                    try {
                        val bmp = activity.contentResolver.loadThumbnail(uri, Size(240, 240), null)
                        image.post { image.setImageBitmap(bmp) }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    card.viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (focused) refresh() }
    refresh()
    return card
}
