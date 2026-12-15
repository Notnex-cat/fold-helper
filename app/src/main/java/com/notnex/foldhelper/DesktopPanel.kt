package com.notnex.foldhelper

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Что панель просит у сессии рабочего стола. */
interface DesktopPanelHost {
    fun onStop()

    /** Спрятать рабочий стол и показать экран телефона; [openFoldHelper] — ещё и открыть Fold Helper. */
    fun onShowPhone(openFoldHelper: Boolean)

    fun onCloseApps()

    /** Режим ноутбука: «auto», «on» или «off». */
    fun laptopMode(): String

    /** Следующий режим по кругу, применяется сразу; возвращает новый. */
    fun onCycleLaptop(): String

    /** Режим ноутбука возможен только в альбомной ориентации. */
    fun laptopAvailable(): Boolean

    fun onCloseWindow()

    fun onToggleMaximize()

    fun onRecord()

    /** Повернуть подложку и рабочий стол на 180°. */
    fun onFlip()

    /** Альбомная и портретная: сессия перезапускается. */
    fun onToggleOrientation()

    /** «touch» или «pad». */
    fun inputMode(): String

    fun onInputMode(mode: String)

    fun onSaveLayout()

    fun onRestoreLayout()
}

/**
 * Панель у ручки «‹»: громкость, яркость, масштаб, режим ноутбука, кнопки управления.
 * Скрыта, пока не нажата ручка; в ScrollView, потому что в режиме ноутбука ей достаётся только верхняя половина экрана.
 */
class DesktopPanel(context: Context, private val host: DesktopPanelHost) : ScrollView(context) {
    private val density = resources.displayMetrics.density
    private val audio = context.getSystemService(AudioManager::class.java)
    private val volumeSeek = SeekBar(context)
    private val brightnessSeek = SeekBar(context)
    private val brightnessLabel = label(context.getString(R.string.desktop_brightness))
    private lateinit var laptopButton: Button
    private lateinit var recordButton: Button
    private lateinit var orientationButton: Button
    private lateinit var touchSegment: Button
    private lateinit var padSegment: Button
    private var recordJob: Job? = null

    init {
        // Касания по панели не доходят до рабочего стола
        isClickable = true
        visibility = GONE
        background = GradientDrawable().apply {
            setColor(0xE6202020.toInt())
            cornerRadius = 16 * density
        }
        addView(content(context), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        recordJob = appScope.launch { DesktopRecorder.recording.collect { refreshRecord(it) } }
    }

    override fun onDetachedFromWindow() {
        recordJob?.cancel()
        recordJob = null
        super.onDetachedFromWindow()
    }

    private fun content(context: Context): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(16))

