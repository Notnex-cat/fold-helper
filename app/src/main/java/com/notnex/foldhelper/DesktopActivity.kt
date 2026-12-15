package com.notnex.foldhelper

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * Чёрный экран-якорь сессии «Рабочего стола» и источник ориентации: окно рабочего стола рисует служба спецвозможностей.
 * Настройки поворота не трогает: их держит Screens.kt.
 */
class DesktopActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var begun = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val content = View(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(content)
        // Только после setContentView: до него DecorView нет и getInsetsController падает
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // После первой раскладки; если альбомной ориентации так и нет — идём с тем, что есть
        content.post { beginIfLandscape() }
        handler.postDelayed({ begin() }, LANDSCAPE_WAIT_MS)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        beginIfLandscape()
    }

    private fun beginIfLandscape() {
        val bounds = windowManager.currentWindowMetrics.bounds
        if (bounds.width() > bounds.height()) begin()
    }

    private fun begin() {
        if (begun || isFinishing) return
        begun = true
        handler.removeCallbacksAndMessages(null)
        Desktop.start(this)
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
