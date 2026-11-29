package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings

/** Скорость сети в строке состояния. Тот же ключ пишет плагин QuickStar из Good Lock, читает его SystemUI. */
object NetSpeed {
    private const val KEY = "quickstar_indicator_show_netspeed"

    fun isShown(context: Context): Boolean =
        Settings.Secure.getInt(context.contentResolver, KEY, 0) != 0

    fun set(context: Context, shown: Boolean) {
        SystemSettings.writeGuarded(KEY) { Settings.Secure.putInt(context.contentResolver, KEY, if (shown) 1 else 0) }
    }
}
