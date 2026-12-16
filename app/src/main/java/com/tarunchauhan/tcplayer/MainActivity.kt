package com.tarunchauhan.tcplayer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.DateUtils
import android.widget.*

class MainActivity : Activity() {
    private val uris = ArrayList<Uri>()
    private val rows = ArrayList<Map<String, String>>()
    private lateinit var list: ListView
    private val permission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#12101C"))
        }
        val title = TextView(this).apply {
            text = "MX TC Player   ⓘ"
            textSize = 24f
            setTextColor(Color.parseColor("#FFC247"))
            setPadding(40, 40, 40, 30)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("About")
                    .setMessage("MX TC Player 1.0\nBuild by Tarun Chauhan")
                    .setPositiveButton("OK", null).show()
            }
        }
        list = ListView(this)
        list.setOnItemClickListener { _, _, i, _ ->
            startActivity(Intent(this, PlayerActivity::class.java).setData(uris[i]))
        }
        root.addView(title)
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
        else Toast.makeText(this, "Videos dikhane ke liye permission dein", Toast.LENGTH_LONG).show()
    }

    private fun load() {
        uris.clear(); rows.clear()
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf("_id", "_display_name", "duration", "width", "height")
        contentResolver.query(base, cols, null, null, "date_added DESC")?.use { c ->
            while (c.moveToNext()) {
                val px = maxOf(c.getInt(3), c.getInt(4))
                val q = when { px >= 7680 -> "  8K"; px >= 3840 -> "  4K"; px >= 1920 -> "  HD"; else -> "" }
                uris.add(ContentUris.withAppendedId(base, c.getLong(0)))
                rows.add(mapOf("n" to (c.getString(1) ?: "Video"),
                    "d" to DateUtils.formatElapsedTime(c.getLong(2) / 1000) + q))
            }
        }
        list.adapter = SimpleAdapter(this, rows, android.R.layout.simple_list_item_2,
            arrayOf("n", "d"), intArrayOf(android.R.id.text1, android.R.id.text2))
    }
}
