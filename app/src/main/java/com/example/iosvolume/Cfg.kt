package com.example.iosvolume

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect

object Cfg {
    class S(val style: Int, val pos: Int, val size: Int, val blur: Int, val sec: Int, val off: Int, val plen: Int, val msc: Int)

    private fun p(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun load(c: Context): S {
        val x = p(c)
        return S(x.getInt("style", 0), x.getInt("pos", 2), x.getInt("size", 100), x.getInt("blur", 10), x.getInt("sec", 2), x.getInt("off", 50), x.getInt("plen", 100), x.getInt("msc", 100))
    }

    fun get(c: Context, key: String, def: Int) = p(c).getInt(key, def)
    fun put(c: Context, key: String, v: Int) {
        p(c).edit().putInt(key, v).apply()
        Mirror.push(c)
    }

    fun rect(pos: Int, sw: Int, sh: Int, thick: Int, len: Int, m: Int, off: Int): Rect {
        val ay = (sh - len) * off / 100
        val ax = (sw - len) * off / 100
        return when (pos) {
            0 -> Rect(m, ay, m + thick, ay + len)
            1 -> Rect(ax, m, ax + len, m + thick)
            2 -> Rect(sw - m - thick, ay, sw - m, ay + len)
            else -> Rect(ax, sh - m - thick, ax + len, sh - m)
        }
    }

    fun crop(full: Bitmap, r: Rect): Bitmap? {
        val l = r.left.coerceIn(0, full.width - 1)
        val t = r.top.coerceIn(0, full.height - 1)
        val w = minOf(r.width(), full.width - l)
        val h = minOf(r.height(), full.height - t)
        if (w < 2 || h < 2) return null
        return Bitmap.createBitmap(full, l, t, w, h)
    }
}

object Blur {
    fun make(src: Bitmap, strength: Int): Bitmap {
        val sw = maxOf(1, src.width / 4)
        val sh = maxOf(1, src.height / 4)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true).copy(Bitmap.Config.ARGB_8888, true)
        val a = IntArray(sw * sh)
        val b = IntArray(sw * sh)
        small.getPixels(a, 0, sw, 0, 0, sw, sh)
        val r = maxOf(1, strength / 2)
        repeat(3) {
            pass(a, b, sw, sh, r, true)
            pass(b, a, sw, sh, r, false)
        }
        small.setPixels(a, 0, sw, 0, 0, sw, sh)
        return small
    }

    private fun idx(i: Int, l: Int, w: Int, hor: Boolean) = if (hor) l * w + i else i * w + l

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, hor: Boolean) {
        val n = if (hor) w else h
        val lines = if (hor) h else w
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val c = src[idx(i.coerceIn(0, n - 1), l, w, hor)]
                sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255
            }
            for (i in 0 until n) {
                dst[idx(i, l, w, hor)] = (255 shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val o = src[idx((i - r).coerceIn(0, n - 1), l, w, hor)]
                val q = src[idx((i + r + 1).coerceIn(0, n - 1), l, w, hor)]
                sr += ((q shr 16) and 255) - ((o shr 16) and 255)
                sg += ((q shr 8) and 255) - ((o shr 8) and 255)
                sb += (q and 255) - (o and 255)
            }
        }
    }
}
