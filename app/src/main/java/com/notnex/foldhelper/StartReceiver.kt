package com.notnex.foldhelper

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Зарядка подключена: снять историю заряда до сброса после полной зарядки
        if (intent.action == Intent.ACTION_POWER_CONNECTED) {
            BatteryHistoryStore.collectSoon(context)
            return
        }
        // Экран после перезагрузки считается новым
        prefs(context).edit().remove(Key.LAST_SCREEN).apply()
        // На загрузке Samsung может убить процесс в любой момент (kill all background), поэтому
        // сначала самое заметное — экран, потом остальное
        Screens.sync(context)
        Guard.sync(context)
        CpuLimit.sync(context)
        NetSpeed.sync(context)
        StatusIcons.sync(context)
        Links.schedule(context)
        BatteryHistoryStore.schedule(context)
        BatteryWidget.refresh(context)
        // Страховка: если процесс убили, задание запустит его снова и применит всё ещё раз
        scheduleBootSync(context)
    }

    private fun scheduleBootSync(context: Context) {
        val job = JobInfo.Builder(JOB_BOOT_SYNC, ComponentName(context, BootSyncJobService::class.java))
            .setMinimumLatency(BOOT_SYNC_MIN_LATENCY_MS)
            .setOverrideDeadline(BOOT_SYNC_DEADLINE_MS)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    private companion object {
        const val BOOT_SYNC_MIN_LATENCY_MS = 10_000L
        const val BOOT_SYNC_DEADLINE_MS = 30_000L
    }
}

/** Повторное применение настроек вскоре после загрузки: Samsung мог убить процесс посреди первого прохода. */
class BootSyncJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Log.i(TAG, "boot sync")
        if (Screens.isOn(this)) Screens.apply(this, force = true)
        Screens.sync(this)
        Guard.sync(this)
        CpuLimit.sync(this)
        NetSpeed.sync(this)
        StatusIcons.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
