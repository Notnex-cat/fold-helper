package com.notnex.foldhelper

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

    /** До этого времени новая сессия не стартует (идёт перезапуск). */
    private var holdUntil = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    private fun portrait() = prefs(this).getBoolean(Key.DESKTOP_PORTRAIT, false)

    /** Ориентация подложки задаёт ориентацию дисплея 0: альбомная или портретная, при необходимости перевёрнутая на 180°. */
    fun applyOrientation() {
        val flipped = prefs(this).getBoolean(Key.DESKTOP_FLIPPED, false)
        requestedOrientation = when {
            portrait() -> if (flipped) ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> if (flipped) ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    /** После Desktop.restart: другая ориентация, затем новая сессия, когда дисплей повернулся. */
    fun restartSession() {
        begun = false
        holdUntil = SystemClock.uptimeMillis() + RESTART_SETTLE_MS
        applyOrientation()
        handler.removeCallbacksAndMessages(null)
        // Пауза: прежняя служба должна успеть вернуть настройку дисплея-наложения до создания новой
        handler.postDelayed({ beginIfOriented() }, RESTART_SETTLE_MS)
        handler.postDelayed({ begin() }, RESTART_SETTLE_MS + LANDSCAPE_WAIT_MS)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        beginIfOriented()
    }

    private fun beginIfOriented() {
        if (SystemClock.uptimeMillis() < holdUntil) return
        val bounds = windowManager.currentWindowMetrics.bounds
        if ((bounds.width() > bounds.height()) != portrait()) begin()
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
        const val RESTART_SETTLE_MS = 600L
    }
}
