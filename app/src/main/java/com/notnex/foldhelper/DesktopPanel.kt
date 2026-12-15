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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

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

    private fun content(context: Context): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(16))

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

        laptopButton = button(laptopText(), 0xFF2F2F2F.toInt()) {
            host.onCycleLaptop()
            laptopButton.text = laptopText()
        }
        addView(laptopButton, wide(top = 16))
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
        visibility = VISIBLE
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
