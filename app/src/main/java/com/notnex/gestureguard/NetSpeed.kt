package com.notnex.gestureguard

import android.content.Context
import android.provider.Settings
import android.util.Log

/** Скорость сети в строке состояния. Тот же ключ пишет плагин QuickStar из Good Lock, читает его SystemUI. */
object NetSpeed {
    private const val KEY = "quickstar_indicator_show_netspeed"

    fun isShown(context: Context): Boolean =
        Settings.Secure.getInt(context.contentResolver, KEY, 0) != 0

    fun set(context: Context, shown: Boolean) {
        try {
            Settings.Secure.putInt(context.contentResolver, KEY, if (shown) 1 else 0)
        } catch (e: SecurityException) {
            // Нет WRITE_SECURE_SETTINGS: выдаётся через adb shell pm grant
            Log.e(TAG, "no access to $KEY", e)
        }
    }
}
