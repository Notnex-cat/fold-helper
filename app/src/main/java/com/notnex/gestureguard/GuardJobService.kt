package com.notnex.gestureguard

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log

private const val KEY = "back_gesture_inset_scale_left"
private const val TAG = "GestureGuard"
private const val JOB_ID = 1

/**
 * За настройкой следит сам JobScheduler: процесс приложения не обязан жить,
 * система запускает задачу только при изменении значения.
 */
class GuardJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        guard(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}

fun guard(context: Context) {
    enforce(context)
    // Триггер по URI одноразовый, поэтому после каждого срабатывания ставится заново
    schedule(context)
    // Значение могли поменять, пока триггер не был зарегистрирован
    enforce(context)
}

private fun schedule(context: Context) {
    val trigger = JobInfo.TriggerContentUri(Settings.Secure.getUriFor(KEY), 0)
    val job = JobInfo.Builder(JOB_ID, ComponentName(context, GuardJobService::class.java))
        .addTriggerContentUri(trigger)
        // 0 система сама поднимет до своего минимума
        .setTriggerContentUpdateDelay(0)
        .setTriggerContentMaxDelay(0)
        .build()
    context.getSystemService(JobScheduler::class.java).schedule(job)
}

private fun enforce(context: Context) {
    try {
        val resolver = context.contentResolver
        val current = Settings.Secure.getFloat(resolver, KEY, 1f)
        if (current != 0f) {
            Settings.Secure.putFloat(resolver, KEY, 0f)
            Log.i(TAG, "$KEY: $current -> 0")
        }
    } catch (e: SecurityException) {
        // Нет WRITE_SECURE_SETTINGS: выдаётся через adb shell pm grant
        Log.e(TAG, "no access to $KEY", e)
    }
}
