package com.notnex.foldhelper

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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

    /** Долгоживущая служба для провайдера файлов: без вызовов дольше этого времени отключается. */
    private const val FILES_IDLE_MS = 60_000L

    private val filesLock = Any()

    /** Не главный поток: главный в это время ждёт подключения службы и не должен упираться в замок. */
    private val idleTimer = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "files-idle").apply { isDaemon = true } }
    private var idleTask: ScheduledFuture<*>? = null

    @Volatile private var filesService: IShellService? = null
    private var filesArgs: Shizuku.UserServiceArgs? = null
    @Volatile private var filesConnection: ServiceConnection? = null

    /** Вызовов в работе: пока они есть, простаивающая служба не отключается. */
    private var filesBusy = 0

    /**
     * БЛОКИРУЮЩИЙ вызов для провайдера (он работает на потоках binder, не на главном).
     * Одна служба на все вызовы, отключается через минуту без обращений; погибшую подключает заново.
     */
    fun <T> files(context: Context, block: (IShellService) -> T): T {
        val app = context.applicationContext
        synchronized(filesLock) {
            filesBusy++
            idleTask?.cancel(false)
        }
        try {
            return try {
                block(filesService(app))
            } catch (e: DeadObjectException) {
                // Служба погибла между проверкой и вызовом: одна повторная попытка на новом подключении
                resetFiles()
                block(filesService(app))
            }
        } finally {
            synchronized(filesLock) {
                filesBusy--
                idleTask?.cancel(false)
                idleTask = idleTimer.schedule({ releaseFilesIfIdle() }, FILES_IDLE_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun filesService(context: Context): IShellService = synchronized(filesLock) {
        filesService?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        resetFilesLocked()
        if (!runBlocking { awaitBinder() }) throw ShellUnavailable(context.getString(R.string.shizuku_not_running))
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            throw ShellUnavailable(context.getString(R.string.shizuku_no_permission))
        }

        val connected = CountDownLatch(1)
        var service: IShellService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                Log.i(TAG, "files: connected")
                service = IShellService.Stub.asInterface(binder)
                connected.countDown()
            }

            // Без замка: вызывается на главном потоке, а замок может держать ждущий подключения вызов
            override fun onServiceDisconnected(name: ComponentName) {
                if (filesConnection === this) filesService = null
            }
        }
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShellService::class.java))
            .daemon(false)
            .processNameSuffix("files")
            .tag("files")
            .version(BuildInfo.versionCode(context))
        Shizuku.bindUserService(args, connection)
        if (!connected.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            Shizuku.unbindUserService(args, connection, true)
            throw ShellUnavailable(context.getString(R.string.shizuku_no_answer))
        }
        val bound = service!!
        filesService = bound
        filesArgs = args
        filesConnection = connection
        bound
    }

    private fun resetFiles() = synchronized(filesLock) { resetFilesLocked() }

    private fun resetFilesLocked() {
        val args = filesArgs
        val connection = filesConnection
        filesService = null
        filesArgs = null
        filesConnection = null
        if (args != null && connection != null) {
            try {
                Shizuku.unbindUserService(args, connection, true)
            } catch (e: Exception) {
                Log.w(TAG, "files: unbind failed", e)
            }
        }
    }

    private fun releaseFilesIfIdle() = synchronized(filesLock) {
        if (filesBusy == 0) {
            Log.i(TAG, "files: idle, unbind")
            resetFilesLocked()
        }
    }

    /**
     * Binder от Shizuku приходит в новый процесс не сразу, но только пока процесс свежий (фоновая задача, виджет).
     * Давно запущенному приложению ждать нечего: без Shizuku действие пользователя не должно висеть 8 с.
     */
    internal suspend fun awaitBinder(): Boolean {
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
