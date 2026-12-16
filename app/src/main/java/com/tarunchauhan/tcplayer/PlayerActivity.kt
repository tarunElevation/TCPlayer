package com.tarunchauhan.tcplayer

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var root: FrameLayout
    private var position = 0L
    private var fast = false
    private var uriKey = ""
    private val ui = Handler(Looper.getMainLooper())

    // Advanced state
    private var seekStep = 10000L           // double-tap seek: 10s or 20s
    private var speedIdx = 2                // 0.25x..4x
    private val speeds = floatArrayOf(0.25f, 0.5f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
    private var loopA = -1L
    private var loopB = -1L
    private var resizeMode = 0
    private val modes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL)
    private var videoUri: Uri? = null
    private var subtitleUri: Uri? = null
    private var sleepAt = 0L
    private var toastOverlay: TextView? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoUri = intent.data ?: intent.getStringExtra("path")?.let { Uri.parse(it) }
        uriKey = (videoUri ?: Uri.EMPTY).toString()
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        seekStep = prefs.getLong("seek_step_$uriKey", prefs.getLong("seek_step", 10000L))

        view = PlayerView(this)
        view.setShowSubtitleButton(true)
        root = FrameLayout(this)
        root.setBackgroundColor(0xFF0A0A0F.toInt())
        root.addView(view, FrameLayout.LayoutParams(-1, -1))

        // Bottom control bar (bold English, premium dark)
        val scroll = HorizontalScrollView(this)
        scroll.setHorizontalScrollBarEnabled(false)
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(12, 8, 12, 8)
        bar.setBackgroundColor(0xCC0A0A0F.toInt())
        fun chip(label: String, big: Boolean = false, action: () -> Unit) {
            val t = TextView(this)
            t.text = label
            t.textSize = if (big) 15f else 13f
            t.setTextColor(Color.WHITE)
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            t.setPadding(22, 14, 22, 14)
            t.setBackgroundResource(android.R.drawable.dialog_holo_light_frame)
            t.setOnClickListener { action() }
            bar.addView(t)
        }
        chip("SPEED", true) { cycleSpeed() }
        chip("A-B LOOP", true) { abLoop() }
        chip("FIT/CROP/STRETCH") { resizeMode = (resizeMode + 1) % 3; view.resizeMode = modes[resizeMode]; flash(modeName()) }
        chip("ROTATE") {
            requestedOrientation = if (resources.configuration.orientation == 2)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        chip("SEEK ${seekStep / 1000}s") { seekStep = if (seekStep == 10000L) 20000L else 10000L;
            getSharedPreferences("mxtc_player", MODE_PRIVATE).edit().putLong("seek_step_$uriKey", seekStep).apply()
        chip("SUBTITLE") { pickSubtitle() }
        chip("SNAPSHOT") { snapshot() }
        chip("SLEEP") { sleepTimer() }
        chip("+${seekStep / 1000}s") { player?.seekTo((player?.currentPosition ?: 0L) + seekStep) }
        scroll.addView(bar)
        root.addView(scroll, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        // Gesture hint overlay
        toastOverlay = TextView(this)
        toastOverlay!!.textSize = 20f
        toastOverlay!!.setTextColor(Color.WHITE)
        toastOverlay!!.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        toastOverlay!!.gravity = Gravity.CENTER
        toastOverlay!!.setBackgroundColor(0x99000000.toInt())
        toastOverlay!!.visibility = ViewGroup.GONE
        root.addView(toastOverlay, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        setContentView(root)
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { scroll.visibility = it })
        gestures()
    }

    private fun modeName(): String = when (resizeMode) {
        0 -> "RESIZE: FIT"; 1 -> "RESIZE: CROP (ZOOM)"; else -> "RESIZE: STRETCH"
    }

    private fun flash(msg: String) {
        ui.post {
            toastOverlay?.text = msg
            toastOverlay?.visibility = ViewGroup.VISIBLE
            ui.removeCallbacks(hideFlash)
            ui.postDelayed(hideFlash, 900)
        }
    }
    private val hideFlash = Runnable { toastOverlay?.visibility = ViewGroup.GONE }

    private fun cycleSpeed() {
        speedIdx = (speedIdx + 1) % speeds.size
        player?.setPlaybackSpeed(speeds[speedIdx])
        flash("SPEED: ${speeds[speedIdx]}x")
    }

    private fun abLoop() {
        val p = player?.currentPosition ?: 0L
        when {
            loopA < 0 -> { loopA = p; loopB = -1L; flash("LOOP A SET: ${fmt(p)}") }
            loopB < 0 -> { loopB = p; flash("LOOP A-B: ${fmt(loopA)} - ${fmt(loopB)}") }
            else -> { loopA = -1L; loopB = -1L; flash("A-B LOOP OFF") }
        }
    }

    private fun fmt(ms: Long): String = String.format(Locale.US, "%d:%02d", ms / 60000, (ms / 1000) % 60)

    private fun sleepTimer() {
        if (sleepAt > 0) { sleepAt = 0; flash("SLEEP TIMER OFF"); return }
        val opts = longArrayOf(15, 30, 60)
        val names = arrayOf("15 MIN", "30 MIN", "60 MIN")
        val lay = LinearLayout(this)
        lay.orientation = LinearLayout.VERTICAL
        lay.setBackgroundColor(0xFF17171F.toInt())
        lay.setPadding(24, 24, 24, 24)
        val title = TextView(this)
        title.text = "SLEEP TIMER"
        title.textSize = 17f
        title.setTextColor(0xFFFFC247.toInt())
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        lay.addView(title)
        names.forEachIndexed { i, n ->
            val b = TextView(this)
            b.text = n
            b.textSize = 15f
            b.setTextColor(Color.WHITE)
            b.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            b.setPadding(0, 30, 0, 30)
            b.setOnClickListener { sleepAt = System.currentTimeMillis() + opts[i] * 60000L; flash("SLEEP IN ${opts[i]} MIN"); dlg?.dismiss() }
            lay.addView(b)
        }
        dlg = android.app.AlertDialog.Builder(this).setView(lay).create()
        dlg?.show()
        dlg?.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
    private var dlg: android.app.AlertDialog? = null

    private fun pickSubtitle() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            startActivityForResult(i, 7)
        } catch (e: Exception) { Toast.makeText(this, "No file picker found", Toast.LENGTH_SHORT).show() }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7 && res == RESULT_OK && data?.data != null) {
            subtitleUri = data.data!!
            contentResolver.takePersistableUriPermission(subtitleUri!!, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            loadIntoPlayer()
            flash("SUBTITLE ADDED")
        }
    }

    private fun snapshot() {
        val p = player ?: return
        thread {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, videoUri!!)
                val bmp = r.getFrameAtTime(p.currentPosition * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                r.release()
                if (bmp == null) { ui.post { flash("SNAPSHOT FAILED") }; return@thread }
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MXTcPlayer")
                dir.mkdirs()
                val f = File(dir, "snap_" + System.currentTimeMillis() + ".jpg")
                FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
                ui.post { flash("SAVED: ${f.name}") }
            } catch (e: Exception) {
                ui.post { flash("SNAPSHOT FAILED: ${e.message}") }
            }
        }
    }
    private fun thread(body: () -> Unit) = kotlin.concurrent.thread(block = body)

    private fun gestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        var volume = 0f
        var light = 0.5f
        val detector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { view.performClick(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (e.x > view.width / 3 && e.x < view.width * 2 / 3) {
                    player?.let { if (it.isPlaying) it.pause() else it.play() }
                    flash(if (it.isPlaying) "PLAY" else "PAUSE")
                    return true
                }
                val step = if (e.x > view.width / 2) seekStep else -seekStep
                player?.let {
                    it.seekTo(maxOf(0L, it.currentPosition + step))
                    flash("${if (step > 0) "+" else "-"}${seekStep / 1000}s  (${fmt(it.currentPosition)})")
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) { fast = true; player?.setPlaybackSpeed(2f); flash("2x SPEED") }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                val change = dy / view.height
                if (b.x > view.width / 2) {
                    volume = (volume + change * max).coerceIn(0f, max.toFloat())
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume.toInt(), 0)
                    flash("VOLUME: ${(volume / max * 100).toInt()}%")
                } else {
                    light = (light + change).coerceIn(0.01f, 1f)
                    window.attributes = window.attributes.apply { screenBrightness = light }
                    flash("BRIGHTNESS: ${(light * 100).toInt()}%")
                }
                return true
            }
        })
        view.setOnTouchListener { _, e ->
            if (fast && (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL)) {
                fast = false; player?.setPlaybackSpeed(speeds[speedIdx]); ui.post { hideFlash.run() }
            }
            detector.onTouchEvent(e)
        }
    }

    private fun loadIntoPlayer() {
        val u = videoUri ?: return
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        position = prefs.getLong(uriKey, 0L)
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true).setEnableMediaCodecVideoPassthrough(true)
        player?.release()
        player = ExoPlayer.Builder(this, renderers).build().also {
            view.player = it
            it.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(this@PlayerActivity, "This video cannot be played on this phone", Toast.LENGTH_LONG).show()
                }
            })
            val b = MediaItem.Builder().setUri(u)
            subtitleUri?.let { su ->
                b.setSubtitleConfigurations(listOf(
                    MediaItem.SubtitleConfiguration.Builder(su)
                        .setMimeType(if (su.toString().contains(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                        .setLabel("Subtitle").setSelectionFlags(4).build()))
            }
            it.setMediaItem(b.build(), position)
            it.prepare()
            it.play()
        }
    }

    override fun onStart() {
        super.onStart()
        if (videoUri == null) { finish(); return }
        loadIntoPlayer()
        ui.post(object : Runnable {
            override fun run() {
                val p = player
                if (p != null) {
                    if (sleepAt in 1 until System.currentTimeMillis()) { finish(); return }
                    if (loopA >= 0 && loopB > loopA && p.currentPosition >= loopB) p.seekTo(loopA)
                }
                ui.postDelayed(this, 500)
            }
        })
    }

    override fun onStop() {
        player?.let {
            position = if (it.playbackState == Player.STATE_ENDED) 0L else it.currentPosition
            getSharedPreferences("mxtc_player", MODE_PRIVATE).edit().putLong(uriKey, position).apply()
            it.release()
        }
        player = null
        ui.removeCallbacksAndMessages(null)
        super.onStop()
    }
}
