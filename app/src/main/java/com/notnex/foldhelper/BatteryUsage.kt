package com.notnex.foldhelper

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException

/** Расход одного приложения: все системные UID сведены в одну строку «Система Android». */
class AppUsage(
    /** Ключ строки: UID или «system». */
    val key: String,
    val label: String,
    /** Пакет, по которому берётся значок; у системной строки — «android». */
    val iconPackage: String,
    val system: Boolean,
    /** Расход при включённом экране и при выключенном (сон), мА·ч, от аккумулятора. */
    val onMah: Double,
    val offMah: Double,
    /** Расход в фоне (фоновые процессы, службы, кеш), мА·ч. */
    val backgroundMah: Double,
    /** Оценка: расход при включённом экране по внутреннему и внешнему экрану. */
    val innerMah: Double,
    val coverMah: Double,
    /** Время на переднем плане на каждом экране; 0 без доступа к статистике использования. */
    val innerForegroundMs: Long,
    val coverForegroundMs: Long,
    /** Время в процессах на переднем плане и в фоне по данным системы, сумма по UID группы. */
    val foregroundMs: Long,
    val backgroundMs: Long,
    /** Расход по компонентам (процессор, радио, GPS…), по убыванию мА·ч. */
    val components: List<ComponentUsage>,
) {
    val totalMah: Double get() = onMah + offMah

    /**
     * Время на экране: по журналу UsageStats (внутренний + внешний), если он есть. Время процесса в состоянии
     * FOREGROUND у batterystats с ним не сходится (бывает 0 при десятках минут на экране), поэтому оно — только запасное.
     */
    val screenMs: Long get() = (innerForegroundMs + coverForegroundMs).takeIf { it > 0 } ?: foregroundMs

    /** Всё время использования: на экране и в фоне. */
    val usedMs: Long get() = screenMs + backgroundMs
}

/** Расход одного компонента [id] у приложения: [mah] и время работы [durationMs] (0, если система его не ведёт). */
class ComponentUsage(val id: Int, val label: String, val mah: Double, val durationMs: Long)

/** Сколько времени с последней зарядки экран был внутренним, внешним и выключенным. */
class ScreenTimes(val innerMs: Long, val coverMs: Long, val offMs: Long)

class BatteryUsage(
    val startMs: Long,
    val nowMs: Long,
    val dischargePercent: Int,
    /** Расход по данным системы; больше суммы строк ниже на то, чего система не относит ни к кому. */
    val usedMah: Double,
    val capacityMah: Double,
    /** По устройству целиком: при включённом экране и в сне. Сумма — знаменатель для долей приложений. */
    val screenOnMah: Double,
    val screenOffMah: Double,
    /** null — нет доступа к статистике использования, разделения по экранам нет. */
    val screens: ScreenTimes?,
    /** Оценка: [screenOnMah] по внутреннему и внешнему экрану; имеют смысл только при [screens]. */
    val innerMah: Double,
    val coverMah: Double,
    val apps: List<AppUsage>,
    /** Оценка системы: сколько осталось до разрядки и до полной зарядки, мс; -1 — оценки нет. */
    val timeRemainingMs: Long = -1L,
    val chargeRemainingMs: Long = -1L,
) {
    val deviceMah: Double get() = screenOnMah + screenOffMah
}

/** [usage] null — прочитать не удалось, причина в [reason]. [usageAccess] — выдан ли доступ к данным об использовании. */
class BatteryUsageResult(val usage: BatteryUsage?, val reason: String?, val usageAccess: Boolean)

/**
 * Расход батареи с последней зарядки по приложениям и экранам Fold.
 *
 * Мощность: скрытый BatteryStatsManager.getBatteryUsageStats(BatteryUsageStatsQuery), всё через рефлексию
 * (в SDK этих классов нет, члены в чёрном списке, исключение для android.os даёт HiddenApiBypass).
 * Время на экранах: UsageStatsManager.queryEvents. Всё, что касается скрытого API, живёт здесь.
 */
