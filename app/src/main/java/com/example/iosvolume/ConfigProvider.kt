package com.example.iosvolume

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.Settings

class ConfigProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val c = MatrixCursor(arrayOf("k", "v"))
        val ctx = context ?: return c
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        for ((k, v) in p.all) if (v is Int) c.addRow(arrayOf<Any>(k, v))
        return c
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val st = ctx.getSharedPreferences("state", Context.MODE_PRIVATE)
        when (method) {
            "ping" -> st.edit().putLong("hb", System.currentTimeMillis()).apply()
            "diag" -> st.edit().putString("diag", (arg ?: "").take(8000)).putLong("hb", System.currentTimeMillis()).apply()
        }
        return Bundle()
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun getType(uri: Uri): String? = null
}

object Mirror {
    fun push(c: Context) {
        try {
            val p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            val s = p.all.entries.filter { it.value is Int }.joinToString(";") { it.key + "=" + it.value }
            Settings.Global.putString(c.contentResolver, "iosvol_cfg", s)
        } catch (e: Throwable) {}
    }
}

object RemoteCfg {
    private val uri = Uri.parse("content://com.example.iosvolume.cfg/cfg")

    fun map(ctx: Context): Map<String, Int> {
        val m = HashMap<String, Int>()
        try {
            val s = Settings.Global.getString(ctx.contentResolver, "iosvol_cfg")
            if (!s.isNullOrEmpty()) {
                for (kv in s.split(';')) {
                    val i = kv.indexOf('=')
                    if (i > 0) kv.substring(i + 1).toIntOrNull()?.let { m[kv.substring(0, i)] = it }
                }
            }
        } catch (e: Throwable) {}
        if (m.isNotEmpty()) return m
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                while (c.moveToNext()) m[c.getString(0)] = c.getInt(1)
            }
        } catch (e: Throwable) {}
        return m
    }

    fun load(ctx: Context): Cfg.S {
        val m = map(ctx)
        fun g(k: String, d: Int) = m[k] ?: d
        return Cfg.S(g("style", 0), g("pos", 2), g("size", 100), g("blur", 10), g("sec", 2), g("off", 50), g("plen", 100), g("msc", 100))
    }

    fun flag(ctx: Context, key: String, def: Int): Int = map(ctx)[key] ?: def

    fun send(ctx: Context, method: String, arg: String?) {
        try {
            ctx.contentResolver.call(Uri.parse("content://com.example.iosvolume.cfg"), method, arg, null)
        } catch (e: Throwable) {}
    }

    fun publish(ctx: Context, diag: String?) {
        try { Settings.Global.putString(ctx.contentResolver, "iosvol_hb", System.currentTimeMillis().toString()) } catch (e: Throwable) {}
        if (diag == null) { send(ctx, "ping", null); return }
        try { Settings.Global.putString(ctx.contentResolver, "iosvol_diag", diag.take(8000)) } catch (e: Throwable) {}
        send(ctx, "diag", diag)
    }
}
