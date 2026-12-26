package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast

private fun cleanTitle(file: String): Pair<String, String> {
    val name = file.substringBeforeLast('.')
    fun tidy(s: String) = s.replace(Regex("[._]+"), " ").trim(' ', '-', '(', '[')
    Regex("(?i)^(.*?)[ ._-]*s(\\d{1,2})[ ._-]*e(\\d{1,3})").find(name)?.let {
        val (show, season, episode) = it.destructured
        return tidy(show) to "Season ${season.toInt()}, Episode ${episode.toInt()}"
    }
    Regex("^(.+?)[ ._(\\[]+((?:19|20)\\d\\d)(?!\\d)[ ._)\\]]").find(name)?.let {
        val (movie, year) = it.destructured
        if (!movie.startsWith("VID") && !movie.startsWith("screen", true)) return tidy(movie) to year
    }
    return tidy(name) to ""
}

fun showVideoList(activity: Activity, title: String, videos: List<Triple<Uri, String, Long>>, onOpen: () -> Unit, extra: Pair<String, () -> Unit>? = null) {
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    fun label(s: String, size: Float, color: String = "#FFFFFF") = TextView(activity).apply {
        text = s
        textSize = size
        setTextColor(Color.parseColor(color))
    }
    fun box() = GradientDrawable().apply {
        setColor(Color.parseColor("#232C39"))
        cornerRadius = dp(14).toFloat()
    }
    fun open(uri: Uri, scenes: Boolean) {
        onOpen()
        activity.startActivity(Intent(activity, PlayerActivity::class.java).setData(uri).putExtra("scenes", scenes))
    }
    fun menu(anchor: View, uri: Uri) {
        val popup = PopupMenu(activity, anchor)
        listOf("▶ Play", "Share", "✂ Best Scenes clip", "♫ Playlist में जोड़ें")
            .forEachIndexed { i, s -> popup.menu.add(0, i, i, s) }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> open(uri, false)
                1 -> {
                    val send = Intent(Intent.ACTION_SEND).setType("video/*")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri("video", uri)
                    activity.startActivity(Intent.createChooser(send, "Share video"))
                }
                2 -> open(uri, true)
                else -> {
                    val prefs = activity.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
                    val old = prefs.getStringSet("playlist", emptySet()) ?: emptySet()
                    prefs.edit().putStringSet("playlist", old + uri.toString()).apply()
                    Toast.makeText(activity, "Playlist में जुड़ गया", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        popup.show()
    }

    val adapter = object : BaseAdapter() {
        override fun getCount() = videos.size
        override fun getItem(position: Int) = videos[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val (uri, file, ms) = videos[position]
            val (name, info) = cleanTitle(file)
            val detail = listOf(info, languages(file)).filter { it.isNotEmpty() }.joinToString(" • ")
            val poster = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = box()
                clipToOutline = true
            }
            load(activity, poster, uri, ms, true)
            val text = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(4), 0)
                addView(label(name, 16f).apply { maxLines = 2 })
                if (detail.isNotEmpty()) addView(label(detail, 13f, "#E8C47A"))
                addView(label("▶  " + DateUtils.formatElapsedTime(ms / 1000), 12f, "#94A3B8"))
            }
            val dots = label("⋮", 26f).apply {
                gravity = Gravity.CENTER
                isFocusable = false
                setOnClickListener { menu(it, uri) }
            }
            return LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(8), dp(6), dp(8))
                addView(poster, LinearLayout.LayoutParams(dp(128), dp(80)))
                addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                addView(dots, LinearLayout.LayoutParams(dp(44), dp(60)))
            }
        }
    }

    val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
    val page = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(Color.parseColor("#171D26"))
        addView(label("←  $title (${videos.size})", 22f).apply {
            setPadding(dp(16), dp(16), dp(16), dp(12))
            setOnClickListener { dialog.dismiss() }
        })
        addView(ListView(activity).apply {
            this.adapter = adapter
            divider = null
            setOnItemClickListener { _, _, i, _ -> open(videos[i].first, false) }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    extra?.let { (s, run) -> page.addView(label(s, 17f, "#E8C47A").apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, dp(18)); setOnClickListener { dialog.dismiss(); run() } }) }
    dialog.setContentView(page)
    dialog.show()
}

fun showFolderPosters(activity: Activity, title: String, items: List<Pair<Uri, String>>,
    extra: Pair<String, () -> Unit>? = null, onOpen: () -> Unit) {
    val base = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val times = HashMap<Uri, Long>()
    try {
        activity.contentResolver.query(base, arrayOf("_id", "duration"), null, null, null)?.use { c ->
            while (c.moveToNext()) times[android.content.ContentUris.withAppendedId(base, c.getLong(0))] = c.getLong(1)
        }
    } catch (_: Exception) {
    }
    showVideoList(activity, title, items.map { Triple(it.first, it.second, times[it.first] ?: 0L) }, onOpen, extra)
}

private fun languages(file: String) = listOf("Hindi" to "hin|hindi", "English" to "eng|english",
    "Tamil" to "tam|tamil", "Telugu" to "tel|telugu")
    .filter { Regex("(?i)(?<![a-z])(${it.second})(?![a-z])").containsMatchIn(file) }
    .joinToString(", ") { it.first }
