package com.example.iosvolume

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.IBinder

// Screen capture inside SystemUI. Path 1 mirrors SystemUI's own ImageCaptureImpl
// (IWindowManager.captureDisplay + sync listener); path 2 is the older direct SurfaceControl call.
object ScreenGrab {
    @Volatile var err = ""
    @Volatile var path = ""
    private var mode = 0
    private var wmSvc: Any? = null
    private var token: IBinder? = null
    private var owner: Class<*>? = null
    private var argsCls: Class<*>? = null
    private var bCls: Class<*>? = null

    fun grab(crop: Rect, w: Int, h: Int): Bitmap? {
        if (mode != 2) {
            val b = viaWm(crop, w, h)
            if (b != null) { mode = 1; path = "IWindowManager"; return b }
            val e1 = err
            if (mode == 1) return null
            val b2 = viaSf(crop, w, h)
            if (b2 != null) { mode = 2; path = "SurfaceControl"; return b2 }
            err = "wm: " + e1 + " | sf: " + err
            return null
        }
        return viaSf(crop, w, h)
    }

    private fun viaWm(crop: Rect, w: Int, h: Int): Bitmap? {
        try {
            val d = '$'
            var svc = wmSvc
            if (svc == null) {
                svc = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
                wmSvc = svc
            }
            if (svc == null) { err = "нет IWindowManager"; return null }
            val sc = Class.forName("android.window.ScreenCapture")
            val bc = Class.forName("android.window.ScreenCapture" + d + "CaptureArgs" + d + "Builder")
            val b = bc.getConstructor().newInstance()
            bc.getMethod("setSourceCrop", Rect::class.java).invoke(b, crop)
            val scale = w.toFloat() / crop.width().coerceAtLeast(1)
            try { bc.getMethod("setFrameScale", Float::class.javaPrimitiveType).invoke(b, scale) } catch (e: Throwable) {}
            val args = bc.getMethod("build").invoke(b)
            val lis = sc.getMethod("createSyncCaptureListener").invoke(null)
            val m = svc.javaClass.methods.firstOrNull { it.name == "captureDisplay" && it.parameterTypes.size == 3 }
            if (m == null) { err = "нет captureDisplay(3)"; return null }
            m.invoke(svc, 0, args, lis)
            val gb = lis!!.javaClass.getMethod("getBuffer")
            gb.isAccessible = true
            val buf = gb.invoke(lis)
            if (buf == null) { err = "getBuffer null"; return null }
            val ab = buf.javaClass.getMethod("asBitmap")
            ab.isAccessible = true
            val bmp = ab.invoke(buf) as? Bitmap
            if (bmp == null) { err = "asBitmap null"; return null }
            return bmp.copy(Bitmap.Config.ARGB_8888, false)
        } catch (t: Throwable) {
            val c = t.cause ?: t
            err = c.javaClass.simpleName + ": " + c.message
            return null
        }
    }

    private fun viaSf(crop: Rect, w: Int, h: Int): Bitmap? {
        try {
            val d = '$'
            if (token == null) {
                val sc = Class.forName("android.view.SurfaceControl")
                token = sc.getMethod("getInternalDisplayToken").invoke(null) as? IBinder
            }
            val tk = token
            if (tk == null) { err = "нет токена дисплея"; return null }
            if (owner == null) {
                for (n in arrayOf("android.window.ScreenCapture", "android.view.SurfaceControl")) {
                    try {
                        argsCls = Class.forName(n + d + "DisplayCaptureArgs")
                        bCls = Class.forName(n + d + "DisplayCaptureArgs" + d + "Builder")
                        owner = Class.forName(n)
                        break
                    } catch (e: Throwable) {}
                }
            }
            val o = owner
            val ac = argsCls
            val bc = bCls
            if (o == null || ac == null || bc == null) { err = "нет класса DisplayCaptureArgs"; return null }
            val b = bc.getConstructor(IBinder::class.java).newInstance(tk)
            bc.getMethod("setSourceCrop", Rect::class.java).invoke(b, crop)
            bc.getMethod("setSize", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(b, w, h)
            val args = bc.getMethod("build").invoke(b)
            val buf = o.getMethod("captureDisplay", ac).invoke(null, args)
            if (buf == null) { err = "captureDisplay вернул null"; return null }
            val bmp = buf.javaClass.getMethod("asBitmap").invoke(buf) as? Bitmap
            if (bmp == null) { err = "asBitmap вернул null"; return null }
            return bmp.copy(Bitmap.Config.ARGB_8888, false)
        } catch (t: Throwable) {
            val c = t.cause ?: t
            err = c.javaClass.simpleName + ": " + c.message
            return null
        }
    }
}
