package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class SettingsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("mxtc_player", MODE_PRIVATE) }
    private val sections = mutableListOf<Triple<String, TextView, LinearLayout>>()
    private lateinit var body: LinearLayout
    private var changed = false
    private var currentPage: String? = null
    private val homeCards = mutableListOf<Pair<String, View>>()
    private var dark = true
    private val accent = Color.parseColor("#D6B879")
    private val gold = Color.parseColor("#D6B879")
    private val muted = Color.parseColor("#8B969C")
    private val bg get() = Color.parseColor(if (dark) "#080B0E" else "#F2F5F5")
    private val cardColor get() = Color.parseColor(if (dark) "#12191D" else "#FFFFFF")
    private val fg get() = Color.parseColor(if (dark) "#F4F7F6" else "#11191B")
    private val line get() = Color.parseColor(if (dark) "#263238" else "#E0E8E8")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun text(s: String, size: Float, c: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(c) }

    override fun onCreate(state: Bundle?) {
        val mode = getSharedPreferences("mxtc_player", MODE_PRIVATE).getInt("theme", 0)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = mode == 2 || (mode == 0 && night)
        setTheme(if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        super.onCreate(state)
        applyPrivacy()
        changed = state?.getBoolean("changed") ?: false
        report(RESULT_OK)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("‹", 30f, gold).apply {
            gravity = Gravity.CENTER; contentDescription = "Back"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        top.addView(text("Settings", 22f, fg))
        root.addView(top)

        val search = EditText(this).apply {
            hint = "Search settings"; textSize = 15f; setSingleLine()
            setTextColor(fg); setHintTextColor(muted)
            background = GradientDrawable().apply { setColor(cardColor); cornerRadius = dp(16).toFloat(); setStroke(dp(1), line) }; setPadding(dp(18), 0, dp(18), 0)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { setMargins(dp(16), 0, dp(16), 0) })

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        build()

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s.toString().trim()
                if (currentPage == null) filterHome(q) else filter(q)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        setContentView(root)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
    }

    private fun build() { showHome() }

    private fun showHome() {
        currentPage = null
        sections.clear()
        homeCards.clear()
        body.removeAllViews()
        body.addView(text("YOUR PLAYER, YOUR WAY", 11f, gold).apply {
            letterSpacing = 0.16f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(18), 0, dp(5))
        })
        body.addView(text("Player Settings", 25f, fg).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, 0, dp(5))
        })
        body.addView(text("Customize your MX TC Player experience", 13f, muted).apply {
            setPadding(dp(4), 0, 0, dp(20))
        })
        val items = listOf(
            Triple("Playback", "Speed, seeking and resume behaviour", "▶"),
            Triple("Video & Decoder", "Video decoder information", "▣"),
            Triple("Audio", "Language, boost and sound options", "♫"),
            Triple("Subtitles", "Language, size and text outline", "▤"),
            Triple("Gestures & Controls", "Swipe and touch sensitivity", "✣"),
            Triple("Library & Folders", "Video library layout", "▦"),
            Triple("Appearance & Theme", "Theme and visual preferences", "◐"),
            Triple("Profile", "Google account, display name and profile photo", "◎"),
            Triple("Privacy & Security", "Capture and recent-app privacy", "◆"),
            Triple("Advanced", "Smart filters, cache and app tools", "⚙")
        )
        items.forEach { item ->
            val card = categoryCard(item.first, item.second, item.third)
            homeCards.add(item.first to card)
            body.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(11)
            })
        }
    }

    private fun categoryCard(title: String, subtitle: String, symbol: String): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(15), dp(13), dp(15))
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(17).toFloat()
                setStroke(dp(1), line)
            }
            isClickable = true
            isFocusable = true
            tag = "$title $subtitle"
            setOnClickListener { openCategory(title) }
        }
        card.addView(text(symbol, 23f, gold).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(if (dark) Color.parseColor("#202A2B") else Color.parseColor("#EDF3F1"))
                cornerRadius = dp(13).toFloat()
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            rightMargin = dp(14)
        })
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 15f, fg).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
            addView(text(subtitle, 12f, muted).apply { setPadding(0, dp(4), 0, 0) })
        }
        card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(text("›", 27f, gold).apply { gravity = Gravity.CENTER })
        return card
    }

    private fun filterHome(q: String) {
        homeCards.forEach { (name, card) ->
            card.visibility = if (q.isEmpty() || name.contains(q, true) ||
                card.tag.toString().contains(q, true)) View.VISIBLE else View.GONE
        }
    }

    private fun openCategory(name: String) {
        currentPage = name
        sections.clear()
        body.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(16))
        }
        header.addView(text("‹", 31f, gold).apply {
            gravity = Gravity.CENTER
            contentDescription = "Back"
            setOnClickListener { showHome() }
        }, LinearLayout.LayoutParams(dp(48), dp(52)))
        header.addView(text(name, 20f, fg).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        body.addView(header)

        when (name) {
            "Profile" -> {
                section("YOUR PLAYER PROFILE")
                val currentName = prefs.getString("profile_name", "").orEmpty().ifBlank { prefs.getString("google_name", "").orEmpty() }
                val email = prefs.getString("google_email", "").orEmpty()
                row("Display Name", currentName.ifBlank { "Not set" }) {
                    val input = EditText(this).apply { hint = "Enter the name shown on Home"; setText(prefs.getString("profile_name", "").orEmpty()); setSingleLine() }
                    AlertDialog.Builder(this).setTitle("Change Profile Name").setView(input)
                        .setPositiveButton("Save") { _, _ -> prefs.edit().putString("profile_name", input.text.toString().trim()).apply(); changed = true; report(RESULT_OK); openCategory("Profile") }
                        .setNegativeButton("Cancel", null).show()
                }
                row("Profile Photo", "Choose a picture from this device") {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
                    startActivityForResult(pick, 31)
                }
                row("Use Google Photo", "Remove the custom photo and use your Google profile picture") {
                    prefs.edit().remove("profile_photo_uri").apply(); changed = true; report(RESULT_OK)
                    Toast.makeText(this, "Google profile photo selected", Toast.LENGTH_SHORT).show(); openCategory("Profile")
                }
                row("Google Account", email.ifBlank { "Not connected" }) {
                    AlertDialog.Builder(this).setTitle("Connect Google Account")
                        .setMessage("Choose a Google account to show its profile name and photo. No SMS OTP is used.")
                        .setPositiveButton("Continue") { _, _ ->
                            val options = com.google.android.gms.auth.api.signin.GoogleSignInOptions.Builder(com.google.android.gms.auth.api.signin.GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().build()
                            startActivityForResult(com.google.android.gms.auth.api.signin.GoogleSignIn.getClient(this, options).signInIntent, 9)
                        }.setNegativeButton("Cancel", null).show()
                }
                row("Reset Profile Name", "Use the name from your Google account again") {
                    prefs.edit().remove("profile_name").apply(); changed = true; report(RESULT_OK)
                    Toast.makeText(this, "Google account name will be used", Toast.LENGTH_SHORT).show(); openCategory("Profile")
                }
                row("Sign Out", "Disconnect the Google profile from this player") {
                    AlertDialog.Builder(this).setTitle("Disconnect Google Account?").setMessage("Your local videos and settings will stay unchanged.")
                        .setPositiveButton("Disconnect") { _, _ ->
                            val options = com.google.android.gms.auth.api.signin.GoogleSignInOptions.Builder(com.google.android.gms.auth.api.signin.GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().build()
                            com.google.android.gms.auth.api.signin.GoogleSignIn.getClient(this, options).signOut()
                            prefs.edit().remove("google_name").remove("google_email").remove("google_photo").remove("profile_name").remove("profile_photo_uri").apply()
                            changed = true; report(RESULT_OK); recreate()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
            "Playback" -> {
                section("PLAYBACK")
                val seeks = listOf(5000L, 10000L, 15000L, 30000L)
                pills("Double-Tap Seek", listOf("5s", "10s", "15s", "30s"),
                    seeks.indexOf(prefs.getLong("seek_step", 10000L)).coerceAtLeast(0)) {
                    prefs.edit().putLong("seek_step", seeks[it]).apply()
                }
                val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                pills("Default Playback Speed", listOf("0.5x", "0.75x", "1x", "1.25x", "1.5x", "2x"),
                    speeds.indexOf(prefs.getFloat("default_speed", 1f)).coerceAtLeast(0)) {
                    prefs.edit().putFloat("default_speed", speeds[it]).apply()
                }
                pills("Resume Behavior", listOf("Always", "Ask", "Start Over"),
                    prefs.getInt("resume_mode", 0).coerceIn(0, 2)) {
                    prefs.edit().putInt("resume_mode", it).apply()
                }
                toggle("Pitch Lock", "Keep voice natural at any speed", "pitch_lock", true)
                toggle("Auto PiP", "Keep playing in a small window on Home", "auto_pip")
                toggle("Keep Screen Awake", "Prevent the display from sleeping during playback", "keep_screen_on", true)
            }
            "Video & Decoder" -> {
                section("VIDEO & DECODER")
                toggle("Decoder Fallback", "Allow another decoder if the selected one fails", "decoder_fallback", true)
                row("Supported Video Decoders", "View hardware and software decoders") { codecInfo() }
            }
            "Audio" -> {
                section("AUDIO")
                language("Preferred Audio Language", "audio_lang")
                val gains = listOf(0, 600, 1200)
                pills("Audio Boost", listOf("Off", "+6 dB", "+12 dB"),
                    gains.indexOf(prefs.getInt("audio_boost", 0)).coerceAtLeast(0)) {
                    prefs.edit().putInt("audio_boost", gains[it]).apply()
                }
                toggle("Night Mode", "Softer loud sounds (Android 9+)", "night_mode")
                row("Equalizer & Audio Effects", "Open audio controls from the player") {
                    AlertDialog.Builder(this).setTitle("Audio Effects")
                        .setMessage("Open a video and use Audio Effects in the player controls.")
                        .setPositiveButton("OK", null).show()
                }
            }
            "Subtitles" -> {
                section("SUBTITLES")
                language("Preferred Subtitle Language", "sub_lang")
                val sizes = listOf(16f, 22f, 28f)
                pills("Subtitle Size", listOf("Small", "Medium", "Large"),
                    sizes.indexOf(prefs.getFloat("subtitle_size", 22f)).coerceAtLeast(0)) {
                    prefs.edit().putFloat("subtitle_size", sizes[it]).apply()
                }
                toggle("Subtitle Outline", "Black border around text", "subtitle_outline", true)
                colorChoice("Subtitle Text Color", "subtitle_color", listOf(
                    "White" to Color.WHITE, "Yellow" to Color.YELLOW,
                    "Cyan" to Color.CYAN, "Green" to Color.GREEN
                ))
                colorChoice("Subtitle Background", "subtitle_bg", listOf(
                    "Transparent" to Color.TRANSPARENT, "Dark" to 0x99000000.toInt(),
                    "Black" to Color.BLACK
                ))
                floatSlider("Subtitle Vertical Position", "subtitle_position", 0.03f, 0.33f, 0.08f, "%")
            }
            "Gestures & Controls" -> {
                section("GESTURES & CONTROLS")
                toggle("Swipe Gestures", "Brightness and volume swipes", "swipe_on", true)
                slider("Brightness Swipe Sensitivity", "sens_brightness")
                slider("Volume Swipe Sensitivity", "sens_volume")
                val seeks = listOf(5000L, 10000L, 15000L, 30000L)
                pills("Double-Tap Seek", listOf("5s", "10s", "15s", "30s"),
                    seeks.indexOf(prefs.getLong("seek_step", 10000L)).coerceAtLeast(0)) {
                    prefs.edit().putLong("seek_step", seeks[it]).apply()
                }
            }
            "Library & Folders" -> {
                section("LIBRARY")
                pills("Library Layout", listOf("List", "Grid", "Large"),
                    prefs.getInt("home_layout", 0).coerceIn(0, 2)) {
                    prefs.edit().putInt("home_layout", it).apply()
                    changed = true
                    report(RESULT_OK)
                }
                toggle("Start in Folders", "Open the library in folder view by default", "view_folders") {
                    changed = true
                    report(RESULT_OK)
                }
            }
            "Appearance & Theme" -> {
                section("APP THEME")
                pills("Theme Mode", listOf("Auto", "Light", "Dark"),
                    prefs.getInt("theme", 0).coerceIn(0, 2)) {
                    prefs.edit().putInt("theme", it).apply()
                    changed = true
                    report(RESULT_OK)
                    recreate()
                }
                section("HOME SCREEN DESIGN")
                pills("Choose Home Screen", listOf("Original", "Cinematic"),
                    prefs.getInt("home_design", 1).coerceIn(0, 1)) {
                    prefs.edit().putInt("home_design", it).apply()
                    changed = true
                    report(RESULT_OK)
                    Toast.makeText(this, if (it == 0) "Original home design selected" else "Cinematic home design selected", Toast.LENGTH_SHORT).show()
                }
                row("Original Design", "Keep your existing MX TC Player home screen") {
                    prefs.edit().putInt("home_design", 0).apply()
                    changed = true
                    report(RESULT_OK)
                    Toast.makeText(this, "Original home design selected", Toast.LENGTH_SHORT).show()
                }
                row("Cinematic Design", "Profile greeting and gold-teal MX TC Player branding") {
                    prefs.edit().putInt("home_design", 1).apply()
                    changed = true
                    report(RESULT_OK)
                    Toast.makeText(this, "Cinematic home design selected", Toast.LENGTH_SHORT).show()
                }
            }
            "Privacy & Security" -> {
                section("PRIVACY & SECURITY")
                toggle("Block Screenshots", "Also blocks screen recording", "block_capture")
                toggle("Hide in Recents", "Hide app preview (Android 13+)", "hide_recents")
            }
            "Advanced" -> {
                section("AI PLAYBACK ASSISTANT")
                toggle("Blur Sensitive Visuals", "On-device frame scan; hides detected explicit scenes", "auto_blur")
                toggle("Mute Words from Subtitles", "Detects selected words in subtitle text", "mute_bad_words")
                toggle("Mute Words from Audio", "On-device speech recognition; downloads language models on first use", "speech_mute")
                toggle("AI Subtitle Translation", "Translate subtitle lines on-device after language models download", "ai_subtitle_translate")
                pills("Translate Subtitles To", listOf("Hindi", "English"), prefs.getInt("ai_translate_target", 0).coerceIn(0, 1)) {
                    prefs.edit().putInt("ai_translate_target", it).apply()
                }
                row("AI Privacy", "AI subtitle translation and speech scanning run on this phone; model downloads need internet.") {
                    AlertDialog.Builder(this).setTitle("On-device AI")
                        .setMessage("Subtitle translation and speech scanning process video text/audio on this device. Translation models may be downloaded once from Google ML Kit. Your video files are not uploaded by these features.")
                        .setPositiveButton("OK", null).show()
                }
                section("APP & SHARING")
                row("Install PragyaCalls", "Download and install directly inside MX TC Player") {
                    openPragyaCallsInstaller(this)
                }
                row("Share App", "Download link or APK") { report(2); finish() }
                row("Codec Info", "Video decoders on this phone") { codecInfo() }
                val used = cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                row("Clear Cache", android.text.format.Formatter.formatShortFileSize(this, used)) {
                    cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                    recreate()
                }
                row("Check for Update", "Version ${BuildConfig.VERSION_NAME}") { report(1); finish() }
                row("About", "MX TC Player") {
                    AlertDialog.Builder(this).setTitle("About MX TC Player")
                        .setMessage("Version ${BuildConfig.VERSION_NAME}\nBuilt by Tarun Chauhan")
                        .setPositiveButton("OK", null).show()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9 && resultCode == RESULT_OK && data != null) {
            try {
                val account = com.google.android.gms.auth.api.signin.GoogleSignIn.getSignedInAccountFromIntent(data)
                    .getResult(com.google.android.gms.common.api.ApiException::class.java)
                prefs.edit()
                    .putString("google_name", account.displayName ?: "")
                    .putString("google_email", account.email ?: "")
                    .putString("google_photo", account.photoUrl?.toString() ?: "")
                    .apply()
                changed = true; report(RESULT_OK)
                Toast.makeText(this, "Google profile connected", Toast.LENGTH_SHORT).show()
                openCategory("Profile")
            } catch (_: Exception) {
                Toast.makeText(this, "Google profile could not be loaded. Check OAuth setup and try again.", Toast.LENGTH_LONG).show()
            }
        }
        if (requestCode == 31 && resultCode == RESULT_OK && data?.data != null) {
            val uri = data.data!!
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            prefs.edit().putString("profile_photo_uri", uri.toString()).apply()
            changed = true; report(RESULT_OK)
            Toast.makeText(this, "Profile photo updated", Toast.LENGTH_SHORT).show()
            openCategory("Profile")
        }
    }

    override fun onBackPressed() {
        if (currentPage != null) showHome() else super.onBackPressed()
    }

    private fun language(title: String, key: String) {
        val codes = listOf(null, "hi", "en")
        val idx = codes.indexOf(prefs.getString(key, null)).coerceAtLeast(0)
        pills(title, listOf("Auto", "Hindi", "English"), idx) {
            prefs.edit().putString(key, codes[it]).apply()
        }
    }

    private fun colorChoice(title: String, key: String, options: List<Pair<String, Int>>) {
        row(title, "Choose a saved style") {
            val current = prefs.getInt(key, if (key == "subtitle_color") Color.WHITE else Color.TRANSPARENT)
            val selected = options.indexOfFirst { it.second == current }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.first }.toTypedArray(), selected) { dialog, which ->
                    prefs.edit().putInt(key, options[which].second).apply()
                    dialog.dismiss()
                    Toast.makeText(this, "${options[which].first} selected", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun floatSlider(title: String, key: String, min: Float, max: Float, default: Float, suffix: String) {
        val box = base(title).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        val label = text("", 14f, fg)
        val current = prefs.getFloat(key, default).coerceIn(min, max)
        fun display(value: Float) {
            label.text = if (suffix == "%") "$title  •  ${(value * 100).toInt()}%" else "$title  •  ${"%.2f".format(value)}$suffix"
        }
        display(current)
        box.addView(label)
        val bar = SeekBar(this).apply {
            this.max = 30
            progress = (((current - min) / (max - min)) * 30f).toInt().coerceIn(0, 30)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(v: SeekBar?, p: Int, fromUser: Boolean) {
                val value = min + (max - min) * p / 30f
                display(value)
                if (fromUser) prefs.edit().putFloat(key, value).apply()
            }
            override fun onStartTrackingTouch(v: SeekBar?) {}
            override fun onStopTrackingTouch(v: SeekBar?) {}
        })
        box.addView(bar, LinearLayout.LayoutParams(-1, dp(40)))
    }

    private fun codecInfo() {
        val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { c -> !c.isEncoder && c.supportedTypes.any { it.startsWith("video/") } }
            .joinToString("\n") { c ->
                val kind = if (android.os.Build.VERSION.SDK_INT < 29) "" else if (c.isHardwareAccelerated) "HW  " else "SW  "
                kind + c.name
            }
        AlertDialog.Builder(this).setTitle("Video Decoders").setMessage(list).setPositiveButton("OK", null).show()
    }

    override fun onResume() { super.onResume(); applyPrivacy() }
    override fun onPause() { applyPrivacy(); super.onPause() }

    private fun report(code: Int) = setResult(code, Intent().putExtra("changed", changed))

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("changed", changed)
        super.onSaveInstanceState(out)
    }

    private fun section(name: String) {
        val head = text("◆   $name", 12f, gold).apply {
            letterSpacing = 0.10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(26), dp(4), dp(11))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    cardColor,
                    if (dark) Color.parseColor("#10171A")
                    else Color.parseColor("#F8FAFA")
                )
            ).apply {
                cornerRadius = dp(19).toFloat()
                setStroke(dp(1), line)
            }
            clipToOutline = true
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply {
                setColor(line)
                setSize(0, dp(1))
            }
        }

        body.addView(head)
        body.addView(card)
        sections.add(Triple(name, head, card))
    }

    private fun base(title: String) = LinearLayout(this).apply {
        tag = title
        minimumHeight = dp(66)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(11), dp(18), dp(11))
        sections.last().third.addView(this)
    }

    private fun texts(title: String, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(title, 16f, fg))
        addView(text(sub, 12f, muted))
    }

    private fun ripple(v: View) {
        val t = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, t, true)
        v.setBackgroundResource(t.resourceId)
        v.setPadding(dp(18), dp(11), dp(18), dp(11))
    }

    private fun row(title: String, sub: String, run: () -> Unit) {
        base(title).apply {
            addView(texts(title, sub))
            ripple(this)
            setOnClickListener { run() }
        }
    }

    private fun toggle(title: String, sub: String, key: String, def: Boolean = false, onChange: (() -> Unit)? = null) {
        val sw = Switch(this).apply {
            isChecked = prefs.getBoolean(key, def)
            isClickable = false
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
            trackTintList = ColorStateList(states, intArrayOf(Color.parseColor("#16B8A6"), muted))
        }
        base(title).apply {
            addView(texts(title, sub), LinearLayout.LayoutParams(0, -2, 1f))
            addView(sw)
            ripple(this)
            setOnClickListener {
                sw.toggle()
                prefs.edit().putBoolean(key, sw.isChecked).apply()
                if (key == "block_capture" || key == "hide_recents") applyPrivacy()
                onChange?.invoke()
            }
        }
    }

    private fun slider(title: String, key: String) {
        val box = base(title).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        val value = prefs.getFloat(key, 1f)
        val label = text("$title  •  ${"%.1f".format(value)}x", 16f, fg)
        box.addView(label)
        val bar = SeekBar(this).apply {
            max = 15
            progress = Math.round((value - 0.5f) * 10)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(v: SeekBar?, p: Int, fromUser: Boolean) {
                val x = 0.5f + p / 10f
                label.text = "$title  •  ${"%.1f".format(x)}x"
                if (fromUser) prefs.edit().putFloat(key, x).apply()
            }
            override fun onStartTrackingTouch(v: SeekBar?) {}
            override fun onStopTrackingTouch(v: SeekBar?) {}
        })
        box.addView(bar, LinearLayout.LayoutParams(-1, dp(40)))
    }

    private fun pills(title: String, names: List<String>, selected: Int, pick: (Int) -> Unit) {
        val box = base(title).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        box.addView(text(title, 16f, fg))
        val bar = LinearLayout(this).apply { background = round(line, 20); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        val chips = names.map { text(it, 12f, fg).apply { gravity = Gravity.CENTER } }
        fun paint(n: Int) = chips.forEachIndexed { i, c ->
            c.background = if (i == n) GradientDrawable().apply { setColor(accent); cornerRadius = dp(13).toFloat() } else null
            c.setTextColor(if (i == n) Color.WHITE else fg)
        }
        chips.forEachIndexed { i, c ->
            c.setOnClickListener { paint(i); pick(i) }
            bar.addView(c, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        paint(selected)
        box.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun filter(q: String) {
        sections.forEach { (name, head, card) ->
            var any = false
            for (i in 0 until card.childCount) {
                val r = card.getChildAt(i)
                val show = name.contains(q, true) || r.tag.toString().contains(q, true)
                r.visibility = if (show) View.VISIBLE else View.GONE
                any = any || show
            }
            head.visibility = if (any) View.VISIBLE else View.GONE
            card.visibility = head.visibility
        }
    }
}

fun Activity.applyPrivacy() {
    val p = getSharedPreferences("mxtc_player", Activity.MODE_PRIVATE)
    val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
    if (p.getBoolean("block_capture", false)) window.addFlags(secure) else window.clearFlags(secure)
    if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!p.getBoolean("hide_recents", false))
}
