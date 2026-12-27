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
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f)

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
            val q = player
            if (q != null && q.duration > 0 && ::progressSeekBar.isInitialized && !progressSeekBar.isPressed) {
                progressSeekBar.progress = (q.currentPosition * 1000L / q.duration).toInt()
                timeLabel.text = formatMs(q.currentPosition)
                durationLabel.text = formatMs(q.duration)
                playBtn.setImageResource(if (q.isPlaying) R.drawable.pl_pause else R.drawable.pl_play)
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
        val keepScreenOn = getSharedPreferences("mxtc_player", MODE_PRIVATE)
            .getBoolean("keep_screen_on", true)
        if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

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
            useController = false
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
        root.addView(controlDock, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        
        initPlayer()
        setupGestures()
        restartHideTimer()
        ui.postDelayed(tickerRunnable, 400L)
        if (intent.getBooleanExtra("scenes", false)) showBestScenes(this, videoUri!!) { player }
    }

    private data class Vid(val uri: Uri, val name: String, val folder: String)
    private data class Ep(val show: String, val key: String, val season: Int, val ep: Int)
    private lateinit var playBtn: android.widget.ImageView
    private lateinit var durationLabel: TextView

    private val epPatterns = listOf(
        Regex("""(?i)^(.*?)(?<![a-z])s(\d{1,2})[ ._-]*e(\d{1,3})"""),
        Regex("""(?i)^(.*?)(?<!\d)(\d{1,2})x(\d{2})(?!\d)"""),
        Regex("""(?i)^(.*?)(?:season[ ._-]*(\d{1,2})[ ._-]*)?(?<![a-z])(?:episode|ep|e)[ ._-]*(\d{1,3})(?!\d)""")
    )

    private val library: List<Vid> by lazy {
        val out = ArrayList<Vid>()
        try {
            val base = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val cols = arrayOf("_id", "_display_name", "bucket_display_name")
            contentResolver.query(base, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) out.add(Vid(android.content.ContentUris.withAppendedId(base, c.getLong(0)),
                    c.getString(1) ?: "", c.getString(2) ?: ""))
            }
        } catch (_: Exception) {
        }
        out
    }

    private fun currentVid(): Vid {
        library.firstOrNull { it.uri == videoUri }?.let { return it }
        var name = videoUri?.lastPathSegment ?: "Video"
        try {
            contentResolver.query(videoUri!!, arrayOf("_display_name"), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
        } catch (_: Exception) {
        }
        return library.firstOrNull { it.name == name } ?: Vid(videoUri!!, name, "")
    }

    private fun parseEp(v: Vid): Ep? {
        for (r in epPatterns) {
            val m = r.find(v.name) ?: continue
            val show = m.groupValues[1].replace(Regex("[._]+"), " ").trim(' ', '-', '[', '(')
            val key = show.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.ifEmpty { "folder:" + v.folder }
            return Ep(show.ifEmpty { v.folder }, key, m.groupValues[2].toIntOrNull() ?: 1, m.groupValues[3].toInt())
        }
        return null
    }

    private fun playlist(): List<Vid> {
        val cur = currentVid()
        val hidden = getSharedPreferences("mxtc_player", MODE_PRIVATE)
            .getStringSet("private_videos", emptySet()) ?: emptySet()
        val curHidden = cur.uri.toString() in hidden
        val library = library.filter { (it.uri.toString() in hidden) == curHidden }
        val ep = parseEp(cur) ?: return library.filter { it.folder == cur.folder }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
        return library.mapNotNull { v -> parseEp(v)?.takeIf { it.key == ep.key }?.let { v to it } }
            .sortedWith(compareBy({ it.second.season }, { it.second.ep }))
            .map { it.first }
    }

    private fun playUri(u: Uri) {
        releasePlayer()
        videoUri = u
        uriKey = u.toString()
        subtitleUri = null
        initPlayer()
        layoutDock()
    }

    private fun playStep(step: Int) {
        val list = playlist()
        val cur = currentVid().uri
        val i = list.indexOfFirst { it.uri == cur }
        val next = if (i < 0) null else list.getOrNull(i + step)
        if (next == null) showHud("NO MORE VIDEOS") else playUri(next.uri)
    }

    private fun showSeries() {
        val cur = currentVid()
        if (parseEp(cur) == null) {
            showHud("NOT A SERIES")
            return
        }
        val list = playlist()
        val names = list.map { v ->
            val e = parseEp(v)!!
            "${e.show}\nSeason ${e.season} • Episode ${e.ep}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Series")
            .setSingleChoiceItems(names, list.indexOfFirst { it.uri == cur.uri }) { d, i ->
                d.dismiss()
                if (list[i].uri != cur.uri) playUri(list[i].uri)
            }
            .setNegativeButton("Close", null).show()
    }

    private fun showQuality() {
        val p = player ?: return
        val items = ArrayList<Pair<String, androidx.media3.common.TrackSelectionOverride>>()
        p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.forEach { g ->
            for (i in 0 until g.length) if (g.isTrackSupported(i)) {
                val f = g.getTrackFormat(i)
                items.add("${f.width} × ${f.height}" to androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i))
            }
        }
        if (items.size <= 1) {
            val size = p.videoSize
            AlertDialog.Builder(this).setTitle("Quality")
                .setMessage("Original: ${size.width} × ${size.height}\nIs file me ek hi quality hai.")
                .setPositiveButton("OK", null).show()
            return
        }
        val names = (listOf("Auto") + items.map { it.first }).toTypedArray()
        AlertDialog.Builder(this).setTitle("Quality").setItems(names) { _, i ->
            val b = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            if (i > 0) b.setOverrideForType(items[i - 1].second)
            p.trackSelectionParameters = b.build()
        }.show()
    }

    private fun icon(res: Int, desc: String, pad: Int, action: () -> Unit) =
        android.widget.ImageView(this).apply {
            setImageResource(res)
            contentDescription = desc
            setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
            setOnClickListener {
                if (!isTouchLocked) {
                    restartHideTimer()
                    action()
                }
            }
        }

    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
    }

    private fun layoutDock() {
        controlDock.removeAllViews()
        controlDock.orientation = LinearLayout.VERTICAL
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val side = dp(if (wide) 36 else 8)
        controlDock.setPadding(side, dp(if (wide) 12 else 40), side, dp(if (wide) 12 else 28))
        controlDock.setBackgroundColor(Color.parseColor("#66000000"))

        val cur = currentVid()
        val ep = parseEp(cur)
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(icon(R.drawable.pl_back, "Back", 10) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(ep?.show ?: cur.name.substringBeforeLast('.'), 15f).apply { setSingleLine() })
        if (ep != null) names.addView(label("Episode ${ep.ep}  Season ${ep.season}", 12f).apply { alpha = 0.7f })
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon(R.drawable.pl_pip, "PiP", 12) { enterPiP() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        controlDock.addView(top)

        controlDock.addView(android.widget.Space(this), LinearLayout.LayoutParams(1, 0, 1f))
        val mid = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun midLp() = LinearLayout.LayoutParams(dp(76), dp(76)).apply { setMargins(dp(14), 0, dp(14), 0) }
        mid.addView(icon(R.drawable.pl_prev, "Previous", 14) { playStep(-1) }, midLp())
        playBtn = icon(R.drawable.pl_pause, "Play or pause", 10) {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        mid.addView(playBtn, midLp())
        mid.addView(icon(R.drawable.pl_next, "Next", 14) { playStep(1) }, midLp())
        controlDock.addView(mid)
        controlDock.addView(android.widget.Space(this), LinearLayout.LayoutParams(1, 0, 1f))

        val seekRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        timeLabel = label("0:00", 12f)
        durationLabel = label("0:00", 12f)
        progressSeekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E5094C"))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E5094C"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(v: SeekBar?, value: Int, fromUser: Boolean) {
                    val d = player?.duration ?: 0L
                    if (fromUser && !isTouchLocked && d > 0) player?.seekTo(d * value / 1000L)
                }
                override fun onStartTrackingTouch(v: SeekBar?) { ui.removeCallbacks(hideControls) }
                override fun onStopTrackingTouch(v: SeekBar?) { restartHideTimer() }
            })
        }
        seekRow.addView(timeLabel)
        seekRow.addView(progressSeekBar, LinearLayout.LayoutParams(0, dp(36), 1f))
        seekRow.addView(durationLabel)
        seekRow.addView(TextView(this).apply {
            text = "▭ Ratio"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E8C47A"))
            background = pillBg("#201B12", 12, "#8A7040")
            contentDescription = "Change video aspect ratio"
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minHeight = dp(44)
            setOnClickListener {
                if (!isTouchLocked) {
                    restartHideTimer()
                    showAspectOptions()
                }
            }
        }, LinearLayout.LayoutParams(-2, dp(44)).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        seekRow.addView(icon(R.drawable.pl_full, "Rotate", 10) { toggleOrientation() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        controlDock.addView(seekRow)

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun action(res: Int, title: String, run: () -> Unit) {
            val d = getDrawable(res)!!
            d.setBounds(0, 0, dp(20), dp(20))
            row.addView(label(title, if (wide) 13f else 10.5f).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                compoundDrawablePadding = dp(4)
                if (wide) setCompoundDrawables(d, null, null, null) else setCompoundDrawables(null, d, null, null)
                setPadding(dp(if (wide) 10 else 2), dp(8), dp(if (wide) 10 else 2), dp(8))
                setOnClickListener {
                    if (!isTouchLocked) {
                        restartHideTimer()
                        run()
                    }
                }
            }, if (wide) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        }
        action(R.drawable.pl_lock, "Lock") { toggleTouchLock(true) }
        action(R.drawable.pl_more, "More") { showMoreMenu() }
        action(R.drawable.pl_series, "Series") { showSeries() }
        action(android.R.drawable.ic_menu_slideshow, "Scenes") { showBestScenes(this, videoUri!!) { player } }
        action(R.drawable.pl_quality, "Quality") { showQuality() }
        action(R.drawable.pl_subs, "Audio & Subtitles") { showAudioSubtitleDialog() }
        controlDock.addView(row)
    }

    private fun showMoreMenu() {
        val names = chips.map { it.text.toString() } +
            listOf("⏪ -${seekStepMs / 1000}s", "☆ Bookmark", "▭ Aspect Ratio")
        AlertDialog.Builder(this)
            .setTitle("More")
            .setItems(names.toTypedArray()) { _, i ->
                when (i - chips.size) {
                    0 -> seekRelative(-seekStepMs)
                    1 -> {
                        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
                        val key = "bookmark_$uriKey"
                        val saved = !prefs.getBoolean(key, false)
                        prefs.edit().putBoolean(key, saved).apply()
                        itBookmarkUpdate(saved)
                    }
                    2 -> showAspectOptions()
                    else -> chips.getOrNull(i)?.performClick()
                }
            }
            .setNegativeButton("Close", null)
            .show()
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
        val decoderFallback = getSharedPreferences("mxtc_player", MODE_PRIVATE)
            .getBoolean("decoder_fallback", true)
        val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setEnableDecoderFallback(decoderFallback)
        val exo = ExoPlayer.Builder(this).setRenderersFactory(renderersFactory).build()
        player = exo
        playerView.player = exo
        exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = updateAutoPip(isPlaying)
        })
        applyBoost(exo.audioSessionId)
        exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = applyBoost(audioSessionId)
        })
        val lang = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val audioLang = lang.getString("audio_lang", null)
        val subLang = lang.getString("sub_lang", null)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(audioLang)
            .setPreferredTextLanguage(subLang).build()
        applySpeed(exo, speeds[speedIndex])
        exo.setMediaItem(buildMediaItem(videoUri!!, subtitleUri))
        applySubtitleStyle()
        exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                val on = getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("mute_bad_words", false)
                val bad = on && cueGroup.cues.any { hasBadWord(it.text?.toString() ?: "") }
                subMute = bad
                applyMute(exo)
            }
        })

        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val savedPos = prefs.getLong("pos_$uriKey", 0L)
        val mode = if (resumedKey == uriKey) 0 else prefs.getInt("resume_mode", 0)
        resumedKey = uriKey
        val askResume = savedPos > 1500L && mode == 1
        if (savedPos > 1500L && mode != 2) exo.seekTo(savedPos)
        if (savedPos > 1500L && mode == 0) showHud("RESUMED ${formatMs(savedPos)}")
        if (askResume) android.app.AlertDialog.Builder(this)
            .setTitle("Resume from ${formatMs(savedPos)}?")
            .setPositiveButton("Resume") { _, _ -> player?.play() }
            .setNegativeButton("Start Over") { _, _ -> player?.seekTo(0L); player?.play() }
            .setOnCancelListener { player?.play() }
            .show()
        exo.prepare()
        exo.playWhenReady = !askResume
        startBlurWatch(exo)
        startSpeechMute(exo)
    }

    private var resumedKey: String? = null

    private val badWords = setOf(
        "fuck", "fucking", "fucker", "motherfucker", "shit", "bitch", "bastard", "asshole",
        "chutiya", "chutiye", "madarchod", "behenchod", "bhenchod", "bhosdike", "gandu", "harami",
        "चूतिया", "चूतिये", "मादरचोद", "बहनचोद", "भोसड़ीके", "गांडू", "हरामी"
    )

    private fun hasBadWord(text: String) =
        text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{M}]+")).any { it in badWords }

    private var blurCover: android.widget.ImageView? = null
    private var blurModel: org.tensorflow.lite.Interpreter? = null
    private val blurWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun startBlurWatch(exo: ExoPlayer) {
        val frame = playerView.overlayFrameLayout ?: return
        blurCover?.let { frame.removeView(it) }
        val cover = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
            setBackgroundColor(android.graphics.Color.BLACK)
            visibility = android.view.View.GONE
        }
        blurCover = cover
        frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        if (!getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("auto_blur", false)) return
        var holdUntil = 0L
        var busy = false
        ui.post(object : Runnable {
            override fun run() {
                if (player !== exo) return
                ui.postDelayed(this, 500L)
                val surface = playerView.videoSurfaceView as? android.view.SurfaceView ?: return
                if (busy || !exo.isPlaying || !surface.holder.surface.isValid) return
                busy = true
                val shot = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
                android.view.PixelCopy.request(surface, shot, { result ->
                    if (result != android.view.PixelCopy.SUCCESS) { busy = false }
                    else blurWorker.execute {
                        val bad = try { isExplicit(shot) } catch (_: Throwable) {
                            ui.post { showHud("BLUR MODEL ERROR") }
                            false
                        }
                        ui.post {
                            busy = false
                            if (player !== exo) return@post
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (bad) {
                                holdUntil = now + 2000L
                                cover.setImageBitmap(Bitmap.createScaledBitmap(shot, 12, 12, true))
                                cover.visibility = android.view.View.VISIBLE
                            } else if (now > holdUntil) cover.visibility = android.view.View.GONE
                        }
                    }
                }, ui)
            }
        })
    }

    private fun isExplicit(shot: Bitmap): Boolean {
        val model = blurModel ?: run {
            val bytes = assets.open("nsfw.tflite").use { it.readBytes() }
            val buf = java.nio.ByteBuffer.allocateDirect(bytes.size).order(java.nio.ByteOrder.nativeOrder())
            buf.put(bytes)
            buf.rewind()
            org.tensorflow.lite.Interpreter(buf).also { blurModel = it }
        }
        val pixels = IntArray(224 * 224)
        shot.getPixels(pixels, 0, 224, 0, 0, 224, 224)
        val input = java.nio.ByteBuffer.allocateDirect(224 * 224 * 3 * 4).order(java.nio.ByteOrder.nativeOrder())
        for (c in pixels) {
            input.putFloat((c shr 16 and 255) / 255f)
            input.putFloat((c shr 8 and 255) / 255f)
            input.putFloat((c and 255) / 255f)
        }
        input.rewind()
        val out = Array(1) { FloatArray(5) } // drawings, hentai, neutral, porn, sexy
        model.run(input, out)
        return out[0][1] + out[0][3] > 0.6f || out[0][4] > 0.85f
    }

    private var subMute = false
    private var speechMute = false

    private fun applyMute(exo: ExoPlayer) {
        exo.volume = if (subMute || speechMute) 0f else 1f
    }

    private fun startSpeechMute(exo: ExoPlayer) {
        subMute = false
        speechMute = false
        if (!getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("speech_mute", false)) return
        val muter = SpeechMuter(applicationContext, videoUri ?: return, exo.currentPosition, ::hasBadWord) {
            msg -> ui.post { if (player === exo) showHud(msg) }
        }
        muter.start()
        ui.post(object : Runnable {
            override fun run() {
                if (player !== exo) { muter.stopped = true; return }
                speechMute = muter.isBadAt(exo.currentPosition)
                applyMute(exo)
                ui.postDelayed(this, 100L)
            }
        })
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

    private var loud: android.media.audiofx.LoudnessEnhancer? = null
    private var night: android.media.audiofx.DynamicsProcessing? = null

    private fun releaseBoost() {
        loud?.release(); loud = null
        night?.release(); night = null
    }

    private fun applyBoost(session: Int) {
        releaseBoost()
        if (session == 0) return
        val p = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        try {
            val gain = p.getInt("audio_boost", 0)
            if (gain > 0) loud = android.media.audiofx.LoudnessEnhancer(session).apply { setTargetGain(gain); enabled = true }
            if (Build.VERSION.SDK_INT >= 28 && p.getBoolean("night_mode", false)) {
                val cfg = android.media.audiofx.DynamicsProcessing.Config.Builder(
                    android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2, false, 0, true, 1, false, 0, false).build()
                val fx = android.media.audiofx.DynamicsProcessing(0, session, cfg)
                val band = fx.getMbcBandByChannelIndex(0, 0)
                band.isEnabled = true
                band.cutoffFrequency = 20000f
                band.attackTime = 5f
                band.releaseTime = 100f
                band.ratio = 4f
                band.threshold = -30f
                band.kneeWidth = 6f
                band.noiseGateThreshold = -90f
                band.expanderRatio = 1f
                band.postGain = 8f
                fx.setMbcBandAllChannelsTo(0, band)
                fx.enabled = true
                night = fx
            }
        } catch (_: Exception) {
            showHud("AUDIO EFFECT NOT SUPPORTED")
        }
    }

    private fun applySubtitleStyle() {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val size = prefs.getFloat("subtitle_size", 22f)
        val foreground = prefs.getInt("subtitle_color", Color.WHITE)
        val background = prefs.getInt("subtitle_bg", Color.TRANSPARENT)
        val position = prefs.getFloat("subtitle_position", 0.08f)
        playerView.subtitleView?.apply {
            setStyle(CaptionStyleCompat(foreground, background, Color.TRANSPARENT,
                if (prefs.getBoolean("subtitle_outline", true)) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, Typeface.DEFAULT))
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
        controlDock.visibility = if (lock) View.GONE else View.VISIBLE
        unlockPill.visibility = if (lock) View.VISIBLE else View.GONE
        showHud(if (lock) "TOUCH LOCKED" else "TOUCH UNLOCKED")
        if (!lock) restartHideTimer()
    }

    private fun toggleControls() {
        if (controlDock.visibility == View.VISIBLE) controlDock.visibility = View.GONE
        else {
            controlDock.visibility = View.VISIBLE
            restartHideTimer()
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