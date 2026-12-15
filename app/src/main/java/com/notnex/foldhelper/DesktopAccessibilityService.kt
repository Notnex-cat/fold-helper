package com.notnex.foldhelper

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Нужна ради одного: окно TYPE_ACCESSIBILITY_OVERLAY закрывает системное окно дисплея-наложения и показывает наше.
 * События не обрабатываются, содержимое экрана не читается.
 */
class DesktopAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance.value = null
        // Окна рабочего стола принадлежали службе и уже убраны системой: сессию не оставлять без них
        Desktop.stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance.value = null
        super.onDestroy()
    }

    companion object {
        val instance = MutableStateFlow<DesktopAccessibilityService?>(null)
    }
}
