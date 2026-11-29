package com.notnex.foldhelper

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import android.text.format.DateFormat
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Включает «открывать поддерживаемые ссылки» установленным и обновлённым приложениям. */
object Links {
    private const val PERIOD_MS = 60 * 60 * 1000L

    private val mutex = Mutex()

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.LINKS, false)

    fun set(context: Context, on: Boolean) {
        val editor = prefs(context).edit().putBoolean(Key.LINKS, on)
        // Отсчёт с момента включения: старые приложения меняются только по кнопке
        if (on) editor.putLong(Key.LINKS_SINCE, System.currentTimeMillis())
        editor.apply()
        schedule(context)
    }

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!isOn(context)) {
            scheduler.cancel(JOB_LINKS)
            return
        }
        // Повторная постановка сбросила бы отсчёт периода
        if (scheduler.getPendingJob(JOB_LINKS) != null) return
        scheduler.schedule(
            JobInfo.Builder(JOB_LINKS, ComponentName(context, LinksJobService::class.java))
                .setPeriodic(PERIOD_MS)
                .build()
        )
    }

    /** Возвращает строку для экрана приложения. */
    suspend fun run(context: Context, all: Boolean): String = mutex.withLock { runLocked(context, all) }

    private suspend fun runLocked(context: Context, all: Boolean): String = withContext(Dispatchers.IO) {

        val startedAt = System.currentTimeMillis()
        val since = prefs(context).getLong(Key.LINKS_SINCE, startedAt)
        val targets = context.packageManager.getInstalledPackages(0)
            .filter { info ->
                val flags = info.applicationInfo?.flags ?: 0
                flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
                    info.packageName != context.packageName &&
                    (all || info.lastUpdateTime > since)
            }
            .map { it.packageName }
        // Ничего нового: Shizuku не нужен
        if (targets.isEmpty()) return@withContext context.getString(R.string.links_nothing_new)

        val result = try {
            Shell.use(context) { shell ->
                val userId = Process.myUid() / 100_000
                val failed = targets.count { shell.allowAllLinks(it, userId) != 0 }
                prefs(context).edit().putLong(Key.LINKS_SINCE, startedAt).apply()
                context.getString(R.string.links_done, targets.size, failed)
            }
        } catch (e: ShellUnavailable) {
            context.getString(R.string.links_retry, e.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "links failed", e)
            context.getString(R.string.error, e.message)
        }
        val stamped = "${DateFormat.format("dd.MM HH:mm", startedAt)} — $result"
        prefs(context).edit().putString(Key.LINKS_STATUS, stamped).apply()
        Log.i(TAG, "links: $result")
        DataChanged.notifyChanged()
        result
    }
}

class LinksJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        appScope.launch {
            try {
                Links.run(app, all = false)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
