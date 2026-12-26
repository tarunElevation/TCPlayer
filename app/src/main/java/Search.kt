package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.Dialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

private class Hit(val title: String, val words: String, val uri: Uri?, val ms: Long, val run: () -> Unit)

fun showSearch(activity: Activity, action: (String) -> Unit, onOpen: () -> Unit) {
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
    val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
    fun setting(title: String, name: String, words: String) =
        Hit("⚙  $title", "$title $words settings सेटिंग", null, 0L) { action("SET:$name") }
    val tools = listOf(
        setting("Theme", "Theme", "dark light थीम"),
        setting("Layout", "Layout", "list grid"),
        setting("Double-Tap Seek", "Double-Tap", "forward skip सेकंड"),
        setting("About", "About", "version"),
        setting("Check for Update", "Check", "अपडेट"),
        setting("गाली Mute", "गाली", "gali mute subtitle"),
        setting("Auto Blur", "Auto Blur", "ब्लर"),
        setting("आवाज़ से गाली Mute", "आवाज़", "awaaz gali voice speech mute"),
        Hit("♫  Playlist", "playlist प्लेलिस्ट", null, 0L) { showPlaylist(activity, onOpen) },
        Hit("🔒  Private Vault", "private vault lock प्राइवेट", null, 0L) { action("PRIVATE") },
        Hit("⤴  Share App", "share शेयर", null, 0L) { action("SHARE") }
    )
    val videos = mutableListOf<Hit>()
    val hidden = activity.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
        .getStringSet("private_videos", emptySet()) ?: emptySet()
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    try {
        activity.contentResolver.query(base, arrayOf("_id", "_display_name", "duration"), null, null,
            "date_added DESC")?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(base, c.getLong(0))
                val file = c.getString(1) ?: "Video"
                if (uri.toString() in hidden) continue
                val (name, info) = cleanTitle(file)
                videos.add(Hit("$name\n$info", file, uri, c.getLong(2)) {
                    onOpen()
                    activity.startActivity(Intent(activity, PlayerActivity::class.java).setData(uri))
                })
            }
        }
    } catch (_: Exception) {
    }

    val shown = mutableListOf<Hit>()
    val adapter = object : ArrayAdapter<Hit>(activity, 0, shown) {
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val hit = shown[position]
            return LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                if (hit.uri != null) {
                    val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    load(activity, image, hit.uri, hit.ms, true)
                    addView(image, LinearLayout.LayoutParams(dp(112), dp(70)).apply { rightMargin = dp(12) })
                }
                addView(TextView(activity).apply {
                    text = hit.title.trim()
                    textSize = 16f
                    setTextColor(Color.WHITE)
                })
            }
        }
    }
    fun filter(q: String) {
        shown.clear()
        shown.addAll((tools + videos).filter { q.isBlank() || it.title.contains(q, true) || it.words.contains(q, true) })
        adapter.notifyDataSetChanged()
    }

    val input = EditText(activity).apply {
        hint = "⌕  Video या setting खोजें"
        setSingleLine()
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#94A3B8"))
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) = filter(s.toString().trim())
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }
    val list = ListView(activity).apply {
        this.adapter = adapter
        setOnItemClickListener { _, _, i, _ ->
            val hit = shown[i]
            dialog.dismiss()
            hit.run()
        }
    }
    dialog.setContentView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(Color.parseColor("#171D26"))
        addView(input, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(12), dp(12), 0) })
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    })
    filter("")
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialog.show()
    input.requestFocus()
}
