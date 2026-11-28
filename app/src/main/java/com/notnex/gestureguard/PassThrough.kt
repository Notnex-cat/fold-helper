package com.notnex.gestureguard

import android.content.Context

/**
 * Питание мимо аккумулятора: телефон работает от кабеля, а аккумулятор не заряжается.
 * То же, что «Приостановить подачу питания по USB» в Game Booster, только не только в играх.
 */
object PassThrough {
    private const val KEY = "pass_through"

    fun isOn(context: Context): Boolean = SystemSettings.getInt(context, KEY, 0) != 0

    fun set(context: Context, on: Boolean): Boolean = SystemSettings.putInt(context, KEY, if (on) 1 else 0)
}
