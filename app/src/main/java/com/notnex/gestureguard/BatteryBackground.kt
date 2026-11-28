package com.notnex.gestureguard

import android.content.Context
import android.provider.Settings
import android.util.Log

/** Фон-пилюля у значка батареи: то же, что «Уведомления → Строка состояния» в настройках Samsung. */
object BatteryBackground {
    private const val KEY = "show_battery_background"

    fun isShown(context: Context): Boolean =
        Settings.System.getInt(context.contentResolver, KEY, 1) != 0

    fun set(context: Context, shown: Boolean) {
        try {
            Settings.System.putInt(context.contentResolver, KEY, if (shown) 1 else 0)
        } catch (e: Exception) {
            // Закрытую системную настройку пускает только с WRITE_SECURE_SETTINGS
            Log.e(TAG, "no access to $KEY", e)
        }
    }
}
