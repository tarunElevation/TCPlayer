package com.tarunchauhan.tcplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

class LogoTitle(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        p.textSize = 32 * d
        val cx = p.measureText("M") + p.measureText("XT") / 2
        val cy = height / 2f
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#4C1D95")
        c.drawCircle(cx, cy, 25 * d, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2 * d
        p.color = Color.parseColor("#D9A04A")
        c.drawCircle(cx, cy, 16 * d, p)
        p.style = Paint.Style.FILL
        c.drawPath(Path().apply {
            moveTo(cx - 5 * d, cy - 9 * d)
            lineTo(cx + 10 * d, cy)
            lineTo(cx - 5 * d, cy + 9 * d)
            close()
        }, p)
        p.color = Color.WHITE
        c.drawText("MXTC p.", 0f, cy - (p.ascent() + p.descent()) / 2, p)
    }
}