object BatteryUsageReader {
    // Значения констант BatteryConsumer, сверены на Android 17 (API 37) чтением framework.jar с телефона
    private const val COMPONENT_ANY = -1
    private const val PROCESS_ANY = -1
    private val BACKGROUND_STATES = intArrayOf(2, 3, 4) // BACKGROUND, FOREGROUND_SERVICE, CACHED
    private const val SCREEN_ANY = 0
    private const val SCREEN_ON = 1
    private const val SCREEN_OTHER = 2 // выключен или doze
    private const val POWER_BATTERY = 1
    private const val SCOPE_DEVICE = 0

    /** smallestScreenWidthDp от этого значения — внутренний экран (внутренний 759, внешний 346). */
    private const val INNER_MIN_SW_DP = 600

    /** События читаются с запасом до начала периода: так известно, какой экран и какие окна были открыты в его начале. */
    private const val LOOKBACK_MS = 12 * 3_600_000L

    /** Приложения, что съели меньше, в списке не нужны и не сохраняются. */
    const val MIN_MAH = 1.0

    /** UID, что съели меньше, не читаются вовсе (тысячи нулевых строк). */
    private const val MIN_UID_MAH = 0.005

    /** UID до этого значения (внутри пользователя) — система, а не установленное приложение. */
    private const val FIRST_APP_UID = 10000
    private const val PER_USER_RANGE = 100000

    /** Компоненты, что съели меньше и работали меньше, в деталях приложения не нужны. */
    private const val MIN_COMPONENT_MAH = 0.05
    private const val MIN_COMPONENT_MS = 60_000L

    private const val SYSTEM_KEY = "system"

    /** Имя константы BatteryConsumer.POWER_COMPONENT_<имя> и строка названия. */
    private val COMPONENT_NAMES = mapOf(
        "CPU" to R.string.battery_component_cpu,
        "SCREEN" to R.string.battery_component_screen,
        "WIFI" to R.string.battery_component_wifi,
        "MOBILE_RADIO" to R.string.battery_component_mobile_radio,
        "GNSS" to R.string.battery_component_gnss,
        "WAKELOCK" to R.string.battery_component_wakelock,
        "BLUETOOTH" to R.string.battery_component_bluetooth,
        "CAMERA" to R.string.battery_component_camera,
        "AUDIO" to R.string.battery_component_audio,
        "VIDEO" to R.string.battery_component_video,
        "SENSORS" to R.string.battery_component_sensors,
        "FLASHLIGHT" to R.string.battery_component_flashlight,
        "MEMORY" to R.string.battery_component_memory,
        "PHONE" to R.string.battery_component_phone,
        "IDLE" to R.string.battery_component_idle,
        "SYSTEM_SERVICES" to R.string.battery_component_system_services,
        "AMBIENT_DISPLAY" to R.string.battery_component_ambient_display,
    )

    /** UsageEvents.Event.ACTIVITY_DESTROYED: в SDK скрыт. */
    private const val ACTIVITY_DESTROYED = 24

    /** Выдан ли доступ к данным об использовании (без него время на экранах узнать нельзя). */
    fun hasUsageAccess(context: Context): Boolean {
        val mode = context.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    /**
     * Расход с последней зарядки или, если заданы [from] и [to] (стенное время, мс), за отрезок:
     * система считает его по монотонному времени, которое берётся из [BatteryHistoryStore.mono].
     * Отрезок вне текущего цикла заряда система отдаёт пустым.
     */
    suspend fun load(context: Context, from: Long? = null, to: Long? = null): BatteryUsageResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val access = hasUsageAccess(app)
        if (app.checkSelfPermission(Manifest.permission.BATTERY_STATS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext BatteryUsageResult(
                null, app.getString(R.string.battery_usage_no_permission, app.packageName), access,
            )
        }
        var range: LongArray? = null
        if (from != null && to != null) {
            val monoFrom = BatteryHistoryStore.mono(app, from)
            val monoTo = BatteryHistoryStore.mono(app, to)
            if (monoFrom == null || monoTo == null) {
                return@withContext BatteryUsageResult(
                    null, app.getString(R.string.battery_usage_no_anchor), access,
                )
            }
            range = longArrayOf(monoFrom, monoTo)
        }
        val power = try {
            readPower(app, range)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val cause = (e as? InvocationTargetException)?.cause ?: e
            Log.e(TAG, "battery usage: stats unreadable", cause)
            return@withContext BatteryUsageResult(
                null, app.getString(R.string.battery_usage_error, cause.message ?: cause.javaClass.simpleName), access,
            )
        }
        val now = to ?: System.currentTimeMillis()
        val timeline = if (access) {
            try {
                readTimeline(app, from ?: power.startMs, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "battery usage: usage events unreadable", e)
                null
            }
        } else {
            null
        }
        try {
            BatteryUsageResult(assemble(app, power, timeline, now), null, access)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "battery usage: assemble failed", e)
            BatteryUsageResult(null, app.getString(R.string.battery_usage_error, e.message ?: e.javaClass.simpleName), access)
        }
    }

