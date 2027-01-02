package com.tarunchauhan.tcplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import java.net.URL
import kotlin.concurrent.thread
import androidx.core.graphics.PathParser

private fun svg(data: String): Path = PathParser.createPathFromPathData(data)

class HomeHeader(context: Context, search: () -> Unit, share: () -> Unit, settings: () -> Unit, privateVault: () -> Unit) : FrameLayout(context) {
    private var logoTapCount = 0
    private var lastLogoTap = 0L
    private val logoGesture = View(context).apply {
        contentDescription = "MX TC Player logo"
        setOnClickListener {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastLogoTap > 1800L) logoTapCount = 0
            lastLogoTap = now
            logoTapCount++
            if (logoTapCount >= 5) { logoTapCount = 0; privateVault() }
        }
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val box = svg("M22 0H204Q226 0 226 22V46Q226 68 248 68H336Q358 68 358 90V122Q358 144 336 144H22Q0 144 0 122V22Q0 0 22 0Z")
    private val searchBox = svg("M256 0H276Q294 0 294 18V38Q294 56 276 56H256Q238 56 238 38V18Q238 0 256 0Z")
    private val shareBox = svg("M302 76H318Q334 76 334 92V108Q334 124 318 124H302Q286 124 286 108V92Q286 76 302 76Z")
    private val doodles = svg("M8 8L22 16L8 24Z M40 12h18v14H40z M40 16h18 M45 12l-3 4 M53 12l-3 4 " +
        "M78 26V8l10 3 M10 46h6l3-4h8l3 4h6v16H10z M56 40v16 M50 50l6 6 6-6 M48 62h16 " +
        "M84 62c-14-9-8-20 0-12 8-8 14 3 0 12z M10 88v-6a9 9 0 0 1 18 0v6 M10 82h4v8h-4z M24 82h4v8h-4z " +
        "M48 72l3 6 7 1-5 5 1 7-6-3-6 3 1-7-5-5 7-1z M70 76h7l3 4h12v12H70z")
    private val play = svg("M22 91L37 100L22 109Z")
    private val searchButton = button("Search", search)
    private val settingsButton = button("Settings", settings)
    private val shareButton = button("Share", share)
    private val profileAvatar = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#344155"))
            setStroke(2, Color.parseColor("#A78BFA"))
        }
        clipToOutline = true
        contentDescription = "Account profile photo"
        setImageDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#344155"))
        })
        setOnClickListener { settings() }
    }
    private val profileName = TextView(context).apply {
        textSize = 17f
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = android.view.Gravity.CENTER_VERTICAL
        contentDescription = "Account name"
        setOnClickListener { settings() }
    }
    private val profilePrefs = context.getSharedPreferences("mxtc_player", Context.MODE_PRIVATE)

    init {
        setWillNotDraw(false)
        addView(logoGesture)
        addView(profileAvatar)
        addView(profileName)
        bindAccountProfile()
    }

    private fun button(name: String, run: () -> Unit) = View(context).also {
        it.contentDescription = name
        it.setOnClickListener { run() }
        addView(it)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val s = w / 358f
        fun exact(v: Float) = MeasureSpec.makeMeasureSpec(v.toInt(), MeasureSpec.EXACTLY)
        searchButton.measure(exact(56 * s), exact(56 * s))
        settingsButton.measure(exact(56 * s), exact(56 * s))
        shareButton.measure(exact(48 * s), exact(48 * s))
        profileAvatar.measure(exact(54 * s), exact(54 * s))
        profileName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 15 * s)
        profileName.measure(exact(140 * s), exact(34 * s))
        setMeasuredDimension(w, (146 * s).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val s = width / 358f
        searchButton.layout((238 * s).toInt(), 0, (294 * s).toInt(), (56 * s).toInt())
        settingsButton.layout((302 * s).toInt(), 0, width, (56 * s).toInt())
        shareButton.layout((286 * s).toInt(), (76 * s).toInt(), (334 * s).toInt(), (124 * s).toInt())
        logoGesture.layout(0, (62 * s).toInt(), (232 * s).toInt(), (138 * s).toInt())
        profileAvatar.layout((13 * s).toInt(), (14 * s).toInt(), (67 * s).toInt(), (68 * s).toInt())
        profileName.layout((79 * s).toInt(), (24 * s).toInt(), (219 * s).toInt(), (58 * s).toInt())
    }


    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) bindAccountProfile()
    }

    private fun loadPhoto(uri: Uri): android.graphics.Bitmap? {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
            return android.graphics.ImageDecoder.decodeBitmap(source) { d, info, _ ->
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 512))
            }
        }
        val options = BitmapFactory.Options().apply { inSampleSize = 4 }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun bindAccountProfile() {
        val customName = profilePrefs.getString("profile_name", "").orEmpty().trim()
        val googleName = profilePrefs.getString("google_name", "").orEmpty().trim()
        val email = profilePrefs.getString("google_email", "").orEmpty().trim()
        val accountName = customName.ifBlank { googleName }.ifBlank {
            email.substringBefore("@").replace(".", " ").replace("_", " ").replace("-", " ")
                .split(Regex("\\s+")).filter { it.isNotBlank() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        }
        profileName.text = accountName.ifBlank { "Your profile" }

        val customPhoto = profilePrefs.getString("profile_photo_uri", "").orEmpty()
        val googlePhoto = profilePrefs.getString("google_photo", "").orEmpty()
        thread {
            try {
                val bitmap = when {
                    customPhoto.isNotBlank() -> loadPhoto(Uri.parse(customPhoto))
                    googlePhoto.isNotBlank() -> URL(googlePhoto).openConnection().apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                    }.getInputStream().use { BitmapFactory.decodeStream(it) }
                    else -> null
                }
                post { if (bitmap != null) profileAvatar.setImageBitmap(bitmap) else profileAvatar.setImageDrawable(null) }
            } catch (_: Exception) { }
        }
    }

    private fun paint(c: Canvas, path: Path, fill: String?, stroke: String?, width: Float = 1.5f) {
        if (fill != null) {
            p.style = Paint.Style.FILL
            p.color = Color.parseColor(fill)
            c.drawPath(path, p)
        }
        if (stroke != null) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = width
            p.color = Color.parseColor(stroke)
            c.drawPath(path, p)
        }
    }

    private fun ring(c: Canvas, x: Float, y: Float, r: Float) = c.drawCircle(x, y, r, p)

    override fun onDraw(c: Canvas) {
        c.save()
        c.scale(width / 358f, width / 358f)
        c.translate(0f, 1f)
        paint(c, box, "#141B33", "#8B5CF6")

        c.save()
        c.clipPath(box)
        for (x in 0..4) for (y in 0..2) {
            c.save()
            c.translate(x * 96f - 16f, y * 96f - 40f)
            paint(c, doodles, null, "#38A78BFA", 1.4f)
            ring(c, 74f, 26f, 4f)
            ring(c, 23f, 54f, 5f)
            c.restore()
        }
        c.restore()

        paint(c, searchBox, "#141B33", "#8B5CF6")
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.6f
        p.color = Color.WHITE
        ring(c, 264f, 26f, 8f)
        c.drawLine(270f, 32f, 276f, 38f, p)

        drawGear(c, p)
        paint(c, shareBox, "#2B2147", "#8B5CF6")
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = Color.WHITE
        c.drawLine(304f, 100f, 316f, 93f, p)
        c.drawLine(304f, 100f, 316f, 107f, p)
        ring(c, 317f, 92f, 3.5f)
        ring(c, 303f, 100f, 3.5f)
        ring(c, 317f, 108f, 3.5f)

        p.style = Paint.Style.FILL
        p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        p.textSize = 28f
        val xt = 24f + p.measureText("M") + 5f
        val cx = xt + p.measureText("XT") / 2
        p.color = Color.parseColor("#4C1D95")
        ring(c, cx, 100f, 17.5f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f
        p.color = Color.parseColor("#D9A04A")
        ring(c, cx, 100f, 11.4f)
        c.save()
        c.translate(cx, 100f)
        c.scale(0.61f, 0.61f)
        c.translate(-28f, -100f)
        paint(c, play, "#D9A04A", null)
        c.restore()

        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        val y = 100f - (p.ascent() + p.descent()) / 2
        c.drawText("M", 24f, y, p)
        c.drawText("XT", xt, y, p)
        c.drawText("C P.", xt + p.measureText("XT") + 5f, y, p)
        c.restore()
    }
}

