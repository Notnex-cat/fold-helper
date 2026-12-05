package com.notnex.foldhelper

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Скорость сети в строке состояния. Тот же ключ пишет плагин QuickStar из Good Lock, читает его SystemUI.
 * Без плагина One UI сбрасывает значение в 0 при загрузке, поэтому желаемое состояние храним сами и, как [Guard],
 * возвращаем его заданием по URI.
 */
object NetSpeed {
    private const val KEY = "quickstar_indicator_show_netspeed"

    /** Пока ключа нет (обновились с версии без него), берётся то, что сейчас в системе. */
    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.NET_SPEED, read(context) != 0)

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(Key.NET_SPEED, on).apply()
        if (on) {
            sync(context)
        } else {
            context.getSystemService(JobScheduler::class.java).cancel(JOB_NET_SPEED)
            write(context, 0)
        }
    }

    fun sync(context: Context) {
        if (!isOn(context)) return
        enforce(context)
        // Триггер по URI одноразовый, поэтому после каждого срабатывания ставится заново
        val job = contentTriggerJob(context, JOB_NET_SPEED, NetSpeedJobService::class.java, listOf(Settings.Secure.getUriFor(KEY)))
        context.getSystemService(JobScheduler::class.java).schedule(job)
        // Значение могли поменять, пока триггер не был зарегистрирован
        enforce(context)
    }

    private fun read(context: Context): Int = Settings.Secure.getInt(context.contentResolver, KEY, 0)

    private fun enforce(context: Context) {
        if (read(context) != 1) write(context, 1)
    }

    private fun write(context: Context, value: Int) {
        val written = SystemSettings.writeGuarded(KEY) { Settings.Secure.putInt(context.contentResolver, KEY, value) }
        if (written) Log.i(TAG, "$KEY -> $value")
    }
}

class NetSpeedJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        NetSpeed.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
