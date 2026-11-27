package com.notnex.gestureguard

import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.widget.EditText
import android.widget.Toast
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
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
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
        header("Экраны")
        if (!Settings.System.canWrite(this)) adbHint("appops set $packageName WRITE_SETTINGS allow")
        val here = Screens.current(this)
        val mode = Screens.mode(this)
        val dpi = currentDensity()
        Screens.remember(this, here)
        card {
            text("Активный экран: ${screenName(here)}", bold = true)
            val shortSide = minOf(mode.physicalWidth, mode.physicalHeight)
            val dp = if (dpi > 0) " · $dpi DPI · ${shortSide * 160 / dpi} dp" else ""
            text("${mode.physicalWidth} × ${mode.physicalHeight} px$dp")
            toggle("Менять при складывании", Screens.isOn(this)) {
                prefs(this).edit().putBoolean(Key.SCREENS, it).remove(Key.LAST_SCREEN).apply()
                Screens.sync(this)
            }
        }
        screenCard(Screens.INNER, here, dpi)
        screenCard(Screens.OUTER, here, dpi)
    }

    private fun screenName(screen: String): String =
        if (screen == Screens.INNER) "внутренний" else "внешний"

    private fun currentDensity(): Int = try {
        Density.current()
    } catch (e: Exception) {
        Log.e(TAG, "density read failed", e)
        0
    }

    private fun screenCard(screen: String, here: String, currentDpi: Int) = card {
        val prefs = prefs(this)
        val shortSide = if (screen == Screens.INNER) 1968 else 1080
        // На внешнем экране выше 540 ширина меньше 320 dp, и часть интерфейсов может поехать
        val range = 280..(if (screen == Screens.INNER) 640 else 600)
        val saved = prefs.getInt(Screens.dpiKey(screen), 0)
        val start = when {
            saved > 0 -> saved
            screen == here && currentDpi > 0 -> currentDpi
            else -> prefs.getInt(Screens.seenDpiKey(screen), 420)
        }.coerceIn(range)

        val title = if (screen == Screens.INNER) "Внутренний экран" else "Внешний экран"
        text(title, bold = true).textSize = 18f
        text(if (saved > 0) "Задано: $saved DPI" else "DPI не меняется")

        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(3))
            setText(start.toString())
        }
        val dpLabel = TextView(this).apply {
            text = "≈ ${shortSide * 160 / start} dp"
            setPadding(dp(12), 0, 0, 0)
        }
        val slider = SeekBar(this).apply {
            min = range.first
            max = range.last
            progress = start
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val value = s.toString().toIntOrNull() ?: return
                if (value !in range) return
                dpLabel.text = "≈ ${shortSide * 160 / value} dp"
                if (slider.progress != value) slider.progress = value
            }
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) input.setText(value.toString())
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

        row(
            TextView(this).apply { text = "DPI: " } to 0f,
            input to 0f,
            dpLabel to 1f,
            smallButton("Применить") {
                val value = input.text.toString().toIntOrNull()
                if (value == null || value !in range) {
                    toast("Допустимо от ${range.first} до ${range.last}")
                } else {
                    applyDensity(screen, value, here)
                }
            } to 0f,
        )
        row(
            smallButton("−") { input.setText((slider.progress - 1).coerceIn(range).toString()) } to 0f,
            slider to 1f,
            smallButton("+") { input.setText((slider.progress + 1).coerceIn(range).toString()) } to 0f,
        )
        button("Сбросить DPI") {
            prefs.edit().remove(Screens.dpiKey(screen)).apply()
            if (screen == here) {
                try {
                    Density.reset()
                } catch (e: Exception) {
                    Log.e(TAG, "density reset failed", e)
                    toast("Не удалось сбросить DPI")
                }
            } else {
                toast("DPI этого экрана приложение больше не меняет")
            }
            build()
        }
        brightnessControls(screen, here)
    }

    private fun applyDensity(screen: String, value: Int, here: String) {
        prefs(this).edit().putInt(Screens.dpiKey(screen), value).apply()
        when {
            screen == here -> if (!Screens.setDensity(value)) toast("Не удалось изменить DPI")
            Screens.isOn(this) -> toast("Применится при переходе на этот экран")
            else -> toast("Сохранено. Включите «Менять при складывании»")
        }
        build()
    }

    private fun brightnessControls(screen: String, here: String) {
        val prefs = prefs(this)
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

    /** Всё, что добавлено внутри блока, попадает в карточку со скруглённым фоном. */
    private fun card(content: () -> Unit) {
        val outer = column
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                // Полупрозрачный серый читается и в светлой, и в тёмной теме
                setColor(0x22808080)
                cornerRadius = dp(16).toFloat()
            }
        }
        outer.addView(inner, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        column = inner
        content()
        column = outer
    }

    private fun row(vararg views: Pair<View, Float>) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        views.forEach { (view, weight) ->
            line.addView(view, LinearLayout.LayoutParams(if (weight > 0) 0 else WRAP, WRAP, weight))
        }
        column.addView(line)
    }

    private fun smallButton(title: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = title
            minWidth = dp(48)
            minimumWidth = dp(48)
            setOnClickListener { onClick() }
        }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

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
                if (all) Toast.makeText(app, result, Toast.LENGTH_LONG).show()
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

    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
