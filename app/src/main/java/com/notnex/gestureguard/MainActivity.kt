package com.notnex.gestureguard

import android.app.Activity
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** Один экран настроек на стандартных View: без Compose и AndroidX. */
class MainActivity : Activity() {

    private lateinit var column: LinearLayout

    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> build() }
    private val shizukuBinder = Shizuku.OnBinderReceivedListener { build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
        Shizuku.addBinderReceivedListener(shizukuBinder)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        Shizuku.removeBinderReceivedListener(shizukuBinder)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        Guard.sync(this)
        Screens.sync(this)
        Links.schedule(this)
        build()
        if (Links.isOn(this)) runLinks(all = false)
    }

    private fun build() {
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        val scroll = ScrollView(this).apply {
            addView(column)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)

        gestureSection()
        screenSection()
        linkSection()
        batterySection()
    }

    private fun gestureSection() {
        header("Жест «назад» слева")
        if (!granted(android.Manifest.permission.WRITE_SECURE_SETTINGS)) {
            adbHint("pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
        }
        toggle("Отключить жест слева", Guard.isOn(this)) { Guard.set(this, it) }
        button("Добавить плитку в шторку") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, GuardTileService::class.java),
                "Жест слева",
                Icon.createWithResource(this, R.drawable.ic_tile),
                mainExecutor,
            ) {}
        }
    }

    private fun screenSection() {
        header("Свои настройки для экранов")
        if (!Settings.System.canWrite(this)) adbHint("appops set $packageName WRITE_SETTINGS allow")
        toggle("Менять при складывании", Screens.isOn(this)) {
            prefs(this).edit().putBoolean(Key.SCREENS, it).remove(Key.LAST_SCREEN).apply()
            Screens.sync(this)
        }
        val here = Screens.current(this)
        screenControls("Внешний экран", Screens.OUTER, here)
        screenControls("Внутренний экран", Screens.INNER, here)
    }

    private fun screenControls(title: String, screen: String, here: String) {
        val prefs = prefs(this)
        text(if (screen == here) "$title (сейчас)" else title, bold = true)

        val scales = listOf(0f, 0.8f, 0.9f, 1.0f, 1.1f, 1.15f, 1.2f, 1.3f, 1.4f, 1.5f)
        val labels = scales.map { if (it == 0f) "Шрифт: не менять" else "Шрифт: $it" }
        column.addView(Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, labels)
            val saved = prefs.getFloat(Screens.fontKey(screen), 0f)
            setSelection(scales.indexOf(saved).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (scales[position] == prefs.getFloat(Screens.fontKey(screen), 0f)) return
                    prefs.edit().putFloat(Screens.fontKey(screen), scales[position]).apply()
                    if (screen == here) Screens.apply(this@MainActivity, force = true)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        })

        // 0 в настройках приложения означает «яркость не менять»
        val saved = prefs.getInt(Screens.brightnessKey(screen), 0)
        val slider = SeekBar(this).apply {
            min = 1
            max = 255
            progress = if (saved > 0) saved else currentBrightness()
            isEnabled = saved > 0
        }
        fun save(value: Int) {
            prefs.edit().putInt(Screens.brightnessKey(screen), value).apply()
            if (screen == here) Screens.apply(this, force = true)
        }
        column.addView(CheckBox(this).apply {
            text = "Задать яркость (при выключенной автояркости)"
            isChecked = saved > 0
            setOnCheckedChangeListener { _, checked ->
                slider.isEnabled = checked
                save(if (checked) slider.progress else 0)
            }
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = Unit
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = save(bar.progress)
        })
        column.addView(slider)
    }

    private fun linkSection() {
        header("Ссылки открываются в приложениях")
        val running = Shizuku.pingBinder()
        val allowed = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        text(
            when {
                !running -> "Shizuku не запущен. Запустите его в приложении Shizuku."
                !allowed -> "Shizuku запущен, разрешения нет."
                else -> "Shizuku готов."
            }
        )
        if (running && !allowed) button("Разрешить в Shizuku") { Shizuku.requestPermission(1) }
        toggle("Включать для новых и обновлённых (проверка раз в час)", Links.isOn(this)) {
            Links.set(this, it)
        }
        button("Включить всем установленным сейчас") { runLinks(all = true) }
        prefs(this).getString(Key.LINKS_STATUS, null)?.let { text(it) }
    }

    private fun runLinks(all: Boolean) {
        val app = applicationContext
        thread {
            val before = prefs(app).getString(Key.LINKS_STATUS, null)
            val result = Links.run(app, all)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (all) android.widget.Toast.makeText(app, result, android.widget.Toast.LENGTH_LONG).show()
                if (prefs(app).getString(Key.LINKS_STATUS, null) != before) build()
            }
        }
    }

    private fun batterySection() {
        header("Аккумулятор")
        val app = applicationContext
        val info = text("…")
        thread {
            val health = BatteryHealth.read(app)
            runOnUiThread {
                info.text = "Ёмкость (ASOC): ${health.asocText}\nЦиклов: ${health.cyclesText}\n" +
                    "Данные: ${health.readAtText}"
            }
        }
        button("Добавить виджет") {
            AppWidgetManager.getInstance(this).requestPinAppWidget(BatteryWidget.component(this), null, null)
        }
    }

    private fun currentBrightness(): Int =
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128).coerceIn(1, 255)

    private fun granted(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun header(value: String) {
        text(value, bold = true).apply {
            textSize = 20f
            setPadding(0, dp(24), 0, dp(8))
        }
    }

    private fun adbHint(command: String) {
        text("Нет разрешения. Выполните:\nadb shell $command").setTextIsSelectable(true)
    }

    private fun text(value: String, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = 15f
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
            column.addView(this)
        }

    private fun toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        column.addView(Switch(this).apply {
            text = title
            textSize = 16f
            isChecked = checked
            minHeight = dp(48)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        })
    }

    private fun button(title: String, onClick: () -> Unit) {
        column.addView(Button(this).apply {
            text = title
            setOnClickListener { onClick() }
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
