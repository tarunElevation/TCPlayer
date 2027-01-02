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
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.common.model.DownloadConditions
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
    private var dubber: Dubber? = null
    private var subMaker: SubMaker? = null
    private var uriKey: String = ""
    private var isTouchLocked = false
    private var isFastHolding = false

    private var seekStepMs = 10000L
    private var speedIndex = 3
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f)

    private var loopA = -1L
    private var loopB = -1L
    private var resizeIndex = 0
    private var aspectModeIndex = 0
    private val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )

    private var zoomScale = 1.0f
    private var sleepAtMs = 0L
    private var activeDialog: AlertDialog? = null
    private var moreToolsPanel: View? = null
    private var moreToolsOpen = false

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
        chips.add(makeChip("✂ Edit", "#E8C47A") { openVideoEditor() })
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
        val videoGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val tracks = ArrayList<Triple<String, androidx.media3.common.TrackSelectionOverride, Boolean>>()
        videoGroups.forEach { group ->
            for (i in 0 until group.length) if (group.isTrackSupported(i)) {
                val format = group.getTrackFormat(i)
                val resolution = if (format.width > 0 && format.height > 0)
                    "${format.width} × ${format.height}" else "Unknown resolution"
                tracks.add(Triple(resolution,
                    androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, i),
                    group.isTrackSelected(i)))
            }
        }
        val hasManualVideoOverride = p.trackSelectionParameters.overrides.keys.any { selectedGroup ->
            videoGroups.any { it.mediaTrackGroup == selectedGroup }
        }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (tracks.size > 1) {
            actions.add("AUTO  ${if (!hasManualVideoOverride) "✓" else ""}" to {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
            })
        }
        tracks.forEach { (resolution, override, selected) ->
            val label = if (tracks.size == 1) "ORIGINAL  •  $resolution" else resolution
            actions.add("$label  ${if (selected || tracks.size == 1) "✓" else ""}" to {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    .setOverrideForType(override).build()
            })
        }
        if (tracks.isEmpty()) {
            val size = p.videoSize
            actions.clear()
            actions.add("ORIGINAL  •  ${size.width} × ${size.height}  ✓" to {})
        }
        showAmoledOptions("VIDEO QUALITY", actions)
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

    private fun makeAmoledButton(title: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = title
            textSize = 12f
            maxLines = 2
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E8F4F1"))
            background = pillBg("#080B0E", 13, "#245B57")
            setPadding(dp(8), dp(12), dp(8), dp(12))
            minHeight = dp(48)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (!isTouchLocked) {
                    restartHideTimer()
                    onClick()
                }
            }
        }

    private fun showAmoledOptions(title: String, options: List<Pair<String, () -> Unit>>) {
        var dialog: AlertDialog? = null
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        options.forEach { (label, action) ->
            val button = makeAmoledButton(label) {
                dialog?.dismiss()
                action()
            }
            panel.addView(button, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            })
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        val builtDialog = AlertDialog.Builder(this).setTitle(title).setView(scroll)
            .setNegativeButton("CLOSE", null).create()
        dialog = builtDialog
        builtDialog.show()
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
        fun midLp(size: Int) = LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(12), 0, dp(12), 0) }
        mid.addView(makeAmoledButton("−10s") { seekRelative(-10000L) }, midLp(54))
        playBtn = icon(R.drawable.pl_pause, "Play or pause", 10) {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        mid.addView(playBtn, midLp(68))
        mid.addView(makeAmoledButton("+10s") { seekRelative(10000L) }, midLp(54))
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
            text = "▭"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E8C47A"))
            background = pillBg("#201B12", 12, "#8A7040")
            contentDescription = "Cycle video aspect ratio"
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = dp(44)
            minHeight = dp(44)
            setOnClickListener {
                if (!isTouchLocked) {
                    cycleAspectRatio()
                    restartHideTimer()
                }
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        seekRow.addView(icon(R.drawable.pl_full, "Rotate", 10) { toggleOrientation() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        controlDock.addView(seekRow)

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun action(res: Int, title: String, run: () -> Unit) {
            val d = getDrawable(res)!!
            d.setBounds(0, 0, dp(18), dp(18))
            val button = makeAmoledButton(title.uppercase(Locale.ROOT)) { run() }.apply {
                textSize = if (wide) 12f else 9.5f
                compoundDrawablePadding = dp(4)
                if (wide) setCompoundDrawables(d, null, null, null) else setCompoundDrawables(null, d, null, null)
                setPadding(dp(if (wide) 8 else 3), dp(8), dp(if (wide) 8 else 3), dp(8))
            }
            row.addView(button, if (wide)
                LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) }
            else LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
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
        if (moreToolsOpen) return
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val panel = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20A0D12"))
                cornerRadii = floatArrayOf(dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat())
                setStroke(dp(1), Color.parseColor("#3AFFFFFF"))
            }
            elevation = dp(24).toFloat()
            alpha = 0f
            isClickable = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "More Tools"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        val close = TextView(this).apply {
            text = "×"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillBg("#252B32", 18, "#53616C")
            contentDescription = "Close More Tools"
            isClickable = true
            setOnClickListener { closeMoreTools() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        content.addView(header)

        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val groups = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun section(title: String, tools: List<Triple<String, String, () -> Unit>>) {
            groups.addView(TextView(this).apply {
                text = title.uppercase(Locale.ROOT)
                textSize = 10.5f
                letterSpacing = 0.12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#9AA9B2"))
                setPadding(dp(3), dp(14), 0, dp(7))
            })
            tools.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEach { (glyph, titleText, action) ->
                    val tile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = pillBg("#171D23", 16, "#34434C")
                        isClickable = true
                        isFocusable = true
                        setPadding(dp(6), dp(10), dp(6), dp(10))
                        setOnClickListener {
                            closeMoreTools()
                            action()
                        }
                        addView(TextView(this@PlayerActivity).apply {
                            text = glyph
                            textSize = 21f
                            gravity = Gravity.CENTER
                            setTextColor(Color.parseColor("#D6B879"))
                        })
                        addView(TextView(this@PlayerActivity).apply {
                            text = titleText
                            textSize = 11f
                            gravity = Gravity.CENTER
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.parseColor("#F2F5F6"))
                            setPadding(0, dp(5), 0, 0)
                        })
                    }
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    })
                }
                if (pair.size == 1) row.addView(View(this@PlayerActivity), LinearLayout.LayoutParams(0, dp(76), 1f))
                groups.addView(row)
            }
        }
        section("Playback Controls", listOf(
            Triple("1×", "${speeds[speedIndex]}x Speed", { cycleSpeed() }),
            Triple("A↔B", if (loopA >= 0L) "Loop Active" else "A-B Loop", { toggleAbLoop() }),
            Triple("▣", "Fit / Zoom", { cycleResize() }),
            Triple("▭", "Aspect Ratio", { cycleAspectRatio() })
        ))
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val bookmarkKey = "bookmark_$uriKey"
        section("Video Tools", listOf(
            Triple("▧", "Take Screenshot", { takeSnapshot() }),
            Triple("↻", "Rotate", { toggleOrientation() }),
            Triple("★", if (prefs.getBoolean(bookmarkKey, false)) "Bookmarked" else "Bookmark", {
                val saved = !prefs.getBoolean(bookmarkKey, false)
                prefs.edit().putBoolean(bookmarkKey, saved).apply()
                itBookmarkUpdate(saved)
            })
        ))
        section("Auto Shorts & Reels", listOf(
            Triple("📱", "Instagram Reels Auto Cut", { openVideoEditor("instagram_reels") }),
            Triple("▶", "YouTube Shorts Auto Cut", { openVideoEditor("youtube_shorts") }),
            Triple("✦", "Smart Highlights Capture", { openVideoEditor("smart_highlights") })
        ))
        section("Utility", listOf(
            Triple("◷", "Sleep Timer", { openSleepDialog() }),
            Triple("−10", "Seek -10s", { seekRelative(-10000L) }),
            Triple("+10", "Seek +10s", { seekRelative(10000L) })
        ))
        scroll.addView(groups)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(content, FrameLayout.LayoutParams(-1, -1))
        panel.setOnClickListener { /* panel surface consumes taps; tiles handle their own clicks */ }

        val outside = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { closeMoreTools() }
        }
        root.addView(outside, FrameLayout.LayoutParams(-1, -1))
        val panelParams = if (wide) {
            FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.40f).toInt().coerceAtLeast(dp(300)), -1, Gravity.END).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
        } else {
            FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(320)), Gravity.BOTTOM).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
        }
        root.addView(panel, panelParams)
        moreToolsPanel = panel
        moreToolsOpen = true
        controlDock.visibility = View.GONE
        ui.removeCallbacks(hideControls)

        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        playerView.animate().cancel()
        if (wide) {
            playerView.animate().scaleX(0.58f).scaleY(0.82f)
                .translationX(-w * 0.19f).translationY(0f).setDuration(320L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            panel.translationX = panelParams.width.toFloat() * 0.18f
        } else {
            playerView.animate().scaleX(0.92f).scaleY(0.48f)
                .translationX(0f).translationY(-h * 0.25f).setDuration(320L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            panel.translationY = panelParams.height.toFloat() * 0.18f
        }
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(320L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeMoreTools() {
        if (!moreToolsOpen) return
        moreToolsOpen = false
        val panel = moreToolsPanel
        playerView.animate().cancel()
        playerView.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
            .setDuration(280L).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        panel?.animate()?.alpha(0f)?.setDuration(180L)?.withEndAction {
            (panel.parent as? android.view.ViewGroup)?.removeView(panel)
            moreToolsPanel = null
        }?.start()
        // Remove the transparent outside-tap layer immediately below the panel.
        if (root.childCount >= 2) {
            val outside = root.getChildAt(root.childCount - 2)
            if (outside !== playerView && outside !== controlDock && outside !== panel) root.removeView(outside)
        }
        controlDock.visibility = View.VISIBLE
        restartHideTimer()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (moreToolsOpen) closeMoreTools() else super.onBackPressed()
    }

    private fun cycleAspectRatio() {
        val video = player?.videoSize
        val modes = arrayOf("AUTO / ORIGINAL", "CROP / FILL", "16:9", "21:9", "4:3")
        aspectModeIndex = (aspectModeIndex + 1) % modes.size

        when (aspectModeIndex) {
            0 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                playerView.videoSurfaceView?.scaleX = 1f
                playerView.videoSurfaceView?.scaleY = 1f
                zoomScale = 1f
            }
            1 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                playerView.videoSurfaceView?.scaleX = 1f
                playerView.videoSurfaceView?.scaleY = 1f
                zoomScale = 1f
            }
            else -> {
                if (video == null || video.width <= 0 || video.height <= 0) {
                    aspectModeIndex = 0
                    playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    playerView.videoSurfaceView?.scaleX = 1f
                    playerView.videoSurfaceView?.scaleY = 1f
                    zoomScale = 1f
                    showHud("VIDEO SIZE NOT READY")
                    return
                }
                val ratio = when (aspectModeIndex) {
                    2 -> 16f / 9f
                    3 -> 21f / 9f
                    else -> 4f / 3f
                }
                val source = video.width.toFloat() / video.height
                val sx = if (source > ratio) ratio / source else 1f
                val sy = if (source < ratio) source / ratio else 1f
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                playerView.videoSurfaceView?.scaleX = sx
                playerView.videoSurfaceView?.scaleY = sy
                zoomScale = 1f
            }
        }
        showHud("RATIO  •  ${modes[aspectModeIndex]}")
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
        if (moreToolsOpen) closeMoreTools()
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
        val exo = ExoPlayer.Builder(this).setRenderersFactory(renderersFactory).build().apply {
            // Prefer the nearest keyframe so short seeks resume sooner.
            setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        }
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
                handleAiSubtitleTranslation(cueGroup.cues.mapNotNull { it.text?.toString()?.takeIf(String::isNotBlank) }.joinToString("\\n"))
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

    private var aiTranslator: Translator? = null
    private var aiLanguageIdentifier: com.google.mlkit.nl.languageid.LanguageIdentifier? = null
    private var aiSubtitleView: TextView? = null
    private var lastAiSubtitle = ""
    private var aiTranslateBusy = false

    private fun handleAiSubtitleTranslation(text: String) {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        if (!prefs.getBoolean("ai_subtitle_translate", false) || text.isBlank()) {
            aiSubtitleView?.visibility = View.GONE
            return
        }
        if (text == lastAiSubtitle || aiTranslateBusy) return
        lastAiSubtitle = text
        aiTranslateBusy = true
        val target = if (prefs.getInt("ai_translate_target", 0) == 0) "hi" else "en"
        val identifier = aiLanguageIdentifier ?: LanguageIdentification.getClient().also { aiLanguageIdentifier = it }
        identifier.identifyLanguage(text).addOnSuccessListener { detected ->
            val source = if (detected == "und") "en" else detected
            if (source == target) {
                showAiSubtitle(text)
                aiTranslateBusy = false
                return@addOnSuccessListener
            }
            val supportedSource = TranslateLanguage.fromLanguageTag(source) ?: "en"
            if (supportedSource == target) {
                showAiSubtitle(text)
                aiTranslateBusy = false
                return@addOnSuccessListener
            }
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(supportedSource)
                .setTargetLanguage(target)
                .build()
            val translator = Translation.getClient(options)
            aiTranslator?.close()
            aiTranslator = translator
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    translator.translate(text)
                        .addOnSuccessListener { translated -> showAiSubtitle(translated); aiTranslateBusy = false }
                        .addOnFailureListener { aiTranslateBusy = false; showHud("AI TRANSLATION FAILED") }
                }
                .addOnFailureListener { aiTranslateBusy = false; showHud("AI MODEL DOWNLOAD FAILED") }
        }.addOnFailureListener {
            aiTranslateBusy = false
            showHud("AI LANGUAGE DETECTION FAILED")
        }
    }

    private fun showAiSubtitle(text: String) {
        ui.post {
            if (isFinishing || isDestroyed) return@post
            val label = aiSubtitleView ?: TextView(this).also { view ->
                view.textSize = 19f
                view.gravity = Gravity.CENTER
                view.setTextColor(Color.WHITE)
                view.setPadding(dp(14), dp(8), dp(14), dp(8))
                view.background = GradientDrawable().apply {
                    setColor(0xCC080B0E.toInt())
                    cornerRadius = dp(12).toFloat()
                }
                root.addView(view, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    leftMargin = dp(22); rightMargin = dp(22); bottomMargin = dp(90)
                })
                aiSubtitleView = view
            }
            label.text = text
            label.visibility = View.VISIBLE
        }
    }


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
                    val label = fmt.label ?: "Audio Track ${tIdx + 1}"
                    val active = group.isTrackSelected(tIdx)
                    items.add("AUDIO  •  $label  (${fmt.language ?: "und"})  ${if (active) "✓" else ""}" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx)).build()
                        showHud("AUDIO: $label")
                    })
                }
            } else if (group.type == C.TRACK_TYPE_TEXT) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val label = fmt.label ?: "Subtitle ${tIdx + 1}"
                    val active = group.isTrackSelected(tIdx)
                    items.add("SUBTITLE  •  $label  (${fmt.language ?: "und"})  ${if (active) "✓" else ""}" to {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx)).build()
                        showHud("SUBTITLE: $label")
                    })
                }
            }
        }
        items.add("SUBTITLES OFF" to {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            showHud("SUBTITLES OFF")
        })
        listOf("hi" to "हिंदी", "ta" to "தமிழ்", "te" to "తెలుగు", "bn" to "বাংলা", "mr" to "मराठी").forEach { (code, name) ->
            items.add("MXTC AI – $name" to {
                dubber?.stop()
                dubber = playerView.player?.let { Dubber(applicationContext, it, code) { msg -> showHud(msg) } }
            })
        }
        items.add("MXTC AI – OFF" to { dubber?.stop(); dubber = null })
        items.add("AUTO SUBTITLE  •  English" to { startAutoSubtitle("en", null) })
        items.add("AUTO SUBTITLE  •  हिंदी" to { startAutoSubtitle("hi", null) })
        items.add("AUTO SUBTITLE  •  English → हिंदी" to { startAutoSubtitle("en", "hi") })
        items.add("ONE-TAP HINDI  •  SUBTITLE + DUB" to { startOneTapHindi() })
        items.add("KARAOKE CAPTIONS  •  WORD SYNC" to { startAutoSubtitle("en", null, karaoke = true) })
        items.add("LOAD EXTERNAL SUBTITLE  •  SRT / VTT / ASS" to { pickExternalSubtitle() })
        showAmoledOptions("AUDIO & SUBTITLES", items)
    }

    private fun startOneTapHindi() {
        showHud("ONE-TAP HINDI: PREPARING SUBTITLES")
        startAutoSubtitle("en", "hi") { exo ->
            dubber?.stop()
            dubber = Dubber(applicationContext, exo, "hi") { msg -> showHud(msg) }
            showHud("MXTC AI HINDI DUB READY")
        }
    }

    private fun startAutoSubtitle(speech: String, translateTo: String?, karaoke: Boolean = false, onReady: ((ExoPlayer) -> Unit)? = null) {
        val source = videoUri ?: return
        subMaker?.cancel()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        subMaker = SubMaker(applicationContext, source, speech, translateTo,
            { msg -> runOnUiThread { showHud(msg) } }, karaoke = karaoke) { file ->
            runOnUiThread {
                val exo = player
                if (exo != null && videoUri == source) {
                    val srt = Uri.fromFile(file)
                    subtitleUri = srt
                    val position = exo.currentPosition
                    exo.setMediaItem(buildMediaItem(source, srt), position)
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setPreferredTextLanguage(translateTo ?: speech).build()
                    exo.prepare()
                    showHud(if (karaoke) "KARAOKE CAPTIONS READY" else "AUTO SUBTITLE READY")
                    onReady?.invoke(exo)
                }
            }
        }.also { it.start() }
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
            playerView.useController = false
            controlDock.visibility = View.VISIBLE
        }
    }

    private fun showPlaybackSpeedDialog() {
        val options = speeds.mapIndexed { index, speed ->
            val selected = speedIndex == index
            val label = if (abs(speed - 1.0f) < 0.01f) {
                "NORMAL PLAYBACK  •  1.0×  ${if (selected) "✓" else ""}"
            } else {
                "${speed}×  ${if (selected) "✓" else ""}"
            }
            label to {
                speedIndex = index
                applySpeed(player, speed)
                getSharedPreferences("mxtc_player", MODE_PRIVATE).edit()
                    .putFloat("default_speed", speed).apply()
                showHud(if (abs(speed - 1.0f) < 0.01f) "NORMAL PLAYBACK: 1.0×" else "PLAYBACK SPEED: ${speed}×")
            }
        }
        showAmoledOptions("PLAYBACK SPEED", options)
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds.size
        val sp = speeds[speedIndex]
        applySpeed(player, sp)
        getSharedPreferences("mxtc_player", MODE_PRIVATE).edit().putFloat("default_speed", sp).apply()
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
        val duration = p.duration
        if (duration == androidx.media3.common.C.TIME_UNSET || duration <= 0L) return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, duration)
        if (kotlin.math.abs(target - p.currentPosition) < 250L) return
        p.seekTo(target)
        showHud("${if (deltaMs >= 0) "+" else "-"}${abs(deltaMs) / 1000}s (${formatMs(target)})")
    }


    private fun openVideoEditor(mode: String? = null) {
        val source = videoUri ?: return
        val intent = Intent(this, VideoEditorActivity::class.java).putExtra("source_uri", source.toString())
        if (mode != null) intent.putExtra("studio_action", mode)
        startActivity(intent)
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
            ui.postDelayed(hideHudRunnable, 1800L)
        }
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun setupGestures() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        var seekStartPosition = 0L
        var pendingSwipeSeekTarget: Long? = null
        var swipeSeekInProgress = false
        val sensPrefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val volSens = sensPrefs.getFloat("sens_volume", 1f)
        val swipeOn = sensPrefs.getBoolean("swipe_on", true)
        val brightSens = sensPrefs.getFloat("sens_brightness", 1f)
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
                startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                seekStartPosition = player?.currentPosition ?: 0L
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isTouchLocked) { unlockPill.visibility = View.VISIBLE; return true }
                toggleControls()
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
                applySpeed(player, 2.0f)
                showHud("2.0x SPEED HOLD")
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (isTouchLocked) return false
                val h = playerView.height.coerceAtLeast(1).toFloat()
                val w = playerView.width.coerceAtLeast(1).toFloat()
                val dx = if (e1 != null) e2.x - e1.x else 0f
                val dy = if (e1 != null) e2.y - e1.y else 0f

                // Horizontal swipe seeks through the video; vertical swipes keep volume/brightness.
                if (swipeOn && abs(dx) > abs(dy) * 1.25f && abs(dx) > dp(12)) {
                    val duration = player?.duration ?: 0L
                    if (duration > 0L) {
                        val seekDelta = (dx / w * 30000L).toLong()
                        val target = (seekStartPosition + seekDelta).coerceIn(0L, duration)
                        pendingSwipeSeekTarget = target
                        swipeSeekInProgress = true
                        showHud("${if (seekDelta >= 0) "⏩ +" else "⏪ "}${formatMs(target)}")
                    }
                    return true
                }
                if (swipeOn && abs(distanceY) > abs(distanceX) * 1.35f) {
                    val deltaNorm = distanceY / h
                    if (e2.x >= w * 0.5f) {
                        startVol = (startVol + deltaNorm * maxVol * volSens).coerceIn(0f, maxVol.toFloat())
                        val nextVol = (startVol + 0.5f).toInt()
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                        showHud("🔊 VOLUME: ${(nextVol * 100) / maxVol}%")
                    } else {
                        screenBrightness = (screenBrightness + deltaNorm * brightSens).coerceIn(0.05f, 1.0f)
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
                if (swipeSeekInProgress) {
                    pendingSwipeSeekTarget?.let { target ->
                        val duration = player?.duration ?: 0L
                        if (duration > 0L) player?.seekTo(target.coerceIn(0L, duration))
                    }
                    pendingSwipeSeekTarget = null
                    swipeSeekInProgress = false
                }
                if (isFastHolding) {
                    isFastHolding = false
                    applySpeed(player, speeds[speedIndex])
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

    private fun applySpeed(p: ExoPlayer?, sp: Float) {
        val lock = getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("pitch_lock", true)
        p?.playbackParameters = androidx.media3.common.PlaybackParameters(sp, if (lock) 1f else sp)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val on = getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("auto_pip", false)
        if (Build.VERSION.SDK_INT < 31 && on && player?.isPlaying == true) enterPiP()
    }

    // Our own screens (file picker, share) must not trigger Auto PiP
    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: Bundle?) {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        super.startActivityForResult(intent, requestCode, options)
    }

    private fun updateAutoPip(playing: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) {
            val on = getSharedPreferences("mxtc_player", MODE_PRIVATE).getBoolean("auto_pip", false)
            setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(on && playing).build())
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
        dubber?.stop()
        dubber = null
        subMaker?.cancel()
        subMaker = null
        saveProgress()
        releaseAudioEffects()
        releaseBoost()
        player?.release()
        player = null
    }

    override fun onStart() {
        super.onStart()
        applyPrivacy()
        if (player == null && videoUri != null && ::playerView.isInitialized) initPlayer()
    }

    override fun onPause() {
        super.onPause()
        applyPrivacy()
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
        aiTranslator?.close()
        aiLanguageIdentifier?.close()
        blurWorker.shutdownNow()
        super.onDestroy()
    }
}