        // Кнопки активного окна: развернуть или вернуть размер, закрыть
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(iconButton(R.drawable.ic_desktop_maximize, 0xFF2F2F2F.toInt(), R.string.desktop_maximize) { host.onToggleMaximize() }, square(end = 4))
                addView(iconButton(R.drawable.ic_desktop_close, 0xFF8B2E2E.toInt(), R.string.desktop_close_window) { host.onCloseWindow() }, square(end = 0))
            },
            wide(top = 0),
        )

        // Ввод по рабочему столу: касание пальцем или вся картинка как тачпад
        touchSegment = button(context.getString(R.string.desktop_input_touch), 0xFF2F2F2F.toInt()) { setInput("touch") }
        padSegment = button(context.getString(R.string.desktop_input_pad), 0xFF2F2F2F.toInt()) { setInput("pad") }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(touchSegment, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(padSegment, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            },
            wide(top = 12),
        )

        addView(label(context.getString(R.string.desktop_volume)))
        volumeSeek.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volumeSeek.setOnSeekBarChangeListener(onUser { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) })
        addView(volumeSeek, wide(top = 4))

        addView(brightnessLabel, wide(top = 12))
        brightnessSeek.max = 254
        brightnessSeek.setOnSeekBarChangeListener(onUser(::writeBrightness))
        addView(brightnessSeek, wide(top = 4))

        val zoomSaved = prefs(context).getInt(Key.DESKTOP_ZOOM, Desktop.DEFAULT_ZOOM).coerceIn(Desktop.MIN_ZOOM, Desktop.MAX_ZOOM)
        val zoomLabel = label(context.getString(R.string.desktop_panel_scale, zoomSaved))
        addView(zoomLabel, wide(top = 12))
        val zoomSeek = SeekBar(context).apply {
            max = (Desktop.MAX_ZOOM - Desktop.MIN_ZOOM) / Desktop.ZOOM_STEP
            progress = (zoomSaved - Desktop.MIN_ZOOM) / Desktop.ZOOM_STEP
            fun zoom() = Desktop.MIN_ZOOM + progress * Desktop.ZOOM_STEP
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    zoomLabel.text = context.getString(R.string.desktop_panel_scale, zoom())
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit

                // Только сохраняется: размер дисплея-наложения задаётся при его создании
                override fun onStopTrackingTouch(bar: SeekBar) {
                    prefs(context).edit().putInt(Key.DESKTOP_ZOOM, zoom()).apply()
                }
            })
        }
        addView(zoomSeek, wide(top = 4))
        addView(
            TextView(context).apply {
                setText(R.string.desktop_panel_scale_note)
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 13f
            },
            wide(top = 2),
        )

        orientationButton = button(orientationText(), 0xFF2F2F2F.toInt()) { host.onToggleOrientation() }
        addView(orientationButton, wide(top = 16))
        addView(button(context.getString(R.string.desktop_flip), 0xFF2F2F2F.toInt()) { host.onFlip() }, wide(top = 8))
        laptopButton = button(laptopText(), 0xFF2F2F2F.toInt()) {
            host.onCycleLaptop()
            laptopButton.text = laptopText()
        }
        addView(laptopButton, wide(top = 8))
        recordButton = button(context.getString(R.string.desktop_record_start), 0xFF2F2F2F.toInt()) { host.onRecord() }
        addView(recordButton, wide(top = 8))
        addView(button(context.getString(R.string.desktop_layout_save), 0xFF2F2F2F.toInt()) { host.onSaveLayout() }, wide(top = 8))
        addView(button(context.getString(R.string.desktop_layout_restore), 0xFF2F2F2F.toInt()) { host.onRestoreLayout() }, wide(top = 8))
        addView(button(context.getString(R.string.desktop_show_phone), 0xFF5B3F9E.toInt()) { host.onShowPhone(false) }, wide(top = 8))
        addView(button(context.getString(R.string.desktop_open_app), 0xFF2E6B3F.toInt()) { host.onShowPhone(true) }, wide(top = 8))
        addView(button(context.getString(R.string.desktop_close_all), 0xFF2F2F2F.toInt()) { host.onCloseApps() }, wide(top = 8))
        addView(button(context.getString(R.string.desktop_stop), 0xFF8B2E2E.toInt()) { host.onStop() }, wide(top = 8))
    }

    /** Показать панель: ползунки громкости и яркости берут текущие значения системы. */
    fun open() {
        volumeSeek.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val resolver = context.contentResolver
        val auto = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        // При автояркости ползунок не нужен: система сама возвращает своё значение
        brightnessSeek.isEnabled = !auto && Settings.System.canWrite(context)
        brightnessLabel.text = context.getString(if (auto) R.string.desktop_brightness_auto else R.string.desktop_brightness)
        brightnessSeek.progress = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128).coerceIn(1, 255) - 1
        laptopButton.text = laptopText()
        // В портрете режима ноутбука нет
        laptopButton.isEnabled = host.laptopAvailable()
        laptopButton.alpha = if (laptopButton.isEnabled) 1f else 0.4f
        orientationButton.text = orientationText()
        refreshInput()
        refreshRecord(DesktopRecorder.recording.value)
        visibility = VISIBLE
    }

    private fun setInput(mode: String) {
        host.onInputMode(mode)
        refreshInput()
    }

    /** Выбранный сегмент ввода подсвечивается. */
    private fun refreshInput() {
        val pad = host.inputMode() == "pad"
        paint(touchSegment, if (pad) 0xFF2F2F2F.toInt() else 0xFF3E6FB0.toInt())
        paint(padSegment, if (pad) 0xFF3E6FB0.toInt() else 0xFF2F2F2F.toInt())
    }

    private fun refreshRecord(recording: Boolean) {
        if (!::recordButton.isInitialized) return
        recordButton.text = context.getString(if (recording) R.string.desktop_record_stop else R.string.desktop_record_start)
        paint(recordButton, if (recording) 0xFF8B2E2E.toInt() else 0xFF2F2F2F.toInt())
    }

    private fun orientationText(): String =
        context.getString(
            if (prefs(context).getBoolean(Key.DESKTOP_PORTRAIT, false)) R.string.desktop_orientation_portrait else R.string.desktop_orientation_landscape,
        )

    private fun paint(button: Button, color: Int) {
        (button.background as? GradientDrawable)?.setColor(color)
    }

    private fun writeBrightness(progress: Int) {
        try {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, progress + 1)
        } catch (e: SecurityException) {
            Log.w(TAG, "desktop: brightness write failed", e)
        }
    }

    private fun laptopText(): String {
        val mode = when (host.laptopMode()) {
            "on" -> R.string.desktop_laptop_mode_on
            "off" -> R.string.desktop_laptop_mode_off
            else -> R.string.desktop_laptop_mode_auto
        }
        return context.getString(R.string.desktop_panel_laptop, context.getString(mode))
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 16f
    }

    private fun wide(top: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun square(end: Int) =
        LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(end) }

    private fun iconButton(icon: Int, color: Int, description: Int, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = context.getString(description)
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = 12 * density
        }
        setOnClickListener { onClick() }
    }

    private fun button(text: String, color: Int, onClick: () -> Unit) = Button(context).apply {
        this.text = text
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = 12 * density
        }
        setOnClickListener { onClick() }
    }

    /** Ползунок, который применяется при движении пальцем (программная смена значения не в счёт). */
    private fun onUser(apply: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
            if (fromUser) apply(value)
        }

        override fun onStartTrackingTouch(bar: SeekBar) = Unit

        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    }
}