    // --- Мощность ---

    /** [components]: id компонента → (мА·ч, длительность мс). */
    private class UidPower(
        val uid: Int,
        val on: Double,
        val off: Double,
        val background: Double,
        val foregroundMs: Long,
        val backgroundMs: Long,
        val components: Map<Int, DoubleArray>,
    )

    private class Power(
        val startMs: Long,
        val percent: Int,
        val usedMah: Double,
        val capacityMah: Double,
        val deviceOn: Double,
        val deviceOff: Double,
        val uids: List<UidPower>,
        val timeRemainingMs: Long,
        val chargeRemainingMs: Long,
        /** id компонента → название: строка ресурса или имя из системы, если компонент незнакомый. */
        val componentLabels: (Int) -> String?,
    )

    /**
     * Запрос с данными по состоянию экрана, питания и процессов. Мощность при включённом и выключенном экране
     * считается суммой по компонентам: общий запрос ANY с состоянием экрана не включает сам экран (у UID теряется
     * вся подсветка), а у устройства в целом отдаёт 0.
     */
    private fun readPower(context: Context, monoRange: LongArray?): Power {
        HiddenApiBypass.addHiddenApiExemptions("Landroid/os/")
        val int = Int::class.javaPrimitiveType!!
        val consumerClass = Class.forName("android.os.BatteryConsumer")
        val dimensionsClass = Class.forName("android.os.BatteryConsumer\$Dimensions")
        val queryClass = Class.forName("android.os.BatteryUsageStatsQuery")
        val builderClass = Class.forName("android.os.BatteryUsageStatsQuery\$Builder")
        val statsClass = Class.forName("android.os.BatteryUsageStats")
        val managerClass = Class.forName("android.os.BatteryStatsManager")
        val uidClass = Class.forName("android.os.UidBatteryConsumer")

        val dimensionsCtor = dimensionsClass.getConstructor(int, int, int, int)
        val powerWith = consumerClass.getMethod("getConsumedPower", dimensionsClass)
        val powerTotal = consumerClass.getMethod("getConsumedPower")
        val componentIds = consumerClass.getMethod("getPowerComponentIds")
        val uidOf = uidClass.getMethod("getUid")
        val durationOf = consumerClass.getMethod("getUsageDurationMillis", int)
        val timeInState = uidClass.getMethod("getTimeInProcessStateMs", int)
        // Значения состояний берутся у системы, а не зашиваются
        val stateForeground = uidClass.getField("STATE_FOREGROUND").getInt(null)
        val stateBackground = uidClass.getField("STATE_BACKGROUND").getInt(null)

        val dimensions = HashMap<Long, Any>()
        // Dimensions(компонент, состояние процесса, состояние экрана, состояние питания)
        fun power(consumer: Any, component: Int, process: Int, screen: Int): Double {
            val key = (component.toLong() shl 8) or ((process + 1) shl 4).toLong() or screen.toLong()
            val dimension = dimensions.getOrPut(key) { dimensionsCtor.newInstance(component, process, screen, POWER_BATTERY) }
            return powerWith.invoke(consumer, dimension) as Double
        }

        // Класс скрыт, поэтому службу берут по имени, а не по классу
        val manager = context.getSystemService("batterystats")
        check(managerClass.isInstance(manager)) { "BatteryStatsManager is missing" }
        val builder = builderClass.getConstructor().newInstance()
        for (name in listOf("includeScreenStateData", "includePowerStateData", "includeProcessStateData")) {
            builderClass.getMethod(name).invoke(builder)
        }
        // Свежие данные, а не снимок возрастом до пяти минут
        builderClass.getMethod("setMaxStatsAgeMs", Long::class.javaPrimitiveType).invoke(builder, 0L)
        if (monoRange != null) {
            val long = Long::class.javaPrimitiveType
            builderClass.getMethod("monotonicTimeRange", long, long).invoke(builder, monoRange[0], monoRange[1])
        }
        val query = builderClass.getMethod("build").invoke(builder)
        val stats = managerClass.getMethod("getBatteryUsageStats", queryClass).invoke(manager, query)
            ?: error("getBatteryUsageStats returned null")
        try {
            // мА·ч при экране ON, при экране OTHER и в фоне; screen=ANY у фоновых состояний процесса не теряет ничего:
            // экран как компонент в них не делится
            // details: заполняется расходом и временем по компонентам (у устройства в целом не нужно)
            fun split(consumer: Any, withBackground: Boolean, details: MutableMap<Int, DoubleArray>? = null): DoubleArray {
                val result = DoubleArray(3)
                for (component in componentIds.invoke(consumer) as IntArray) {
                    val on = power(consumer, component, PROCESS_ANY, SCREEN_ON)
                    val off = power(consumer, component, PROCESS_ANY, SCREEN_OTHER)
                    result[0] += on
                    result[1] += off
                    if (withBackground) for (state in BACKGROUND_STATES) result[2] += power(consumer, component, state, SCREEN_ANY)
                    if (details != null) details[component] = doubleArrayOf(on + off, (durationOf.invoke(consumer, component) as Long).toDouble())
                }
                return result
            }

            val device = split(statsClass.getMethod("getAggregateBatteryConsumer", int).invoke(stats, SCOPE_DEVICE)!!, false)
            val uids = (statsClass.getMethod("getUidBatteryConsumers").invoke(stats) as List<*>).mapNotNull { consumer ->
                checkNotNull(consumer)
                // Тысячи нулевых строк не читаем
                if ((powerTotal.invoke(consumer) as Double) < MIN_UID_MAH) return@mapNotNull null
                val details = HashMap<Int, DoubleArray>()
                val (on, off, background) = split(consumer, true, details)
                UidPower(
                    uidOf.invoke(consumer) as Int, on, off, background,
                    foregroundMs = timeInState.invoke(consumer, stateForeground) as Long,
                    backgroundMs = timeInState.invoke(consumer, stateBackground) as Long,
                    components = details,
                )
            }
            val labels = componentLabels(context, consumerClass)
            // Оценок может не быть в этой версии системы или у запроса за отрезок
            fun estimate(name: String): Long = try {
                statsClass.getMethod(name).invoke(stats) as Long
            } catch (e: NoSuchMethodException) {
                -1L
            }
            return Power(
                startMs = statsClass.getMethod("getStatsStartTimestamp").invoke(stats) as Long,
                percent = statsClass.getMethod("getDischargePercentage").invoke(stats) as Int,
                usedMah = statsClass.getMethod("getConsumedPower").invoke(stats) as Double,
                capacityMah = statsClass.getMethod("getBatteryCapacity").invoke(stats) as Double,
                deviceOn = device[0],
                deviceOff = device[1],
                uids = uids,
                timeRemainingMs = estimate("getBatteryTimeRemainingMs"),
                chargeRemainingMs = estimate("getChargeTimeRemainingMs"),
                componentLabels = labels,
            )
        } finally {
            statsClass.getMethod("close").invoke(stats)
        }
    }

