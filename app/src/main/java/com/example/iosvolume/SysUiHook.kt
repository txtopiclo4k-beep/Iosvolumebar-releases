package com.example.iosvolume

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

object SysUiHook {
    private var started = false
    private var appRef: Application? = null
    private var classNames = ""
    private val titles = LinkedHashSet<String>()
    private val stages = ArrayList<String>()
    @Volatile private var hideStock = true
    @Volatile private var lastVolume = 0L
    private var lastCfgRead = 0L
    private var lastDiag = 0L

    fun stage(s: String) {
        synchronized(stages) { if (stages.size < 60) stages.add(s) }
        sendDiag(false)
    }

    fun install(cl: ClassLoader) {
        stage("install вызван")
        try {
            XposedHelpers.findAndHookMethod("android.app.Application", cl, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    if (app.packageName == "com.android.systemui") start(app, "Application.onCreate")
                }
            })
        } catch (t: Throwable) { XposedBridge.log(t) }
        try {
            XposedHelpers.findAndHookMethod("android.app.Instrumentation", cl, "callApplicationOnCreate", Application::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    val app = param.args?.getOrNull(0) as? Application ?: return
                    if (app.packageName == "com.android.systemui") start(app, "callApplicationOnCreate")
                }
            })
        } catch (t: Throwable) { XposedBridge.log(t) }
        try {
            val at = Class.forName("android.app.ActivityThread")
            val cur = at.getMethod("currentApplication").invoke(null) as? Application
            if (cur != null && cur.packageName == "com.android.systemui") start(cur, "currentApplication")
        } catch (t: Throwable) {}
        val wmg = XposedHelpers.findClassIfExists("android.view.WindowManagerGlobal", cl)
        if (wmg != null) {
            val cb = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    try { onWindow(param) } catch (t: Throwable) {}
                }
            }
            XposedBridge.hookAllMethods(wmg, "addView", cb)
            XposedBridge.hookAllMethods(wmg, "updateViewLayout", cb)
        }
    }

    private fun neutralize(x: WindowManager.LayoutParams, hide: Boolean) {
        x.flags = (x.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and
            WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv() and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
        x.dimAmount = 0f
        if (Build.VERSION.SDK_INT >= 31) x.setBlurBehindRadius(0)
        if (hide) x.alpha = 0f
    }

    private fun onWindow(param: XC_MethodHook.MethodHookParam) {
        val args = param.args ?: return
        for (x in args) {
            if (x !is WindowManager.LayoutParams) continue
            val t = x.title?.toString() ?: ""
            if (t.contains("iOSVolume")) return
            val isVol = t.contains("olume", true) || x.type == 2020
            val radius = if (Build.VERSION.SDK_INT >= 31) x.blurBehindRadius else 0
            val hasBlur = (x.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0 || radius > 0
            val hasDim = (x.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0 && x.dimAmount > 0f
            val recent = SystemClock.uptimeMillis() - lastVolume < 4000
            if (isVol || (recent && (hasBlur || hasDim))) {
                val info = t + " type=" + x.type + " flags=0x" + Integer.toHexString(x.flags) + " " + x.width + "x" + x.height + " blur=" + radius + " dim=" + x.dimAmount
                val isNew: Boolean
                synchronized(titles) { isNew = titles.size < 40 && titles.add(info) }
                if (isNew) sendDiag(true)
                refreshHide()
                neutralize(x, isVol && hideStock)
            }
        }
    }

    private fun refreshHide() {
        val app = appRef ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastCfgRead < 5000) return
        lastCfgRead = now
        hideStock = RemoteCfg.flag(app, "hide", 1) == 1
    }

    private fun sendDiag(force: Boolean) {
        val app = appRef ?: return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastDiag < 1500) return
        lastDiag = now
        val sb = StringBuilder()
        sb.append("Android ").append(Build.VERSION.SDK_INT).append(" ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append('\n')
        sb.append("Этапы:\n")
        synchronized(stages) { for (s in stages) sb.append(" - ").append(s).append('\n') }
        sb.append("Окна громкости/блюра:\n")
        synchronized(titles) { for (t in titles) sb.append(" - ").append(t).append('\n') }
        sb.append("Классы:\n").append(classNames)
        RemoteCfg.publish(app, sb.toString())
    }

    private fun discover(app: Application) {
        Thread {
            try {
                val sb = StringBuilder()
                var n = 0
                val bdl = Class.forName("dalvik.system.BaseDexClassLoader")
                val plf = bdl.getDeclaredField("pathList"); plf.isAccessible = true
                val pl = plf.get(app.classLoader)
                val elf = pl.javaClass.getDeclaredField("dexElements"); elf.isAccessible = true
                val els = elf.get(pl) as Array<*>
                for (el in els) {
                    if (el == null) continue
                    val df = el.javaClass.getDeclaredField("dexFile"); df.isAccessible = true
                    val dex = df.get(el) ?: continue
                    val ent = dex.javaClass.getMethod("entries").invoke(dex) as java.util.Enumeration<*>
                    while (ent.hasMoreElements() && n < 100) {
                        val name = ent.nextElement().toString()
                        if (name.contains("olume") && !name.contains('$')) { sb.append(" ").append(name).append('\n'); n++ }
                    }
                }
                classNames = sb.toString()
            } catch (t: Throwable) {
                classNames = "ошибка: " + t.javaClass.simpleName + " " + t.message
            }
            sendDiag(true)
        }.start()
    }

    private fun start(app: Application, how: String) {
        if (started) return
        started = true
        appRef = app
        stage("запуск через $how")
        RemoteCfg.publish(app, null)
        sendDiag(true)
        discover(app)
        try {
            val ui = VolumeUi(app)
            ui.logger = { stage(it) }
            stage("VolumeUi создан")
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val st = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                    val v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                    if (st >= 0 && v >= 0) {
                        lastVolume = SystemClock.uptimeMillis()
                        try { ui.onVolume(st, v, "broadcast") } catch (t: Throwable) { XposedBridge.log(t) }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f)
            stage("приёмник VOLUME_CHANGED зарегистрирован")
            startPolling(app, ui)
        } catch (t: Throwable) {
            XposedBridge.log(t)
            stage("ошибка запуска: " + t.javaClass.simpleName + " " + t.message)
        }
    }

    private fun startPolling(app: Application, ui: VolumeUi) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val streams = intArrayOf(3, 2, 5, 4, 0, 1)
        val last = IntArray(streams.size) { try { am.getStreamVolume(streams[it]) } catch (e: Throwable) { -1 } }
        val h = Handler(Looper.getMainLooper())
        h.post(object : Runnable {
            override fun run() {
                var delay = 1000L
                try {
                    if (pm.isInteractive) {
                        delay = 120L
                        for (i in streams.indices) {
                            val v = am.getStreamVolume(streams[i])
                            if (v != last[i]) {
                                last[i] = v
                                lastVolume = SystemClock.uptimeMillis()
                                ui.onVolume(streams[i], v, "poll")
                            }
                        }
                    }
                } catch (t: Throwable) {}
                h.postDelayed(this, delay)
            }
        })
        stage("опрос громкости запущен")
    }
}
