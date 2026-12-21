/*
   Liquid Glass AGSL shaders adapted from Kyant0/AndroidLiquidGlass
   (backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt)

   Copyright 2025 Kyant

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.

   Changes: ported from the Compose library to plain RuntimeShader/Canvas usage.
 */
package com.example.iosvolume

import android.graphics.*
import android.os.Build

object LiquidGlassSrc {
    const val SDF = """
float radiusAt(float2 centeredCoord, float4 radii) {
    if (centeredCoord.x >= 0.0) {
        if (centeredCoord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (centeredCoord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}
"""

    const val REFRACT = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;
""" + SDF + """
float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));

    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
    float2 dispersedCoord = d * grad * dispersionIntensity;

    half4 color = half4(0.0);

    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;

    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;

    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;

    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;

    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;

    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;

    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;

    return color;
}
"""

    const val HIGHLIGHT = """
uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;
""" + SDF + """
half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);

    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    return color * intensity;
}
"""
}

class LiquidGlass {
    private var refr: RuntimeShader? = null
    private var hiA: RuntimeShader? = null
    private var hiB: RuntimeShader? = null
    private val sat = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) })

    fun refract(c: Canvas, p: Paint, bmp: Bitmap, dest: RectF, w: Float, h: Float, r: Float, d: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val bs = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = Matrix()
        m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), dest, Matrix.ScaleToFit.FILL)
        bs.setLocalMatrix(m)
        val rs = refr ?: RuntimeShader(LiquidGlassSrc.REFRACT).also { refr = it }
        rs.setInputShader("content", bs)
        rs.setFloatUniform("size", w, h)
        rs.setFloatUniform("offset", 0f, 0f)
        rs.setFloatUniform("cornerRadii", r, r, r, r)
        rs.setFloatUniform("refractionHeight", minOf(16f * d, minOf(w, h) / 2f))
        rs.setFloatUniform("refractionAmount", 14f * d)
        rs.setFloatUniform("depthEffect", 0.25f)
        rs.setFloatUniform("chromaticAberration", 0.6f)
        p.shader = rs
        p.colorFilter = sat
        p.style = Paint.Style.FILL
        c.drawRoundRect(0f, 0f, w, h, r, r, p)
        p.shader = null
        p.colorFilter = null
        return true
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
        val a = hiA ?: RuntimeShader(LiquidGlassSrc.HIGHLIGHT).also { hiA = it }
        val b = hiB ?: RuntimeShader(LiquidGlassSrc.HIGHLIGHT).also { hiB = it }
        hi(a, c, p, w, h, r, Color.argb(235, 255, 255, 255), 0.785f, 1.6f, 1.6f * d)
        hi(b, c, p, w, h, r, Color.argb(110, 255, 255, 255), 3.927f, 1.6f, 1.2f * d)
    }
}