    /** Названия компонентов: константы POWER_COMPONENT_* читаются рефлексией, незнакомый id называет сама система. */
    private fun componentLabels(context: Context, consumerClass: Class<*>): (Int) -> String? {
        val known = HashMap<Int, String>()
        for ((name, res) in COMPONENT_NAMES) {
            try {
                known[consumerClass.getField("POWER_COMPONENT_$name").getInt(null)] = context.getString(res)
            } catch (e: ReflectiveOperationException) {
                Log.w(TAG, "battery usage: no component $name")
            }
        }
        val toString = try {
            consumerClass.getMethod("powerComponentIdToString", Int::class.javaPrimitiveType)
        } catch (e: NoSuchMethodException) {
            null
        }
        return { id ->
            known[id] ?: try {
                toString?.invoke(null, id) as? String
            } catch (e: ReflectiveOperationException) {
                null
            }
        }
    }

    // --- Время на экранах ---

    private class Timeline(val innerMs: Long, val coverMs: Long, val offMs: Long, val foreground: Map<String, LongArray>)

    /**
     * Журнал событий превращается в отрезки «внутренний экран», «внешний экран», «выключен». Экран определяет
     * CONFIGURATION_CHANGE (smallestScreenWidthDp), включённость — SCREEN_INTERACTIVE и SCREEN_NON_INTERACTIVE; это два
     * независимых состояния, потому что смена конфигурации приходит и при погашенном экране. Передний план пакета —
     * время, пока открыта хотя бы одна его активность, считая по классам (в окнах рядом их может быть несколько).
     */
    private fun readTimeline(context: Context, start: Long, now: Long): Timeline {
        val from = start - LOOKBACK_MS
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(from, now)
        val event = UsageEvents.Event()

        var cursor = from
        var screenOn = false
        var inner = true
        val totals = LongArray(3) // внутренний, внешний, выключен
        val foreground = HashMap<String, LongArray>()
        val open = HashSet<String>()
        val openPerPackage = HashMap<String, Int>()

        // Время считается с начала периода; всё, что раньше, только выставляет состояние
        fun advance(to: Long) {
            val begin = maxOf(cursor, start)
            if (to > begin) {
                val duration = to - begin
                val screen = if (screenOn) (if (inner) 0 else 1) else 2
                totals[screen] += duration
                if (screenOn) {
                    for (pkg in openPerPackage.keys) foreground.getOrPut(pkg) { LongArray(2) }[screen] += duration
                }
            }
            if (to > cursor) cursor = to
        }

        fun close(key: String, pkg: String) {
            if (!open.remove(key)) return
            val left = (openPerPackage[pkg] ?: 1) - 1
            if (left <= 0) openPerPackage.remove(pkg) else openPerPackage[pkg] = left
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val time = event.timeStamp
            if (time < from || time > now) continue
            val pkg = event.packageName ?: ""
            val key = "$pkg/${event.className ?: ""}"
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    advance(time)
                    screenOn = true
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    advance(time)
                    screenOn = false
                    // С погасшим экраном переднего плана нет; при включении окна приходят заново
                    open.clear()
                    openPerPackage.clear()
                }
                UsageEvents.Event.CONFIGURATION_CHANGE -> {
                    advance(time)
                    val width = event.configuration?.smallestScreenWidthDp ?: 0
                    if (width > 0) inner = width >= INNER_MIN_SW_DP
                }
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    advance(time)
                    if (open.add(key)) openPerPackage.merge(pkg, 1, Int::plus)
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED, ACTIVITY_DESTROYED -> {
                    advance(time)
                    close(key, pkg)
                }
            }
        }
        advance(now)
        return Timeline(totals[0], totals[1], totals[2], foreground)
    }

    // --- Сборка ---

    private fun assemble(context: Context, power: Power, timeline: Timeline?, now: Long): BatteryUsage {
        val pm = context.packageManager
        // Доля внутреннего экрана в экранном времени; без данных всё считается внутренним
        val screenTotal = (timeline?.let { it.innerMs + it.coverMs } ?: 0L)
        val globalInner = if (screenTotal > 0) timeline!!.innerMs.toDouble() / screenTotal else 1.0

        class Group(val key: String, val system: Boolean) {
            val uids = ArrayList<Int>()
            var on = 0.0
            var off = 0.0
            var background = 0.0
            var foregroundMs = 0L
            var backgroundMs = 0L
            val components = HashMap<Int, DoubleArray>()
        }

        val groups = LinkedHashMap<String, Group>()
        for (uid in power.uids) {
            val system = uid.uid % PER_USER_RANGE < FIRST_APP_UID
            val key = if (system) SYSTEM_KEY else uid.uid.toString()
            val group = groups.getOrPut(key) { Group(key, system) }
            group.uids += uid.uid
            group.on += uid.on
            group.off += uid.off
            group.background += uid.background
            group.foregroundMs += uid.foregroundMs
            group.backgroundMs += uid.backgroundMs
            for ((id, value) in uid.components) {
                val sum = group.components.getOrPut(id) { DoubleArray(2) }
                sum[0] += value[0]
                sum[1] += value[1]
            }
        }

        var appsOn = 0.0
        var innerTotal = 0.0
        val apps = groups.values.map { group ->
            // Пакеты чужого пользователя (Защищённая папка) без INTERACT_ACROSS_USERS не отдаются: тот же appId ищется у себя
            val packages = group.uids.flatMap { uid ->
                try {
                    pm.getPackagesForUid(uid % PER_USER_RANGE)?.toList().orEmpty()
                } catch (e: SecurityException) {
                    emptyList()
                }
            }.distinct()
            var innerFg = 0L
            var coverFg = 0L
            var bestPackage: String? = null
            var bestForeground = -1L
            for (pkg in packages) {
                val fg = timeline?.foreground?.get(pkg) ?: continue
                innerFg += fg[0]
                coverFg += fg[1]
                if (fg[0] + fg[1] > bestForeground) {
                    bestForeground = fg[0] + fg[1]
                    bestPackage = pkg
                }
            }
            // Пропорционально времени на переднем плане на каждом экране; без него — как у устройства в целом
            val ratio = if (innerFg + coverFg > 0) innerFg.toDouble() / (innerFg + coverFg) else globalInner
            appsOn += group.on
            innerTotal += group.on * ratio

            val iconPackage = if (group.system) "android" else bestPackage ?: packages.firstOrNull() ?: "android"
            val label = when {
                group.system -> context.getString(R.string.battery_usage_system)
                packages.isEmpty() -> context.getString(R.string.battery_usage_unknown, group.uids.first())
                else -> (AppList.info(pm, iconPackage)?.loadLabel(pm)?.toString() ?: iconPackage)
            }
            AppUsage(
                key = group.key,
                label = label,
                iconPackage = iconPackage,
                system = group.system,
                onMah = group.on,
                offMah = group.off,
                backgroundMah = group.background,
                innerMah = group.on * ratio,
                coverMah = group.on * (1 - ratio),
                innerForegroundMs = innerFg,
                coverForegroundMs = coverFg,
                foregroundMs = group.foregroundMs,
                backgroundMs = group.backgroundMs,
                components = group.components
                    .filter { (_, v) -> v[0] >= MIN_COMPONENT_MAH || v[1] >= MIN_COMPONENT_MS }
                    .map { (id, v) -> ComponentUsage(id, power.componentLabels(id) ?: id.toString(), v[0], v[1].toLong()) }
                    .sortedByDescending { it.mah },
            )
        // Системные uid (< 10000: ядро, system_server, аудио, камера…) Samsung в списке не показывает вовсе;
        // сложенные в одну строку, они всегда выходили в топ. В расход экранов они по-прежнему входят через appsOn
        }.filter { it.totalMah >= MIN_MAH && !it.system }.sortedByDescending { it.totalMah }

        // То, что устройство потратило при включённом экране, но не записало на приложения, делится по времени экранов
        val rest = maxOf(power.deviceOn - appsOn, 0.0)
        val innerMah = innerTotal + rest * globalInner
        return BatteryUsage(
            startMs = power.startMs,
            nowMs = now,
            dischargePercent = power.percent,
            usedMah = power.usedMah,
            capacityMah = power.capacityMah,
            screenOnMah = power.deviceOn,
            screenOffMah = power.deviceOff,
            screens = timeline?.let { ScreenTimes(it.innerMs, it.coverMs, it.offMs) },
            innerMah = innerMah,
            coverMah = maxOf(power.deviceOn - innerMah, 0.0),
            apps = apps,
            timeRemainingMs = power.timeRemainingMs,
            chargeRemainingMs = power.chargeRemainingMs,
        )
    }
}
