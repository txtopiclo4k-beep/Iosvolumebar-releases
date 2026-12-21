package com.example.iosvolume

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout

const val AGSL_GLASS = """
uniform shader img;
uniform float2 size;
uniform float sat;
half4 main(float2 c) {
    float2 hs = size * 0.5;
    float r = min(hs.x, hs.y);
    float2 k = float2(max(hs.x - r, 0.0), max(hs.y - r, 0.0));
    float2 p = c - hs;
    float2 n = p - clamp(p, -k, k);
    float len = length(n);
    float d = len - r;
    float2 dir = n / max(len, 0.0001);
    float edge = clamp(-d / (r * 0.85), 0.0, 1.0);
    float bend = (1.0 - edge) * (1.0 - edge);
    float2 uv = c - dir * bend * r * 0.6;
    half4 col = img.eval(uv);
    float g = dot(col.rgb, half3(0.299, 0.587, 0.114));
    col.rgb = mix(half3(g), col.rgb, half(sat));
    col.rgb += half3(0.06) + half3(bend * 0.18);
    col.a = 1.0;
    return col;
}
"""

class GlassPanelView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    var mode = 0
    var vertical = true
    var reverse = false
    var edge = 2
    var fullThick = 0
    var pad = 0
    var sys = false
    var backdrop: Bitmap? = null
    var onLevel: ((Float) -> Unit)? = null
    var expand = 1f
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private var level = 0f
    private var anim: ValueAnimator? = null
    private var wob: ValueAnimator? = null
    private var hi: Shader? = null
    private var rim: Shader? = null
    private var sh: RuntimeShader? = null
    private var shBad = false

    fun setLevel(target: Float, animate: Boolean = true) {
        anim?.cancel()
        if (!animate) { level = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(level, target).apply {
            duration = 320
            interpolator = OvershootInterpolator(1.8f)
            addUpdateListener { level = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun wobble() {
        wob?.cancel()
        wob = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            addUpdateListener {
                val t = it.animatedValue as Float
                val s = (Math.exp(-5.0 * t) * Math.sin(16.0 * t)).toFloat()
                val a = 1f + 0.07f * s
                val b = 1f - 0.03f * s
                if (vertical) { scaleX = a; scaleY = b } else { scaleY = a; scaleX = b }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { scaleX = 1f; scaleY = 1f }
            })
            start()
        }
    }

    fun bounce() {
        wob?.cancel()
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

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onLevel == null) return super.onTouchEvent(e)
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.action) {
            MotionEvent.ACTION_DOWN -> animate().scaleX(1.08f).scaleY(1.04f).setDuration(120)
                .setInterpolator(DecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(OvershootInterpolator(2.2f)).start()
        }
        val iw = (width - 2 * pad).coerceAtLeast(1)
        val ih = (height - 2 * pad).coerceAtLeast(1)
        val f = if (vertical) 1f - (e.y - pad) / ih else if (reverse) 1f - (e.x - pad) / iw else (e.x - pad) / iw
        val v = f.coerceIn(0f, 1f)
        anim?.cancel()
        level = v
        invalidate()
        onLevel?.invoke(v)
        return true
    }

    override fun onSizeChanged(w0: Int, h0: Int, ow: Int, oh: Int) {
        val w = (w0 - 2 * pad).coerceAtLeast(1)
        val h = (h0 - 2 * pad).coerceAtLeast(1)
        val r = minOf(w, h) / 2f
        clip.reset()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, Path.Direction.CW)
        hi = LinearGradient(0f, 0f, 0f, h * 0.55f, Color.argb(120, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        rim = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.argb(240, 255, 255, 255), Color.argb(40, 255, 255, 255), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val pd = pad.toFloat()
        val w = width - 2 * pd
        val h = height - 2 * pd
        if (w <= 1f || h <= 1f) return
        c.save()
        c.translate(pd, pd)
        val thick = minOf(w, h); val r = thick / 2f
        val lv = level.coerceIn(-0.03f, 1.03f)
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
            var drawn = false
            if (mode == 0 && Build.VERSION.SDK_INT >= 33 && !shBad) {
                try {
                    val bs = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    val m = Matrix()
                    m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), dest, Matrix.ScaleToFit.FILL)
                    bs.setLocalMatrix(m)
                    val rs = sh ?: RuntimeShader(AGSL_GLASS).also { sh = it }
                    rs.setInputShader("img", bs)
                    rs.setFloatUniform("size", w, h)
                    rs.setFloatUniform("sat", 1.8f)
                    p.shader = rs
                    c.drawRoundRect(0f, 0f, w, h, r, r, p)
                    p.shader = null
                    drawn = true
                } catch (e: Throwable) {
                    shBad = true; sh = null; p.shader = null
                }
            }
            if (!drawn) {
                val cm = ColorMatrix().apply { setSaturation(if (mode == 0) 1.8f else 1.25f) }
                bp.colorFilter = ColorMatrixColorFilter(cm)
                c.save(); c.clipPath(clip)
                c.drawBitmap(bmp, null, dest, bp)
                c.restore()
            }
        }
        p.color = when (mode) {
            0 -> Color.argb(if (bmp != null) 30 else if (sys) 40 else 70, 255, 255, 255)
            1 -> Color.argb(if (bmp != null) 60 else if (sys) 55 else 110, 255, 255, 255)
            else -> Color.argb(235, 44, 44, 48)
        }
        c.drawRoundRect(0f, 0f, w, h, r, r, p)
        if (mode == 0) { p.shader = hi; c.drawRoundRect(0f, 0f, w, h, r, r, p); p.shader = null }
        c.save(); c.clipPath(clip)
        val dark = Color.rgb(78, 78, 84)
        if (vertical) {
            val top = h * (1f - lv)
            if (h - top > 1f) p.shader = LinearGradient(0f, top, 0f, h, Color.WHITE, dark, Shader.TileMode.CLAMP) else p.color = Color.WHITE
            c.drawRect(0f, top, w, h, p)
        } else if (reverse) {
            val rt = w * lv
            val lf = w - rt
            if (rt > 1f) p.shader = LinearGradient(w, 0f, lf, 0f, dark, Color.WHITE, Shader.TileMode.CLAMP) else p.color = Color.WHITE
            c.drawRect(lf, 0f, w, h, p)
        } else {
            val rt = w * lv
            if (rt > 1f) p.shader = LinearGradient(0f, 0f, rt, 0f, dark, Color.WHITE, Shader.TileMode.CLAMP) else p.color = Color.WHITE
            c.drawRect(0f, 0f, rt, h, p)
        }
        p.shader = null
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
            if (vertical) c.clipRect(0f, h * (1f - lv), w, h) else c.clipRect(0f, 0f, w * lv, h)
            drawIcon(c, cx, cy, s, Color.argb((a * 255).toInt(), 40, 40, 46))
            c.restore()
        }
        c.restore()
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

