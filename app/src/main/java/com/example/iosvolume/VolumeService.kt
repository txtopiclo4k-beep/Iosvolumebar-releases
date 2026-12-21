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
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

class VolumeService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var panel: GlassPanelView
    private lateinit var lp: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private var cfg = Cfg.S(0, 2, 100, 10, 2, 50, 100, 100)
    private var attached = false
    private var collapsed = false
    private var pending = false
    private var pendingLevel = 0f
    private var attachTime = 0L
    private var lastShot = 0L
    private var lastBackdrop: Bitmap? = null
    private var lastFull: Bitmap? = null
    private var anim: ValueAnimator? = null
    private var heldCode = 0
    private var repeats = 0
    private var curVol = -1
    private var curStream = -1
    private var mixer: GlassBox? = null
    private var mixerOpen = false
    private val dens get() = resources.displayMetrics.density
    private val vertical get() = cfg.pos == 0 || cfg.pos == 2
    private val thin get() = (12 * dens).toInt()
    private val thick get() = (64 * dens * cfg.size / 100f).toInt()
    private val hide = Runnable { fadeOut() }
    private val closeMixer = Runnable { closeMixerNow() }
    private val repeatRun = object : Runnable {
        override fun run() {
            if (heldCode == 0) return
            repeats++
            val moved = step(heldCode, false)
            if (moved && repeats < 60) handler.postDelayed(this, 100) else heldCode = 0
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

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(AUDIO_SERVICE) as AudioManager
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
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun placeLp() {
        val sw = screenW(); val sh = screenH()
        lp.gravity = Gravity.TOP or Gravity.START
        if (vertical) {
            lp.y = (sh - lp.height) * cfg.off / 100
            lp.x = if (cfg.pos == 0) margin() else sw - margin() - lp.width
        } else {
            lp.x = (sw - lp.width) * cfg.off / 100
            lp.y = if (cfg.pos == 1) margin() else sh - margin() - lp.height
        }
    }

    private fun applyLayout(fullThickness: Boolean) {
        val len = length(screenW(), screenH())
        val t = if (fullThickness) thick else (if (vertical) lp.width else lp.height)
        if (vertical) { lp.width = t; lp.height = len } else { lp.width = len; lp.height = t }
        placeLp()
    }

    private fun setShift(f: Float) {
        val px = 20 * dens * f
        panel.translationX = when (cfg.pos) { 0 -> -px; 2 -> px; else -> 0f }
        panel.translationY = when (cfg.pos) { 1 -> -px; 3 -> px; else -> 0f }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastFull = null
        if (attached) {
            panel.backdrop = null
            applyLayout(false)
            wm.updateViewLayout(panel, lp)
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
            if (cfg.style != 2 && Build.VERSION.SDK_INT >= 30) {
                pending = true
                pendingLevel = level
                shot { bmp ->
                    pending = false
                    attach(pendingLevel, bmp)
                }
            } else attach(level, null)
            return
        }
        panel.animate().cancel()
        panel.setLevel(level)
        if (newPress && !collapsed && SystemClock.uptimeMillis() - attachTime > 300) {
            collapsed = true
            animateThick(thin)
        }
        setShift(0f)
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(120).start()
        if (atLimit) panel.bounce()
        handler.postDelayed(hide, cfg.sec * 1000L)
    }

    private fun attach(level: Float, bmp: Bitmap?) {
        anim?.cancel()
        collapsed = false
        applyLayout(true)
        panel.mode = cfg.style
        panel.vertical = vertical
        panel.edge = cfg.pos
        panel.fullThick = thick
        panel.backdrop = bmp
        panel.expand = 1f
        panel.setLevel(level, false)
        panel.alpha = 0f
        panel.scaleX = 1f; panel.scaleY = 1f
        setShift(1f)
        wm.addView(panel, lp)
        attached = true
        attachTime = SystemClock.uptimeMillis()
        panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(260)
            .setInterpolator(OvershootInterpolator(1.4f)).start()
        handler.postDelayed(hide, cfg.sec * 1000L)
    }

    private fun shot(cb: (Bitmap?) -> Unit) {
        val now = SystemClock.uptimeMillis()
        if (now - lastShot < 400) { cb(lastBackdrop); return }
        var done = false
        val fin = { b: Bitmap? -> if (!done) { done = true; cb(b) } }
        handler.postDelayed({ fin(null) }, 500)
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    var out: Bitmap? = null
                    try {
                        val hb = result.hardwareBuffer
                        val full = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        if (full != null) {
                            lastFull = full
                            val len = length(full.width, full.height)
                            val r = Cfg.rect(cfg.pos, full.width, full.height, thick, len, margin(), cfg.off)
                            val crop = Cfg.crop(full, r)
                            if (crop != null) out = Blur.make(crop, cfg.blur)
                        }
                    } catch (e: Exception) { out = null }
                    lastShot = SystemClock.uptimeMillis()
                    lastBackdrop = out
                    fin(out)
                }
                override fun onFailure(errorCode: Int) { fin(lastBackdrop) }
            })
        } catch (e: Exception) { fin(null) }
    }

    private fun animateThick(target: Int) {
        anim?.cancel()
        val from = if (vertical) lp.width else lp.height
        anim = ValueAnimator.ofInt(from, target).apply {
            duration = 280
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                val v = it.animatedValue as Int
                if (vertical) lp.width = v else lp.height = v
                placeLp()
                panel.expand = ((v - thin).toFloat() / (thick - thin).coerceAtLeast(1)).coerceIn(0f, 1f)
                if (attached) wm.updateViewLayout(panel, lp)
            }
            start()
        }
    }

    private fun fadeOut() {
        if (mixerOpen) return
        val px = 16 * dens
        val tx = when (cfg.pos) { 0 -> -px; 2 -> px; else -> 0f }
        val ty = when (cfg.pos) { 1 -> -px; 3 -> px; else -> 0f }
        panel.animate().alpha(0f).translationX(tx).translationY(ty).setDuration(220).withEndAction {
            if (attached && !mixerOpen) { wm.removeView(panel); attached = false }
        }.start()
    }

    private fun openMixer() {
        if (mixerOpen) return
        handler.removeCallbacks(hide)
        val d = dens
        val sc = cfg.msc / 100f
        val box = GlassBox(this)
        box.mode = cfg.style
        box.setPadding((18 * d * sc).toInt(), (14 * d * sc).toInt(), (18 * d * sc).toInt(), (16 * d * sc).toInt())
        val rows = listOf(
            "Музыка и видео" to AudioManager.STREAM_MUSIC,
            "Звонок" to AudioManager.STREAM_RING,
            "Уведомления" to AudioManager.STREAM_NOTIFICATION,
            "Будильник" to AudioManager.STREAM_ALARM,
            "Разговор" to AudioManager.STREAM_VOICE_CALL,
            "Система" to AudioManager.STREAM_SYSTEM
        )
        for ((name, stream) in rows) {
            box.addView(TextView(this).apply {
                text = name; setTextColor(Color.WHITE); textSize = 13f * sc
                setShadowLayer(3f, 0f, 1f, Color.argb(120, 0, 0, 0))
                setPadding((6 * d).toInt(), (10 * d * sc).toInt(), 0, (4 * d).toInt())
            })
            val mx = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            box.addView(GlassPanelView(this).apply {
                mode = cfg.style
                vertical = false
                expand = 1f
                setLevel(am.getStreamVolume(stream).toFloat() / mx, false)
                onLevel = { v ->
                    try { am.setStreamVolume(stream, Math.round(v * mx), 0) } catch (e: SecurityException) {}
                    handler.removeCallbacks(closeMixer)
                    handler.postDelayed(closeMixer, 7000)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (46 * d * sc).toInt()))
        }
        val sw = screenW(); val sh = screenH()
        val wpx = minOf(300 * d * sc, sw * 0.92f).toInt()
        box.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val hpx = box.measuredHeight
        val gap = (margin() + thick + 8 * d).toInt()
        val left: Int; val top: Int
        when (cfg.pos) {
            0 -> { left = gap; top = (sh - hpx) / 2 }
            2 -> { left = sw - gap - wpx; top = (sh - hpx) / 2 }
            1 -> { left = (sw - wpx) / 2; top = gap }
            else -> { left = (sw - wpx) / 2; top = sh - gap - hpx }
        }
        val full = lastFull
        if (full != null && cfg.style != 2) {
            val crop = Cfg.crop(full, Rect(left, top, left + wpx, top + hpx))
            if (crop != null) box.backdrop = Blur.make(crop, cfg.blur)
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
        mixer = box
        box.alpha = 0f
        wm.addView(box, mlp)
        box.animate().alpha(1f).setDuration(180).start()
        mixerOpen = true
        handler.postDelayed(closeMixer, 7000)
    }

    private fun closeMixerNow() {
        handler.removeCallbacks(closeMixer)
        if (mixerOpen) {
            try { wm.removeView(mixer) } catch (e: Exception) {}
            mixer = null
            mixerOpen = false
            handler.postDelayed(hide, cfg.sec * 1000L)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        anim?.cancel()
        closeMixerNow()
        if (attached) { wm.removeView(panel); attached = false }
        super.onDestroy()
    }
}
