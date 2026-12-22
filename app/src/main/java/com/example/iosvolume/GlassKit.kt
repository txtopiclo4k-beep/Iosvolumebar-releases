package com.example.iosvolume

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout

object UiCfg {
    var alpha = 35
    var blur = 10
    var bg = 0
    var iStyle = 0
    var iSize = 100
    var spring = 100
    var timerSec = 60
    fun get(c: Context, k: String, d: Int): Int = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt(k, d)
    fun put(c: Context, k: String, v: Int) { c.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt(k, v).apply() }
    fun load(c: Context) {
        alpha = get(c, "g_alpha", 35)
        blur = get(c, "g_blur", 10)
        bg = get(c, "g_bg", 0)
        iStyle = get(c, "g_istyle", 0)
        iSize = get(c, "g_isize", 100)
        spring = get(c, "g_spring", 100)
        timerSec = get(c, "g_timer", 60)
    }
}

object Bg {
    var bmp: Bitmap? = null
    var blurred: Bitmap? = null
    var w = 1
    var h = 1
    var ox = 0
    var oy = 0
    val names = listOf("Закат", "Океан", "Неон", "Лес", "Графит", "Аврора")
    private val pal = arrayOf(
        intArrayOf(Color.rgb(255, 94, 98), Color.rgb(72, 85, 255), Color.rgb(255, 214, 10)),
        intArrayOf(Color.rgb(8, 32, 50), Color.rgb(44, 125, 160), Color.rgb(97, 218, 251)),
        intArrayOf(Color.rgb(40, 10, 80), Color.rgb(255, 0, 128), Color.rgb(0, 229, 255)),
        intArrayOf(Color.rgb(10, 40, 30), Color.rgb(46, 139, 87), Color.rgb(200, 255, 120)),
        intArrayOf(Color.rgb(20, 20, 24), Color.rgb(70, 72, 84), Color.rgb(160, 164, 180)),
        intArrayOf(Color.rgb(10, 20, 60), Color.rgb(120, 60, 200), Color.rgb(60, 255, 180))
    )

    fun build(sw: Int, sh: Int) {
        if (sw < 8 || sh < 8) return
        w = sw
        h = sh
        val bw = maxOf(sw / 4, 8)
        val bh = maxOf(sh / 4, 8)
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val col = pal[UiCfg.bg.coerceIn(0, pal.size - 1)]
        p.shader = LinearGradient(0f, 0f, bw.toFloat(), bh.toFloat(), col[0], col[1], Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)
        for (i in 0 until 7) {
            val cx = bw * ((i * 37 % 100) / 100f)
            val cy = bh * ((i * 53 % 100) / 100f)
            val r = bw * (0.25f + (i % 3) * 0.12f)
            p.shader = RadialGradient(cx, cy, r, Color.argb(150, Color.red(col[2]), Color.green(col[2]), Color.blue(col[2])), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
        }
        bmp = b
        blurred = try { Blur.make(b, UiCfg.blur) } catch (e: Throwable) { b }
    }
}

class BgView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val loc = IntArray(2)
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { Bg.build(w, h) }
    override fun onDraw(c: Canvas) {
        getLocationOnScreen(loc)
        Bg.ox = loc[0]
        Bg.oy = loc[1]
        val b = Bg.bmp ?: return
        c.drawBitmap(b, null, Rect(0, 0, width, height), p)
    }
}

class SpringVal(var x: Float, var target: Float = x) {
    var v = 0f
    fun step(dt: Float, k: Float, c: Float) {
        val n = 4
        val hh = dt / n
        for (i in 0 until n) {
            val a = -k * (x - target) - c * v
            v += a * hh
            x += v * hh
        }
    }
    fun settled(eps: Float): Boolean = Math.abs(x - target) < eps && Math.abs(v) < eps * 20f
}

