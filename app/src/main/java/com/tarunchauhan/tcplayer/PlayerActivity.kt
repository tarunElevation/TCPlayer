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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var root: FrameLayout
    private lateinit var controlDock: HorizontalScrollView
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
                if (loopA >= 0 && loopB > loopA && pos >= loopB) {
                    p.seekTo(loopA)
                }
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

    private fun pillBg(bgHex: String, radiusDp: Int = 18, strokeHex: String? = "#2D2A42"): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeChip(title: String, accentHex: String = "#FFFFFF", onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = title
            textSize = 12.5f
            setTextColor(Color.parseColor(accentHex))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#171622", 14, "#2D2A42")
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener {
                if (!isTouchLocked) onClick()
            }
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
        val foundIdx = speeds.indexOfFirst { kotlin.math.abs(it - defaultSpeed) < 0.01f }
        if (foundIdx >= 0) speedIndex = foundIdx

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#08080D"))
        }

        playerView = PlayerView(this).apply {
            setShowSubtitleButton(false)
            useController = true
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        // Floating HUD indicator (Brightness / Volume / Seek / Status)
        hudBadge = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#FFC247"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#D912111B", 16, "#383452")
            setPadding(dp(18), dp(10), dp(18), dp(10))
            visibility = View.GONE
        }
        root.addView(hudBadge, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Unlock button shown when Touch Lock is active
        unlockPill = TextView(this).apply {
            text = "🔒  Tap to Unlock"
            textSize = 13f
            setTextColor(Color.parseColor("#08080D"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillBg("#FFC247", 16, null)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
            setOnClickListener { toggleTouchLock(false) }
        }
        root.addView(
            unlockPill,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(24)
            }
        )

        // Clean Pro Action Dock above bottom edge
        controlDock = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        val dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun addGap(v: View) {
            dockRow.addView(v, LinearLayout.LayoutParams(-2, -2).apply {
                rightMargin = dp(8)
            })
        }

        addGap(makeChip("🔒 Lock", "#FFC247") { toggleTouchLock(true) })
        addGap(makeChip("🎧 Audio / Sub", "#A78BFA") { showAudioSubtitleDialog() })
        addGap(makeChip("⧉ PiP", "#6EE7B7") { enterPiP() })
        addGap(makeChip("⚡ ${speeds[speedIndex]}x") { cycleSpeed() })
        addGap(makeChip("🔁 A-B") { toggleAbLoop() })
        addGap(makeChip("⛶ Fit/Zoom") { cycleResize() })
        addGap(makeChip("🔄 Rotate") { toggleOrientation() })
        addGap(makeChip("📷 Snap") { takeSnapshot() })
        addGap(makeChip("⏱ Sleep") { openSleepDialog() })
        addGap(makeChip("⏩ +${seekStepMs / 1000}s") { seekRelative(seekStepMs) })

        controlDock.addView(dockRow)
        root.addView(
            controlDock,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(48)
            }
        )

        setContentView(root)

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (!isTouchLocked) {
                controlDock.visibility = vis
            }
        })

        initPlayer()
        setupGestures()
        ui.postDelayed(tickerRunnable, 400L)
    }

    private fun initPlayer() {
        releasePlayer()
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.setPlaybackSpeed(speeds[speedIndex])

        val mediaItem = buildMediaItem(videoUri!!, subtitleUri)
        exo.setMediaItem(mediaItem)

        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val savedPos = prefs.getLong("pos_$uriKey", 0L)
        if (savedPos > 1500L) {
            exo.seekTo(savedPos)
            showHud("RESUMED ${formatMs(savedPos)}")
        }

        exo.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                // Keep UI reactive when audio/subtitle tracks change
            }
        })

        exo.prepare()
        exo.playWhenReady = true
    }

    private fun buildMediaItem(vUri: Uri, subUri: Uri?): MediaItem {
        val builder = MediaItem.Builder().setUri(vUri)
        if (subUri != null) {
            val lower = (subUri.lastPathSegment ?: subUri.toString()).lowercase(Locale.ROOT)
            val mime = when {
                lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                lower.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                lower.endsWith(".ass") -> MimeTypes.APPLICATION_SSA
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
        val groups = exo.currentTracks.groups
        val items = ArrayList<Pair<String, () -> Unit>>()

        groups.forEachIndexed { gIdx, group ->
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val lang = fmt.language ?: "und"
                    val label = fmt.label ?: "Track ${tIdx + 1}"
                    val active = if (group.isTrackSelected(tIdx)) " ✓" else ""
                    items.add("🎧 Audio: $label ($lang)$active" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(
                                androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, tIdx)
                            )
                            .build()
                        showHud("AUDIO: $label")
                    })
                }
            } else if (group.type == C.TRACK_TYPE_TEXT) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val lang = fmt.language ?: "und"
                    val label = fmt.label ?: "Sub ${tIdx + 1}"
                    val active = if (group.isTrackSelected(tIdx)) " ✓" else ""
                    items.add("💬 Subtitle: $label ($lang)$active" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(
                                androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, tIdx)
                            )
                            .build()
                        showHud("SUBTITLE: $label")
                    })
                }
            }
        }

        items.add("🚫 Disable Subtitles" to {
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            showHud("SUBTITLES OFF")
        })

        items.add("📂 Load External Subtitle (.srt / .vtt / .ass)" to {
            pickExternalSubtitle()
        })

        AlertDialog.Builder(this)
            .setTitle("Audio & Subtitles")
            .setItems(items.map { it.first }.toTypedArray()) { _, which ->
                items[which].second.invoke()
            }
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
            try {
                contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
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
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(w, clampedH))
                .build()
            enterPictureInPictureMode(params)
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
            loopA < 0 -> {
                loopA = pos
                loopB = -1L
                showHud("LOOP START A: ${formatMs(pos)}")
            }
            loopB < 0 -> {
                if (pos <= loopA) {
                    loopA = pos
                    showHud("LOOP START A UPDATED: ${formatMs(pos)}")
                } else {
                    loopB = pos
                    showHud("A-B LOOP ACTIVE: ${formatMs(loopA)} - ${formatMs(loopB)}")
                }
            }
            else -> {
                loopA = -1L
                loopB = -1L
                showHud("A-B LOOP CLEARED")
            }
        }
    }

    private fun cycleResize() {
        resizeIndex = (resizeIndex + 1) % resizeModes.size
        playerView.resizeMode = resizeModes[resizeIndex]
        val label = when (resizeIndex) {
            0 -> "FIT"
            1 -> "CROP / ZOOM"
            else -> "STRETCH"
        }
        showHud("ASPECT: $label")
    }

    private fun toggleOrientation() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun seekRelative(deltaMs: Long) {
        val p = player ?: return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, p.duration.coerceAtLeast(0L))
        p.seekTo(target)
        val sign = if (deltaMs >= 0) "+" else "-"
        showHud("$sign${kotlin.math.abs(deltaMs) / 1000}s  (${formatMs(target)})")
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
                if (bmp == null) {
                    ui.post { showHud("SNAPSHOT FAILED") }
                    return@Thread
                }
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "MXTcPlayer"
                )
                dir.mkdirs()
                val outFile = File(dir, "mxtc_${System.currentTimeMillis()}.jpg")
                FileOutputStream(outFile).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                ui.post { showHud("SAVED: ${outFile.name}") }
            } catch (_: Exception) {
                ui.post { showHud("SNAPSHOT ERROR") }
            }
        }.start()
    }

    private fun openSleepDialog() {
        if (sleepAtMs > 0L) {
            sleepAtMs = 0L
            showHud("SLEEP TIMER OFF")
            return
        }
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
   


    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", mins, secs)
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
                if (isTouchLocked) {
                    unlockPill.visibility = View.VISIBLE
                    return true
                }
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
                    player?.let { p ->
                        if (p.isPlaying) { p.pause(); showHud("PAUSED") } else { p.play(); showHud("PLAYING") }
                    }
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

    private fun saveProgress() {
        val p = player ?: return
        val cur = p.currentPosition
        val dur = p.duration
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE).edit()
        if (dur > 0L && cur > dur - 3000L) {
            prefs.remove("pos_$uriKey")
        } else if (cur > 1000L) {
            prefs.putLong("pos_$uriKey", cur)
        }
        prefs.apply()
    }

    private fun releasePlayer() {
        saveProgress()
        player?.release()
        player = null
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
        ui.removeCallbacks(hideHudRunnable)
        activeDialog?.dismiss()
        releasePlayer()
        super.onDestroy()
    }
}
