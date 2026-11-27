package com.notnex.gestureguard

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.util.Log
import android.view.Display

/** Свой размер шрифта и яркость для внешнего и внутреннего экрана. */
object Screens {
    const val OUTER = "outer"
    const val INNER = "inner"

    fun fontKey(screen: String) = "font_$screen"
    fun brightnessKey(screen: String) = "brightness_$screen"

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.SCREENS, false)

    // Внутренний экран Fold почти квадратный: короткая сторона 1968 px против 1080 px у внешнего
    fun current(context: Context): String {
        val mode = context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY).mode
        return if (minOf(mode.physicalWidth, mode.physicalHeight) >= 1500) INNER else OUTER
    }

    fun sync(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!isOn(context)) {
            scheduler.cancel(JOB_SCREEN)
            return
        }
        apply(context, force = false)
        schedule(context)
        apply(context, force = false)
    }

    /** Без force значения пишутся только при смене экрана: ручные изменения между сменами остаются. */
    fun apply(context: Context, force: Boolean) {
        if (!isOn(context) || !Settings.System.canWrite(context)) return
        val prefs = prefs(context)
        val screen = current(context)
        if (!force && prefs.getString(Key.LAST_SCREEN, null) == screen) return
        prefs.edit().putString(Key.LAST_SCREEN, screen).apply()

        val resolver = context.contentResolver
        val font = prefs.getFloat(fontKey(screen), 0f)
        if (font > 0f && Settings.System.getFloat(resolver, Settings.System.FONT_SCALE, 1f) != font) {
            Settings.System.putFloat(resolver, Settings.System.FONT_SCALE, font)
        }
        val brightness = prefs.getInt(brightnessKey(screen), 0)
        if (brightness > 0) {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, brightness)
        }
        Log.i(TAG, "screen $screen: font=$font brightness=$brightness")
    }

    // Эти настройки система переписывает при смене экрана (проверено на SM-F966B)
    private fun schedule(context: Context) {
        val uris = listOf(
            Settings.Global.getUriFor("sem_task_bar_available"),
            Settings.Secure.getUriFor("bottom_gesture_inset_scale"),
            Settings.Secure.getUriFor("back_gesture_inset_scale_right"),
        )
        val job = JobInfo.Builder(JOB_SCREEN, ComponentName(context, ScreenJobService::class.java))
            .apply { uris.forEach { addTriggerContentUri(JobInfo.TriggerContentUri(it, 0)) } }
            .setTriggerContentUpdateDelay(0)
            .setTriggerContentMaxDelay(0)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }
}

class ScreenJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Screens.sync(this)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
