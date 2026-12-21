package com.example.iosvolume

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class VolumeService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var panel: GlassPanelView
    private lateinit var lp: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private var cfg = Cfg.S(0, 2, 100, 10, 2, 50)
    private var attached = false
    private var collapsed = false
    private var pending = false
    private var pendingLevel = 0f
    private var attachTime = 0L
    private var lastShot = 0L
    private var lastBackdrop: Bitmap? = null
    private var anim: ValueAnimator? = null
    private var heldCode = 0
    private var repeats = 0
    private var mixer: LinearLayout? = null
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
            if (moved && repeats < 45) handler.postDelayed(this, 110) else heldCode = 0
        }
    }

    private fun screenW() = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width() else resources.displayMetrics.widthPixels
    private fun screenH() = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height() else resources.displayMetrics.heightPixels
    private fun margin() = ((if (vertical) 10 else 28) * dens).toInt()
    private fun length(sw: Int, sh: Int): Int {
        val base = (190 * dens * cfg.size / 100f).toInt()
        val lim = ((if (vertical) sh else sw) * 0.62f).toInt()
        return minOf(base, lim)
    }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        panel = GlassPanelView(this)
        panel.setOnClickListener { openMixer() }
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
                val moved = step(code, true)
                heldCode = code
                if (moved) handler.postDelayed(repeatRun, 380) else heldCode = 0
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
        val before = am.getStreamVolume(stream)
        am.adjustStreamVolume(
            stream,
            if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            0
        )
        val after = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        show(after.toFloat() / max, after == before, newPress)
        return after != before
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 26 * d
                setColor(Color.argb(240, 28, 28, 32))
                setStroke((1 * d).toInt(), Color.argb(90, 255, 255, 255))
            }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply {
            text = "Громкость"; setTextColor(Color.WHITE); textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply {
            text = "✕"; setTextColor(Color.WHITE); textSize = 20f
            setPadding((12 * d).toInt(), 0, (4 * d).toInt(), 0)
            setOnClickListener { closeMixerNow() }
        })
        root.addView(head)
        val rows = listOf(
            "Музыка и видео" to AudioManager.STREAM_MUSIC,
            "Звонок" to AudioManager.STREAM_RING,
            "Уведомления" to AudioManager.STREAM_NOTIFICATION,
            "Будильник" to AudioManager.STREAM_ALARM,
            "Разговор" to AudioManager.STREAM_VOICE_CALL,
            "Система" to AudioManager.STREAM_SYSTEM
        )
        for ((name, stream) in rows) {
            root.addView(TextView(this).apply {
                text = name; setTextColor(Color.argb(200, 255, 255, 255)); textSize = 13f
                setPadding(0, (10 * d).toInt(), 0, 0)
            })
            root.addView(SeekBar(this).apply {
                max = am.getStreamMaxVolume(stream)
                progress = am.getStreamVolume(stream)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        try { am.setStreamVolume(stream, p, 0) } catch (e: SecurityException) {}
                        handler.removeCallbacks(closeMixer)
                        handler.postDelayed(closeMixer, 7000)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
        }
        val sw = screenW()
        val mlp = WindowManager.LayoutParams(
            minOf(300 * d, sw * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        val gap = (margin() + thick + 8 * d).toInt()
        when (cfg.pos) {
            0 -> { mlp.gravity = Gravity.START or Gravity.CENTER_VERTICAL; mlp.x = gap }
            2 -> { mlp.gravity = Gravity.END or Gravity.CENTER_VERTICAL; mlp.x = gap }
            1 -> { mlp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; mlp.y = gap }
            else -> { mlp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; mlp.y = gap }
        }
        mixer = root
        wm.addView(root, mlp)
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
