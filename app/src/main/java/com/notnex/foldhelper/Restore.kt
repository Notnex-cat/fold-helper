package com.notnex.foldhelper

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku

/**
 * Восстановление из файла настроек того, что делается только через Shizuku: отключённые приложения
 * и запреты интернета. После импорта списки ждут в очереди, пока не будет Shizuku; приложения,
 * которых ещё нет (после сброса их ставят не сразу), ждут своей установки.
 */
object Restore {
    const val SHIZUKU = "moe.shizuku.privileged.api"

    enum class Need { NONE, INSTALL_SHIZUKU, START_SHIZUKU, ALLOW_SHIZUKU, READY }

    class Done(val disabled: Int, val blocked: Int, val left: Int)

    private val mutex = Mutex()
    private val runningFlow = MutableStateFlow(false)

    /** Идёт восстановление: окно показывает это и перечитывает состояние по окончании. */
    val running: StateFlow<Boolean> = runningFlow.asStateFlow()

    fun toDisable(context: Context): Set<String> =
        prefs(context).getStringSet(Key.RESTORE_DISABLE, null)?.toSet() ?: emptySet()

    fun toBlock(context: Context): Set<String> =
        prefs(context).getStringSet(Key.RESTORE_NET, null)?.toSet() ?: emptySet()

    fun pending(context: Context): Int = toDisable(context).size + toBlock(context).size

    fun save(context: Context, disable: Set<String>, block: Set<String>) {
        prefs(context).edit().putStringSet(Key.RESTORE_DISABLE, disable).putStringSet(Key.RESTORE_NET, block).apply()
    }

    fun forget(context: Context) = save(context, emptySet(), emptySet())

    /** Чего не хватает, чтобы восстановить очередь. */
    fun need(context: Context): Need = when {
        pending(context) == 0 -> Need.NONE
        context.packageManager.getLaunchIntentForPackage(SHIZUKU) == null -> Need.INSTALL_SHIZUKU
        !Shizuku.pingBinder() -> Need.START_SHIZUKU
        Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Need.ALLOW_SHIZUKU
        else -> Need.READY
    }

    /** Есть ли в очереди уже установленные приложения: без них подключаться к Shizuku незачем. */
    fun anyInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return (toDisable(context) + toBlock(context)).any {
            try {
                pm.getApplicationInfo(it, PackageManager.MATCH_DISABLED_COMPONENTS)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    /** Бросает ShellUnavailable. */
    suspend fun run(context: Context): Done = mutex.withLock {
        // Флаг ставится до первой приостановки: повторный запуск из главного потока его уже увидит
        runningFlow.value = true
        try {
            val disable = toDisable(context)
            val block = toBlock(context)
            val disabled = if (disable.isEmpty()) emptySet() else AppDisable.disableAll(context, disable)
            val blocked = if (block.isEmpty()) emptySet() else NetBlock.blockAll(context, block)
            save(context, disable - disabled, block - blocked)
            Done(disabled.size, blocked.size, pending(context))
        } finally {
            runningFlow.value = false
        }
    }

    /** Запускает восстановление, если Shizuku готов и есть что восстанавливать. Доходит до конца и без окна. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (running.value || need(app) != Need.READY || !anyInstalled(app)) return
        appScope.launch {
            val message = try {
                val done = run(app)
                listOfNotNull(
                    app.getString(R.string.restore_done_disabled, done.disabled).takeIf { done.disabled > 0 },
                    app.getString(R.string.restore_done_blocked, done.blocked).takeIf { done.blocked > 0 },
                    app.getString(R.string.restore_done_left, done.left).takeIf { done.left > 0 },
                ).joinToString(app.getString(R.string.list_separator)).ifEmpty { null }
            } catch (e: ShellUnavailable) {
                e.message
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "restore failed", e)
                app.getString(R.string.restore_failed, e.message)
            }
            message?.let { Toast.makeText(app, it, Toast.LENGTH_LONG).show() }
            DataChanged.notifyChanged()
        }
    }
}
