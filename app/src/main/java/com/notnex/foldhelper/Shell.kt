package com.notnex.foldhelper

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

class ShellUnavailable(message: String) : Exception(message)

/** Разовое подключение к ShellService: после блока процесс с правами shell завершается. */
object Shell {
    private const val TIMEOUT_MS = 8000L
    private const val BINDER_MIN_MS = 2000L
    private const val BINDER_MAX_MS = 8000L

    /** Одно подключение за раз. */
    private val mutex = Mutex()

    /** Можно вызывать с любого потока: блокирующая работа идёт в Dispatchers.IO. */
    suspend fun <T> use(context: Context, block: (IShellService) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!awaitBinder()) throw ShellUnavailable(context.getString(R.string.shizuku_not_running))
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                throw ShellUnavailable(context.getString(R.string.shizuku_no_permission))
            }

            val connected = CompletableDeferred<IShellService>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    Log.i(TAG, "shell: connected")
                    connected.complete(IShellService.Stub.asInterface(binder))
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            val args = Shizuku.UserServiceArgs(ComponentName(context, ShellService::class.java))
                .daemon(false)
                .processNameSuffix("shell")
                // Свой tag у каждого запроса: иначе гибель прошлой службы сбрасывает новое подключение
                .tag("shell-${System.nanoTime()}")
                .version(BuildInfo.versionCode(context))
            Log.i(TAG, "shell: bind, uid=${Shizuku.getUid()} server=${Shizuku.getVersion()}")
            Shizuku.bindUserService(args, connection)
            try {
                val shell = withTimeoutOrNull(TIMEOUT_MS) { connected.await() }
                    ?: throw ShellUnavailable(context.getString(R.string.shizuku_no_answer))
                block(shell)
            } finally {
                // И при отмене: иначе процесс shell остался бы висеть
                withContext(NonCancellable) { Shizuku.unbindUserService(args, connection, true) }
            }
        }
    }

    /**
     * Binder от Shizuku приходит в новый процесс не сразу, но только пока процесс свежий (фоновая задача, виджет).
     * Давно запущенному приложению ждать нечего: без Shizuku действие пользователя не должно висеть 8 с.
     */
    private suspend fun awaitBinder(): Boolean {
        if (Shizuku.pingBinder()) return true
        val age = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        val wait = maxOf(BINDER_MIN_MS, BINDER_MAX_MS - age)
        val received = CompletableDeferred<Unit>()
        val listener = Shizuku.OnBinderReceivedListener { received.complete(Unit) }
        Shizuku.addBinderReceivedListenerSticky(listener)
        try {
            return withTimeoutOrNull(wait) { received.await(); true } ?: false
        } finally {
            Shizuku.removeBinderReceivedListener(listener)
        }
    }
}

/** Версия службы совпадает с версией приложения: после обновления Shizuku запустит новый код. */
private object BuildInfo {
    fun versionCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
}
