package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import android.view.View

class HomeIcon(context: Context, private val kind: String) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val apps = listOf("com.whatsapp", "com.instagram.android", "com.snapchat.android", "org.telegram.messenger")
        .mapNotNull { try { context.packageManager.getApplicationIcon(it) } catch (_: Exception) { null } }.take(3)

    private fun Canvas.dot(x: Float, y: Float, r: Float, color: Long) {
        p.style = Paint.Style.FILL
        p.color = color.toInt()
        drawCircle(x, y, r, p)
    }

    private fun line(color: Long, width: Float) {
        p.style = Paint.Style.STROKE
        p.color = color.toInt()
        p.strokeWidth = width
    }

    override fun onDraw(c: Canvas) {
        val s = height / 100f
        if (kind == "💬") {
            apps.forEachIndexed { i, d ->
                val x = (i * height * 0.75f).toInt()
                d.setBounds(x, 0, x + (height * 0.7f).toInt(), (height * 0.7f).toInt())
                d.draw(c)
            }
            return
        }
        c.scale(s, s)
        when (kind) {
            "CAM" -> {
                p.style = Paint.Style.FILL
                p.color = 0xFFD9CBD3.toInt()
                c.drawRoundRect(0f, 0f, 100f, 100f, 24f, 24f, p)
                c.dot(50f, 50f, 34f, 0xFF3A3F4B)
                c.dot(50f, 50f, 25f, 0xFF0B1020)
                c.dot(50f, 50f, 13f, 0xFF1E3A8A)
                c.dot(42f, 41f, 6f, 0xFFBFDBFE)
                c.dot(85f, 15f, 4f, 0xFFEF4444)
            }
            "🎞️" -> {
                c.dot(50f, 50f, 49f, 0xFFB98A36)
                c.dot(50f, 50f, 43f, 0xFFE3BC6A)
                for (i in 0..5) {
                    val a = Math.toRadians(i * 60.0)
                    c.dot(50f + 27f * Math.cos(a).toFloat(), 50f + 27f * Math.sin(a).toFloat(), 11f, 0xFF3A2A0C)
                }
                c.dot(50f, 50f, 8f, 0xFF7A5A20)
                c.dot(50f, 50f, 3f, 0xFF2A1E08)
            }
            "⬇️" -> {
                line(0xFF2DD4E0, 15f)
                c.drawLine(50f, 10f, 50f, 62f, p)
                c.drawLine(26f, 42f, 50f, 66f, p)
                c.drawLine(74f, 42f, 50f, 66f, p)
                line(0xFF2DD4E0, 9f)
                c.drawLine(16f, 90f, 84f, 90f, p)
            }
            "LOCK" -> {
                line(0xFF5EC8D8, 5f)
                for (i in 1..4) c.drawArc(50f - i * 9f, 52f - i * 10f, 50f + i * 9f, 52f + i * 10f, 150f, 250f, false, p)
            }
            "REC" -> {
                line(0xFF64748B, 5f)
                c.drawRoundRect(4f, 4f, 96f, 96f, 18f, 18f, p)
                c.dot(50f, 50f, 28f, 0xFF7F1D1D)
                c.dot(50f, 50f, 20f, 0xFFEF4444)
            }
        }
    }
}

fun showPlaylist(activity: Activity, onOpen: () -> Unit) {
    val prefs = activity.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
    val hidden = prefs.getStringSet("private_videos", emptySet()) ?: emptySet()
    val saved = prefs.getStringSet("playlist", emptySet()) ?: emptySet()
    val all = mutableListOf<Pair<Uri, String>>()
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    try {
        activity.contentResolver.query(base,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME), null, null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(base, c.getLong(0))
                if (uri.toString() !in hidden) all.add(uri to (c.getString(1) ?: "Video"))
            }
        }
    } catch (_: Exception) {
    }
    val mine = all.filter { it.first.toString() in saved }
    fun dialog() = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
    dialog().setTitle("Playlist (${mine.size})")
        .setItems(mine.map { it.second }.toTypedArray()) { _, i ->
            onOpen()
            activity.startActivity(Intent(activity, PlayerActivity::class.java).setData(mine[i].first))
        }
        .setPositiveButton("Add / Remove") { _, _ ->
            val ticks = all.map { it.first.toString() in saved }.toBooleanArray()
            dialog().setTitle("Videos चुनें")
                .setMultiChoiceItems(all.map { it.second }.toTypedArray(), ticks) { _, i, on -> ticks[i] = on }
                .setPositiveButton("Save") { _, _ ->
                    val chosen = all.filterIndexed { i, _ -> ticks[i] }.map { it.first.toString() }.toSet()
                    prefs.edit().putStringSet("playlist", chosen).apply()
                }.show()
        }
        .setNegativeButton("Close", null).show()
}
