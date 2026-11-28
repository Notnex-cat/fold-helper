package com.notnex.gestureguard

import android.content.Context
import android.provider.Settings
import android.util.Log

/** Скорость анимаций: те же три множителя, что в параметрах разработчика. */
object Animations {
    private val KEYS = listOf(
        Settings.Global.WINDOW_ANIMATION_SCALE,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.ANIMATOR_DURATION_SCALE,
    )

    /** Подписи в том же порядке, что и настройки. */
    val TITLES = listOf("Окна", "Переходы", "Длительность анимаций")

    val DESCRIPTIONS = listOf(
        "Появление и закрытие окон, диалогов и всплывающих меню",
        "Переход между экранами и приложениями: открытие, закрытие, возврат назад",
        "Анимации внутри приложений: кнопки, списки, индикаторы загрузки",
    )

    /** Шаг ползунка и предел: в параметрах разработчика тоже не больше 10, но выше 2 никто не ставит. */
    const val STEP = 0.05f
    const val MAX = 2f

    fun read(context: Context): List<Float> =
        KEYS.map { Settings.Global.getFloat(context.contentResolver, it, 1f) }

    fun set(context: Context, index: Int, scale: Float) {
        try {
            Settings.Global.putFloat(context.contentResolver, KEYS[index], scale)
        } catch (e: SecurityException) {
            // Нет WRITE_SECURE_SETTINGS: выдаётся через adb shell pm grant
            Log.e(TAG, "no access to animation scales", e)
        }
    }
}
