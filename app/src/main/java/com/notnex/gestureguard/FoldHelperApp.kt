package com.notnex.gestureguard

import android.app.Application
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class FoldHelperApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Shizuku присылает binder каждому новому процессу приложения, если сам запущен.
        // Без Shizuku слушатель просто не срабатывает и ничего не ждёт
        Shizuku.addBinderReceivedListenerSticky {
            if (NetBlock.blocked(this).isNotEmpty()) thread { NetBlock.restore(this) }
        }
    }
}
