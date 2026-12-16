package com.tarunchauhan.tcplayer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.LruCache
import android.util.Size
import android.view.*
import android.widget.*
import java.util.concurrent.Executors

class Video(val uri: Uri, val name: String, val info: String)

class MainActivity : Activity() {
    private var all = listOf<Video>()
    private var shown = listOf<Video>()
    private var query = ""
    private val thumbs = LruCache<Uri, Bitmap>(60)
    private val worker = Executors.newFixedThreadPool(2)
    private val permission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card(color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color)); cornerRadius = dp(16).toFloat()
    }
    private fun label(size: Float, color: String) = TextView(this).apply {
        textSize = size; setTextColor(Color.parseColor(color))
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = shown[i]
            val image = ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = card("#2A2045"); clipToOutline = true
                tag = v.uri
                setImageBitmap(thumbs.get(v.uri))
            }
            if (thumbs.get(v.uri) == null && Build.VERSION.SDK_INT >= 29) worker.execute {
                try {
                    val b = contentResolver.loadThumbnail(v.uri, Size(320, 200), null)
                    thumbs.put(v.uri, b)
                    image.post { if (image.tag == v.uri) image.setImageBitmap(b) }
                } catch (e: Exception) { }
            }
            val text = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(label(15f, "#FFFFFF").apply { this.text = v.name; maxLines = 2 })
                addView(label(12f, "#A78BFA").apply { this.text = v.info })
            }
            return LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = card("#17151F")
                addView(image, dp(112), dp(70))
                addView(text)
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#0A0A0F"))
        }
        val title = label(24f, "#FFC247").apply {
            text = "MXTc Player   ⓘ"
            setPadding(dp(16), dp(16), dp(16), dp(12))
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("About")
                    .setMessage("MXTc Player\nBuild by Tarun Chauhan")
                    .setPositiveButton("OK", null).show()
            }
        }
        val search = EditText(this).apply {
            hint = "Video search karein"; setSingleLine()
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            background = card("#17151F"); setPadding(dp(16), dp(12), dp(16), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { query = s.toString(); filter() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val list = ListView(this).apply {
            divider = null; dividerHeight = dp(10)
            setPadding(dp(12), dp(12), dp(12), dp(12)); clipToPadding = false
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            startActivity(Intent(this, PlayerActivity::class.java).setData(shown[i].uri))
        }
        root.addView(title)
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        root.addView(list)
        setContentView(root)
        checkUpdate(this)
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(permission), 1)
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) load()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) load()
    }

    private fun filter() {
        shown = all.filter { it.name.contains(query, true) }
        adapter.notifyDataSetChanged()
    }

    private fun load() {
        val found = ArrayList<Video>()
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf("_id", "_display_name", "duration", "width", "height")
        contentResolver.query(base, cols, null, null, "date_added DESC")?.use { c ->
            while (c.moveToNext()) {
                val px = maxOf(c.getInt(3), c.getInt(4))
                val q = when { px >= 7680 -> "  •  8K"; px >= 3840 -> "  •  4K"; px >= 1920 -> "  •  HD"; else -> "" }
                found.add(Video(ContentUris.withAppendedId(base, c.getLong(0)), c.getString(1) ?: "Video",
                    DateUtils.formatElapsedTime(c.getLong(2) / 1000) + q))
            }
        }
        all = found
        filter()
    }
}
