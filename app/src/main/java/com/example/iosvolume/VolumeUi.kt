package com.example.iosvolume

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

object SurfaceBlur {
    @Volatile var failed = false
    @Volatile var lastError: String? = null
    private var txCls: Class<*>? = null
    private var scCls: Class<*>? = null

    fun apply(v: View, radius: Int, corner: Float): Boolean {
        if (failed) return false
        try {
            val vri = View::class.java.getMethod("getViewRootImpl").invoke(v) ?: return false
            val sc = vri.javaClass.getMethod("getSurfaceControl").invoke(vri) ?: return false
            val sCls = scCls ?: Class.forName("android.view.SurfaceControl").also { scCls = it }
            val tCls = txCls ?: Class.forName("android.view.SurfaceControl\$Transaction").also { txCls = it }
            val isValid = sCls.getMethod("isValid").invoke(sc) as? Boolean ?: false
            if (!isValid) return false
            val tx = tCls.getConstructor().newInstance()
            tCls.getMethod("setBackgroundBlurRadius", sCls, Int::class.javaPrimitiveType).invoke(tx, sc, radius)
            tCls.getMethod("setCornerRadius", sCls, Float::class.javaPrimitiveType).invoke(tx, sc, corner)
            tCls.getMethod("apply").invoke(tx)
            try { tCls.getMethod("close").invoke(tx) } catch (e: Throwable) {}
            return true
        } catch (t: Throwable) {
            val c = t.cause ?: t
            lastError = c.javaClass.simpleName + ": " + c.message
            failed = true
            return false
        }
    }
}

class VolumeUi(private val ctx: Context) {
    private class BlurWin(val view: View, val lp: WindowManager.LayoutParams)

    var logger: ((String) -> Unit)? = null
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private val panel = GlassPanelView(ctx)
    private val lp = WindowManager.LayoutParams()
    private var cfg = Cfg.S(0, 2, 100, 10, 2, 50, 100, 100)
    private var winType = 2020
    private var ePos = 2
    private var eOff = 50
    private var iconOn = true
    private var attached = false
    private var collapsed = false
    private var attachTime = 0L
    private var lastEvent = 0L
    private var lastKey = -1
    private var lastKeyTime = 0L
    private var firstLogged = false
    private var errLogged = false
    private var useSys = false
    private var blurWin: BlurWin? = null
    private var mixerBlur: BlurWin? = null
    private var tickUntil = 0L
    private var tickRunning = false
    private var anim: ValueAnimator? = null
    private var mixer: GlassBox? = null
    private var mixerOpen = false

