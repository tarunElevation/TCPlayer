package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

private class HomeVideo(val uri: Uri, val name: String, val path: String, val ms: Long)

private fun homeVideos(context: Context): List<HomeVideo> {
    val hidden = context.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
        .getStringSet("private_videos", emptySet()) ?: emptySet()
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION)
    val out = mutableListOf<HomeVideo>()
    try {
        context.contentResolver.query(base, cols, null, null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(base, c.getLong(0))
                if (uri.toString() !in hidden) out.add(HomeVideo(uri, c.getString(1) ?: "Video",
                    (c.getString(2) ?: "").lowercase(), c.getLong(3)))
            }
        }
    } catch (_: Exception) {
    }
    return out
}

private fun isScreen(v: HomeVideo) = v.path.contains("screenrecord") || v.path.contains("screen record") ||
    v.path.contains("screen_record") || v.name.startsWith("screen", true)

private fun inGroup(v: HomeVideo, key: String) = when (key) {
    "SCREEN" -> isScreen(v)
    "SOCIAL" -> listOf("whatsapp", "instagram", "snapchat", "telegram").any { v.path.contains(it) }
    "DOWNLOADS" -> v.path.contains("/download")
    else -> !isScreen(v) && (v.path.contains("/movies/") || v.ms >= 40 * 60 * 1000)
}

