package com.notnex.gestureguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Экран после перезагрузки считается новым
        prefs(context).edit().remove(Key.LAST_SCREEN).apply()
        Guard.sync(context)
        Screens.sync(context)
        Links.schedule(context)
        BatteryWidget.refresh(context)
    }
}
