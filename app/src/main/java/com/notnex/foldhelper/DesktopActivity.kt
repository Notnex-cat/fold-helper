package com.notnex.foldhelper

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Чёрный экран-якорь сессии «Рабочего стола» и источник ориентации: окно рабочего стола рисует служба спецвозможностей.
 * Настройки поворота не трогает: их держит Screens.kt.
 */
class DesktopActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var begun = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // На внешнем экране сессии нет: ориентацию подложки не трогаем, чтобы он не крутился
        if (Desktop.rejectOuterScreen(this)) return
        applyOrientation()
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // В режиме ноутбука верх закрыт рабочим столом, а в нижней половине подсказка: сюда приходит системная клавиатура
        val hint = TextView(this).apply {
            setText(R.string.desktop_laptop_hint)
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(View(context), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(content)
        // Только после setContentView: до него DecorView нет и getInsetsController падает
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // После первой раскладки; если альбомной ориентации так и нет — идём с тем, что есть
        content.post { beginIfOriented() }
        handler.postDelayed({ begin() }, LANDSCAPE_WAIT_MS)
    }

    /** Ориентация подложки задаёт ориентацию дисплея 0: альбомная, при необходимости перевёрнутая на 180°. */
    fun applyOrientation() {
        val flipped = prefs(this).getBoolean(Key.DESKTOP_FLIPPED, false)
        requestedOrientation =
            if (flipped) ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    /** Телефон закрыт: внешний экран не должен крутиться в альбом; при открытии ориентация возвращается. */
    fun setClosed(closed: Boolean) {
        if (closed) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else applyOrientation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        beginIfOriented()
    }

    private fun beginIfOriented() {
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() > bounds.height()) begin()
    }

    private fun begin() {
        if (begun || isFinishing) return
        begun = true
        handler.removeCallbacksAndMessages(null)
        Desktop.start(this)
    }

    // singleTask: повторный выход вперёд приходит сюда; если телефон показан поверх рабочего стола, окно возвращается
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Desktop.showDesktop()
    }

    override fun onResume() {
        super.onResume()
        Desktop.showDesktop()
    }

    // targetSdk 22: onBackPressed надёжнее колбэка OnBackInvokedCallback
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        Desktop.sendBack()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (isFinishing) Desktop.stop()
        super.onDestroy()
    }

    private companion object {
        const val LANDSCAPE_WAIT_MS = 1500L
    }
}