class GlassBox(context: Context) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    var backdrop: Bitmap? = null
    var mode = 0
    var sys = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    init {
        orientation = HORIZONTAL
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = 26 * d
        clip.reset()
        clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        val bmp = backdrop
        c.save(); c.clipPath(clip)
        if (bmp != null && mode != 2) {
            val cm = ColorMatrix().apply { setSaturation(if (mode == 0) 1.7f else 1.2f) }
            p.colorFilter = ColorMatrixColorFilter(cm)
            c.drawBitmap(bmp, null, RectF(0f, 0f, w, h), p)
            p.colorFilter = null
        }
        p.style = Paint.Style.FILL
        p.color = when {
            mode == 2 -> Color.argb(240, 36, 36, 40)
            bmp != null -> Color.argb(if (mode == 0) 55 else 80, 20, 20, 28)
            sys -> Color.argb(if (mode == 0) 60 else 90, 24, 24, 30)
            else -> Color.argb(200, 40, 40, 46)
        }
        c.drawRect(0f, 0f, w, h, p)
        if (mode == 0) {
            p.shader = LinearGradient(0f, 0f, 0f, h * 0.4f, Color.argb(90, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
        }
        c.restore()
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.5f * d
        p.color = Color.argb(if (mode == 0) 190 else 100, 255, 255, 255)
        c.drawRoundRect(0.75f * d, 0.75f * d, w - 0.75f * d, h - 0.75f * d, r, r, p)
    }
}
