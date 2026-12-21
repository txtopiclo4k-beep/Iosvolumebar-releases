package com.example.iosvolume

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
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
    @Volatile private var hideStock = true
    private var lastCfgRead = 0L

    fun install(cl: ClassLoader) {
        XposedHelpers.findAndHookMethod("android.app.Application", cl, "onCreate", object : XC_MethodHook() {
            override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                val app = param.thisObject as? Application ?: return
                if (app.packageName == "com.android.systemui") start(app)
            }
        })
        val wmg = XposedHelpers.findClassIfExists("android.view.WindowManagerGlobal", cl)
        if (wmg != null) {
            XposedBridge.hookAllMethods(wmg, "addView", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    try { onAddView(param) } catch (t: Throwable) {}
                }
            })
        }
    }

    private fun onAddView(param: XC_MethodHook.MethodHookParam) {
        val args = param.args ?: return
        for (x in args) {
            if (x is WindowManager.LayoutParams) {
                val t = x.title?.toString() ?: ""
                if (t.contains("iOSVolume")) return
                if (t.contains("olume", true)) {
                    val isNew: Boolean
                    synchronized(titles) { isNew = titles.add(t) }
                    if (isNew) sendDiag()
                    refreshHide()
                    if (hideStock) {
                        x.alpha = 0f
                        x.flags = x.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    }
                }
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

    private fun sendDiag() {
        val app = appRef ?: return
        val sb = StringBuilder()
        sb.append("Android ").append(Build.VERSION.SDK_INT).append(" ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append('\n')
        sb.append("Окна Volume:\n")
        synchronized(titles) { for (t in titles) sb.append(" • ").append(t).append('\n') }
        sb.append("Классы:\n").append(classNames)
        RemoteCfg.send(app, "diag", sb.toString())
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
                    while (ent.hasMoreElements() && n < 120) {
                        val name = ent.nextElement().toString()
                        if (name.contains("olume") && !name.contains('$')) { sb.append(" ").append(name).append('\n'); n++ }
                    }
                }
                classNames = sb.toString()
            } catch (t: Throwable) {
                classNames = "ошибка: " + t.javaClass.simpleName + " " + t.message
            }
            sendDiag()
        }.start()
    }

    private fun start(app: Application) {
        if (started) return
        started = true
        appRef = app
        RemoteCfg.send(app, "ping", null)
        discover(app)
        try {
            val ui = VolumeUi(app)
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val st = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                    val v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                    if (st >= 0 && v >= 0) {
                        try { ui.onVolume(st, v) } catch (t: Throwable) { XposedBridge.log(t) }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f)
        } catch (t: Throwable) {
            XposedBridge.log(t)
        }
    }
}
