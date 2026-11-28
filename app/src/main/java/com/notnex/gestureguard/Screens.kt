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

/** Свои DPI и яркость для внешнего и внутреннего экрана. */
object Screens {
    const val OUTER = "outer"
    const val INNER = "inner"

    fun dpiKey(screen: String) = "dpi_$screen"
    fun seenDpiKey(screen: String) = "seen_dpi_$screen"
    fun seenBrightnessKey(screen: String) = "seen_brightness_$screen"

    /** Последний замеченный DPI экрана: подставляется в поле, пока этот экран выключен. */
    fun remember(context: Context, screen: String) {
        try {
            prefs(context).edit().putInt(seenDpiKey(screen), Density.current()).apply()
        } catch (e: Exception) {
            Log.e(TAG, "density read failed", e)
        }
    }
    fun brightnessKey(screen: String) = "brightness_$screen"

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.SCREENS, false)

    // Внутренний экран Fold почти квадратный: короткая сторона 1968 px против 1080 px у внешнего
    fun current(context: Context): String {
        val mode = mode(context)
        return if (minOf(mode.physicalWidth, mode.physicalHeight) >= 1500) INNER else OUTER
    }

    fun mode(context: Context): Display.Mode =
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode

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
        if (!isOn(context)) return
        val prefs = prefs(context)
        val screen = current(context)
        val previous = prefs.getString(Key.LAST_SCREEN, null)
        if (!force && previous == screen) return
        // Яркость у телефона одна на оба экрана: пока не применили свою, это ещё яркость прежнего экрана
        if (!force && previous != null) captureBrightness(context, previous)
        prefs.edit().putString(Key.LAST_SCREEN, screen).apply()
        remember(context, screen)

        val dpi = prefs.getInt(dpiKey(screen), 0)
        if (dpi > 0) setDensity(dpi)
        val brightness = prefs.getInt(brightnessKey(screen), 0)
        if (brightness > 0 && Settings.System.canWrite(context)) {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, brightness)
        }
        Log.i(TAG, "screen $screen: dpi=$dpi brightness=$brightness")
    }

    /** При открытии приложения: яркость, выставленная из шторки, становится яркостью этого экрана. */
    fun captureCurrent(context: Context) {
        val screen = current(context)
        if (prefs(context).getString(Key.LAST_SCREEN, null) == screen) captureBrightness(context, screen)
    }

    /** Запоминает текущую яркость для экрана, если у него включена «Своя яркость» и автояркость выключена. */
    private fun captureBrightness(context: Context, screen: String) {
        val prefs = prefs(context)
        if (!isOn(context) || prefs.getInt(brightnessKey(screen), 0) <= 0) return
        val resolver = context.contentResolver
        val auto = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        if (auto) return
        val brightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 0).coerceIn(1, 255)
        if (prefs.getInt(brightnessKey(screen), 0) == brightness) return
        prefs.edit().putInt(brightnessKey(screen), brightness).apply()
        Log.i(TAG, "screen $screen: brightness taken from system = $brightness")
    }

    /** Повторная установка того же DPI перерисовала бы все приложения, поэтому сначала сравниваем. */
    fun setDensity(dpi: Int): Boolean = try {
        if (Density.current() != dpi) Density.set(dpi)
        true
    } catch (e: Exception) {
        Log.e(TAG, "density $dpi failed", e)
        false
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
