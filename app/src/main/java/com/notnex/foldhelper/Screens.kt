package com.notnex.foldhelper

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/** Свои DPI, размер шрифта, яркость, автоповорот и пределы частоты обновления для внешнего и внутреннего экрана. */
object Screens {
    const val OUTER = "outer"
    const val INNER = "inner"

    fun dpiKey(screen: String) = "dpi_$screen"
    fun seenDpiKey(screen: String) = "seen_dpi_$screen"
    fun seenBrightnessKey(screen: String) = "seen_brightness_$screen"

    /** Последний замеченный DPI экрана: подставляется в поле, пока этот экран выключен. */
    fun noteDpi(context: Context, screen: String) {
        // Пока плотность «встряхнута», текущее значение временное: за настоящее его запоминать нельзя
        if (kicking) return
        try {
            prefs(context).edit().putInt(seenDpiKey(screen), Density.current()).apply()
        } catch (e: Exception) {
            Log.e(TAG, "density read failed", e)
        }
    }
    fun brightnessKey(screen: String) = "brightness_$screen"
    /** Масштаб шрифта экрана (float); ключа нет — «Не менять». */
    fun fontKey(screen: String) = "font_$screen"

    /** Масштабы на ползунке; на позиции 0 стоит «Не менять». */
    val FONT_SCALES = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.3f, 1.5f, 1.7f, 2.0f)

    /** Системный масштаб шрифта: он один на оба экрана. */
    fun systemFontScale(context: Context): Float =
        Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, 1f)

    /** Автоповорот экрана: 1 — включён, 0 — выключен, ключа нет — не менять. */
    fun rotationKey(screen: String) = "rotation_$screen"
    /** Минимальная частота экрана в Гц; 0 или нет ключа — «Авто», системное значение не трогаем. */
    fun minRefreshKey(screen: String) = "min_hz_$screen"
    /** Максимальная частота экрана в Гц; 0 или нет ключа — «Авто». */
    fun maxRefreshKey(screen: String) = "max_hz_$screen"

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

    /** Значение, которого нет среди режимов (например, из прошлой сборки), считается ближайшим режимом снизу; 0 — «Авто». */
    fun snapRate(rates: List<Int>, hz: Int): Int {
        if (hz <= 0 || rates.isEmpty()) return 0
        return rates.lastOrNull { it <= hz } ?: rates.first()
    }

    private const val FONT_EPSILON = 0.001f
    /** Сколько после применения экрана возвращаем свой автоповорот, если система его перезаписала. */
    private const val ROTATION_GUARD_MS = 5000L
    /** Через сколько после применения экрана перепроверяем автоповорот; каждое значение должно быть меньше ROTATION_GUARD_MS. */
    private val ROTATION_RECHECK_MS = longArrayOf(1000L, 3000L)
    private const val MIN_REFRESH_RATE = "min_refresh_rate"
    private const val PEAK_REFRESH_RATE = "peak_refresh_rate"

    fun isOn(context: Context): Boolean = prefs(context).getBoolean(Key.SCREENS, false)

    // Внутренний экран Fold почти квадратный: короткая сторона 1968 px против 1080 px у внешнего
    const val INNER_SHORT_SIDE_PX = 1968
    const val OUTER_SHORT_SIDE_PX = 1080
    private const val INNER_MIN_SHORT_SIDE_PX = 1500

    fun current(context: Context): String {
        val mode = mode(context)
        return if (minOf(mode.physicalWidth, mode.physicalHeight) >= INNER_MIN_SHORT_SIDE_PX) INNER else OUTER
    }

    fun mode(context: Context): Display.Mode =
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode

    fun sync(context: Context, fromJob: Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!isOn(context)) {
            scheduler.cancel(JOB_SCREEN)
            releaseRefresh(context)
            return
        }
        apply(context, force = false)
        schedule(context, fromJob)
        apply(context, force = false)
    }

    /** Без force значения пишутся только при смене экрана: ручные изменения между сменами остаются. */
    fun apply(context: Context, force: Boolean) {
        if (!isOn(context)) return
        val prefs = prefs(context)
        val screen = current(context)
        val previous = prefs.getString(Key.LAST_SCREEN, null)
        if (!force && previous == screen) {
            reassertRotation(context, screen)
            Log.d(TAG, "screen $screen: unchanged")
            // Встряска плотности могла оборваться вместе с процессом: доделываем её
            val pendingAt = prefs.getLong(Key.LAST_APPLY_AT, -1L)
            if (prefs.getInt(Key.PENDING_DPI, 0) > 0) {
                val wait = (KICK_DELAY_MS - (SystemClock.elapsedRealtime() - pendingAt)).coerceIn(0L, KICK_DELAY_MS)
                val app = context.applicationContext
                Handler(Looper.getMainLooper()).postDelayed({ restorePendingDpi(app, screen) }, wait)
            }
            return
        }
        // Яркость у телефона одна на оба экрана: пока не применили свою, это ещё яркость прежнего экрана
        if (!force && previous != null) {
            captureBrightness(context, previous)
            captureFont(context, previous)
        }
        noteDpi(context, screen)

        val dpi = prefs.getInt(dpiKey(screen), 0)
        val brightness = prefs.getInt(brightnessKey(screen), 0)
        if (brightness > 0 && Settings.System.canWrite(context)) {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, brightness)
        }
        // Повторная запись того же масштаба перерисовала бы все приложения, поэтому сначала сравниваем
        if (prefs.contains(fontKey(screen)) && Settings.System.canWrite(context)) {
            val font = prefs.getFloat(fontKey(screen), 1f)
            if (abs(systemFontScale(context) - font) > FONT_EPSILON) {
                Settings.System.putFloat(context.contentResolver, Settings.System.FONT_SCALE, font)
            }
        }
        var rotationWritten = false
        if (prefs.contains(rotationKey(screen)) && Settings.System.canWrite(context)) {
            Settings.System.putInt(
                context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, prefs.getInt(rotationKey(screen), 0),
            )
            rotationWritten = true
        }
        applyRefresh(context, screen)
        // Метку пишем до плотности и синхронно: смена плотности убивает процесс (targetSdk < 24, kill all background
        // except), и после неё записать уже ничего не успеем. Незавершённую встряску доделывает PENDING_DPI
        prefs.edit().putString(Key.LAST_SCREEN, screen).putLong(Key.LAST_APPLY_AT, SystemClock.elapsedRealtime()).commit()
        Log.i(TAG, "screen $screen: dpi=$dpi brightness=$brightness")
        if (!force && rotationWritten) scheduleRotationRecheck(context, screen)
        // Плотность последним шагом: сразу после неё процесс может умереть
        if (dpi > 0) {
            if (!force && previous != null && densityIs(dpi)) kickDensity(context, screen, dpi) else setDensity(dpi)
        }
    }

    /**
     * Samsung при смене экрана пишет автоповорот дважды подряд (за ~5 мс), и вторая запись приходит раньше, чем
     * задание перепланируется: триггер её не видит, и в системе остаётся значение Samsung. Поэтому проверяем сами
     * через паузу. LAST_APPLY_AT к этому времени уже записан, а 3 с укладываются в ROTATION_GUARD_MS.
     */
    private fun scheduleRotationRecheck(context: Context, screen: String) {
        val app = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        for (delay in ROTATION_RECHECK_MS) {
            handler.postDelayed({
                try {
                    // Экран успели сменить ещё раз: автоповорот вернёт apply нового экрана
                    if (current(app) == screen) reassertRotation(app, screen)
                } catch (e: Exception) {
                    Log.e(TAG, "rotation recheck failed", e)
                }
            }, delay)
        }
    }

    /**
     * Samsung хранит автоповорот отдельно для каждого экрана и восстанавливает свой уже после нас, перетирая записанное в apply.
     * Поэтому сразу после применения экрана возвращаем своё значение; позже ручные переключения из шторки не трогаем.
     */
    private fun reassertRotation(context: Context, screen: String) {
        val prefs = prefs(context)
        val appliedAt = prefs.getLong(Key.LAST_APPLY_AT, -1L)
        val elapsed = SystemClock.elapsedRealtime() - appliedAt
        // Ключа нет или время «из будущего» (после перезагрузки): окно защиты не действует
        if (appliedAt < 0 || elapsed < 0 || elapsed >= ROTATION_GUARD_MS) return
        if (!prefs.contains(rotationKey(screen)) || !Settings.System.canWrite(context)) return
        val value = prefs.getInt(rotationKey(screen), 0)
        val resolver = context.contentResolver
        if (Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, -1) == value) return
        Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, value)
        Log.i(TAG, "screen $screen: rotation restored $value")
    }

    /** Пределы частоты: ставим только выбранные у этого экрана, а «Авто» снимаем, только если значение поставили сами. */
    private fun applyRefresh(context: Context, screen: String) {
        val prefs = prefs(context)
        val rates = supportedRates(context)
        var min = snapRate(rates, prefs.getInt(minRefreshKey(screen), 0))
        val max = snapRate(rates, prefs.getInt(maxRefreshKey(screen), 0))
        // Один максимум ниже второго режима система поднимает до него (10 даёт 24 Гц); настоящий минимум — только с минимумом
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
            captureFont(context, screen)
        }
    }

    /** Запоминает масштаб шрифта, изменённый в настройках телефона, если для экрана он задан. */
    private fun captureFont(context: Context, screen: String) {
        val prefs = prefs(context)
        if (!isOn(context) || !prefs.contains(fontKey(screen))) return
        val font = systemFontScale(context)
        if (abs(prefs.getFloat(fontKey(screen), 1f) - font) <= FONT_EPSILON) return
        prefs.edit().putFloat(fontKey(screen), font).apply()
        Log.i(TAG, "screen $screen: font scale taken from system = $font")
    }

    // Автоповорот из системы не запоминаем: его переключает и сама система (пакет android при складывании),
    // и такое включение тихо становилось настройкой экрана. Меняется только в приложении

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

    private fun densityIs(dpi: Int): Boolean = try {
        Density.current() == dpi
    } catch (e: Exception) {
        Log.e(TAG, "density read failed", e)
        false
    }

    /** Идёт «встряска» плотности: Density.current() сейчас временный, noteDpi его не запоминает. */
    @Volatile
    private var kicking = false

    // 300 мс иногда не хватало: встряска идёт посреди перестройки экрана после сгиба, и шторка/лаунчер её пропускали
    private const val KICK_DELAY_MS = 1000L
    private const val KICK_MAX_DPI = 640

    /**
     * При складывании Samsung сам возвращает экрану его плотность, поэтому setDensity ничего не пишет,
     * но шторка остаётся в масштабе другого экрана. Помогает только смена значения: ставим dpi±1 и через
     * паузу возвращаем dpi (без sleep: вызов идёт с главного потока).
     */
    private fun kickDensity(context: Context, screen: String, dpi: Int) {
        val temporary = if (dpi >= KICK_MAX_DPI) dpi - 1 else dpi + 1
        kicking = true
        // Запоминаем целевую плотность до временной: если процесс убьют, её вернёт restorePendingDpi
        prefs(context).edit().putInt(Key.PENDING_DPI, dpi).commit()
        Log.i(TAG, "screen $screen: density kick $dpi")
        try {
            Density.set(temporary)
        } catch (e: Exception) {
            prefs(context).edit().remove(Key.PENDING_DPI).commit()
            kicking = false
            Log.e(TAG, "density $temporary failed", e)
            return
        }
        val appContext = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ restorePendingDpi(appContext, screen) }, KICK_DELAY_MS)
    }

    /** Доделывает встряску плотности: процесс мог быть убит сразу после временного значения. */
    private fun restorePendingDpi(context: Context, screen: String) {
        val prefs = prefs(context)
        val target = prefs.getInt(Key.PENDING_DPI, 0)
        if (target <= 0) return
        prefs.edit().remove(Key.PENDING_DPI).commit()
        try {
            // Экран успели сменить ещё раз: плотность вернёт apply нового экрана
            if (current(context) == screen && !densityIs(target)) {
                // Лог до записи: после неё процесс может умереть
                Log.i(TAG, "screen $screen: density restored $target")
                Density.set(target)
            }
        } catch (e: Exception) {
            Log.e(TAG, "density $target failed", e)
        } finally {
            kicking = false
        }
    }

    // Эти настройки система переписывает при смене экрана (проверено на SM-F966B)
    private fun schedule(context: Context, fromJob: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        // Повторная постановка заменяет ждущее задание и теряет уже сработавший триггер (экран не применится).
        // Из самого задания перепланируем всегда: во время onStartJob оно ещё числится pending.
        if (!fromJob && scheduler.getPendingJob(JOB_SCREEN) != null) return
        val uris = listOf(
            Settings.Global.getUriFor("sem_task_bar_available"),
            Settings.Secure.getUriFor("bottom_gesture_inset_scale"),
            Settings.Secure.getUriFor("back_gesture_inset_scale_right"),
            Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
            // WM пишет его при каждой нашей записи плотности; после убийства процесса задание перезапустит нас,
            // и restorePendingDpi доделает встряску
            Settings.Secure.getUriFor("display_density_forced"),
        )
        val job = contentTriggerJob(context, JOB_SCREEN, ScreenJobService::class.java, uris)
        scheduler.schedule(job)
    }
}

class ScreenJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Screens.sync(this, fromJob = true)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
