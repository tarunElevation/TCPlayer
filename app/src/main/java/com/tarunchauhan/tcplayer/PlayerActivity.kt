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
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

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

        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#08080D")) }
        playerView = PlayerView(this).apply {
            setShowSubtitleButton(false)
            useController = true
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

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
        root.addView(unlockPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(24)
        })

        controlDock = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        val dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addGap(v: View) {
            dockRow.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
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
        root.addView(controlDock, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(48)
        })

        setContentView(root)
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (!isTouchLocked) controlDock.visibility = vis
        })

        initPlayer()
        setupGestures()
        ui.postDelayed(tickerRunnable, 400L)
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
