package com.notnex.gestureguard

import android.content.Context
import android.provider.Settings
import android.util.Log

/** Полоска-подсказка внизу экрана при жестах. То же, что пункт, который добавляет NavStar из Good Lock. */
object GestureHint {
    private const val KEY = "navigation_bar_gesture_hint"

    fun isShown(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, KEY, 1) != 0

    fun set(context: Context, shown: Boolean) {
        try {
            Settings.Global.putInt(context.contentResolver, KEY, if (shown) 1 else 0)
        } catch (e: SecurityException) {
            // Нет WRITE_SECURE_SETTINGS: выдаётся через adb shell pm grant
            Log.e(TAG, "no access to $KEY", e)
        }
    }
}
