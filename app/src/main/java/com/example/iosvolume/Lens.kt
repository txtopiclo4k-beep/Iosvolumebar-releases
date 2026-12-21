/*
   Lens parameters and drawing built on shaders adapted from Kyant0/AndroidLiquidGlass
   (Apache License 2.0, Copyright 2025 Kyant). See THIRD_PARTY_NOTICES.md and LiquidGlass.kt.
 */
package com.example.iosvolume

import android.graphics.*
import android.os.Build

object Dbg {
    @Volatile var err = ""
    @Volatile var draws = 0
}

class Lens {
    private var refr: RuntimeShader? = null
    private var hiA: RuntimeShader? = null
    private var hiB: RuntimeShader? = null
    private val sat = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.6f) })

    fun refract(c: Canvas, p: Paint, bmp: Bitmap, dest: RectF, w: Float, h: Float, r: Float, d: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        try {
            val bs = BitmapShader(bmp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
            bs.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            val m = Matrix()
            m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), dest, Matrix.ScaleToFit.FILL)
            bs.setLocalMatrix(m)
            val rs = refr ?: RuntimeShader(LiquidGlassSrc.REFRACT).also { refr = it }
            val mn = minOf(w, h)
            rs.setInputShader("content", bs)
            rs.setFloatUniform("size", w, h)
            rs.setFloatUniform("offset", 0f, 0f)
            rs.setFloatUniform("cornerRadii", r, r, r, r)
            rs.setFloatUniform("refractionHeight", minOf(24f * d, mn * 0.5f))
            rs.setFloatUniform("refractionAmount", minOf(20f * d, mn * 0.55f))
            rs.setFloatUniform("depthEffect", 0.3f)
            rs.setFloatUniform("chromaticAberration", 0.8f)
            p.shader = rs
            p.colorFilter = sat
            p.style = Paint.Style.FILL
            c.drawRoundRect(0f, 0f, w, h, r, r, p)
            p.shader = null
            p.colorFilter = null
            Dbg.draws++
            return true
        } catch (t: Throwable) {
            Dbg.err = "lens: " + t.javaClass.simpleName + " " + t.message
            p.shader = null
            p.colorFilter = null
            throw t
        }
    }

    private fun hi(sh: RuntimeShader, c: Canvas, p: Paint, w: Float, h: Float, r: Float, color: Int, angle: Float, falloff: Float, sw: Float) {
        sh.setFloatUniform("size", w, h)
        sh.setFloatUniform("cornerRadii", r, r, r, r)
        sh.setColorUniform("color", color)
        sh.setFloatUniform("angle", angle)
        sh.setFloatUniform("falloff", falloff)
        p.shader = sh
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        val o = sw / 2f
        c.drawRoundRect(o, o, w - o, h - o, maxOf(0f, r - o), maxOf(0f, r - o), p)
        p.shader = null
    }

    fun highlights(c: Canvas, p: Paint, w: Float, h: Float, r: Float, d: Float) {
        if (Build.VERSION.SDK_INT < 33) return
        try {
            val a = hiA ?: RuntimeShader(LiquidGlassSrc.HIGHLIGHT).also { hiA = it }
            val b = hiB ?: RuntimeShader(LiquidGlassSrc.HIGHLIGHT).also { hiB = it }
            hi(a, c, p, w, h, r, Color.argb(240, 255, 255, 255), 0.785f, 1.4f, 2f * d)
            hi(b, c, p, w, h, r, Color.argb(130, 255, 255, 255), 3.927f, 1.4f, 1.5f * d)
        } catch (t: Throwable) {
            Dbg.err = "highlight: " + t.javaClass.simpleName + " " + t.message
            p.shader = null
            throw t
        }
    }
}
