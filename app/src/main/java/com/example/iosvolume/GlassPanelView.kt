package com.example.iosvolume

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator

class GlassPanelView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    var mode = 0
    var vertical = true
    var edge = 2
    var fullThick = 0
    var backdrop: Bitmap? = null
    var expand = 1f
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private var level = 0f
    private var anim: ValueAnimator? = null
    private var hi: Shader? = null
    private var rim: Shader? = null

    fun setLevel(target: Float, animate: Boolean = true) {
        anim?.cancel()
        if (!animate) { level = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(level, target).apply {
            duration = 160
            interpolator = DecelerateInterpolator()
            addUpdateListener { level = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun bounce() {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            addUpdateListener {
                val b = Math.sin(Math.PI * (it.animatedValue as Float)).toFloat()
                val along = 1f + 0.08f * b
                val across = 1f - 0.06f * b
                if (vertical) { scaleY = along; scaleX = across } else { scaleX = along; scaleY = across }
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = minOf(w, h) / 2f
        clip.reset()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW)
        hi = LinearGradient(0f, 0f, 0f, h * 0.55f, Color.argb(120, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        rim = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.argb(240, 255, 255, 255), Color.argb(40, 255, 255, 255), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val thick = minOf(w, h); val r = thick / 2f
        p.shader = null; p.style = Paint.Style.FILL
        val bmp = backdrop
        if (mode != 2 && bmp != null) {
            val ft = if (fullThick > 0) fullThick.toFloat() else thick
            val dest = if (vertical) {
                val l = if (edge == 2) w - ft else 0f
                RectF(l, 0f, l + ft, h)
            } else {
                val t = if (edge == 3) h - ft else 0f
                RectF(0f, t, w, t + ft)
            }
            val cm = ColorMatrix().apply { setSaturation(if (mode == 0) 1.8f else 1.25f) }
            bp.colorFilter = ColorMatrixColorFilter(cm)
            c.save(); c.clipPath(clip)
            c.drawBitmap(bmp, null, dest, bp)
            c.restore()
        }
        p.color = when (mode) {
            0 -> Color.argb(if (bmp != null) 38 else 70, 255, 255, 255)
            1 -> Color.argb(if (bmp != null) 60 else 110, 255, 255, 255)
            else -> Color.argb(235, 44, 44, 48)
        }
        c.drawRoundRect(0f, 0f, w, h, r, r, p)
        if (mode == 0) { p.shader = hi; c.drawRoundRect(0f, 0f, w, h, r, r, p); p.shader = null }
        c.save(); c.clipPath(clip)
        p.color = if (mode == 2) Color.WHITE else Color.argb(238, 255, 255, 255)
        if (vertical) c.drawRect(0f, h * (1f - level), w, h, p) else c.drawRect(0f, 0f, w * level, h, p)
        c.restore()
        p.style = Paint.Style.STROKE
        if (mode == 0) {
            p.strokeWidth = 1.6f * d; p.shader = rim
            c.drawRoundRect(0.8f * d, 0.8f * d, w - 0.8f * d, h - 0.8f * d, r, r, p)
            p.shader = null; p.strokeWidth = d; p.color = Color.argb(60, 255, 255, 255)
            c.drawRoundRect(3f * d, 3f * d, w - 3f * d, h - 3f * d, r - 2f * d, r - 2f * d, p)
        } else if (mode == 1) {
            p.strokeWidth = d; p.color = Color.argb(110, 255, 255, 255)
            c.drawRoundRect(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d, r, r, p)
        }
        p.shader = null
        val a = ((expand - 0.55f) / 0.45f).coerceIn(0f, 1f)
        if (a > 0.02f) {
            val cx = if (vertical) w / 2f else thick * 0.62f
            val cy = if (vertical) h - thick * 0.62f else h / 2f
            val s = thick * 0.26f
            drawIcon(c, cx, cy, s, Color.argb((a * 255).toInt(), 255, 255, 255))
            c.save()
            if (vertical) c.clipRect(0f, h * (1f - level), w, h) else c.clipRect(0f, 0f, w * level, h)
            drawIcon(c, cx, cy, s, Color.argb((a * 255).toInt(), 70, 70, 75))
            c.restore()
        }
    }

    private fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        p.color = color
        p.style = Paint.Style.FILL
        val body = Path().apply {
            moveTo(cx - s * 0.9f, cy - s * 0.35f)
            lineTo(cx - s * 0.45f, cy - s * 0.35f)
            lineTo(cx + s * 0.05f, cy - s * 0.85f)
            lineTo(cx + s * 0.05f, cy + s * 0.85f)
            lineTo(cx - s * 0.45f, cy + s * 0.35f)
            lineTo(cx - s * 0.9f, cy + s * 0.35f)
            close()
        }
        c.drawPath(body, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f * d; p.strokeCap = Paint.Cap.ROUND
        if (level <= 0.001f) {
            c.drawLine(cx + s * 0.4f, cy - s * 0.4f, cx + s * 1.0f, cy + s * 0.4f, p)
            c.drawLine(cx + s * 1.0f, cy - s * 0.4f, cx + s * 0.4f, cy + s * 0.4f, p)
        } else {
            val waves = if (level < 0.34f) 1 else if (level < 0.67f) 2 else 3
            for (i in 1..waves) {
                val rr = s * (0.4f + 0.38f * i)
                c.drawArc(RectF(cx - rr + s * 0.05f, cy - rr, cx + rr + s * 0.05f, cy + rr), -40f, 80f, false, p)
            }
        }
        p.style = Paint.Style.FILL
    }
}
