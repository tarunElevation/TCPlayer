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

var homeBack: (() -> Boolean)? = null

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

private val APPS = listOf(
    Triple("whatsapp", "WhatsApp", "com.whatsapp"),
    Triple("instagram", "Instagram", "com.instagram.android"),
    Triple("youtube", "YouTube Shorts", "com.google.android.youtube"),
    Triple("telegram", "Telegram", "org.telegram.messenger"),
    Triple("snapchat", "Snapchat", "com.snapchat.android"),
    Triple("facebook", "Facebook", "com.facebook.katana"),
    Triple("other", "Other", "")
)
private val APP_KEYS = APPS.map { "APP:" + it.first }

private fun appOf(v: HomeVideo): String {
    val t = "${v.path} ${v.name}".lowercase()
    return "APP:" + (APPS.dropLast(1).map { it.first }.firstOrNull { it in t }
        ?: if ("shorts" in t) "youtube" else "other")
}

private fun inGroup(v: HomeVideo, key: String) = when (key) {
    in APP_KEYS -> isSocial(v.path, v.name, v.ms) && appOf(v) == key
    "SCREEN" -> isScreen(v)
    "SOCIAL" -> isSocial(v.path, v.name, v.ms)
    "DOWNLOADS" -> v.path.contains("/download")
    else -> !isScreen(v) && !v.path.contains("/dcim/") && v.ms >= 40 * 60 * 1000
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
        showVideoList(activity, title, all.filter { inGroup(it, key) }.map { Triple(it.uri, it.name, it.ms) }, onOpen)
    }
    fun tile(icon: View, iconSize: Int, title: String, key: String, fill: String, stroke: String, big: Boolean) =
        column().apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = box(fill, stroke)
            val head = LinearLayout(activity).apply {
                orientation = if (big) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = box("#1AFFFFFF", "#26FFFFFF")
            }
            head.addView(icon, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)))
            val count = label("", 12f, "#94A3B8")
            val names = column()
            names.addView(label(title, if (big) 16f else 13f))
            names.addView(count)
            head.addView(names, LinearLayout.LayoutParams(-2, -2).apply { if (!big) leftMargin = dp(8) })
            addView(head, LinearLayout.LayoutParams(-1, -2))
            val strip = LinearLayout(activity).apply {
                background = box("#33000000", "#26FFFFFF")
                setPadding(dp(4), dp(4), dp(4), dp(4))
                clipToOutline = true
            }
            addView(strip, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
            counts[key] = count
            strips[key] = strip to 1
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
    body.addView(HomeHeader(activity, { showSearch(activity, { k -> if (k == "PRIVATE") go(k) else action(k) }, onOpen) }, { action("SHARE") }, { action("SETTINGS") }), LinearLayout.LayoutParams(-1, -2))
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
    left.addView(tile(HomeIcon(activity, "🎞️"), 80, "MOVIES", "MOVIES", "#3A2A0C", "#B7862B", true),
        LinearLayout.LayoutParams(-1, dp(300)).apply { topMargin = dp(12) })
    left.addView(column().apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = box("#1A222D")
        addView(HomeIcon(activity, "LOCK"), LinearLayout.LayoutParams(dp(52), dp(52)))
        addView(label("PRIVATE\nVAULT", 16f))
        setOnClickListener { go("PRIVATE") }
    }, LinearLayout.LayoutParams(-1, dp(140)).apply { topMargin = dp(12) })
    val right = column()
    right.addView(tile(HomeIcon(activity, "⬇️"), 64, "DOWNLOADS", "DOWNLOADS", "#08323A", "#1FB6C9", true),
        LinearLayout.LayoutParams(-1, dp(452)).apply { topMargin = dp(12) })
    body.addView(LinearLayout(activity).apply {
        addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
    })
    val social = column()
    body.addView(social, wide(0))
    fun fillSocial(videos: List<HomeVideo>) {
        social.removeAllViews()
        counts.keys.removeAll { it.startsWith("APP:") }
        strips.keys.removeAll { it.startsWith("APP:") }
        APPS.filter { app -> videos.any { inGroup(it, "APP:" + app.first) } }.chunked(2).forEach { pair ->
            val row = LinearLayout(activity)
            pair.forEachIndexed { i, (id, name, pkg) ->
                val icon: View = try {
                    ImageView(activity).apply { setImageDrawable(activity.packageManager.getApplicationIcon(pkg)) }
                } catch (_: Exception) {
                    label("▶", 22f)
                }
                row.addView(tile(icon, 36, name, "APP:$id", "#24143D", "#8B5CF6", false),
                    LinearLayout.LayoutParams(0, dp(200), 1f).apply { if (i == 0) rightMargin = dp(6) else leftMargin = dp(6) })
            }
            if (pair.size == 1) row.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(6) })
            social.addView(row, wide())
        }
    }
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
    fun navItem(s: String, click: () -> Unit) = nav.addView(label(s, 16f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(0, dp(20), 0, dp(20))
        setOnClickListener { click() }
    }, LinearLayout.LayoutParams(0, -2, 1f))
    navItem("⌂\nHome") {}
    navItem("▤\nFolders") { go("ALL") }
    navItem("♫\nPlaylists") { showPlaylist(activity, onOpen) }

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
            fillSocial(videos)
            counts.forEach { (key, view) -> view.text = "${videos.count { inGroup(it, key) }} Videos" }
            fillStrips(activity, strips, { key -> videos.filter { inGroup(it, key) }.map { it.uri to it.ms } },
                videos.filter { inGroup(it, "SOCIAL") }.map { "${it.path} ${it.name}".lowercase() }) { play(it) }
        }
    }

    homeBack = { if (frame.visibility != View.VISIBLE) { showHome(true); true } else false }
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
