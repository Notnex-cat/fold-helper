package com.notnex.foldhelper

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
import kotlin.math.roundToInt

/** Свои DPI, яркость, автоповорот и пределы частоты обновления для внешнего и внутреннего экрана. */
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
    /** Автоповорот экрана: 1 — включён, 0 — выключен, ключа нет — не менять. */
    fun rotationKey(screen: String) = "rotation_$screen"
    /** Минимальная частота экрана в Гц; 0 или нет ключа — «Авто», системное значение не трогаем. */
    fun minRefreshKey(screen: String) = "min_hz_$screen"
    /** Максимальная частота экрана в Гц; 0 или нет ключа — «Авто». */
    fun maxRefreshKey(screen: String) = "max_hz_$screen"

    /** Границы частоты на ползунке в Гц; на позиции [REFRESH_AUTO_POSITION] стоит «Авто» (0 в prefs). */
    const val REFRESH_MIN_HZ = 10
    const val REFRESH_MAX_HZ = 120
    const val REFRESH_AUTO_POSITION = REFRESH_MIN_HZ - 1

    /** Целые частоты режимов активного экрана по возрастанию, без дублей. */
    fun supportedRates(context: Context): List<Int> {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val current = display.mode
        val modes = display.supportedModes.toList()
        // Режимы с другим разрешением на этом экране не включить, поэтому берём только с текущим
        val same = modes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
        return (same.ifEmpty { modes }).map { it.refreshRate.roundToInt() }.distinct().sorted()
    }

    /**
     * Какую частоту реально даст экран. Максимум округляется вниз до режима, минимум без максимума — вверх,
     * а если максимум ниже подобранного минимума, побеждает максимум. 0 — «Авто», подпись не нужна.
     */
    fun effectiveRate(rates: List<Int>, hz: Int, max: Boolean, otherHz: Int): Int {
        if (hz <= 0 || rates.isEmpty()) return 0
        val floor = { value: Int -> rates.lastOrNull { it <= value } ?: rates.first() }
        if (max) return floor(hz)
        val up = rates.firstOrNull { it >= hz } ?: rates.last()
        return if (otherHz > 0) minOf(up, floor(otherHz)) else up
    }

    private const val MIN_REFRESH_RATE = "min_refresh_rate"
    private const val PEAK_REFRESH_RATE = "peak_refresh_rate"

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
            releaseRefresh(context)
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
        if (!force && previous != null) {
            captureBrightness(context, previous)
            captureRotation(context, previous)
        }
        prefs.edit().putString(Key.LAST_SCREEN, screen).apply()
        remember(context, screen)

        val dpi = prefs.getInt(dpiKey(screen), 0)
        if (dpi > 0) setDensity(dpi)
        val brightness = prefs.getInt(brightnessKey(screen), 0)
        if (brightness > 0 && Settings.System.canWrite(context)) {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, brightness)
        }
        if (prefs.contains(rotationKey(screen)) && Settings.System.canWrite(context)) {
            Settings.System.putInt(
                context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, prefs.getInt(rotationKey(screen), 0),
            )
        }
        applyRefresh(context, screen)
        Log.i(TAG, "screen $screen: dpi=$dpi brightness=$brightness")
    }

    /** Пределы частоты: ставим только выбранные у этого экрана, а «Авто» снимаем, только если значение поставили сами. */
    private fun applyRefresh(context: Context, screen: String) {
        val prefs = prefs(context)
        var min = prefs.getInt(minRefreshKey(screen), 0)
        val max = prefs.getInt(maxRefreshKey(screen), 0)
        // Один максимум ниже второго режима система поднимает до него (10 даёт 24 Гц); настоящий минимум — только с минимумом
        val rates = supportedRates(context)
        if (min <= 0 && max > 0 && rates.size >= 2 && max < rates[1]) min = rates[0]
        setRate(context, MIN_REFRESH_RATE, Key.REFRESH_FORCED, min)
        setRate(context, PEAK_REFRESH_RATE, Key.REFRESH_MAX_FORCED, max)
    }

    private fun setRate(context: Context, systemKey: String, flag: String, hz: Int) {
        val prefs = prefs(context)
        if (hz <= 0) {
            releaseRate(context, systemKey, flag)
        } else if (SystemSettings.putString(context, systemKey, "$hz.0")) {
            prefs.edit().putBoolean(flag, true).apply()
        }
    }

    /** Возвращает «0», если значение поставило приложение; чужое (например, из adb) не трогает. */
    private fun releaseRate(context: Context, systemKey: String, flag: String) {
        val prefs = prefs(context)
        if (!prefs.getBoolean(flag, false)) return
        if (SystemSettings.putString(context, systemKey, "0")) prefs.edit().remove(flag).apply()
    }

    /** Выключение всей функции: снять пределы частоты, которые ставило приложение. */
    private fun releaseRefresh(context: Context) {
        releaseRate(context, MIN_REFRESH_RATE, Key.REFRESH_FORCED)
        releaseRate(context, PEAK_REFRESH_RATE, Key.REFRESH_MAX_FORCED)
    }

    /** При открытии приложения: яркость, выставленная из шторки, становится яркостью этого экрана. */
    fun captureCurrent(context: Context) {
        val screen = current(context)
        if (prefs(context).getString(Key.LAST_SCREEN, null) == screen) {
            captureBrightness(context, screen)
            captureRotation(context, screen)
        }
    }

    /** Запоминает автоповорот, переключённый из шторки, если для экрана выбрано «Вкл» или «Выкл». */
    private fun captureRotation(context: Context, screen: String) {
        val prefs = prefs(context)
        if (!isOn(context) || !prefs.contains(rotationKey(screen))) return
        val rotation = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            .coerceIn(0, 1)
        if (prefs.getInt(rotationKey(screen), -1) == rotation) return
        prefs.edit().putInt(rotationKey(screen), rotation).apply()
        Log.i(TAG, "screen $screen: auto-rotate taken from system = $rotation")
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
