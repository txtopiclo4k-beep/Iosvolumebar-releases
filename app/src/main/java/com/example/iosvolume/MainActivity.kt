package com.example.iosvolume

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var plaque: LinearLayout
    private lateinit var diagBox: LinearLayout
    private lateinit var diagView: TextView
    private lateinit var box: FrameLayout
    private lateinit var result: TextView
    private lateinit var dlBtn: Button
    private lateinit var pb: ProgressBar
    private lateinit var pages: List<LinearLayout>
    private lateinit var tabs: List<VIcon>
    private var previewLevel = 60
    private var apkUrl: String? = null
    private var grantTried = false
    private var lastDiag = ""
    private val installAction = "com.example.iosvolume.INSTALL_RESULT"
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val relBase = "https://github.com/txtopiclo4k-beep/Iosvolumebar-releases/releases"
    private val apiLatest = "https://api.github.com/repos/txtopiclo4k-beep/Iosvolumebar-releases/releases/latest"

    private fun round(fill: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = radiusDp * dp
        setColor(fill)
        if (stroke != null) setStroke(1, stroke)
    }

    private fun gradBg(radiusDp: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.rgb(78, 78, 84), Color.rgb(12, 12, 14))).apply {
        cornerRadius = radiusDp * dp
        setStroke(1, Color.rgb(96, 96, 104))
    }

    private val installRx = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val next = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (next != null) {
                        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(next)
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> { result.text = "Установлено"; dlBtn.isEnabled = true }
                else -> {
                    result.text = "Установка не удалась: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "код " + i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1))
                    dlBtn.isEnabled = true
                }
            }
        }
    }

    private fun txt(t: String, size: Float = 15f, bold: Boolean = false, color: Int = Color.WHITE) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, px(6), 0, px(4))
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(14), px(10), px(14), px(10))
        background = round(Color.BLACK, 12, Color.rgb(48, 48, 54))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = px(12) }
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.WHITE)
        background = gradBg(14)
        setOnClickListener { f() }
    }

    private fun trackDrawable(): LayerDrawable {
        val bg = GradientDrawable().apply { cornerRadius = px(3).toFloat(); setColor(Color.rgb(48, 48, 54)); setSize(1, px(6)) }
        val fg = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(70, 70, 76), Color.WHITE))
            .apply { cornerRadius = px(3).toFloat(); setSize(1, px(6)) }
        val clip = ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf<Drawable>(bg, clip))
        ld.setId(0, android.R.id.background)
        ld.setId(1, android.R.id.progress)
        return ld
    }

    private fun styleSeek(sb: SeekBar) {
        sb.progressDrawable = trackDrawable()
        val th = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.WHITE, Color.rgb(110, 110, 118)))
        th.shape = GradientDrawable.OVAL
        th.setSize(px(22), px(22))
        sb.thumb = th
    }

    private fun group(key: String, base: Int, items: List<String>, def: Int) = RadioGroup(this).apply {
        items.forEachIndexed { i, s ->
            addView(RadioButton(context).apply {
                id = base + i; text = s; setTextColor(Color.WHITE)
                buttonTintList = ColorStateList.valueOf(Color.WHITE)
            })
        }
        check(base + Cfg.get(context, key, def))
        setOnCheckedChangeListener { _, id -> Cfg.put(context, key, id - base); refreshPreview() }
    }

    private fun seek(key: String, title: String, min: Int, max: Int, def: Int, unit: String): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val v = Cfg.get(this, key, def)
        val tv = txt("$title: $v$unit", 14f)
        val sb = SeekBar(this).apply {
            this.max = max - min
            progress = v - min
            styleSeek(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    tv.text = "$title: ${p + min}$unit"
                    if (fromUser) { Cfg.put(context, key, p + min); refreshPreview() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        col.addView(tv); col.addView(sb)
        return col
    }

    @Suppress("DEPRECATION")
    private fun currentCode(): Int = packageManager.getPackageInfo(packageName, 0).versionCode

    private fun showTab(i: Int) {
        pages.forEachIndexed { k, p -> p.visibility = if (k == i) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { k, b -> b.color = if (k == i) Color.WHITE else Color.rgb(110, 110, 118) }
    }

    private fun moduleActive(): Boolean {
        return try {
            ModuleState::class.java.getMethod("active").invoke(null) as? Boolean ?: false
        } catch (e: Throwable) { false }
    }

    private fun gl(key: String): String? = try { Settings.Global.getString(contentResolver, key) } catch (e: Throwable) { null }

    private fun sysUiAlive(): Boolean {
        val hb1 = getSharedPreferences("state", MODE_PRIVATE).getLong("hb", 0L)
        val hb2 = gl("iosvol_hb")?.toLongOrNull() ?: 0L
        val boot = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return maxOf(hb1, hb2) > boot
    }

    private fun hasSecure() = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    private fun ensureSecure() {
        if (hasSecure()) { Mirror.push(this); return }
        if (grantTried) return
        grantTried = true
        Thread {
            try {
                Runtime.getRuntime().exec(arrayOf("su", "-c", "pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")).waitFor()
            } catch (e: Exception) {}
            runOnUiThread { Mirror.push(this); rebuildStatus() }
        }.start()
    }

    private fun restartSysUi() {
        Toast.makeText(this, "Перезапускаю SystemUI…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                Runtime.getRuntime().exec(arrayOf("su", "-c", "killall com.android.systemui || pkill -f com.android.systemui")).waitFor()
            } catch (e: Exception) {}
        }.start()
    }

    private fun report(): String {
        val sb = StringBuilder()
        sb.append("iOS Volume, код версии ").append(currentCode()).append('\n')
        sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("), ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("Модуль LSPosed включён: ").append(moduleActive()).append('\n')
        sb.append("Модуль работает в SystemUI: ").append(sysUiAlive()).append('\n')
        sb.append("WRITE_SECURE_SETTINGS: ").append(hasSecure()).append('\n')
        sb.append("Стиль=").append(Cfg.get(this, "style", 0)).append(", блюр=").append(Cfg.get(this, "blur", 10)).append('\n')
        sb.append('\n').append(lastDiag)
        return sb.toString()
    }

    private fun copyReport() {
        rebuildStatus()
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("iOS Volume log", report()))
        Toast.makeText(this, "Лог скопирован — вставьте его в чат", Toast.LENGTH_LONG).show()
    }

    private fun shareReport() {
        rebuildStatus()
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report())
        startActivity(Intent.createChooser(i, "Отправить лог"))
    }

    private fun row(ok: Boolean, label: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(4), 0, px(4))
        addView(VIcon(context, if (ok) 10 else 11).apply { gradient = true }, LinearLayout.LayoutParams(px(30), px(30)))
        addView(txt(label, 14f).apply { setPadding(px(10), 0, 0, 0) })
    }

    private fun rebuildStatus() {
        plaque.removeAllViews()
        val m = moduleActive()
        val s = sysUiAlive()
        val d = getSharedPreferences("state", MODE_PRIVATE).getString("diag", null) ?: gl("iosvol_diag")
        val cap = d != null && d.contains("захват экрана работает:")
        plaque.addView(row(m, "Модуль LSPosed включён для этого приложения"))
        plaque.addView(row(s, "Модуль работает в SystemUI"))
        plaque.addView(row(cap, "Блюр рисуется в SystemUI (захват экрана)"))
        plaque.addView(row(hasSecure(), "Настройки передаются в SystemUI (нужен root)"))
        if (!m) plaque.addView(txt("В LSPosed включите модуль «iOS Volume» и отметьте в области действия «Система» (com.android.systemui) и это приложение, потом перезапустите SystemUI.", 12f))
        else if (!s) plaque.addView(txt("Перезапустите SystemUI (кнопка в «Логах»). Если не помогает — нажмите «Скопировать лог» и пришлите.", 12f))
        lastDiag = d ?: "Диагностики пока нет: SystemUI ещё не отвечал. Нажмите кнопку громкости после перезапуска SystemUI."
        diagView.text = lastDiag
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(14), px(14), px(120))
            setBackgroundColor(Color.BLACK)
        }
        val head = card()
        head.addView(txt("iOS Volume", 26f, true))
        plaque = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(plaque)
        head.addView(btn("Скопировать лог") { copyReport() })
        head.addView(btn("Поделиться логом") { shareReport() })
        diagBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        diagBox.addView(btn("Перезапустить SystemUI (root)") { restartSysUi() })
        diagView = txt("", 11f, false, Color.rgb(170, 170, 178)).apply { setTextIsSelectable(true) }
        diagBox.addView(diagView)
        head.addView(btn("Логи и диагностика") { rebuildStatus(); diagBox.visibility = if (diagBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE })
        head.addView(diagBox)
        root.addView(head)

        val prev = card()
        prev.addView(txt("Живой пример", 16f, true))
        box = FrameLayout(this)
        prev.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(230)))
        prev.addView(txt("Уровень громкости в примере", 13f))
        prev.addView(SeekBar(this).apply {
            max = 100; progress = previewLevel
            styleSeek(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { previewLevel = p; refreshPreview() }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        root.addView(prev)

        val p0 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val c0 = card()
        c0.addView(txt("Где показывать панель (в портрете)", 16f, true))
        c0.addView(group("pos", 200, listOf("Слева", "Сверху", "Справа", "Снизу"), 2))
        c0.addView(seek("off", "Смещение вдоль края", 0, 100, 50, "%"))
        c0.addView(seek("size", "Толщина панели", 50, 180, 100, "%"))
        c0.addView(seek("plen", "Длина панели", 50, 200, 100, "%"))
        c0.addView(txt("В альбомной ориентации панель всегда появляется сверху по центру без иконки, громкость растёт справа налево.", 12f))
        p0.addView(c0)

        val p1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val c1 = card()
        c1.addView(txt("Стиль панели и меню", 16f, true))
        c1.addView(group("style", 100, listOf("Liquid Glass", "Обычный блюр", "Без блюра"), 0))
        c1.addView(seek("blur", "Сила блюра", 1, 25, 10, ""))
        c1.addView(seek("sec", "Время показа", 1, 8, 3, " с"))
        c1.addView(CheckBox(this).apply {
            text = "Скрывать стандартную панель громкости системы"
            setTextColor(Color.WHITE)
            buttonTintList = ColorStateList.valueOf(Color.WHITE)
            isChecked = Cfg.get(context, "hide", 1) == 1
            setOnCheckedChangeListener { _, b -> Cfg.put(context, "hide", if (b) 1 else 0) }
        })
        c1.addView(txt("Блюр рисует сам SystemUI: он делает снимок экрана рядом с панелью (без самой панели, чтобы фон не светлел) и размывает его каждый кадр.", 13f))
        p1.addView(c1)

        val p2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val c2 = card()
        c2.addView(txt("Меню громкости", 16f, true))
        c2.addView(txt("Удерживайте панель громкости пальцем — откроется меню из вертикальных стеклянных ползунков. Закрыть можно касанием вне меню.", 14f))
        c2.addView(seek("msc", "Размер меню", 70, 200, 100, "%"))
        c2.addView(txt("Для звонка и уведомлений Android может требовать доступ к режиму «Не беспокоить».", 13f))
        c2.addView(btn("Открыть доступ «Не беспокоить»") { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) })
        p2.addView(c2)

        val p3 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val c3 = card()
        c3.addView(txt("Обновление", 16f, true))
        c3.addView(txt("Установлена версия: ${currentCode()}", 14f))
        c3.addView(btn("Проверить обновления") { checkUpdate() })
        result = txt("", 14f)
        c3.addView(result)
        pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressDrawable = trackDrawable()
            visibility = View.GONE
        }
        c3.addView(pb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(8)).apply { setMargins(0, px(4), 0, px(8)) })
        dlBtn = btn("Скачать и установить") { downloadUpdate() }
        dlBtn.visibility = View.GONE
        c3.addView(dlBtn)
        p3.addView(c3)

        pages = listOf(p0, p1, p2, p3)
        pages.forEach { root.addView(it) }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(px(10), px(8), px(10), px(8))
            background = gradBg(30)
            elevation = px(12).toFloat()
        }
        tabs = listOf(6, 7, 8, 9).mapIndexed { i, k ->
            VIcon(this, k).also { v ->
                v.setOnClickListener { showTab(i) }
                bar.addView(v, LinearLayout.LayoutParams(px(46), px(46)).apply { setMargins(px(8), 0, px(8), 0) })
            }
        }
        showTab(0)

        val sv = ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(root) }
        val frame = FrameLayout(this)
        frame.addView(sv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(30) })
        setContentView(frame)
        box.post { refreshPreview() }

        val f = IntentFilter(installAction)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installRx, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(installRx, f)
    }

    override fun onDestroy() {
        try { unregisterReceiver(installRx) } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun checkUpdate() {
        result.text = "Проверяю…"
        dlBtn.visibility = View.GONE
        pb.visibility = View.GONE
        Thread {
            var tag: String? = null
            var url: String? = null
            var how = ""
            var errA = ""
            var errB = ""
            try {
                val c = URL(apiLatest).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 10000
                c.setRequestProperty("User-Agent", "iOSVolume")
                c.setRequestProperty("Accept", "application/vnd.github+json")
                val code = c.responseCode
                if (code == 200) {
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    tag = j.getString("tag_name")
                    val assets = j.getJSONArray("assets")
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
                    }
                    how = "api"
                } else errA = "api HTTP $code"
                c.disconnect()
            } catch (e: Exception) { errA = "api ${e.javaClass.simpleName}: ${e.message}" }
            if (tag == null) {
                try {
                    val c = URL("$relBase/latest").openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 10000; c.readTimeout = 10000
                    c.setRequestProperty("User-Agent", "iOSVolume")
                    val code = c.responseCode
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc != null && loc.contains("/tag/")) {
                        tag = loc.substringAfterLast("/tag/").substringBefore("?")
                        url = "$relBase/download/$tag/iosvolume.apk"
                        how = "redirect"
                    } else errB = "redirect HTTP $code, Location=$loc"
                } catch (e: Exception) { errB = "redirect ${e.javaClass.simpleName}: ${e.message}" }
            }
            val cur = currentCode()
            val t = tag
            if (t == null) {
                runOnUiThread { result.text = "Не удалось проверить.\n$errA\n$errB" }
                return@Thread
            }
            val n = t.filter { it.isDigit() }.toIntOrNull() ?: 0
            runOnUiThread {
                if (n > cur) {
                    apkUrl = url ?: "$relBase/download/$t/iosvolume.apk"
                    result.text = "Доступна новая версия $n (у вас $cur) [$how]"
                    dlBtn.visibility = View.VISIBLE
                    dlBtn.isEnabled = true
                } else {
                    result.text = "Обновлений нет: на сервере $n, у вас $cur [$how, тег $t]"
                }
            }
        }.start()
    }

    private fun downloadUpdate() {
        val url = apkUrl
        if (url == null) { result.text = "Сначала нажмите «Проверить обновления»"; return }
        dlBtn.isEnabled = false
        pb.visibility = View.VISIBLE
        pb.progress = 0
        result.text = "Подключаюсь…"
        Thread {
            var session: PackageInstaller.Session? = null
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "iOSVolume")
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.instanceFollowRedirects = true
                val code = c.responseCode
                if (code != 200) throw Exception("HTTP $code")
                val total = c.contentLengthLong
                val pi = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (total > 0) params.setSize(total)
                val id = pi.createSession(params)
                val s = pi.openSession(id)
                session = s
                var done = 0L
                var lastUi = 0L
                c.inputStream.use { inp ->
                    s.openWrite("iosvolume.apk", 0, if (total > 0) total else -1).use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = SystemClock.uptimeMillis()
                            if (now - lastUi > 100) {
                                lastUi = now
                                val p = if (total > 0) (done * 100 / total).toInt() else 0
                                val mb = String.format("%.1f", done / 1048576.0)
                                runOnUiThread { pb.progress = p; result.text = "Скачиваю… $p% ($mb МБ)" }
                            }
                        }
                        s.fsync(out)
                    }
                }
                runOnUiThread { pb.progress = 100; result.text = "Скачано, открываю установку…" }
                val intent = Intent(installAction).setPackage(packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pend = PendingIntent.getBroadcast(this, id, intent, flags)
                s.commit(pend.intentSender)
                s.close()
            } catch (e: Throwable) {
                try { session?.abandon() } catch (x: Throwable) {}
                runOnUiThread {
                    result.text = "Ошибка загрузки: ${e.javaClass.simpleName}: ${e.message}. Открываю скачивание в браузере."
                    dlBtn.isEnabled = true
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (x: Throwable) {}
                }
            }
        }.start()
    }

    private fun sample(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.rgb(255, 94, 98), Color.rgb(72, 85, 255), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        val cols = intArrayOf(Color.rgb(255, 214, 10), Color.rgb(52, 199, 89), Color.rgb(255, 255, 255), Color.rgb(10, 20, 60))
        for (i in 0 until 14) {
            p.color = cols[i % 4]
            c.drawCircle(w * ((i * 37 % 100) / 100f), h * ((i * 53 % 100) / 100f), (14 + i % 5 * 9) * dp, p)
        }
        p.color = Color.argb(200, 255, 255, 255)
        for (i in 0 until 7) c.drawRoundRect(RectF(w * 0.1f, h * (0.08f + i * 0.13f), w * (0.4f + (i % 3) * 0.15f), h * (0.08f + i * 0.13f) + 8 * dp), 4 * dp, 4 * dp, p)
        return b
    }

    private fun refreshPreview() {
        val bw = box.width; val bh = box.height
        if (bw <= 0 || bh <= 0) return
        box.removeAllViews()
        val cfg = Cfg.load(this)
        val bg = sample(bw, bh)
        box.addView(ImageView(this).apply { setImageBitmap(bg); scaleType = ImageView.ScaleType.FIT_XY },
            FrameLayout.LayoutParams(bw, bh))
        val vertical = cfg.pos == 0 || cfg.pos == 2
        val thick = (64 * dp * cfg.size / 100f).toInt()
        val thinT = (12 * dp).toInt()
        val len = minOf((190 * dp * cfg.plen / 100f).toInt(), ((if (vertical) bh else bw) * 0.9f).toInt())
        val m = px(10)
        fun add(t: Int, margin: Int, expand: Float) {
            val r = Cfg.rect(cfg.pos, bw, bh, t, len, margin, cfg.off)
            val v = GlassPanelView(this)
            v.mode = cfg.style; v.vertical = vertical; v.edge = cfg.pos; v.fullThick = t; v.expand = expand
            if (cfg.style != 2) { val crop = Cfg.crop(bg, r); if (crop != null) v.backdrop = Blur.make(crop, cfg.blur) }
            v.setLevel(previewLevel / 100f, false)
            box.addView(v, FrameLayout.LayoutParams(r.width(), r.height(), Gravity.TOP or Gravity.START).apply {
                leftMargin = r.left; topMargin = r.top
            })
        }
        add(thick, m, 1f)
        add(thinT, m + thick + px(16), 0f)
    }

    override fun onResume() {
        super.onResume()
        ensureSecure()
        rebuildStatus()
    }
}