    private val dens get() = ctx.resources.displayMetrics.density
    private val pad get() = (28 * dens).toInt()
    private val vertical get() = ePos == 0 || ePos == 2
    private val thin get() = (12 * dens).toInt()
    private val thick get() = (64 * dens * cfg.size / 100f).toInt()
    private val hide = Runnable { fadeOut() }
    private val closeMixer = Runnable { closeMixerNow() }
    private val ticker = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!attached || blurWin == null) { tickRunning = false; return }
            syncBlur()
            if (SystemClock.uptimeMillis() < tickUntil) Choreographer.getInstance().postFrameCallback(this)
            else tickRunning = false
        }
    }

    init {
        lp.width = 100
        lp.height = 100
        lp.type = winType
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        lp.format = PixelFormat.TRANSLUCENT
        lp.title = "iOSVolumePanel"
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        panel.setOnLongClickListener { openMixer(); true }
        panel.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(hide)
                    if (collapsed && !mixerOpen) { collapsed = false; animateThick(thick) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (!mixerOpen) { handler.removeCallbacks(hide); handler.postDelayed(hide, cfg.sec * 1000L + 1500L) }
            }
            false
        }
    }

    private fun screenW(): Int = try {
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width() else ctx.resources.displayMetrics.widthPixels
    } catch (e: Throwable) { ctx.resources.displayMetrics.widthPixels }

    private fun screenH(): Int = try {
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height() else ctx.resources.displayMetrics.heightPixels
    } catch (e: Throwable) { ctx.resources.displayMetrics.heightPixels }

    private fun margin() = ((if (vertical) 10 else 28) * dens).toInt()
    private fun length(sw: Int, sh: Int): Int {
        val base = (190 * dens * cfg.plen / 100f).toInt()
        val lim = ((if (vertical) sh else sw) * 0.9f).toInt()
        return minOf(base, lim)
    }
    private fun blurRadiusPx() = (cfg.blur * 2.5f * dens).toInt().coerceIn(1, 400)

    private fun sysAvail(): Boolean {
        if (Build.VERSION.SDK_INT < 31 || SurfaceBlur.failed) return false
        return try { wm.isCrossWindowBlurEnabled } catch (e: Throwable) { false }
    }

    private fun addWin(v: View, p: WindowManager.LayoutParams): Boolean {
        val order = linkedSetOf(winType, 2020, 2024, 2038, 2010)
        for (t in order) {
            try {
                p.type = t
                wm.addView(v, p)
                if (winType != t) logger?.invoke("тип окна $t")
                winType = t
                return true
            } catch (e: Throwable) {
                logger?.invoke("addView type=$t: ${e.javaClass.simpleName} ${e.message}")
            }
        }
        return false
    }

    private fun addBlur(x: Int, y: Int, w: Int, h: Int): BlurWin? {
        if (Build.VERSION.SDK_INT < 31) return null
        return try {
            val v = View(ctx)
            v.setBackgroundColor(Color.argb(10, 255, 255, 255))
            val l = WindowManager.LayoutParams(
                w.coerceAtLeast(1), h.coerceAtLeast(1), winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            l.gravity = Gravity.TOP or Gravity.START
            l.title = "iOSVolumeBlur"
            l.x = x; l.y = y
            if (addWin(v, l)) BlurWin(v, l) else null
        } catch (e: Throwable) {
            logger?.invoke("blur: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }

    private fun dismissBlur(b: BlurWin?) {
        if (b == null) return
        try { wm.removeView(b.view) } catch (e: Throwable) {}
    }

    private fun removeBlur() {
        dismissBlur(blurWin)
        blurWin = null
    }

    private fun reportBlurError() {
        val e = SurfaceBlur.lastError
        if (e != null && !errLogged) { errLogged = true; logger?.invoke("блюр через SurfaceControl не работает: $e") }
    }

    private fun syncBlur() {
        val b = blurWin ?: return
        if (Build.VERSION.SDK_INT < 31) return
        val w = lp.width - 2 * pad
        val h = lp.height - 2 * pad
        if (w <= 0 || h <= 0) return
        val cx = lp.x + pad + w / 2f + panel.translationX
        val cy = lp.y + pad + h / 2f + panel.translationY
        b.lp.x = (cx - w / 2f).toInt()
        b.lp.y = (cy - h / 2f).toInt()
        b.lp.width = w
        b.lp.height = h
        try { wm.updateViewLayout(b.view, b.lp) } catch (e: Throwable) {}
        SurfaceBlur.apply(b.view, (blurRadiusPx() * panel.alpha.coerceIn(0f, 1f)).toInt(), minOf(w, h) / 2f)
        reportBlurError()
    }

    private fun tick(ms: Long) {
        if (blurWin == null) return
        tickUntil = SystemClock.uptimeMillis() + ms
        if (!tickRunning) {
            tickRunning = true
            Choreographer.getInstance().postFrameCallback(ticker)
        }
    }

    private fun placeLp() {
        val sw = screenW(); val sh = screenH()
        val cw = lp.width - 2 * pad
        val ch = lp.height - 2 * pad
        lp.gravity = Gravity.TOP or Gravity.START
        if (vertical) {
            lp.y = (sh - ch) * eOff / 100 - pad
            lp.x = (if (ePos == 0) margin() else sw - margin() - cw) - pad
        } else {
            lp.x = (sw - cw) * eOff / 100 - pad
            lp.y = (if (ePos == 1) margin() else sh - margin() - ch) - pad
        }
    }

    private fun applyLayout() {
        val len = length(screenW(), screenH())
        if (vertical) { lp.width = thick + 2 * pad; lp.height = len + 2 * pad } else { lp.width = len + 2 * pad; lp.height = thick + 2 * pad }
        placeLp()
    }

    private fun setShift(f: Float) {
        val px = 20 * dens * f
        panel.translationX = when (ePos) { 0 -> -px; 2 -> px; else -> 0f }
        panel.translationY = when (ePos) { 1 -> -px; 3 -> px; else -> 0f }
    }

    fun onVolume(stream: Int, value: Int, src: String) {
        val key = stream * 1000 + value
        val now = SystemClock.uptimeMillis()
        if (key == lastKey && now - lastKeyTime < 200) return
        lastKey = key
        lastKeyTime = now
        if (!firstLogged) { firstLogged = true; logger?.invoke("первое событие громкости ($src): stream=$stream value=$value") }
        if (mixerOpen) return
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val level = (value.toFloat() / max).coerceIn(0f, 1f)
        val newPress = now - lastEvent > 400
        lastEvent = now
        handler.post {
            try { show(level, newPress) } catch (t: Throwable) { logger?.invoke("show: " + t.javaClass.simpleName + " " + t.message) }
        }
    }

    private fun show(level: Float, newPress: Boolean) {
        handler.removeCallbacks(hide)
        if (!attached) {
            cfg = RemoteCfg.load(ctx)
            useSys = cfg.style != 2 && sysAvail()
            attach(level)
            return
        }
        panel.animate().cancel()
        panel.setLevel(level)
        if (newPress && !collapsed && SystemClock.uptimeMillis() - attachTime > 300) {
            collapsed = true
            panel.wobble()
            animateThick(thin)
        }
        setShift(0f)
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(120).start()
        if (!collapsed) panel.wobble()
        tick(500)
        handler.postDelayed(hide, cfg.sec * 1000L)
    }

    private fun attach(level: Float) {
        anim?.cancel()
        collapsed = false
        val land = screenW() > screenH()
        ePos = if (land) 1 else cfg.pos
        eOff = if (land) 50 else cfg.off
        iconOn = !land
        applyLayout()
        panel.mode = cfg.style
        panel.vertical = vertical
        panel.reverse = land
        panel.edge = ePos
        panel.pad = pad
        panel.fullThick = thick
        panel.backdrop = null
        panel.expand = if (iconOn) 1f else 0f
        panel.setLevel(level, false)
        panel.alpha = 0f
        panel.scaleX = 1f; panel.scaleY = 1f
        setShift(1f)
        removeBlur()
        if (useSys) {
            val w = lp.width - 2 * pad
            val h = lp.height - 2 * pad
            blurWin = addBlur(lp.x + pad, lp.y + pad, w, h)
            if (blurWin == null) useSys = false
        }
        panel.sys = useSys
        if (!addWin(panel, lp)) { removeBlur(); logger?.invoke("панель не добавлена"); return }
        attached = true
        attachTime = SystemClock.uptimeMillis()
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(260)
            .setInterpolator(OvershootInterpolator(1.4f)).start()
        handler.postDelayed(hide, cfg.sec * 1000L)
        if (useSys) { syncBlur(); tick(700) }
    }

    private fun animateThick(target: Int) {
        anim?.cancel()
        val from = (if (vertical) lp.width else lp.height) - 2 * pad
        anim = ValueAnimator.ofInt(from, target).apply {
            duration = 420
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener {
                val v = (it.animatedValue as Int).coerceAtLeast(2)
                if (vertical) lp.width = v + 2 * pad else lp.height = v + 2 * pad
                placeLp()
                if (iconOn) panel.expand = ((v - thin).toFloat() / (thick - thin).coerceAtLeast(1)).coerceIn(0f, 1f)
                if (attached) {
                    try { wm.updateViewLayout(panel, lp) } catch (e: Throwable) {}
                    syncBlur()
                }
            }
            start()
        }
    }

    private fun fadeOut() {
        if (mixerOpen) return
        val px = 16 * dens
        val tx = when (ePos) { 0 -> -px; 2 -> px; else -> 0f }
        val ty = when (ePos) { 1 -> -px; 3 -> px; else -> 0f }
        tick(360)
        panel.animate().alpha(0f).translationX(tx).translationY(ty).setDuration(220).withEndAction {
            if (attached && !mixerOpen) {
                try { wm.removeView(panel) } catch (e: Throwable) {}
                attached = false
                removeBlur()
            }
        }.start()
    }

    private fun openMixer() {
        if (mixerOpen) return
        handler.removeCallbacks(hide)
        val d = dens
        val sc = cfg.msc / 100f
        val box = GlassBox(ctx)
        box.mode = cfg.style
        box.sys = useSys
        val bp = (14 * d * sc).toInt()
        box.setPadding(bp, bp, bp, (12 * d * sc).toInt())
        val items = listOf(
            Triple(0, "Медиа", AudioManager.STREAM_MUSIC),
            Triple(1, "Звонок", AudioManager.STREAM_RING),
            Triple(2, "Уведомл.", AudioManager.STREAM_NOTIFICATION),
            Triple(3, "Будильн.", AudioManager.STREAM_ALARM),
            Triple(4, "Разговор", AudioManager.STREAM_VOICE_CALL),
            Triple(5, "Система", AudioManager.STREAM_SYSTEM)
        )
        val sw = screenW(); val sh = screenH()
        val maxW = (sw * 0.96f).toInt()
        val sp = (6 * d).toInt()
        val colW = minOf((66 * d * sc).toInt(), (maxW - 2 * bp) / 6)
        val sliderW = minOf((46 * d * sc).toInt(), colW - 2 * sp - 2)
        val sliderH = (180 * d * sc).toInt()
        val iconS = (30 * d * sc).toInt()
        val cols = ArrayList<LinearLayout>()
        for ((kind, name, stream) in items) {
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
            val mx = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val s = GlassPanelView(ctx).apply {
                mode = cfg.style
                vertical = true
                expand = 0f
                pad = sp
                sys = useSys
                setLevel(am.getStreamVolume(stream).toFloat() / mx, false)
                onLevel = { v ->
                    try { am.setStreamVolume(stream, Math.round(v * mx), 0) } catch (e: Throwable) {}
                    handler.removeCallbacks(closeMixer)
                    handler.postDelayed(closeMixer, 7000)
                }
            }
            col.addView(s, LinearLayout.LayoutParams(sliderW + 2 * sp, sliderH + 2 * sp))
            val ic = VIcon(ctx, kind).apply { gradient = true }
            col.addView(ic, LinearLayout.LayoutParams(iconS, iconS).apply { topMargin = (2 * d).toInt() })
            col.addView(TextView(ctx).apply {
                text = name; textSize = 12f * sc; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setSingleLine(true)
                setShadowLayer(3f, 0f, 1f, Color.argb(140, 0, 0, 0))
            })
            box.addView(col, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
            cols.add(col)
        }
        val wpx = colW * 6 + bp * 2
        box.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val hpx = box.measuredHeight
        box.layout(0, 0, wpx, hpx)
        val gap = (margin() + thick + 8 * d).toInt()
        val left: Int; val top0: Int
        when (ePos) {
            0 -> { left = gap; top0 = (sh - hpx) / 2 }
            2 -> { left = (sw - gap - wpx).coerceAtLeast(0); top0 = (sh - hpx) / 2 }
            1 -> { left = (sw - wpx) / 2; top0 = gap }
            else -> { left = (sw - wpx) / 2; top0 = sh - gap - hpx }
        }
        val top = top0.coerceIn(0, maxOf(0, sh - hpx))
        mixer = box
        if (useSys) {
            val mb = addBlur(left, top, wpx, hpx)
            mixerBlur = mb
            if (mb != null) {
                val rad = blurRadiusPx()
                val corner = 26 * d
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 260
                    addUpdateListener { SurfaceBlur.apply(mb.view, (rad * it.animatedFraction).toInt(), corner) }
                    start()
                }
            }
        }
        val mlp = WindowManager.LayoutParams()
        mlp.width = wpx
        mlp.height = hpx
        mlp.type = winType
        mlp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        mlp.format = PixelFormat.TRANSLUCENT
        mlp.title = "iOSVolumeMixer"
        mlp.gravity = Gravity.TOP or Gravity.START
        mlp.x = left; mlp.y = top
        box.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) closeMixerNow()
            false
        }
        box.alpha = 0f
        box.scaleX = 0.9f; box.scaleY = 0.9f
        if (!addWin(box, mlp)) { dismissBlur(mixerBlur); mixerBlur = null; mixer = null; return }
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        cols.forEachIndexed { i, col ->
            col.alpha = 0f
            col.translationY = 24 * d
            col.animate().alpha(1f).translationY(0f).setStartDelay(60L + i * 45L).setDuration(320)
                .setInterpolator(OvershootInterpolator(1.3f)).start()
        }
        mixerOpen = true
        handler.postDelayed(closeMixer, 7000)
    }

    private fun closeMixerNow() {
        handler.removeCallbacks(closeMixer)
        if (mixerOpen) {
            val b = mixer
            val mb = mixerBlur
            mixer = null
            mixerBlur = null
            mixerOpen = false
            if (b != null) {
                b.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(160).withEndAction {
                    try { wm.removeView(b) } catch (e: Throwable) {}
                    dismissBlur(mb)
                }.start()
            } else {
                dismissBlur(mb)
            }
            handler.postDelayed(hide, cfg.sec * 1000L)
        }
    }
}