class GlassDrawer {
    private val lens = Lens()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val sat = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.6f) })
    private val loc = IntArray(2)
    private var bad = false

    fun draw(v: View, c: Canvas, w: Float, h: Float, r: Float, offX: Float, offY: Float, d: Float, dark: Int, full: Boolean) {
        if (w < 2f || h < 2f) return
        v.getLocationOnScreen(loc)
        val sx = loc[0] - Bg.ox + offX
        val sy = loc[1] - Bg.oy + offY
        val bmp = Bg.blurred
        clip.reset()
        clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        if (bmp != null) {
            val dest = RectF(-sx, -sy, -sx + Bg.w, -sy + Bg.h)
            bp.colorFilter = sat
            c.drawBitmap(bmp, null, dest, bp)
            bp.colorFilter = null
            if (full && Build.VERSION.SDK_INT >= 33 && !bad) {
                try { lens.refract(c, p, bmp, dest, w, h, r, d) } catch (e: Throwable) { bad = true }
            }
        }
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = Color.argb((UiCfg.alpha * 0.9f).toInt().coerceIn(0, 255), 255, 255, 255)
        c.drawRect(0f, 0f, w, h, p)
        if (dark > 0) {
            p.color = Color.argb(dark, 0, 0, 0)
            c.drawRect(0f, 0f, w, h, p)
        }
        val rad = maxOf(w, h) / 2f
        p.shader = RadialGradient(w / 2f, h / 2f, rad, intArrayOf(Color.TRANSPARENT, Color.argb(80, 255, 255, 255)), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = LinearGradient(0f, 0f, 0f, h * 0.5f, Color.argb(100, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        c.restore()
        var hl = false
        if (Build.VERSION.SDK_INT >= 33 && !bad) {
            try { lens.highlights(c, p, w, h, r, d); hl = true } catch (e: Throwable) { bad = true }
        }
        if (!hl) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f * d
            p.color = Color.argb(200, 255, 255, 255)
            c.drawRoundRect(0.75f * d, 0.75f * d, w - 0.75f * d, h - 0.75f * d, r, r, p)
        }
        p.style = Paint.Style.FILL
    }
}

object Glyph {
    const val PLAY = 0
    const val PAUSE = 1
    const val PREV = 2
    const val NEXT = 3
    const val SPEAKER = 4
    const val GEAR = 5
    const val TIMER = 6
    const val AIRPODS = 7
    const val MOON = 8
    const val BOLT = 9
    const val RESET = 10
    const val NOTE = 11
    const val CLOSE = 12

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val path2 = Path()
    private val rf = RectF()

    fun draw(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, alpha: Int, d: Float, level: Float = 1f) {
        p.reset()
        p.isAntiAlias = true
        p.color = Color.argb((alpha * 0.5f).toInt(), 255, 255, 255)
        p.maskFilter = BlurMaskFilter(maxOf(2f, s * 0.38f), BlurMaskFilter.Blur.NORMAL)
        shape(c, kind, cx, cy, s, level)
        p.reset()
        p.isAntiAlias = true
        p.shader = LinearGradient(cx, cy - s, cx, cy + s, Color.argb(alpha, 255, 255, 255), Color.argb(alpha, 196, 214, 240), Shader.TileMode.CLAMP)
        p.setShadowLayer(maxOf(1.5f, s * 0.14f), 0f, s * 0.08f, Color.argb(alpha * 90 / 255, 0, 0, 0))
        shape(c, kind, cx, cy, s, level)
        p.reset()
    }

    private fun shape(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, level: Float) {
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.style = Paint.Style.FILL
        when (kind) {
            PLAY -> {
                p.pathEffect = CornerPathEffect(s * 0.25f)
                path.reset()
                path.moveTo(cx - 0.55f * s, cy - 0.8f * s)
                path.lineTo(cx + 0.85f * s, cy)
                path.lineTo(cx - 0.55f * s, cy + 0.8f * s)
                path.close()
                c.drawPath(path, p)
                p.pathEffect = null
            }
            PAUSE -> {
                rf.set(cx - 0.62f * s, cy - 0.8f * s, cx - 0.12f * s, cy + 0.8f * s)
                c.drawRoundRect(rf, 0.18f * s, 0.18f * s, p)
                rf.set(cx + 0.12f * s, cy - 0.8f * s, cx + 0.62f * s, cy + 0.8f * s)
                c.drawRoundRect(rf, 0.18f * s, 0.18f * s, p)
            }
            PREV -> {
                rf.set(cx - 0.9f * s, cy - 0.75f * s, cx - 0.62f * s, cy + 0.75f * s)
                c.drawRoundRect(rf, 0.1f * s, 0.1f * s, p)
                p.pathEffect = CornerPathEffect(s * 0.2f)
                path.reset()
                path.moveTo(cx + 0.85f * s, cy - 0.8f * s)
                path.lineTo(cx - 0.4f * s, cy)
                path.lineTo(cx + 0.85f * s, cy + 0.8f * s)
                path.close()
                c.drawPath(path, p)
                p.pathEffect = null
            }
            NEXT -> {
                rf.set(cx + 0.62f * s, cy - 0.75f * s, cx + 0.9f * s, cy + 0.75f * s)
                c.drawRoundRect(rf, 0.1f * s, 0.1f * s, p)
                p.pathEffect = CornerPathEffect(s * 0.2f)
                path.reset()
                path.moveTo(cx - 0.85f * s, cy - 0.8f * s)
                path.lineTo(cx + 0.4f * s, cy)
                path.lineTo(cx - 0.85f * s, cy + 0.8f * s)
                path.close()
                c.drawPath(path, p)
                p.pathEffect = null
            }
            SPEAKER -> {
                path.reset()
                path.moveTo(cx - 0.9f * s, cy - 0.35f * s)
                path.lineTo(cx - 0.45f * s, cy - 0.35f * s)
                path.lineTo(cx + 0.05f * s, cy - 0.85f * s)
                path.lineTo(cx + 0.05f * s, cy + 0.85f * s)
                path.lineTo(cx - 0.45f * s, cy + 0.35f * s)
                path.lineTo(cx - 0.9f * s, cy + 0.35f * s)
                path.close()
                c.drawPath(path, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.2f * s
                val waves = if (level <= 0.001f) 0 else if (level < 0.34f) 1 else if (level < 0.67f) 2 else 3
                if (waves == 0) {
                    c.drawLine(cx + 0.4f * s, cy - 0.4f * s, cx + 1.0f * s, cy + 0.4f * s, p)
                    c.drawLine(cx + 1.0f * s, cy - 0.4f * s, cx + 0.4f * s, cy + 0.4f * s, p)
                } else {
                    for (i in 1..waves) {
                        val rr = s * (0.4f + 0.38f * i)
                        rf.set(cx - rr + 0.05f * s, cy - rr, cx + rr + 0.05f * s, cy + rr)
                        c.drawArc(rf, -40f, 80f, false, p)
                    }
                }
            }
            GEAR -> {
                path.reset()
                path.fillType = Path.FillType.EVEN_ODD
                path.addCircle(cx, cy, 0.62f * s, Path.Direction.CW)
                path.addCircle(cx, cy, 0.26f * s, Path.Direction.CW)
                c.drawPath(path, p)
                path.fillType = Path.FillType.WINDING
                for (i in 0 until 8) {
                    c.save()
                    c.rotate(i * 45f, cx, cy)
                    rf.set(cx - 0.15f * s, cy - 0.98f * s, cx + 0.15f * s, cy - 0.5f * s)
                    c.drawRoundRect(rf, 0.08f * s, 0.08f * s, p)
                    c.restore()
                }
            }
            TIMER -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.2f * s
                c.drawCircle(cx, cy + 0.12f * s, 0.76f * s, p)
                c.drawLine(cx, cy + 0.12f * s, cx + 0.32f * s, cy - 0.25f * s, p)
                p.style = Paint.Style.FILL
                rf.set(cx - 0.22f * s, cy - 1.0f * s, cx + 0.22f * s, cy - 0.82f * s)
                c.drawRoundRect(rf, 0.08f * s, 0.08f * s, p)
            }
            AIRPODS -> {
                for (sg in intArrayOf(-1, 1)) {
                    val x = cx + sg * 0.5f * s
                    c.drawCircle(x, cy - 0.35f * s, 0.42f * s, p)
                    rf.set(x - 0.11f * s, cy - 0.2f * s, x + 0.11f * s, cy + 0.95f * s)
                    c.drawRoundRect(rf, 0.11f * s, 0.11f * s, p)
                }
            }
            MOON -> {
                path.reset()
                path2.reset()
                path.addCircle(cx - 0.05f * s, cy, 0.85f * s, Path.Direction.CW)
                path2.addCircle(cx + 0.4f * s, cy - 0.3f * s, 0.72f * s, Path.Direction.CW)
                path.op(path2, Path.Op.DIFFERENCE)
                c.drawPath(path, p)
            }
            BOLT -> {
                p.pathEffect = CornerPathEffect(s * 0.08f)
                path.reset()
                path.moveTo(cx + 0.15f * s, cy - 1.0f * s)
                path.lineTo(cx - 0.6f * s, cy + 0.15f * s)
                path.lineTo(cx - 0.05f * s, cy + 0.15f * s)
                path.lineTo(cx - 0.2f * s, cy + 1.0f * s)
                path.lineTo(cx + 0.6f * s, cy - 0.2f * s)
                path.lineTo(cx + 0.05f * s, cy - 0.2f * s)
                path.close()
                c.drawPath(path, p)
                p.pathEffect = null
            }
            RESET -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.2f * s
                rf.set(cx - 0.7f * s, cy - 0.7f * s, cx + 0.7f * s, cy + 0.7f * s)
                c.drawArc(rf, -50f, 290f, false, p)
                p.style = Paint.Style.FILL
                val px = cx + 0.45f * s
                val py = cy - 0.54f * s
                path.reset()
                path.moveTo(px - 0.1f * s, py - 0.5f * s)
                path.lineTo(px + 0.55f * s, py + 0.1f * s)
                path.lineTo(px - 0.2f * s, py + 0.35f * s)
                path.close()
                c.drawPath(path, p)
            }
            NOTE -> {
                rf.set(cx - 0.85f * s, cy + 0.2f * s, cx + 0.05f * s, cy + 0.9f * s)
                c.drawOval(rf, p)
                rf.set(cx - 0.12f * s, cy - 0.85f * s, cx + 0.05f * s, cy + 0.6f * s)
                c.drawRect(rf, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.2f * s
                path.reset()
                path.moveTo(cx - 0.05f * s, cy - 0.8f * s)
                path.quadTo(cx + 0.7f * s, cy - 0.5f * s, cx + 0.6f * s, cy + 0.05f * s)
                c.drawPath(path, p)
            }
            CLOSE -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.24f * s
                c.drawLine(cx - 0.6f * s, cy - 0.6f * s, cx + 0.6f * s, cy + 0.6f * s, p)
                c.drawLine(cx + 0.6f * s, cy - 0.6f * s, cx - 0.6f * s, cy + 0.6f * s, p)
            }
            else -> {}
        }
    }
}

