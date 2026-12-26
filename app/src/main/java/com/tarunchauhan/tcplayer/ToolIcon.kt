package com.tarunchauhan.tcplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

class ToolIcon(context: Context, private val kind: String, color: Int) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 2.4f
        strokeCap = Paint.Cap.ROUND
    }

    init {
        contentDescription = when (kind) { "⌕" -> "Search"; "▦" -> "Change layout"; else -> "Settings" }
    }

    override fun onDraw(c: Canvas) {
        c.scale(width / 42f, height / 42f)
        when (kind) {
            "⌕" -> {
                p.style = Paint.Style.STROKE
                c.drawCircle(19f, 19f, 7f, p)
                c.drawLine(24.5f, 24.5f, 29f, 29f, p)
            }
            "▦" -> {
                p.style = Paint.Style.FILL
                for (x in listOf(13f, 22.5f)) for (y in listOf(13f, 22.5f))
                    c.drawRoundRect(x, y, x + 6.5f, y + 6.5f, 2f, 2f, p)
            }
            else -> {
                p.style = Paint.Style.FILL
                val gear = Path()
                val steps = listOf(-17.0 to 8f, -9.0 to 11f, 9.0 to 11f, 17.0 to 8f)
                for (i in 0..7) steps.forEachIndexed { j, (offset, radius) ->
                    val a = Math.toRadians(i * 45.0 + offset)
                    val x = 21f + radius * Math.cos(a).toFloat()
                    val y = 21f + radius * Math.sin(a).toFloat()
                    if (i == 0 && j == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                }
                gear.close()
                gear.addCircle(21f, 21f, 3.6f, Path.Direction.CW)
                gear.fillType = Path.FillType.EVEN_ODD
                c.drawPath(gear, p)
            }
        }
    }
}
