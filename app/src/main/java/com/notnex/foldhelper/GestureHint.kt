package com.notnex.foldhelper

import android.content.Context
import android.provider.Settings

/** Полоска-подсказка внизу экрана при жестах. То же, что пункт, который добавляет NavStar из Good Lock. */
object GestureHint {
    private const val KEY = "navigation_bar_gesture_hint"

    fun isShown(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, KEY, 1) != 0

    fun set(context: Context, shown: Boolean) {
        SystemSettings.writeGuarded(KEY) { Settings.Global.putInt(context.contentResolver, KEY, if (shown) 1 else 0) }
    }
}