class GlassIcon(ctx: Context, var kind: Int) : View(ctx) {
    private val gd = GlassDrawer()
    private val dens = resources.displayMetrics.density
    var baseDp = 44
    var onClick: (() -> Unit)? = null
    var glyphLevel = 1f

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val s = (baseDp * dens * UiCfg.iSize / 100f).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = if (UiCfg.iStyle == 1) w * 0.32f else w / 2f
        gd.draw(this, c, w, h, r, 0f, 0f, dens, 0, UiCfg.iStyle == 2)
        Glyph.draw(c, kind, w / 2f, h / 2f, w * (if (UiCfg.iStyle == 2) 0.27f else 0.24f), 255, dens, glyphLevel)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animate().scaleX(0.86f).scaleY(0.86f).setDuration(90).setInterpolator(DecelerateInterpolator()).start()
                return true
            }
            MotionEvent.ACTION_UP -> {
                animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(2.4f)).start()
                if (e.x >= 0f && e.x <= width && e.y >= 0f && e.y <= height) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(2.4f)).start()
                return true
            }
        }
        return true
    }
}

class GlassBar(ctx: Context) : LinearLayout(ctx) {
    private val gd = GlassDrawer()
    init { setWillNotDraw(false) }
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        gd.draw(this, c, width.toFloat(), height.toFloat(), height / 2f, 0f, 0f, d, 40, false)
    }
}
