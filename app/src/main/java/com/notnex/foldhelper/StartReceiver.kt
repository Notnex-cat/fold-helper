package com.notnex.foldhelper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Зарядка подключена: снять историю заряда до сброса после полной зарядки
        if (intent.action == Intent.ACTION_POWER_CONNECTED) {
            BatteryHistoryStore.collectSoon(context)
            return
        }
        // Экран после перезагрузки считается новым
        prefs(context).edit().remove(Key.LAST_SCREEN).apply()
        Guard.sync(context)
        CpuLimit.sync(context)
        NetSpeed.sync(context)
        StatusIcons.sync(context)
        Screens.sync(context)
        Links.schedule(context)
        BatteryHistoryStore.schedule(context)
        BatteryWidget.refresh(context)
    }
}
