package com.notnex.gestureguard

import android.content.Context

/** Фон-пилюля у значка батареи: то же, что «Уведомления → Строка состояния» в настройках Samsung. */
object BatteryBackground {
    private const val KEY = "show_battery_background"

    fun isShown(context: Context): Boolean = SystemSettings.getInt(context, KEY, 1) != 0

    fun set(context: Context, shown: Boolean): Boolean = SystemSettings.putInt(context, KEY, if (shown) 1 else 0)
}
