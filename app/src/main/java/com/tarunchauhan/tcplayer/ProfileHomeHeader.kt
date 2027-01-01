package com.tarunchauhan.tcplayer

import android.accounts.AccountManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Cinematic home header. Android account access can provide a Google account
 * email on eligible devices, but not the Gmail profile photo without Google OAuth.
 * Until OAuth is configured, show a derived greeting and initials avatar.
 */
class ProfileHomeHeader(context: Context, search: () -> Unit, share: () -> Unit, settings: () -> Unit, privateVault: () -> Unit) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun accountEmail(): String? = try {
        AccountManager.get(context).getAccountsByType("com.google").firstOrNull()?.name?.takeIf { it.contains("@") }
    } catch (_: Exception) { null }
    private fun friendlyName(email: String?): String {
        val raw = email?.substringBefore("@")?.replace(".", " ")?.replace("_", " ")?.replace("-", " ")
        return raw?.split(Regex("\\s+"))?.filter { it.isNotBlank() }?.joinToString(" ") {
            it.lowercase(Locale.getDefault()).replaceFirstChar { c -> c.titlecase(Locale.getDefault()) }
        }?.takeIf { it.isNotBlank() } ?: "there"
    }
    private fun actionButton(symbol: String, label: String, action: () -> Unit): View = TextView(context).apply {
        text = symbol; textSize = 25f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        contentDescription = label; minimumWidth = dp(46); minimumHeight = dp(46); isFocusable = true
        background = GradientDrawable().apply { setColor(Color.parseColor("#182128")); cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.parseColor("#34434B")) }
        setOnClickListener { action() }
    }
    init {
        orientation = VERTICAL; setPadding(dp(4), dp(8), dp(4), dp(10))
        val email = accountEmail(); val name = friendlyName(email)
        val avatar = TextView(context).apply {
            text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "U"; textSize = 25f
            typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            contentDescription = "Google account initials avatar"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#D6B879"), Color.parseColor("#6046A5"))).apply { shape = GradientDrawable.OVAL; setStroke(dp(3), Color.parseColor("#F0D28E")) }
        }
        val greeting = LinearLayout(context).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = "Hey " + name; textSize = 22f; setTextColor(Color.parseColor("#F4F7F6")); typeface = Typeface.create("sans-serif", Typeface.BOLD); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(TextView(context).apply { text = if (email != null) "Google Account · " + email else "Your MX TC Player profile"; textSize = 11.5f; setTextColor(Color.parseColor("#9AA8AE")); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        }
        val profileRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; addView(avatar, LayoutParams(dp(58), dp(58))); addView(greeting, LayoutParams(0, dp(58), 1f).apply { leftMargin = dp(13) }) }
        addView(profileRow, LayoutParams(-1, -2).apply { bottomMargin = dp(17) })
        val brand = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(13), dp(12), dp(10), dp(12)); background = GradientDrawable().apply { setColor(Color.parseColor("#10171C")); cornerRadius = dp(23).toFloat(); setStroke(dp(1), Color.parseColor("#29343B")) } }
        brand.addView(TextView(context).apply { text = "▶"; textSize = 29f; setTextColor(Color.parseColor("#D6B879")); gravity = Gravity.CENTER }, LayoutParams(dp(42), dp(48)))
        brand.addView(TextView(context).apply { text = "MX TC "; textSize = 23f; typeface = Typeface.create("sans-serif-black", Typeface.BOLD); setTextColor(Color.parseColor("#D6B879")) })
        brand.addView(TextView(context).apply { text = "Player"; textSize = 23f; typeface = Typeface.create("sans-serif-black", Typeface.BOLD); setTextColor(Color.parseColor("#16B8A6")) }, LayoutParams(0, -2, 1f))
        brand.addView(actionButton("⌕", "Search", search))
        brand.addView(actionButton("⚙", "Settings", settings), LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(7) })
        addView(brand, LayoutParams(-1, -2))
    }
}