fun addHomeScreen(activity: Activity, onOpen: () -> Unit, action: (String) -> Unit) {
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    fun box(color: String, stroke: String = "#2A3441") = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(20).toFloat()
        setStroke(dp(1), Color.parseColor(stroke))
    }
    fun label(s: String, size: Float, color: String = "#FFFFFF") = TextView(activity).apply {
        text = s
        textSize = size
        setTextColor(Color.parseColor(color))
    }
    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun wide(top: Int = 12) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    var all = listOf<HomeVideo>()
    val counts = mutableMapOf<String, TextView>()
    val strips = mutableMapOf<String, Pair<LinearLayout, Int>>()

    fun play(uri: Uri) {
        onOpen()
        activity.startActivity(Intent(activity, PlayerActivity::class.java).setData(uri))
    }
    fun openGroup(title: String, key: String) {
        val list = all.filter { inGroup(it, key) }
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("$title (${list.size})")
            .setItems(list.map { it.name }.toTypedArray()) { _, i -> play(list[i].uri) }
            .setNegativeButton("Close", null).show()
    }
    fun tile(icon: String, title: String, key: String, fill: String, stroke: String, height: Int, pics: Int) =
        column().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = box(fill, stroke)
            addView(HomeIcon(activity, icon), LinearLayout.LayoutParams(dp(if (key == "SOCIAL") 130 else if (key == "MOVIES") 110 else 56), dp(if (key == "MOVIES") 110 else 56)))
            addView(label(title, 16f))
            val strip = LinearLayout(activity)
            addView(strip, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
            val count = label("", 12f, "#94A3B8")
            addView(count)
            counts[key] = count
            strips[key] = strip to pics
            layoutParams = LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(12) }
            setOnClickListener { openGroup(title, key) }
        }

    val frame = FrameLayout(activity)
    val homeButton = label("⌂  Home", 14f).apply {
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = box("#1D4ED8")
        visibility = View.GONE
    }
    val oldStatus = IntArray(3)
    var saved = false
    fun showHome(show: Boolean) {
        val w = activity.window
        if (show) {
            if (saved) {
                oldStatus[0] = w.statusBarColor
                oldStatus[1] = w.navigationBarColor
                oldStatus[2] = w.decorView.systemUiVisibility
            }
            w.statusBarColor = Color.parseColor("#171D26")
            w.navigationBarColor = Color.parseColor("#171D26")
            w.decorView.systemUiVisibility = 0
        } else {
            w.statusBarColor = oldStatus[0]
            w.navigationBarColor = oldStatus[1]
            w.decorView.systemUiVisibility = oldStatus[2]
        }
        frame.visibility = if (show) View.VISIBLE else View.GONE
        homeButton.visibility = if (show) View.GONE else View.VISIBLE
    }
    fun go(key: String) {
        showHome(false)
        saved = true
        action(key)
    }

    val body = column().apply { setPadding(dp(16), dp(12), dp(16), dp(16)) }
    body.addView(LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label("▶  MX TC P.", 24f), LinearLayout.LayoutParams(0, -2, 1f))
        addView(label("⤴", 26f).apply {
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { action("SHARE") }
        })
    })
    body.addView(label("⌕  Search", 15f, "#94A3B8").apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = box("#1A222D")
        setOnClickListener { go("SEARCH") }
    }, wide())
    body.addView(label("▶  Quick Resume: Continue Watching   ›", 15f).apply {
        setPadding(dp(14), dp(18), dp(14), dp(18))
        background = box("#1A222D")
        setOnClickListener { go("CONTINUE") }
    }, wide())
    body.addView(label("BROWSE YOUR MEDIA", 13f, "#94A3B8"), wide(18))
    body.addView(myCameraCard(activity, onOpen).apply {
        (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(8), 0, 0)
    })

    val left = column()
    left.addView(tile("🎞️", "MOVIES", "MOVIES", "#3A2A0C", "#B7862B", 270, 1))
    left.addView(column().apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = box("#1A222D")
        addView(HomeIcon(activity, "LOCK"), LinearLayout.LayoutParams(dp(52), dp(52)))
        addView(label("PRIVATE\nVAULT", 16f))
        setOnClickListener { go("PRIVATE") }
    }, LinearLayout.LayoutParams(-1, dp(140)).apply { topMargin = dp(12) })
    val right = column()
    right.addView(tile("⬇️", "DOWNLOADS", "DOWNLOADS", "#08323A", "#1FB6C9", 180, 1))
    right.addView(tile("💬", "SOCIAL MEDIA", "SOCIAL", "#24143D", "#8B5CF6", 230, 3))
    body.addView(LinearLayout(activity).apply {
        addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
    })
    body.addView(label("SCREEN RECORDS", 16f).apply {
        setPadding(dp(16), dp(24), dp(16), dp(4))
    }.let { head ->
        column().apply {
            background = box("#1A222D")
            addView(HomeIcon(activity, "REC"), LinearLayout.LayoutParams(dp(56), dp(56)).apply { setMargins(dp(16), dp(14), 0, 0) }); addView(head)
            val count = label("", 12f, "#94A3B8").apply { setPadding(dp(16), 0, dp(16), dp(20)) }
            addView(count)
            counts["SCREEN"] = count
            setOnClickListener { openGroup("SCREEN RECORDS", "SCREEN") }
        }
    }, wide())

    val nav = LinearLayout(activity).apply { setBackgroundColor(Color.parseColor("#121922")) }
    fun navItem(s: String, click: () -> Unit) = nav.addView(label(s, 13f).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(10), 0, dp(10))
        setOnClickListener { click() }
    }, LinearLayout.LayoutParams(0, -2, 1f))
    navItem("⌂\nHome") {}
    navItem("▤\nFolders") { go("ALL") }
    navItem("♫\nPlaylists") { showPlaylist(activity, onOpen) }
    navItem("⚙\nSettings") { action("SETTINGS") }

    val page = column().apply {
        fitsSystemWindows = true
        addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(nav)
    }
    frame.isClickable = true
    frame.setBackgroundColor(Color.parseColor("#171D26"))
    frame.addView(page)
    homeButton.setOnClickListener { showHome(true) }

    fun refresh() = thread {
        val videos = homeVideos(activity)
        activity.runOnUiThread {
            all = videos
            counts.forEach { (key, view) -> view.text = "${videos.count { inGroup(it, key) }} Videos" }
            strips.forEach { (key, pair) ->
                val (strip, pics) = pair
                strip.removeAllViews()
                videos.filter { inGroup(it, key) }.take(pics).forEach { v ->
                    val image = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = box("#111827")
                        clipToOutline = true
                    }
                    strip.addView(image, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(4) })
                    if (Build.VERSION.SDK_INT >= 29) thread {
                        try {
                            val bmp = activity.contentResolver.loadThumbnail(v.uri, Size(320, 320), null)
                            image.post { image.setImageBitmap(bmp) }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    activity.addContentView(frame, FrameLayout.LayoutParams(-1, -1))
    activity.addContentView(homeButton, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
        setMargins(0, 0, dp(20), dp(70))
    })
    frame.viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (focused) refresh() }
    refresh()
    frame.post {
        showHome(true)
    }
}
