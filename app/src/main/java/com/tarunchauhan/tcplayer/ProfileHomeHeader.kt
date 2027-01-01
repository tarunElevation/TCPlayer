package com.tarunchauhan.tcplayer

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.URL
import kotlin.concurrent.thread

class ProfileHomeHeader(
    private val host: Activity,
    search: () -> Unit,
    share: () -> Unit,
    settings: () -> Unit,
    privateVault: () -> Unit
) : LinearLayout(host) {
    private val prefs = host.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun actionButton(symbol: String, label: String, action: () -> Unit): View = TextView(host).apply {
        text = symbol; textSize = 25f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        contentDescription = label; minimumWidth = dp(46); minimumHeight = dp(46); isFocusable = true
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#182128")); cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#34434B"))
        }
        setOnClickListener { action() }
    }
    init {
        orientation = VERTICAL
        setPadding(dp(4), dp(8), dp(4), dp(10))
        val googleName = prefs.getString("google_name", "").orEmpty().ifBlank {
            prefs.getString("google_email", "").orEmpty().substringBefore("@")
                .replace(".", " ").replace("_", " ").replace("-", " ")
                .split(Regex("\\s+")).filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
        }
        val name = prefs.getString("profile_name", "").orEmpty().ifBlank { googleName }.ifBlank { "there" }
        val photoUri = prefs.getString("profile_photo_uri", "").orEmpty()
        val googlePhoto = prefs.getString("google_photo", "").orEmpty()
        val avatar = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#28364A")); setStroke(dp(2), Color.parseColor("#D6B879")) }
            clipToOutline = true
            contentDescription = "Profile photo"
            setImageDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#6046A5")) })
        }
        thread {
            try {
                val bitmap = when {
                    photoUri.isNotBlank() -> host.contentResolver.openInputStream(Uri.parse(photoUri))?.use { BitmapFactory.decodeStream(it) }
                    googlePhoto.isNotBlank() -> URL(googlePhoto).openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }.getInputStream().use { BitmapFactory.decodeStream(it) }
                    else -> null
                }
                if (bitmap != null) host.runOnUiThread { avatar.setImageBitmap(bitmap) }
            } catch (_: Exception) {}
        }
        val greeting = LinearLayout(host).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(host).apply {
                text = "Hey " + name; textSize = 21f; setTextColor(Color.parseColor("#F4F7F6"))
                typeface = Typeface.create("sans-serif", Typeface.BOLD); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(TextView(host).apply {
                text = prefs.getString("google_email", "").orEmpty().ifBlank { "Tap profile to connect Google" }
                textSize = 11.5f; setTextColor(Color.parseColor("#9AA8AE"))
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })
        }
        val profileRow = LinearLayout(host).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(avatar, LayoutParams(dp(58), dp(58)))
            addView(greeting, LayoutParams(0, dp(58), 1f).apply { leftMargin = dp(13) })
            setOnClickListener { settings() }; isClickable = true; isFocusable = true
            contentDescription = "Open profile settings"
        }
        addView(profileRow, LayoutParams(-1, -2).apply { bottomMargin = dp(17) })
        val brand = LinearLayout(host).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(12), dp(10), dp(12))
            background = GradientDrawable().apply { setColor(Color.parseColor("#10171C")); cornerRadius = dp(23).toFloat(); setStroke(dp(1), Color.parseColor("#29343B")) }
        }
        brand.addView(TextView(host).apply { text = "▶"; textSize = 29f; setTextColor(Color.parseColor("#D6B879")); gravity = Gravity.CENTER }, LayoutParams(dp(42), dp(48)))
        brand.addView(TextView(host).apply { text = "MX TC "; textSize = 23f; typeface = Typeface.create("sans-serif-black", Typeface.BOLD); setTextColor(Color.parseColor("#D6B879")) })
        brand.addView(TextView(host).apply { text = "Player"; textSize = 23f; typeface = Typeface.create("sans-serif-black", Typeface.BOLD); setTextColor(Color.parseColor("#16B8A6")) }, LayoutParams(0, -2, 1f))
        brand.addView(actionButton("⌕", "Search", search))
        brand.addView(actionButton("⚙", "Settings", settings), LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(7) })
        addView(brand, LayoutParams(-1, -2))
    }
}