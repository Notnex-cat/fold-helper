package com.notnex.foldhelper

import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log

/** Жест «назад» слева: держит чувствительность 0, пока включено. */
object Guard {
    private const val LEFT = "back_gesture_inset_scale_left"
    private const val RIGHT = "back_gesture_inset_scale_right"

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.BLOCK_LEFT, true)

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(Key.BLOCK_LEFT, on).apply()
        if (on) {
            sync(context)
        } else {
            context.getSystemService(JobScheduler::class.java).cancel(JOB_GUARD)
            // Система хранит чувствительность отдельно для каждого экрана; берём ту, что сейчас справа
            val resolver = context.contentResolver
            write(context, Settings.Secure.getFloat(resolver, RIGHT, 1f))
        }
        TileService.requestListeningState(context, ComponentName(context, GuardTileService::class.java))
    }

    fun sync(context: Context) {
        if (!isOn(context)) return
        enforce(context)
        // Триггер по URI одноразовый, поэтому после каждого срабатывания ставится заново
        schedule(context)
        // Значение могли поменять, пока триггер не был зарегистрирован
        enforce(context)
    }

    private fun schedule(context: Context) {
        val job = contentTriggerJob(context, JOB_GUARD, GuardJobService::class.java, listOf(Settings.Secure.getUriFor(LEFT)))
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    private fun enforce(context: Context) {
        if (Settings.Secure.getFloat(context.contentResolver, LEFT, 1f) != 0f) write(context, 0f)
    }

    private fun write(context: Context, value: Float) {
        val written = SystemSettings.writeGuarded(LEFT) { Settings.Secure.putFloat(context.contentResolver, LEFT, value) }
        if (written) Log.i(TAG, "$LEFT -> $value")
    }
}
