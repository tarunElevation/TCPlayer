package com.tarunchauhan.tcplayer

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.widget.*
import androidx.media3.ui.AspectRatioFrameLayout
import android.view.*

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private var position = 0L
    private var fast = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = PlayerView(this)
        view.setShowSubtitleButton(true)
        val bar = LinearLayout(this)
        fun button(name: String, action: () -> Unit) = bar.addView(TextView(this).apply {
            text = name; textSize = 16f; setTextColor(Color.WHITE); setPadding(40, 40, 40, 40)
            setOnClickListener { action() }
        })
        val modes = intArrayOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL)
        var mode = 0
        button("Fit / Crop / Stretch") { mode = (mode + 1) % 3; view.resizeMode = modes[mode] }
        button("Rotate") {
            requestedOrientation = if (resources.configuration.orientation == 2)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { bar.visibility = it })
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        setContentView(root)
        position = getPreferences(MODE_PRIVATE).getLong(intent.data.toString(), 0L)
        gestures()
    }

    private fun gestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        var volume = 0f
        var light = 0.5f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { view.performClick(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (e.x > view.width / 3 && e.x < view.width * 2 / 3) {
                    player?.let { if (it.isPlaying) it.pause() else it.play() }
                    return true
                }
                val step = if (e.x > view.width / 2) 10000 else -10000
                player?.let { it.seekTo(maxOf(0L, it.currentPosition + step)) }
                return true
            }
            override fun onLongPress(e: MotionEvent) { fast = true; player?.setPlaybackSpeed(2f) }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                val change = dy / view.height
                if (b.x > view.width / 2) {
                    volume = (volume + change * max).coerceIn(0f, max.toFloat())
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume.toInt(), AudioManager.FLAG_SHOW_UI)
                } else {
                    light = (light + change).coerceIn(0.01f, 1f)
                    window.attributes = window.attributes.apply { screenBrightness = light }
                }
                return true
            }
        })
        view.setOnTouchListener { _, e ->
            if (fast && (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL)) {
                fast = false; player?.setPlaybackSpeed(1f)
            }
            detector.onTouchEvent(e)
        }
    }

    override fun onStart() {
        super.onStart()
        val uri = intent.data ?: return finish()
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers).build().also {
            view.player = it
            it.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(this@PlayerActivity, "Ye video is phone par play nahi ho pa raha", Toast.LENGTH_LONG).show()
                }
            })
            it.setMediaItem(MediaItem.fromUri(uri), position)
            it.prepare()
            it.play()
        }
    }

    override fun onStop() {
        player?.let {
            position = if (it.playbackState == Player.STATE_ENDED) 0L else it.currentPosition
            getPreferences(MODE_PRIVATE).edit().putLong(intent.data.toString(), position).apply()
            it.release()
        }
        player = null
        super.onStop()
    }
}
