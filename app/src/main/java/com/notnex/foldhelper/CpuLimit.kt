package com.notnex.foldhelper

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Процессор до 70 % в энергосбережении без перехода на 60 Гц. В настройках One UI 9 переключатель «Ограничение частоты
 * ЦП до 70%» включает и «Плавность движений: Стандартная»; закрытая настройка restricted_device_performance со значением
 * «1,0» даёт только ограничение процессора (проверено на Fold7: предел больших ядер 3,51 → 3,28 ГГц, экран 10–120 Гц).
 * One UI может переписать значение при смене настроек энергосбережения, поэтому, как [Guard], держим его заданием по URI.
 */
object CpuLimit {
    private const val KEY = "restricted_device_performance"
    private const val ON_VALUE = "1,0"

    /** Значение по умолчанию, если прежнее не сохранилось: так было на Fold7 с выключенным ограничением. */
    private const val OFF_DEFAULT = "0,1"

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.CPU_LIMIT, false)

    fun set(context: Context, on: Boolean) {
        val prefs = prefs(context)
        if (on) {
            // Прежнее значение — чтобы вернуть его при выключении
            val current = read(context)
            if (current != null && current != ON_VALUE) prefs.edit().putString(Key.CPU_LIMIT_PREVIOUS, current).apply()
            prefs.edit().putBoolean(Key.CPU_LIMIT, true).apply()
            sync(context)
        } else {
            prefs.edit().putBoolean(Key.CPU_LIMIT, false).apply()
            context.getSystemService(JobScheduler::class.java).cancel(JOB_CPU_LIMIT)
            write(context, prefs.getString(Key.CPU_LIMIT_PREVIOUS, null) ?: OFF_DEFAULT)
        }
    }

    fun sync(context: Context) {
        if (!isOn(context)) return
        enforce(context)
        // Триггер по URI одноразовый, поэтому после каждого срабатывания ставится заново
        val job = contentTriggerJob(context, JOB_CPU_LIMIT, CpuLimitJobService::class.java, listOf(Settings.Global.getUriFor(KEY)))
        context.getSystemService(JobScheduler::class.java).schedule(job)
        // Значение могли поменять, пока триггер не был зарегистрирован
        enforce(context)
    }

    private fun read(context: Context): String? = Settings.Global.getString(context.contentResolver, KEY)

    private fun enforce(context: Context) {
        if (read(context) != ON_VALUE) write(context, ON_VALUE)
    }

    private fun write(context: Context, value: String) {
        val written = SystemSettings.writeGuarded(KEY) { Settings.Global.putString(context.contentResolver, KEY, value) }
        if (written) Log.i(TAG, "$KEY -> $value")
    }
}

class CpuLimitJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        CpuLimit.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
