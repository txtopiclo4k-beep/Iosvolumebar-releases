package com.example.iosvolume

import android.content.Context
import android.graphics.*
import android.view.View

class VIcon(context: Context, val kind: Int) : View(context) {
    var gradient = false
    var color = Color.WHITE
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun fillP() { p.style = Paint.Style.FILL }
    private fun strokeP(w: Float) { p.style = Paint.Style.STROKE; p.strokeWidth = w }

    override fun onDraw(c: Canvas) {
        val full = minOf(width, height).toFloat()
        if (full <= 0f) return
        val s = full * 0.78f
        c.save()
        c.translate((width - s) / 2f, (height - s) / 2f)
        c.scale(s, s)
        if (gradient) {
            p.shader = LinearGradient(0f, 0f, 0f, 1f, Color.WHITE, Color.rgb(60, 60, 66), Shader.TileMode.CLAMP)
            p.color = Color.WHITE
        } else {
            p.shader = null
            p.color = color
        }
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        when (kind) {
            0 -> {
                fillP(); c.drawCircle(0.34f, 0.74f, 0.15f, p)
                strokeP(0.08f)
                c.drawLine(0.47f, 0.74f, 0.47f, 0.2f, p)
                val f = Path().apply { moveTo(0.47f, 0.2f); quadTo(0.84f, 0.3f, 0.72f, 0.56f) }
                c.drawPath(f, p)
            }
            1 -> {
                fillP()
                val b = Path().apply {
                    moveTo(0.2f, 0.72f); quadTo(0.3f, 0.62f, 0.3f, 0.45f)
                    quadTo(0.3f, 0.2f, 0.5f, 0.2f); quadTo(0.7f, 0.2f, 0.7f, 0.45f)
                    quadTo(0.7f, 0.62f, 0.8f, 0.72f); close()
                }
                c.drawPath(b, p)
                c.drawCircle(0.5f, 0.82f, 0.07f, p)
            }
            2 -> {
                fillP()
                c.drawRoundRect(RectF(0.12f, 0.2f, 0.88f, 0.7f), 0.14f, 0.14f, p)
                val t = Path().apply { moveTo(0.28f, 0.66f); lineTo(0.26f, 0.88f); lineTo(0.5f, 0.68f); close() }
                c.drawPath(t, p)
            }
            3 -> {
                strokeP(0.08f)
                c.drawCircle(0.5f, 0.56f, 0.27f, p)
                c.drawLine(0.5f, 0.56f, 0.5f, 0.4f, p)
                c.drawLine(0.5f, 0.56f, 0.6f, 0.63f, p)
                fillP()
                c.drawCircle(0.2f, 0.26f, 0.09f, p)
                c.drawCircle(0.8f, 0.26f, 0.09f, p)
            }
            4 -> {
                fillP()
                c.save(); c.rotate(-45f, 0.5f, 0.5f)
                c.drawRoundRect(RectF(0.42f, 0.2f, 0.58f, 0.8f), 0.06f, 0.06f, p)
                c.drawRoundRect(RectF(0.3f, 0.12f, 0.7f, 0.32f), 0.08f, 0.08f, p)
                c.drawRoundRect(RectF(0.3f, 0.68f, 0.7f, 0.88f), 0.08f, 0.08f, p)
                c.restore()
            }
            5 -> {
                strokeP(0.1f)
                c.drawCircle(0.5f, 0.5f, 0.2f, p)
                fillP()
                for (i in 0 until 8) {
                    c.save(); c.rotate(i * 45f, 0.5f, 0.5f)
                    c.drawRoundRect(RectF(0.44f, 0.08f, 0.56f, 0.26f), 0.03f, 0.03f, p)
                    c.restore()
                }
            }
            6 -> {
                strokeP(0.08f)
                c.drawRoundRect(RectF(0.36f, 0.1f, 0.64f, 0.9f), 0.14f, 0.14f, p)
                fillP()
                c.drawRoundRect(RectF(0.36f, 0.5f, 0.64f, 0.9f), 0.14f, 0.14f, p)
            }
            7 -> {
                fillP()
                val d = Path().apply {
                    moveTo(0.5f, 0.1f)
                    cubicTo(0.92f, 0.5f, 0.82f, 0.9f, 0.5f, 0.9f)
                    cubicTo(0.18f, 0.9f, 0.08f, 0.5f, 0.5f, 0.1f)
                    close()
                }
                c.drawPath(d, p)
            }
            8 -> {
                fillP()
                val sp = Path().apply {
                    moveTo(0.12f, 0.4f); lineTo(0.3f, 0.4f); lineTo(0.5f, 0.2f)
                    lineTo(0.5f, 0.8f); lineTo(0.3f, 0.6f); lineTo(0.12f, 0.6f); close()
                }
                c.drawPath(sp, p)
                strokeP(0.07f)
                c.drawArc(RectF(0.35f, 0.3f, 0.75f, 0.7f), -50f, 100f, false, p)
                c.drawArc(RectF(0.45f, 0.18f, 0.95f, 0.82f), -50f, 100f, false, p)
            }
            9 -> {
                strokeP(0.08f)
                c.drawCircle(0.5f, 0.5f, 0.4f, p)
                c.drawLine(0.5f, 0.28f, 0.5f, 0.68f, p)
                c.drawLine(0.5f, 0.68f, 0.36f, 0.54f, p)
                c.drawLine(0.5f, 0.68f, 0.64f, 0.54f, p)
            }
            10 -> {
                strokeP(0.13f)
                val ck = Path().apply { moveTo(0.18f, 0.54f); lineTo(0.42f, 0.78f); lineTo(0.84f, 0.26f) }
                c.drawPath(ck, p)
            }
            else -> {
                strokeP(0.13f)
                c.drawLine(0.22f, 0.22f, 0.78f, 0.78f, p)
                c.drawLine(0.78f, 0.22f, 0.22f, 0.78f, p)
            }
        }
        p.shader = null
        c.restore()
    }
}
