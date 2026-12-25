package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.media.audiofx.BassBoost
import android.widget.SeekBar
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import android.util.TypedValue
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var effectsSessionId: Int = 0
    private lateinit var playerView: PlayerView
    private lateinit var root: FrameLayout
    private lateinit var controlDock: LinearLayout
    private val chips = mutableListOf<TextView>()
    private lateinit var progressSeekBar: SeekBar
    private lateinit var timeLabel: TextView
    private var updatingProgress = false
    private val hideControls = Runnable {
        if (::controlDock.isInitialized) {
            playerView.hideController()
            controlDock.visibility = View.GONE
        }
    }
    private lateinit var unlockPill: TextView
    private var hudBadge: TextView? = null

    private var videoUri: Uri? = null
    private var subtitleUri: Uri? = null
    private var uriKey: String = ""
    private var isTouchLocked = false
    private var isFastHolding = false

    private var seekStepMs = 10000L
    private var speedIndex = 2
    private val speeds = floatArrayOf(0.25f, 0.5f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f)

    private var loopA = -1L
    private var loopB = -1L
    private var resizeIndex = 0
    private val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )

    private var zoomScale = 1.0f
    private var sleepAtMs = 0L
    private var activeDialog: AlertDialog? = null

    private val ui = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable { hudBadge?.visibility = View.GONE }

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && p.isPlaying) {
                val pos = p.currentPosition
                if (loopA >= 0 && loopB > loopA && pos >= loopB) p.seekTo(loopA)
                if (sleepAtMs > 0 && System.currentTimeMillis() >= sleepAtMs) {
                    sleepAtMs = 0L
                    p.pause()
                    showHud("SLEEP TIMER: PAUSED")
                }
            }
            ui.postDelayed(this, 400L)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun pillBg(bgHex: String, radiusDp: Int = 18, strokeHex: String? = "#2A2733"): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeChip(title: String, accentHex: String = "#FFFFFF", onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = title
            textSize = 11.5f
            maxLines = 1
            setTextColor(Color.parseColor(accentHex))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#15141B", 14, "#2A2733")
            setPadding(dp(2), dp(10), dp(2), dp(10))
            setOnClickListener { if (!isTouchLocked) onClick() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        videoUri = intent.data ?: intent.getStringExtra("path")?.let { Uri.parse(it) }
        if (videoUri == null) {
            Toast.makeText(this, "Video source not found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        uriKey = videoUri.toString()

        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        seekStepMs = prefs.getLong("seek_step_$uriKey", prefs.getLong("seek_step", 10000L))
        val defaultSpeed = prefs.getFloat("default_speed", 1.0f)
        val foundIdx = speeds.indexOfFirst { abs(it - defaultSpeed) < 0.01f }
        if (foundIdx >= 0) speedIndex = foundIdx

        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#08080B")) }
        playerView = PlayerView(this).apply {
            setShowSubtitleButton(false)
            useController = true
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        hudBadge = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#E8C47A"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#D912111B", 16, "#383452")
            setPadding(dp(18), dp(10), dp(18), dp(10))
            visibility = View.GONE
        }
        root.addView(hudBadge, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        unlockPill = TextView(this).apply {
            text = "🔒  Tap to Unlock"
            textSize = 13f
            setTextColor(Color.parseColor("#08080B"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#E8C47A", 16, null)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
            setOnClickListener { toggleTouchLock(false) }
        }
        root.addView(unlockPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(24)
        })

        controlDock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(36), dp(8), dp(6))
        }
        chips.clear()
        chips.add(makeChip("🔒 Lock", "#FFD54F") { toggleTouchLock(true) })
        chips.add(makeChip("🎧 Audio/Sub", "#B388FF") { showAudioSubtitleDialog() })
        chips.add(makeChip("💬 Sub Style", "#4FC3F7") { openSubtitleStyleDialog() })
        chips.add(makeChip("🎚 Equalizer", "#FF8A65") { openAudioEffectsDialog() })
        chips.add(makeChip("⧉ PiP", "#69F0AE") { enterPiP() })
        chips.add(makeChip("⚡ ${speeds[speedIndex]}x", "#FFFF00") { cycleSpeed() })
        chips.add(makeChip("🔁 A-B", "#FF80AB") { toggleAbLoop() })
        chips.add(makeChip("⛶ Fit/Zoom", "#80DEEA") { cycleResize() })
        chips.add(makeChip("🔄 Rotate", "#AED581") { toggleOrientation() })
        chips.add(makeChip("📷 Snap", "#FF5252") { takeSnapshot() })
        chips.add(makeChip("⏱ Sleep", "#82B1FF") { openSleepDialog() })
        chips.add(makeChip("⏩ +${seekStepMs / 1000}s", "#FFAB40") { seekRelative(seekStepMs) })
        layoutDock()
        root.addView(controlDock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (!isTouchLocked) controlDock.visibility = vis
            if (vis == View.VISIBLE) restartHideTimer()
        })

        playerView.controllerShowTimeoutMs = 3000
        initPlayer()
        setupGestures()
        restartHideTimer()
        ui.postDelayed(tickerRunnable, 400L)
    }

    private fun layoutDock() {
        controlDock.removeAllViews()
        controlDock.orientation = LinearLayout.VERTICAL
        controlDock.setPadding(dp(14), dp(10), dp(14), dp(20))
        controlDock.background = pillBg("#E6101218", 24, "#B8D6B879")
        controlDock.elevation = dp(18).toFloat()

        fun button(label: String, accent: String = "#F4E5C1", action: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(accent))
                setPadding(dp(10), dp(12), dp(10), dp(12))
                background = pillBg("#282B3038", 16, "#554D4636")
                setOnClickListener { if (!isTouchLocked) action() }
            }
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(button("✕", "#FFFFFF") { finish() },
            LinearLayout.LayoutParams(dp(48), dp(42)))
        val title = TextView(this).apply {
            text = "MX  TC  PLAYER"
            textSize = 12f
            letterSpacing = 0.15f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#D6B879"))
        }
        top.addView(title, LinearLayout.LayoutParams(0, dp(42), 1f))
        top.addView(button("☆", "#D6B879") {
            val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
            val key = "bookmark_$uriKey"
            val saved = !prefs.getBoolean(key, false)
            prefs.edit().putBoolean(key, saved).apply()
            itBookmarkUpdate(saved)
        }, LinearLayout.LayoutParams(dp(48), dp(42)))
        top.addView(button("⋮", "#FFFFFF") {
            AlertDialog.Builder(this@PlayerActivity)
                .setTitle("MX TC PLAYER")
                .setItems(chips.map { it.text.toString() }.toTypedArray()) { _, index ->
                    chips.getOrNull(index)?.performClick()
                }
                .setNegativeButton("CLOSE", null).show()
        }, LinearLayout.LayoutParams(dp(48), dp(42)))
        controlDock.addView(top)

        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
        }
        transport.addView(button("−10 SEC") { seekRelative(-10000L) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        transport.addView(button("Ⅱ  /  ▶", "#D6B879") {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }, LinearLayout.LayoutParams(0, dp(52), 1.3f))
        transport.addView(button("+10 SEC") { seekRelative(10000L) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        controlDock.addView(transport)

        val times = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeLabel = TextView(this).apply {
            text = "0:00  /  0:00"
            textSize = 11f
            setTextColor(Color.parseColor("#E8D8B5"))
        }
        times.addView(timeLabel, LinearLayout.LayoutParams(0, dp(24), 1f))
        val remaining = TextView(this).apply {
            text = "REMAINING"
            textSize = 9f
            setTextColor(Color.parseColor("#A9A49A"))
        }
        times.addView(remaining)
        controlDock.addView(times)

        progressSeekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D6B879"))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#F4D99A"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#665F5A"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(v: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val duration = player?.duration ?: 0L
                        if (duration > 0) player?.seekTo(duration * value / 1000L)
                    }
                }
                override fun onStartTrackingTouch(v: SeekBar?) {
                    ui.removeCallbacks(hideControls)
                }
                override fun onStopTrackingTouch(v: SeekBar?) {
                    restartHideTimer()
                }
            })
        }
        controlDock.addView(progressSeekBar, LinearLayout.LayoutParams(-1, dp(30)))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        val mainButtons = listOf(
            "AUDIO" to { showAudioSubtitleDialog() },
            "FIT" to { showAspectOptions() },
            "SPEED" to { cycleSpeed() },
            "SOUND" to { openAudioEffectsDialog() },
            "MORE" to {
                AlertDialog.Builder(this@PlayerActivity)
                    .setTitle("PLAYER TOOLS")
                    .setItems(chips.map { it.text.toString() }.toTypedArray()) { _, i ->
                        chips.getOrNull(i)?.performClick()
                    }.setNegativeButton("CLOSE", null).show()
                Unit
            }
        )
        mainButtons.forEach { (label, action) ->
            bottom.addView(button(label, if (label == "FIT") "#D6B879" else "#F0E8D8", action),
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                })
        }
        controlDock.addView(bottom)
    }

    private fun showAspectOptions() {
        val options = arrayOf("Auto / Original", "Fit", "Crop", "16:9", "21:9", "4:3")
        AlertDialog.Builder(this)
            .setTitle("VIDEO ASPECT RATIO")
            .setItems(options) { _, which ->
                when (which) {
                    0, 1 -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        playerView.videoSurfaceView?.scaleX = 1f
                        playerView.videoSurfaceView?.scaleY = 1f
                        zoomScale = 1f
                        showHud("AUTO FIT — ORIGINAL RATIO")
                    }
                    2 -> {
                        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        showHud("CROP — FILL SCREEN")
                    }
                    3, 4, 5 -> {
                        val ratio = when (which) {
                            3 -> 16f / 9f
                            4 -> 21f / 9f
                            else -> 4f / 3f
                        }
                        val video = player?.videoSize
                        if (video == null || video.width <= 0 || video.height <= 0) {
                            showHud("VIDEO SIZE NOT READY")
                        } else {
                            val source = video.width.toFloat() / video.height
                            val sx = if (source > ratio) ratio / source else 1f
                            val sy = if (source < ratio) source / ratio else 1f
                            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            playerView.videoSurfaceView?.scaleX = sx
                            playerView.videoSurfaceView?.scaleY = sy
                            zoomScale = 1f
                            showHud("ASPECT ${options[which]}")
                        }
                    }
                }
            }.setNegativeButton("CLOSE", null).show()
    }

    private fun itBookmarkUpdate(saved: Boolean) {
        showHud(if (saved) "BOOKMARK SAVED" else "BOOKMARK REMOVED")
    }

    private fun restartHideTimer() {
        ui.removeCallbacks(hideControls)
        ui.postDelayed(hideControls, 3000L)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> ui.removeCallbacks(hideControls)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> restartHideTimer()
        }
        return handled
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::controlDock.isInitialized) layoutDock()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun initPlayer() {
        releasePlayer()
        val exo = ExoPlayer.Builder(this).setRenderersFactory(androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true)).build()
        player = exo
        playerView.player = exo
        exo.setPlaybackSpeed(speeds[speedIndex])
        exo.setMediaItem(buildMediaItem(videoUri!!, subtitleUri))
        applySubtitleStyle()

        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val savedPos = prefs.getLong("pos_$uriKey", 0L)
        if (savedPos > 1500L) {
            exo.seekTo(savedPos)
            showHud("RESUMED ${formatMs(savedPos)}")
        }
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun buildMediaItem(vUri: Uri, subUri: Uri?): MediaItem {
        val builder = MediaItem.Builder().setUri(vUri)
        if (subUri != null) {
            val lower = (subUri.lastPathSegment ?: subUri.toString()).lowercase(Locale.ROOT)
            val mime = when {
                lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                lower.endsWith(".ssa") || lower.endsWith(".ass") -> MimeTypes.TEXT_SSA
                lower.endsWith(".ttml") -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            val subCfg = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(mime)
                .setLanguage("en")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subCfg))
        }
        return builder.build()
    }

    private fun applySubtitleStyle() {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val size = prefs.getFloat("subtitle_size", 22f)
        val foreground = prefs.getInt("subtitle_color", Color.WHITE)
        val background = prefs.getInt("subtitle_bg", Color.TRANSPARENT)
        val position = prefs.getFloat("subtitle_position", 0.08f)
        playerView.subtitleView?.apply {
            setStyle(CaptionStyleCompat(foreground, background, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.DEFAULT))
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setBottomPaddingFraction(position)
        }
    }

    private fun openSubtitleStyleDialog() {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        fun label(text: String) {
            panel.addView(TextView(this).apply {
                this.text = text
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding(0, dp(8), 0, dp(4))
            })
        }
        label("TEXT SIZE")
        val sizeBar = SeekBar(this).apply {
            max = 36
            progress = (prefs.getFloat("subtitle_size", 22f) - 12f).toInt().coerceIn(0, 36)
        }
        panel.addView(sizeBar)
        label("TEXT COLOR")
        val colors = listOf("White" to Color.WHITE, "Yellow" to Color.YELLOW,
            "Cyan" to Color.CYAN, "Green" to Color.GREEN)
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        colors.forEach { (name, color) ->
            colorRow.addView(TextView(this).apply {
                text = name
                setTextColor(color)
                textSize = 13f
                setPadding(dp(7), dp(10), dp(7), dp(10))
                setOnClickListener {
                    prefs.edit().putInt("subtitle_color", color).apply()
                    applySubtitleStyle()
                    Toast.makeText(this@PlayerActivity, "$name selected", Toast.LENGTH_SHORT).show()
                }
            })
        }
        panel.addView(colorRow)
        label("BACKGROUND")
        val backgrounds = listOf("Black" to Color.BLACK, "Dark" to 0x99000000.toInt(),
            "Transparent" to Color.TRANSPARENT)
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        backgrounds.forEach { (name, color) ->
            bgRow.addView(TextView(this).apply {
                text = name
                setTextColor(Color.WHITE)
                setPadding(dp(7), dp(10), dp(7), dp(10))
                setOnClickListener {
                    prefs.edit().putInt("subtitle_bg", color).apply()
                    applySubtitleStyle()
                }
            })
        }
        panel.addView(bgRow)
        label("VERTICAL POSITION")
        val positionBar = SeekBar(this).apply {
            max = 30
            progress = ((prefs.getFloat("subtitle_position", 0.08f) * 100).toInt() - 3).coerceIn(0, 30)
        }
        panel.addView(positionBar)
        AlertDialog.Builder(this)
            .setTitle("Subtitle Appearance")
            .setView(panel)
            .setPositiveButton("Apply") { _, _ ->
                prefs.edit()
                    .putFloat("subtitle_size", (sizeBar.progress + 12).toFloat())
                    .putFloat("subtitle_position", (positionBar.progress + 3) / 100f)
                    .apply()
                applySubtitleStyle()
                showHud("SUBTITLE STYLE APPLIED")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toggleTouchLock(lock: Boolean) {
        isTouchLocked = lock
        if (lock) {
            playerView.useController = false
            controlDock.visibility = View.GONE
            unlockPill.visibility = View.VISIBLE
            showHud("TOUCH LOCKED")
        } else {
            playerView.useController = true
            playerView.showController()
            controlDock.visibility = View.VISIBLE
            unlockPill.visibility = View.GONE
            showHud("TOUCH UNLOCKED")
        }
    }

    private fun showAudioSubtitleDialog() {
        val exo = player ?: return
        val items = ArrayList<Pair<String, () -> Unit>>()
        exo.currentTracks.groups.forEach { group ->
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val label = fmt.label ?: "Track ${tIdx + 1}"
                    val active = if (group.isTrackSelected(tIdx)) " ✓" else ""
                    items.add("🎧 Audio: $label (${fmt.language ?: "und"})$active" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx)).build()
                        showHud("AUDIO: $label")
                    })
                }
            } else if (group.type == C.TRACK_TYPE_TEXT) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val label = fmt.label ?: "Sub ${tIdx + 1}"
                    val active = if (group.isTrackSelected(tIdx)) " ✓" else ""
                    items.add("💬 Subtitle: $label (${fmt.language ?: "und"})$active" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx)).build()
                        showHud("SUBTITLE: $label")
                    })
                }
            }
        }
        items.add("🚫 Disable Subtitles" to {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            showHud("SUBTITLES OFF")
        })
        items.add("📂 Load External Subtitle (.srt / .vtt / .ass)" to { pickExternalSubtitle() })

        AlertDialog.Builder(this)
            .setTitle("Audio & Subtitles")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second.invoke() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun pickExternalSubtitle() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, 707)
        } catch (_: Exception) {
            Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 707 && resultCode == RESULT_OK && data?.data != null) {
            val picked = data.data!!
            try { contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            subtitleUri = picked
            initPlayer()
            showHud("EXTERNAL SUBTITLE LOADED")
        }
    }

    private fun enterPiP() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val p = player
            val w = p?.videoSize?.width?.takeIf { it > 0 } ?: 16
            val h = p?.videoSize?.height?.takeIf { it > 0 } ?: 9
            val clampedH = h.coerceIn((w * 0.42f).toInt().coerceAtLeast(1), (w * 2.35f).toInt().coerceAtLeast(1))
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(w, clampedH)).build())
        } else {
            Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            playerView.useController = false
            controlDock.visibility = View.GONE
            unlockPill.visibility = View.GONE
            hudBadge?.visibility = View.GONE
        } else if (!isTouchLocked) {
            playerView.useController = true
            controlDock.visibility = View.VISIBLE
        }
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds.size
        val sp = speeds[speedIndex]
        player?.setPlaybackSpeed(sp)
        showHud("SPEED: ${sp}x")
    }

    private fun toggleAbLoop() {
        val pos = player?.currentPosition ?: 0L
        when {
            loopA < 0 -> { loopA = pos; loopB = -1L; showHud("LOOP START A: ${formatMs(pos)}") }
            loopB < 0 -> if (pos <= loopA) { loopA = pos; showHud("LOOP START A: ${formatMs(pos)}") }
                         else { loopB = pos; showHud("A-B LOOP: ${formatMs(loopA)} - ${formatMs(loopB)}") }
            else -> { loopA = -1L; loopB = -1L; showHud("A-B LOOP CLEARED") }
        }
    }

    private fun cycleResize() {
        resizeIndex = (resizeIndex + 1) % resizeModes.size
        playerView.resizeMode = resizeModes[resizeIndex]
        showHud("ASPECT: " + when (resizeIndex) { 0 -> "FIT"; 1 -> "CROP / ZOOM"; else -> "STRETCH" })
    }

    private fun toggleOrientation() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun seekRelative(deltaMs: Long) {
        val p = player ?: return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, p.duration.coerceAtLeast(0L))
        p.seekTo(target)
        showHud("${if (deltaMs >= 0) "+" else "-"}${abs(deltaMs) / 1000}s (${formatMs(target)})")
    }

    private fun takeSnapshot() {
        val p = player ?: return
        val vu = videoUri ?: return
        val posUs = p.currentPosition * 1000L
        Thread {
            try {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(this, vu)
                val bmp: Bitmap? = retriever.getFrameAtTime(posUs, MediaMetadataRetriever.OPTION_CLOSEST)
                retriever.release()
                if (bmp == null) { ui.post { showHud("SNAPSHOT FAILED") }; return@Thread }
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MXTcPlayer").apply { mkdirs() }
                val outFile = File(dir, "mxtc_${System.currentTimeMillis()}.jpg")
                FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                ui.post { showHud("SAVED: ${outFile.name}") }
            } catch (_: Exception) { ui.post { showHud("SNAPSHOT ERROR") } }
        }.start()
    }

    private fun openSleepDialog() {
        if (sleepAtMs > 0L) { sleepAtMs = 0L; showHud("SLEEP TIMER OFF"); return }
        val labels = arrayOf("15 Minutes", "30 Minutes", "45 Minutes", "60 Minutes")
        val mins = longArrayOf(15L, 30L, 45L, 60L)
        activeDialog?.dismiss()
        activeDialog = AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setItems(labels) { _, which ->
                sleepAtMs = System.currentTimeMillis() + mins[which] * 60_000L
                showHud("SLEEP IN ${mins[which]} MIN")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHud(msg: String) {
        ui.post {
            hudBadge?.text = msg
            hudBadge?.visibility = View.VISIBLE
            ui.removeCallbacks(hideHudRunnable)
            ui.postDelayed(hideHudRunnable, 950L)
        }
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun setupGestures() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        var screenBrightness = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isTouchLocked) return false
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1.0f, 3.5f)
                playerView.videoSurfaceView?.scaleX = zoomScale
                playerView.videoSurfaceView?.scaleY = zoomScale
                showHud("ZOOM: ${String.format(Locale.US, "%.1fx", zoomScale)}")
                return true
            }
        })

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isTouchLocked) { unlockPill.visibility = View.VISIBLE; return true }
                playerView.performClick()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isTouchLocked) return true
                val w = playerView.width.coerceAtLeast(1)
                if (e.x > w * 0.35f && e.x < w * 0.65f) {
                    zoomScale = 1.0f
                    playerView.videoSurfaceView?.scaleX = 1.0f
                    playerView.videoSurfaceView?.scaleY = 1.0f
                    player?.let { p -> if (p.isPlaying) { p.pause(); showHud("PAUSED") } else { p.play(); showHud("PLAYING") } }
                    return true
                }
                seekRelative(if (e.x >= w * 0.5f) seekStepMs else -seekStepMs)
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (isTouchLocked) return
                isFastHolding = true
                player?.setPlaybackSpeed(2.0f)
                showHud("2.0x SPEED HOLD")
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (isTouchLocked) return false
                val h = playerView.height.coerceAtLeast(1).toFloat()
                val w = playerView.width.coerceAtLeast(1).toFloat()
                if (abs(distanceY) > abs(distanceX) * 1.35f) {
                    val deltaNorm = distanceY / h
                    if (e2.x >= w * 0.5f) {
                        val nextVol = (startVol + deltaNorm * maxVol).toInt().coerceIn(0, maxVol)
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                        showHud("🔊 VOLUME: ${(nextVol * 100) / maxVol}%")
                    } else {
                        screenBrightness = (screenBrightness + deltaNorm).coerceIn(0.05f, 1.0f)
                        val lp = window.attributes
                        lp.screenBrightness = screenBrightness
                        window.attributes = lp
                        showHud("☀ BRIGHTNESS: ${(screenBrightness * 100).toInt()}%")
                    }
                    return true
                }
                return false
            }
        })

        playerView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (isFastHolding) {
                    isFastHolding = false
                    player?.setPlaybackSpeed(speeds[speedIndex])
                    showHud("SPEED: ${speeds[speedIndex]}x")
                }
            }
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun openAudioEffectsDialog() {
        val session = player?.audioSessionId ?: 0
        if (session == 0) {
            Toast.makeText(this, "Audio session not ready. Start playback first.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            if (effectsSessionId != session || equalizer == null || bassBoost == null) {
                releaseAudioEffects()
                equalizer = Equalizer(0, session).apply { enabled = true }
                bassBoost = BassBoost(0, session).apply { enabled = true }
                effectsSessionId = session
            }
            val eq = equalizer ?: return
            val bass = bassBoost ?: return
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(8))
            }
            fun addLabel(text: String) {
                panel.addView(TextView(this).apply {
                    this.text = text
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(8), 0, dp(3))
                })
            }
            addLabel("BASS BOOST")
            val bassBar = SeekBar(this).apply {
                max = 100
                progress = bass.roundedStrength.toInt() / 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(v: SeekBar?, value: Int, fromUser: Boolean) {
                        if (fromUser) bass.setStrength((value * 10).toShort())
                    }
                    override fun onStartTrackingTouch(v: SeekBar?) {}
                    override fun onStopTrackingTouch(v: SeekBar?) {}
                })
            }
            panel.addView(bassBar)
            addLabel("EQUALIZER")
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            for (band in 0 until eq.numberOfBands.toInt()) {
                val center = eq.getCenterFreq(band.toShort()) / 1_000_000f
                addLabel(String.format(Locale.ROOT, "%.1f kHz", center))
                panel.addView(SeekBar(this).apply {
                    max = maxLevel - minLevel
                    progress = eq.getBandLevel(band.toShort()).toInt() - minLevel
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(v: SeekBar?, value: Int, fromUser: Boolean) {
                            if (fromUser) eq.setBandLevel(band.toShort(), (value + minLevel).toShort())
                        }
                        override fun onStartTrackingTouch(v: SeekBar?) {}
                        override fun onStopTrackingTouch(v: SeekBar?) {}
                    })
                })
            }
            AlertDialog.Builder(this)
                .setTitle("Audio Effects")
                .setView(panel)
                .setPositiveButton("Done", null)
                .show()
        } catch (e: Exception) {
            releaseAudioEffects()
            Toast.makeText(this, "Audio effects are not supported on this device.", Toast.LENGTH_LONG).show()
        }
    }

    private fun releaseAudioEffects() {
        try { equalizer?.enabled = false } catch (_: Exception) {}
        try { bassBoost?.enabled = false } catch (_: Exception) {}
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        effectsSessionId = 0
    }

    private fun saveProgress() {
        val p = player ?: return
        val cur = p.currentPosition
        val dur = p.duration
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE).edit()
        if (dur > 0L && cur > dur - 3000L) prefs.remove("pos_$uriKey")
        else if (cur > 1000L) prefs.putLong("pos_$uriKey", cur)
        prefs.apply()
    }

    private fun releasePlayer() {
        saveProgress()
        releaseAudioEffects()
        player?.release()
        player = null
    }

    override fun onStart() {
        super.onStart()
        if (player == null && videoUri != null && ::playerView.isInitialized) initPlayer()
    }

    override fun onPause() {
        super.onPause()
        saveProgress()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!inPip) player?.pause()
    }

    override fun onStop() {
        super.onStop()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!inPip) releasePlayer()
    }

    override fun onDestroy() {
        ui.removeCallbacks(tickerRunnable)
        ui.removeCallbacks(hideControls)
        ui.removeCallbacks(hideHudRunnable)
        activeDialog?.dismiss()
        releasePlayer()
        super.onDestroy()
    }
}
