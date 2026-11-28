package com.notnex.gestureguard

import android.content.Context
import android.provider.Settings

/**
 * Фон-пилюля у значка батареи: то же, что «Уведомления → Строка состояния» в настройках Samsung.
 * Настройка закрытая: приложению её только читать, меняет её [ShellService] через Shizuku.
 */
object BatteryBackground {
    fun isShown(context: Context): Boolean =
        Settings.System.getInt(context.contentResolver, "show_battery_background", 1) != 0

    /** Блокирует поток, на главном не вызывать. */
    fun set(context: Context, shown: Boolean) {
        Shell.use(context) { it.setBatteryBackground(shown) }
    }
}
