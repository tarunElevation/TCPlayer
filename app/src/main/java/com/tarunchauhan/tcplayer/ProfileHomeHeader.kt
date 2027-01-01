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
    private fun actionButton(symbol: String, label: String, action: () -> Unit): TextView =
        TextView(host).apply {
            text = symbol; textSize = 27f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            contentDescription = label
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#171D2B")); cornerRadius = dp(17).toFloat()
                setStroke(dp(2), Color.parseColor("#8B5CF6"))
            }
            setOnClickListener { action() }
        }

    init {
        orientation = VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#171D2B")); cornerRadius = dp(25).toFloat()
            setStroke(dp(2), Color.parseColor("#8B5CF6"))
        }
        val googleName = prefs.getString("google_name", "").orEmpty().ifBlank {
            prefs.getString("google_email", "").orEmpty().substringBefore("@")
                .replace(".", " ").replace("_", " ").replace("-", " ")
                .split(Regex("\\s+")).filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
        }
        val name = prefs.getString("profile_name", "").orEmpty().ifBlank { googleName }.ifBlank { "Your Profile" }
        val email = prefs.getString("google_email", "").orEmpty()
        val customPhoto = prefs.getString("profile_photo_uri", "").orEmpty()
        val googlePhoto = prefs.getString("google_photo", "").orEmpty()
        val avatar = ImageView(host).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#6046A5")); setStroke(dp(2), Color.parseColor("#B99AFF")) }
            clipToOutline = true; contentDescription = "Profile photo"
            setImageDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#6046A5")) })
        }
        thread {
            try {
                val bitmap = when {
                    customPhoto.isNotBlank() -> host.contentResolver.openInputStream(Uri.parse(customPhoto))?.use { BitmapFactory.decodeStream(it) }
                    googlePhoto.isNotBlank() -> URL(googlePhoto).openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }.getInputStream().use { BitmapFactory.decodeStream(it) }
                    else -> null
                }
                if (bitmap != null) host.runOnUiThread { if (!host.isFinishing) avatar.setImageBitmap(bitmap) }
            } catch (_: Exception) {}
        }
        val greeting = LinearLayout(host).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(host).apply {
                text = name; textSize = 19f; setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif", Typeface.BOLD); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(TextView(host).apply {
                text = email.ifBlank { "Tap here to set your profile" }; textSize = 10.5f
                setTextColor(Color.parseColor("#AAB4C8")); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })
        }
        val profile = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(avatar, LayoutParams(dp(52), dp(52)))
            addView(greeting, LayoutParams(0, dp(54), 1f).apply { leftMargin = dp(10) })
            setOnClickListener { settings() }; isClickable = true; isFocusable = true
            contentDescription = "Open profile settings"
        }
        val top = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(profile, LayoutParams(0, dp(58), 1f))
            addView(actionButton("⌕", "Search", search), LayoutParams(dp(54), dp(54)).apply { leftMargin = dp(7) })
            addView(actionButton("⚙", "Settings", settings), LayoutParams(dp(54), dp(54)).apply { leftMargin = dp(7) })
        }
        addView(top, LayoutParams(-1, -2))
        val bottom = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(3), dp(8), dp(2), 0)
            addView(TextView(host).apply {
                text = "M X T C P."; textSize = 27f; setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD); letterSpacing = 0.06f
                setShadowLayer(dp(5).toFloat(), 0f, 0f, Color.parseColor("#8B5CF6"))
            }, LayoutParams(0, dp(54), 1f))
            addView(actionButton("♧", "Share", share), LayoutParams(dp(54), dp(54)))
        }
        addView(bottom, LayoutParams(-1, -2))
        setOnLongClickListener { privateVault(); true }
    }
}