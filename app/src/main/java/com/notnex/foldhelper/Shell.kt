package com.notnex.foldhelper

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ShellUnavailable(message: String) : Exception(message)

/** Разовое подключение к ShellService: после блока процесс с правами shell завершается. */
object Shell {
    private const val TIMEOUT_S = 8L

    /** Блокирует поток, на главном не вызывать. */
    @Synchronized
    fun <T> use(context: Context, block: (IShellService) -> T): T {
        // Binder от Shizuku приходит в новый процесс не сразу
        val received = CountDownLatch(1)
        val listener = Shizuku.OnBinderReceivedListener { received.countDown() }
        Shizuku.addBinderReceivedListenerSticky(listener)
        val alive = received.await(TIMEOUT_S, TimeUnit.SECONDS)
        Shizuku.removeBinderReceivedListener(listener)
        if (!alive) throw ShellUnavailable(context.getString(R.string.shizuku_not_running))
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            throw ShellUnavailable(context.getString(R.string.shizuku_no_permission))
        }

        val connected = CountDownLatch(1)
        var shell: IShellService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                Log.i(TAG, "shell: connected")
                shell = IShellService.Stub.asInterface(binder)
                connected.countDown()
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
            connected.await(TIMEOUT_S, TimeUnit.SECONDS)
            return block(shell ?: throw ShellUnavailable(context.getString(R.string.shizuku_no_answer)))
        } finally {
            Shizuku.unbindUserService(args, connection, true)
        }
    }
}

/** Версия службы совпадает с версией приложения: после обновления Shizuku запустит новый код. */
private object BuildInfo {
    fun versionCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
}
