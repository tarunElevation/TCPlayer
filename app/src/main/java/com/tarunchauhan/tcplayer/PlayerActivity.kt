package com.tarunchauhan.tcplayer

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import android.view.*
import android.widget.Toast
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

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = PlayerView(this)
        view.setShowSubtitleButton(true)
        setContentView(view)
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
                val step = if (e.x > view.width / 2) 10000 else -10000
                player?.let { it.seekTo(maxOf(0L, it.currentPosition + step)) }
                return true
            }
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
        view.setOnTouchListener { _, e -> detector.onTouchEvent(e) }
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