private fun drawGear(c: Canvas, p: Paint) {
    val box = svg("M320 0H340Q358 0 358 18V38Q358 56 340 56H320Q302 56 302 38V18Q302 0 320 0Z")
    p.style = Paint.Style.FILL
    p.color = Color.parseColor("#141B33")
    c.drawPath(box, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 1.5f
    p.color = Color.parseColor("#8B5CF6")
    c.drawPath(box, p)

    val gear = Path()
    val steps = listOf(-17.0 to 11f, -9.0 to 15f, 9.0 to 15f, 17.0 to 11f)
    for (i in 0..7) steps.forEachIndexed { j, (offset, radius) ->
        val a = Math.toRadians(i * 45.0 + offset)
        val x = 330f + radius * Math.cos(a).toFloat()
        val y = 28f + radius * Math.sin(a).toFloat()
        if (i == 0 && j == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
    }
    gear.close()
    gear.addCircle(330f, 28f, 4.8f, Path.Direction.CW)
    gear.fillType = Path.FillType.EVEN_ODD
    p.style = Paint.Style.FILL
    p.color = Color.WHITE
    p.shader = android.graphics.LinearGradient(319f, 15f, 341f, 41f,
        Color.parseColor("#FFFFFF"), Color.parseColor("#8E8E93"), android.graphics.Shader.TileMode.CLAMP)
    c.drawPath(gear, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeWidth = 1.2f
    p.color = Color.parseColor("#B8B8BF")
    c.drawCircle(330f, 28f, 7.4f, p)
}
