package com.example.iosvolume

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.IBinder

// Screen capture inside SystemUI. Path 1 mirrors SystemUI's own ImageCaptureImpl
// (IWindowManager.captureDisplay + sync listener); path 2 is a direct SurfaceControl-style call.
// Android 17 moved the hidden capture classes from android.window.ScreenCapture to
// android.window.ScreenCaptureInternal, so both names are tried.
object ScreenGrab {
    @Volatile var err = ""
    @Volatile var path = ""
    private var mode = 0
    private var wmSvc: Any? = null
    private var token: IBinder? = null
    private val owners = arrayOf("android.window.ScreenCaptureInternal", "android.window.ScreenCapture", "android.view.SurfaceControl")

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

    private fun findClass(name: String): Class<*>? = try { Class.forName(name) } catch (e: Throwable) { null }

    private fun viaWm(crop: Rect, w: Int, h: Int): Bitmap? {
        try {
            val d = '$'
            var svc = wmSvc
            if (svc == null) {
                svc = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
                wmSvc = svc
            }
            if (svc == null) { err = "нет IWindowManager"; return null }
            var sc: Class<*>? = null
            var bc: Class<*>? = null
            for (n in owners) {
                val b = findClass(n + d + "CaptureArgs" + d + "Builder")
                val s = findClass(n)
                if (b != null && s != null && try { s.getMethod("createSyncCaptureListener"); true } catch (e: Throwable) { false }) {
                    sc = s; bc = b; break
                }
            }
            if (sc == null || bc == null) { err = "нет CaptureArgs.Builder ни в одном из " + owners.joinToString(); return null }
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

    private fun displayToken(): IBinder? {
        val sc = Class.forName("android.view.SurfaceControl")
        try {
            val t = sc.getMethod("getInternalDisplayToken").invoke(null) as? IBinder
            if (t != null) return t
        } catch (e: Throwable) {}
        val ids = sc.getMethod("getPhysicalDisplayIds").invoke(null) as? LongArray
        if (ids != null && ids.isNotEmpty()) {
            return sc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, ids[0]) as? IBinder
        }
        return null
    }

    private fun viaSf(crop: Rect, w: Int, h: Int): Bitmap? {
        try {
            val d = '$'
            if (token == null) token = displayToken()
            val tk = token
            if (tk == null) { err = "нет токена дисплея"; return null }
            var o: Class<*>? = null
            var ac: Class<*>? = null
            var bc: Class<*>? = null
            for (n in owners) {
                val a = findClass(n + d + "DisplayCaptureArgs")
                val b = findClass(n + d + "DisplayCaptureArgs" + d + "Builder")
                val s = findClass(n)
                if (a != null && b != null && s != null) { o = s; ac = a; bc = b; break }
            }
            if (o == null || ac == null || bc == null) { err = "нет DisplayCaptureArgs"; return null }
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
