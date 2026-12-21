package com.example.iosvolume

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

class Shot(val bmp: Bitmap, val ox: Int, val oy: Int, val clean: Boolean)

class VolumeService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var panel: GlassPanelView
    private lateinit var lp: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private var cfg = Cfg.S(0, 2, 100, 10, 2, 50, 100, 100)
    private var live = true
    private var attached = false
    private var collapsed = false
    private var pending = false
    private var pendingLevel = 0f
    private var attachTime = 0L
    private var lastShot = 0L
    private var lastBackdrop: Bitmap? = null
    private var lastKey = ""
    private var lastS: Shot? = null
    private var refreshing = false
    private var idling = false
    private var dirty = true
    private var retries = 0
    private var windowOk = Build.VERSION.SDK_INT >= 34
    private var sysNow = false
    private var useSys = false
    private var blurPair: Pair<View, WindowManager.LayoutParams>? = null
    private var mixerBlur: Pair<View, WindowManager.LayoutParams>? = null
    private var tickUntil = 0L
    private var tickRunning = false
    private var anim: ValueAnimator? = null
    private var heldCode = 0
    private var repeats = 0
    private var curVol = -1
    private var curStream = -1
    private var mixer: GlassBox? = null
    private var mixerOpen = false
    private var mixerRect = Rect()
    private val mixerSliders = ArrayList<Pair<GlassPanelView, Rect>>()
    private val dens get() = resources.displayMetrics.density
    private val pad get() = (28 * dens).toInt()
    private val vertical get() = cfg.pos == 0 || cfg.pos == 2
    private val thin get() = (12 * dens).toInt()
    private val thick get() = (64 * dens * cfg.size / 100f).toInt()
    private val hide = Runnable { fadeOut() }
    private val closeMixer = Runnable { closeMixerNow() }
    private val refreshRun = Runnable { refresh() }
    private val idleRun = Runnable { idleCapture() }
    private val repeatRun = object : Runnable {
        override fun run() {
            if (heldCode == 0) return
            repeats++
            val moved = step(heldCode, false)
            if (moved && repeats < 60) handler.postDelayed(this, 100) else heldCode = 0
        }
    }
    private val ticker = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!attached || blurPair == null) { tickRunning = false; return }
            syncBlur()
            if (SystemClock.uptimeMillis() < tickUntil) Choreographer.getInstance().postFrameCallback(this)
            else tickRunning = false
        }
    }

    private fun screenW() = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width() else resources.displayMetrics.widthPixels
    private fun screenH() = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height() else resources.displayMetrics.heightPixels
    private fun margin() = ((if (vertical) 10 else 28) * dens).toInt()
    private fun length(sw: Int, sh: Int): Int {
        val base = (190 * dens * cfg.plen / 100f).toInt()
        val lim = ((if (vertical) sh else sw) * 0.9f).toInt()
        return minOf(base, lim)
    }
    private fun key() = "${cfg.pos}-${cfg.size}-${cfg.plen}-${cfg.off}-${cfg.blur}-${cfg.style}"
    private fun blurRadiusPx() = (cfg.blur * 2.5f * dens).toInt().coerceIn(1, 400)

    private fun sysAvail(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        return try { wm.isCrossWindowBlurEnabled } catch (e: Exception) { false }
    }

    private fun addBlur(x: Int, y: Int, w: Int, h: Int, radius: Int): Pair<View, WindowManager.LayoutParams>? {
        if (Build.VERSION.SDK_INT < 31) return null
        return try {
            val v = View(this)
            v.setBackgroundColor(Color.argb(6, 255, 255, 255))
            val l = WindowManager.LayoutParams(
                w.coerceAtLeast(1), h.coerceAtLeast(1),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                PixelFormat.TRANSLUCENT
            )
            l.gravity = Gravity.TOP or Gravity.START
            l.x = x; l.y = y
            l.setBlurBehindRadius(radius)
            wm.addView(v, l)
            Pair(v, l)
        } catch (e: Exception) { null }
    }

    private fun removeBlur() {
        val pr = blurPair ?: return
        try { wm.removeView(pr.first) } catch (e: Exception) {}
        blurPair = null
    }

    private fun syncBlur() {
        val pr = blurPair ?: return
        if (Build.VERSION.SDK_INT < 31) return
        val w = lp.width - 2 * pad
        val h = lp.height - 2 * pad
        if (w <= 0 || h <= 0) return
        val t = minOf(w, h).toFloat()
        val r = t / 2f
        val long = maxOf(w, h).toFloat()
        val sw = t * 0.9f
        val sl = (long - r * 1.12f).coerceAtLeast(sw)
        val bw = if (vertical) sw else sl
        val bh = if (vertical) sl else sw
        val cx = lp.x + pad + w / 2f + panel.translationX
        val cy = lp.y + pad + h / 2f + panel.translationY
        val l = pr.second
        l.x = (cx - bw / 2f).toInt()
        l.y = (cy - bh / 2f).toInt()
        l.width = bw.toInt().coerceAtLeast(1)
        l.height = bh.toInt().coerceAtLeast(1)
        l.setBlurBehindRadius((blurRadiusPx() * panel.alpha.coerceIn(0f, 1f)).toInt())
        try { wm.updateViewLayout(pr.first, l) } catch (e: Exception) {}
    }

    private fun tick(ms: Long) {
        if (blurPair == null) return
        tickUntil = SystemClock.uptimeMillis() + ms
        if (!tickRunning) {
            tickRunning = true
            Choreographer.getInstance().postFrameCallback(ticker)
        }
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        sysNow = sysAvail()
        panel = GlassPanelView(this)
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
        lp = WindowManager.LayoutParams(
            100, 100,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun placeLp() {
        val sw = screenW(); val sh = screenH()
        val cw = lp.width - 2 * pad
        val ch = lp.height - 2 * pad
        lp.gravity = Gravity.TOP or Gravity.START
        if (vertical) {
            lp.y = (sh - ch) * cfg.off / 100 - pad
            lp.x = (if (cfg.pos == 0) margin() else sw - margin() - cw) - pad
        } else {
            lp.x = (sw - cw) * cfg.off / 100 - pad
            lp.y = (if (cfg.pos == 1) margin() else sh - margin() - ch) - pad
        }
    }

    private fun applyLayout(fullThickness: Boolean) {
        val len = length(screenW(), screenH())
        val ct = if (fullThickness) thick else (if (vertical) lp.width else lp.height) - 2 * pad
        if (vertical) { lp.width = ct + 2 * pad; lp.height = len + 2 * pad } else { lp.width = len + 2 * pad; lp.height = ct + 2 * pad }
        placeLp()
    }

    private fun setShift(f: Float) {
        val px = 20 * dens * f
        panel.translationX = when (cfg.pos) { 0 -> -px; 2 -> px; else -> 0f }
        panel.translationY = when (cfg.pos) { 1 -> -px; 3 -> px; else -> 0f }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastS = null
        lastBackdrop = null
        dirty = true
        if (attached) {
            panel.backdrop = null
            applyLayout(false)
            wm.updateViewLayout(panel, lp)
            syncBlur()
        }
        closeMixerNow()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                handler.removeCallbacks(repeatRun)
                repeats = 0
                heldCode = code
                step(code, true)
                handler.postDelayed(repeatRun, 350)
            }
        } else if (event.action == KeyEvent.ACTION_UP && heldCode == code) {
            heldCode = 0
            handler.removeCallbacks(repeatRun)
        }
        return true
    }

    private fun step(code: Int, newPress: Boolean): Boolean {
        val stream = if (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION)
            AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
        if (newPress || stream != curStream || curVol < 0) {
            curVol = am.getStreamVolume(stream)
            curStream = stream
        }
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val min = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(stream) else 0
        val target = (curVol + (if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1)).coerceIn(min, max)
        val moved = target != curVol
        if (moved) {
            try {
                am.setStreamVolume(stream, target, 0)
            } catch (e: SecurityException) {
                am.adjustStreamVolume(stream, if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
            }
            curVol = target
        }
        show(target.toFloat() / max, !moved, newPress)
        return moved
    }

    private fun show(level: Float, atLimit: Boolean, newPress: Boolean) {
        handler.removeCallbacks(hide)
        if (pending) { pendingLevel = level; return }
        if (!attached) {
            cfg = Cfg.load(this)
            live = Cfg.get(this, "live", 1) == 1
            sysNow = sysAvail()
            useSys = sysNow && cfg.style != 2
            if (lastKey != key()) { lastBackdrop = null; lastKey = key() }
            val fast = cfg.style != 2 && Build.VERSION.SDK_INT >= 34 && windowOk
            if (cfg.style == 2 || Build.VERSION.SDK_INT < 30 || useSys) {
                attach(level, null)
            } else if (fast || (!dirty && lastBackdrop != null)) {
                attach(level, lastBackdrop)
            } else {
                pending = true
                pendingLevel = level
                shot { bmp ->
                    pending = false
                    attach(pendingLevel, bmp)
                }
            }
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
        if (atLimit) panel.bounce() else if (!collapsed) panel.wobble()
        tick(500)
        handler.postDelayed(hide, cfg.sec * 1000L)
    }

    private fun attach(level: Float, bmp: Bitmap?) {
        anim?.cancel()
        collapsed = false
        applyLayout(true)
        panel.mode = cfg.style
        panel.vertical = vertical
        panel.edge = cfg.pos
        panel.pad = pad
        panel.fullThick = thick
        panel.backdrop = bmp
        panel.expand = 1f
        panel.setLevel(level, false)
        panel.alpha = 0f
        panel.scaleX = 1f; panel.scaleY = 1f
        setShift(1f)
        removeBlur()
        if (useSys) {
            blurPair = addBlur(lp.x + pad, lp.y + pad, lp.width - 2 * pad, lp.height - 2 * pad, 0)
            if (blurPair == null) useSys = false
        }
        panel.sys = useSys
        wm.addView(panel, lp)
        attached = true
        attachTime = SystemClock.uptimeMillis()
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(260)
            .setInterpolator(OvershootInterpolator(1.4f)).start()
        handler.postDelayed(hide, cfg.sec * 1000L)
        retries = 0
        if (useSys) { syncBlur(); tick(600) } else startRefresh()
    }

    private fun toBitmap(result: ScreenshotResult): Bitmap? {
        return try {
            val hb = result.hardwareBuffer
            val b = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
            hb.close()
            b
        } catch (e: Exception) { null }
    }

    private fun grabFull(cb: (Shot?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val b = toBitmap(result)
                    cb(if (b != null) Shot(b, 0, 0, false) else null)
                }
                override fun onFailure(errorCode: Int) { cb(null) }
            })
        } catch (e: Exception) { cb(null) }
    }

    private fun pickWindow(): AccessibilityWindowInfo? {
        return try {
            val sw = screenW(); val sh = screenH()
            val r = Cfg.rect(cfg.pos, sw, sh, thick, length(sw, sh), margin(), cfg.off)
            val cx = r.centerX(); val cy = r.centerY()
            val b = Rect()
            windows.filter { w ->
                w.getBoundsInScreen(b)
                w.type == AccessibilityWindowInfo.TYPE_APPLICATION && b.contains(cx, cy)
            }.maxByOrNull { it.layer }
        } catch (e: Exception) { null }
    }

    private fun grab(cb: (Shot?) -> Unit) {
        if (Build.VERSION.SDK_INT >= 34 && windowOk) {
            val w = pickWindow()
            if (w != null) {
                val b = Rect()
                w.getBoundsInScreen(b)
                try {
                    takeScreenshotOfWindow(w.id, mainExecutor, object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val bmp = toBitmap(result)
                            cb(if (bmp != null) Shot(bmp, b.left, b.top, true) else null)
                        }
                        override fun onFailure(errorCode: Int) {
                            if (errorCode != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) windowOk = false
                            cb(null)
                        }
                    })
                    return
                } catch (e: Exception) { windowOk = false }
            }
        }
        if (attached || mixerOpen) { cb(null); return }
        grabFull(cb)
    }

    private fun backdropFrom(s: Shot): Bitmap? {
        val sw = screenW(); val sh = screenH()
        val r = Cfg.rect(cfg.pos, sw, sh, thick, length(sw, sh), margin(), cfg.off)
        r.offset(-s.ox, -s.oy)
        val crop = Cfg.crop(s.bmp, r) ?: return null
        return Blur.make(crop, cfg.blur)
    }

    private fun shot(cb: (Bitmap?) -> Unit) {
        var done = false
        val fin = { b: Bitmap? -> if (!done) { done = true; cb(b) } }
        handler.postDelayed({ fin(lastBackdrop) }, 220)
        grab { s ->
            if (s != null) {
                lastS = s
                lastBackdrop = try { backdropFrom(s) } catch (e: Exception) { null }
                lastShot = SystemClock.uptimeMillis()
                dirty = false
            }
            fin(lastBackdrop)
        }
    }

    private fun liveOn() = live && !useSys && cfg.style != 2 && Build.VERSION.SDK_INT >= 34 && windowOk

    private fun startRefresh() {
        handler.removeCallbacks(refreshRun)
        if (!useSys && cfg.style != 2 && Build.VERSION.SDK_INT >= 34 && windowOk) handler.postDelayed(refreshRun, 30)
    }

    private fun refresh() {
        if (!(attached || mixerOpen) || refreshing || useSys) return
        refreshing = true
        grab { s ->
            refreshing = false
            if (s != null && s.clean) {
                lastS = s
                lastShot = SystemClock.uptimeMillis()
                dirty = false
                try {
                    if (attached) {
                        val b = backdropFrom(s)
                        if (b != null) { panel.backdrop = b; lastBackdrop = b; panel.invalidate() }
                    }
                    if (mixerOpen) updateMixerBackdrop(s)
                } catch (e: Exception) {}
            }
            handler.removeCallbacks(refreshRun)
            if (attached || mixerOpen) {
                if (s == null && retries < 4) { retries++; handler.postDelayed(refreshRun, 360) }
                else if (liveOn() && s != null) handler.postDelayed(refreshRun, 340)
            }
        }
    }

    private fun idleCapture() {
        if (attached || mixerOpen || pending || idling || sysNow) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        val now = SystemClock.uptimeMillis()
        if (now - lastShot < 700) { handler.removeCallbacks(idleRun); handler.postDelayed(idleRun, 700 - (now - lastShot)); return }
        cfg = Cfg.load(this)
        if (cfg.style == 2 || Build.VERSION.SDK_INT < 30) return
        idling = true
        grab { s ->
            idling = false
            if (s != null && !attached && !mixerOpen) {
                lastS = s
                lastBackdrop = try { backdropFrom(s) } catch (e: Exception) { null }
                lastKey = key()
                lastShot = SystemClock.uptimeMillis()
                dirty = false
            }
        }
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
                panel.expand = ((v - thin).toFloat() / (thick - thin).coerceAtLeast(1)).coerceIn(0f, 1f)
                if (attached) { wm.updateViewLayout(panel, lp); syncBlur() }
            }
            start()
        }
    }

    private fun fadeOut() {
        if (mixerOpen) return
        val px = 16 * dens
        val tx = when (cfg.pos) { 0 -> -px; 2 -> px; else -> 0f }
        val ty = when (cfg.pos) { 1 -> -px; 3 -> px; else -> 0f }
        tick(360)
        panel.animate().alpha(0f).translationX(tx).translationY(ty).setDuration(220).withEndAction {
            if (attached && !mixerOpen) { wm.removeView(panel); attached = false; removeBlur() }
        }.start()
    }

    private fun cropShot(s: Shot, r: Rect): Bitmap? {
        val rr = Rect(r)
        rr.offset(-s.ox, -s.oy)
        return Cfg.crop(s.bmp, rr)
    }

    private fun updateMixerBackdrop(s: Shot) {
        val box = mixer ?: return
        if (cfg.style == 2 || useSys) return
        val c = cropShot(s, mixerRect)
        if (c != null) { box.backdrop = Blur.make(c, cfg.blur); box.invalidate() }
        for ((sl, r) in mixerSliders) {
            val sc = cropShot(s, r)
            if (sc != null) {
                sl.fullThick = r.width()
                sl.edge = 0
                sl.backdrop = Blur.make(sc, cfg.blur)
                sl.invalidate()
            }
        }
    }

    private fun openMixer() {
        if (mixerOpen) return
        handler.removeCallbacks(hide)
        val d = dens
        val sc = cfg.msc / 100f
        val box = GlassBox(this)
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
        val sliders = ArrayList<Pair<GlassPanelView, LinearLayout>>()
        for ((kind, name, stream) in items) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
            val mx = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val s = GlassPanelView(this).apply {
                mode = cfg.style
                vertical = true
                expand = 0f
                pad = sp
                sys = useSys
                setLevel(am.getStreamVolume(stream).toFloat() / mx, false)
                onLevel = { v ->
                    try { am.setStreamVolume(stream, Math.round(v * mx), 0) } catch (e: SecurityException) {}
                    handler.removeCallbacks(closeMixer)
                    handler.postDelayed(closeMixer, 7000)
                }
            }
            col.addView(s, LinearLayout.LayoutParams(sliderW + 2 * sp, sliderH + 2 * sp))
            val ic = VIcon(this, kind).apply { gradient = true }
            col.addView(ic, LinearLayout.LayoutParams(iconS, iconS).apply { topMargin = (2 * d).toInt() })
            col.addView(TextView(this).apply {
                text = name; textSize = 12f * sc; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setSingleLine(true)
                setShadowLayer(3f, 0f, 1f, Color.argb(140, 0, 0, 0))
            })
            box.addView(col, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
            sliders.add(Pair(s, col))
        }
        val wpx = colW * 6 + bp * 2
        box.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val hpx = box.measuredHeight
        box.layout(0, 0, wpx, hpx)
        val gap = (margin() + thick + 8 * d).toInt()
        val left: Int; val top: Int
        when (cfg.pos) {
            0 -> { left = gap; top = (sh - hpx) / 2 }
            2 -> { left = (sw - gap - wpx).coerceAtLeast(0); top = (sh - hpx) / 2 }
            1 -> { left = (sw - wpx) / 2; top = gap }
            else -> { left = (sw - wpx) / 2; top = sh - gap - hpx }
        }
        mixerRect = Rect(left, top, left + wpx, top + hpx)
        mixerSliders.clear()
        for ((s, col) in sliders) {
            val l = left + col.left + s.left + sp
            val t = top + col.top + s.top + sp
            mixerSliders.add(Pair(s, Rect(l, t, l + s.width - 2 * sp, t + s.height - 2 * sp)))
        }
        mixer = box
        val full = lastS
        if (full != null && !useSys) updateMixerBackdrop(full)
        if (useSys) {
            val ins = (8 * d).toInt()
            val mb = addBlur(left + ins, top + ins, wpx - 2 * ins, hpx - 2 * ins, 0)
            mixerBlur = mb
            if (mb != null && Build.VERSION.SDK_INT >= 31) {
                val rad = blurRadiusPx()
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 240
                    addUpdateListener {
                        mb.second.setBlurBehindRadius((rad * it.animatedFraction).toInt())
                        try { wm.updateViewLayout(mb.first, mb.second) } catch (e: Exception) {}
                    }
                    start()
                }
            }
        }
        val mlp = WindowManager.LayoutParams(
            wpx, hpx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        mlp.gravity = Gravity.TOP or Gravity.START
        mlp.x = left; mlp.y = top
        box.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) closeMixerNow()
            false
        }
        box.alpha = 0f
        box.scaleX = 0.9f; box.scaleY = 0.9f
        wm.addView(box, mlp)
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        sliders.forEachIndexed { i, pr ->
            val col = pr.second
            col.alpha = 0f
            col.translationY = 24 * d
            col.animate().alpha(1f).translationY(0f).setStartDelay(60L + i * 45L).setDuration(320)
                .setInterpolator(OvershootInterpolator(1.3f)).start()
        }
        mixerOpen = true
        handler.postDelayed(closeMixer, 7000)
        retries = 0
        if (!useSys) startRefresh()
    }

    private fun closeMixerNow() {
        handler.removeCallbacks(closeMixer)
        if (mixerOpen) {
            val b = mixer
            val mb = mixerBlur
            mixer = null
            mixerBlur = null
            mixerSliders.clear()
            mixerOpen = false
            if (b != null) {
                b.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(160).withEndAction {
                    try { wm.removeView(b) } catch (e: Exception) {}
                    if (mb != null) { try { wm.removeView(mb.first) } catch (e: Exception) {} }
                }.start()
            } else if (mb != null) {
                try { wm.removeView(mb.first) } catch (e: Exception) {}
            }
            handler.postDelayed(hide, cfg.sec * 1000L)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (sysNow) return
        dirty = true
        if (attached || mixerOpen || pending) return
        handler.removeCallbacks(idleRun)
        handler.postDelayed(idleRun, 350)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        anim?.cancel()
        closeMixerNow()
        if (attached) { wm.removeView(panel); attached = false }
        removeBlur()
        super.onDestroy()
    }
}
