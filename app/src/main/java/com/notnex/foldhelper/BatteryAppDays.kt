package com.notnex.foldhelper

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TreeMap

/** Расход одного приложения за сутки в одном цикле заряда; поля как у [AppUsage], без компонентов. */
private class DayApp(
    val key: String,
    val pkg: String,
    val onMah: Double,
    val offMah: Double,
    val backgroundMah: Double,
    val innerMah: Double,
    val coverMah: Double,
    val foregroundMs: Long,
    val backgroundMs: Long,
    val innerForegroundMs: Long,
    val coverForegroundMs: Long,
)

/** Итоги устройства за сутки в цикле; [endMs] — до какого времени сутки прочитаны (меньше конца суток — день не закрыт). */
private class DayDevice(
    val percent: Int,
    val usedMah: Double,
    val capacityMah: Double,
    val onMah: Double,
    val offMah: Double,
    val innerMah: Double,
    val coverMah: Double,
    val innerMs: Long,
    val coverMs: Long,
    val offMs: Long,
    val hasScreens: Boolean,
    val endMs: Long,
)

private class DayRecord(val dayStart: Long, val cycleStart: Long, var device: DayDevice? = null, val apps: ArrayList<DayApp> = ArrayList())

/**
 * Расход приложений по суткам (система хранит только с последней зарядки и отдаёт его целиком, а не по дням).
 * Файл battery_apps.csv, по строке на приложение и на устройство, поля через запятую:
 *   приложение: `day,cycle,key,pkg,on,off,bg,inner,cover,fgMs,bgMs,innerFgMs,coverFgMs`
 *   устройство: `day,cycle,#device,percent,used,capacity,on,off,inner,cover,innerMs,coverMs,offMs,endMs,screens`
 * day — местная полночь суток, cycle — начало цикла заряда ([BatteryHistoryStore.Cycle.start]), мА·ч — как есть,
 * время в мс, screens — 0/1. Хранятся [KEEP_DAYS] суток.
 */
object BatteryAppDayStore {
    private const val FILE = "battery_apps.csv"
    private const val KEEP_DAYS = 8
    private const val DEVICE = "#device"
    private const val WINDOW_MS = 2 * 3_600_000L
    private val lock = Any()

    private fun readLocked(context: Context): TreeMap<Pair<Long, Long>, DayRecord> {
        val result = TreeMap<Pair<Long, Long>, DayRecord>(compareBy<Pair<Long, Long>> { it.first }.thenBy { it.second })
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return result
        for (line in file.readLines()) {
            val p = line.split(',')
            try {
                if (p.size < 3) continue
                val day = p[0].toLong()
                val cycle = p[1].toLong()
                val record = result.getOrPut(day to cycle) { DayRecord(day, cycle) }
                if (p[2] == DEVICE) {
                    if (p.size != 15) continue
                    record.device = DayDevice(
                        p[3].toInt(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7].toDouble(), p[8].toDouble(),
                        p[9].toDouble(), p[10].toLong(), p[11].toLong(), p[12].toLong(), p[14] == "1", p[13].toLong(),
                    )
                } else {
                    if (p.size != 13) continue
                    record.apps += DayApp(
                        p[2], p[3], p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7].toDouble(), p[8].toDouble(),
                        p[9].toLong(), p[10].toLong(), p[11].toLong(), p[12].toLong(),
                    )
                }
            } catch (e: NumberFormatException) {
                // Битая строка не должна терять остальные
            }
        }
        return result
    }

    private fun writeLocked(context: Context, records: Collection<DayRecord>) {
        fun f(v: Double) = String.format(Locale.ROOT, "%.3f", v)
        val text = StringBuilder()
        for (r in records) {
            val d = r.device
            if (d != null) {
                text.append("${r.dayStart},${r.cycleStart},$DEVICE,${d.percent},${f(d.usedMah)},${f(d.capacityMah)},")
                    .append("${f(d.onMah)},${f(d.offMah)},${f(d.innerMah)},${f(d.coverMah)},")
                    .append("${d.innerMs},${d.coverMs},${d.offMs},${d.endMs},${if (d.hasScreens) 1 else 0}\n")
            }
            for (a in r.apps) {
                text.append("${r.dayStart},${r.cycleStart},${a.key},${a.pkg},${f(a.onMah)},${f(a.offMah)},")
                    .append("${f(a.backgroundMah)},${f(a.innerMah)},${f(a.coverMah)},")
                    .append("${a.foregroundMs},${a.backgroundMs},${a.innerForegroundMs},${a.coverForegroundMs}\n")
            }
        }
        writeAtomic(context.filesDir, FILE, text.toString())
    }

    private fun save(context: Context, dayStart: Long, cycleStart: Long, usage: BatteryUsage, endMs: Long, oldest: Long) {
        val record = DayRecord(dayStart, cycleStart)
        val screens = usage.screens
        record.device = DayDevice(
            usage.dischargePercent, usage.usedMah, usage.capacityMah, usage.screenOnMah, usage.screenOffMah,
            usage.innerMah, usage.coverMah, screens?.innerMs ?: 0, screens?.coverMs ?: 0, screens?.offMs ?: 0,
            screens != null, endMs,
        )
        for (a in usage.apps) {
            record.apps += DayApp(
                a.key, a.iconPackage, a.onMah, a.offMah, a.backgroundMah, a.innerMah, a.coverMah,
                a.foregroundMs, a.backgroundMs, a.innerForegroundMs, a.coverForegroundMs,
            )
        }
        synchronized(lock) {
            val all = readLocked(context)
            all[dayStart to cycleStart] = record
            all.headMap(oldest to Long.MIN_VALUE).clear()
            writeLocked(context, all.values)
        }
    }

    private fun midnight(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * Сохраняет расход за каждые сутки текущего цикла (с [cycleStart] до сейчас), кроме уже закрытых: суток, что
     * прочитаны до их конца. Сегодняшние сутки сохраняются тоже: полная зарядка днём обнулит данные системы.
     * Пишет в журнал одну строку: какие сутки сохранены и пропущены, сколько приложений записано, сколько заняло.
     */
    suspend fun collectDays(context: Context, cycleStart: Long) {
        val began = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(began).atZone(zone).toLocalDate()
        val oldest = midnight(today.minusDays(KEEP_DAYS - 1L), zone)
        val stored = synchronized(lock) { readLocked(context) }
        val saved = ArrayList<LocalDate>()
        val skipped = ArrayList<LocalDate>()
        val failed = ArrayList<LocalDate>()
        var apps = 0
        var date = maxOf(Instant.ofEpochMilli(cycleStart).atZone(zone).toLocalDate(), today.minusDays(KEEP_DAYS - 1L))
        while (!date.isAfter(today)) {
            val dayStart = midnight(date, zone)
            val dayEnd = midnight(date.plusDays(1), zone)
            val closed = (stored[dayStart to cycleStart]?.device?.endMs ?: 0L) >= dayEnd
            val from = maxOf(dayStart, cycleStart)
            val to = minOf(dayEnd, began)
            if (closed || to <= from) {
                skipped += date
            } else {
                try {
                    val usage = BatteryUsageReader.load(context, from, to).usage
                    if (usage == null) {
                        failed += date
                    } else {
                        save(context, dayStart, cycleStart, usage, to, oldest)
                        saved += date
                        apps += usage.apps.size
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "battery apps: day $date failed", e)
                    failed += date
                }
            }
            date = date.plusDays(1)
        }
        Log.i(
            TAG,
            "battery apps: saved=$saved, skipped=$skipped, failed=$failed, apps=$apps, took=${System.currentTimeMillis() - began}ms",
        )
    }

    /** Название приложения по ключу и пакету, когда системе уже не у кого спросить (приложение удалено). */
    private fun labelOf(context: Context, key: String, pkg: String): String {
        if (key == "system") return context.getString(R.string.battery_usage_system)
        val pm = context.packageManager
        AppList.info(pm, pkg)?.loadLabel(pm)?.toString()?.let { return it }
        return if (pkg == "android") context.getString(R.string.battery_usage_unknown, key.toIntOrNull() ?: 0) else pkg
    }

    /** Суммируемые поля строки приложения при слиянии живых и сохранённых данных. */
    private class Merge(var label: String?, var pkg: String, val system: Boolean, var components: List<ComponentUsage>) {
        var on = 0.0
        var off = 0.0
        var background = 0.0
        var inner = 0.0
        var cover = 0.0
        var foregroundMs = 0L
        var backgroundMs = 0L
        var innerForegroundMs = 0L
        var coverForegroundMs = 0L
    }

    /**
     * Расход за сутки, начавшиеся в [dayStart]: живой запрос к системе по части суток, что лежит в текущем цикле,
     * плюс сохранённые данные того же дня из других циклов (до полной зарядки). Складывается по ключу приложения;
     * компоненты — только из живой части. [BatteryUsageResult.usage] == null и причина null — данных за день нет.
     */
    suspend fun loadDay(context: Context, dayStart: Long): BatteryUsageResult {
        val zone = ZoneId.systemDefault()
        val dayEnd = midnight(Instant.ofEpochMilli(dayStart).atZone(zone).toLocalDate().plusDays(1), zone)
        // Чтение файла и PackageManager — не на главном потоке, откуда зовёт экран
        return withContext(Dispatchers.IO) { loadRange(context, dayStart, dayEnd, withStored = true) }
    }

    /** Расход за двухчасовое окно с началом [windowStart]: только живой запрос, окно должно лежать в текущем цикле и не быть в будущем. */
    suspend fun loadWindow(context: Context, windowStart: Long): BatteryUsageResult =
        withContext(Dispatchers.IO) { loadRange(context, windowStart, windowStart + WINDOW_MS, withStored = false) }

    /**
     * Общая часть [loadDay] и [loadWindow]: отрезок [from, to). [withStored] — добавить сохранённое за сутки с началом
     * в [from] из других циклов; для отрезка меньше суток сохранённого нет.
     */
    private suspend fun loadRange(context: Context, from: Long, to: Long, withStored: Boolean): BatteryUsageResult {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val end = minOf(to, now)
        val cycle = BatteryHistoryStore.cycle(app)

        var live: BatteryUsageResult? = null
        if (cycle != null && to > cycle.start && from < now && (withStored || from >= cycle.start)) {
            live = BatteryUsageReader.load(app, maxOf(from, cycle.start), end)
        }
        val liveUsage = live?.usage
        // Живой запрос не удался — вместо него берутся сохранённые данные того же цикла
        val liveFailed = live != null && liveUsage == null
        val records = if (!withStored) emptyList() else synchronized(lock) { readLocked(app) }.values.filter {
            it.dayStart == from && (cycle == null || it.cycleStart != cycle.start || liveFailed)
        }
        val access = live?.usageAccess ?: BatteryUsageReader.hasUsageAccess(app)
        if (liveUsage == null && records.none { it.device != null }) {
            return live ?: BatteryUsageResult(null, null, access)
        }

        val merged = LinkedHashMap<String, Merge>()
        fun add(key: String, merge: () -> Merge, on: Double, off: Double, bg: Double, inner: Double, cover: Double,
                fg: Long, bgMs: Long, innerFg: Long, coverFg: Long) {
            val m = merged.getOrPut(key, merge)
            m.on += on
            m.off += off
            m.background += bg
            m.inner += inner
            m.cover += cover
            m.foregroundMs += fg
            m.backgroundMs += bgMs
            m.innerForegroundMs += innerFg
            m.coverForegroundMs += coverFg
        }
        var percent = 0
        var used = 0.0
        var capacity = 0.0
        var screenOn = 0.0
        var screenOff = 0.0
        var inner = 0.0
        var cover = 0.0
        var innerMs = 0L
        var coverMs = 0L
        var offMs = 0L
        var hasScreens = false

        if (liveUsage != null) {
            percent += liveUsage.dischargePercent
            used += liveUsage.usedMah
            capacity = liveUsage.capacityMah
            screenOn += liveUsage.screenOnMah
            screenOff += liveUsage.screenOffMah
            inner += liveUsage.innerMah
            cover += liveUsage.coverMah
            liveUsage.screens?.let {
                hasScreens = true
                innerMs += it.innerMs
                coverMs += it.coverMs
                offMs += it.offMs
            }
            for (a in liveUsage.apps) {
                add(
                    a.key, { Merge(a.label, a.iconPackage, a.system, a.components) },
                    a.onMah, a.offMah, a.backgroundMah, a.innerMah, a.coverMah,
                    a.foregroundMs, a.backgroundMs, a.innerForegroundMs, a.coverForegroundMs,
                )
            }
        }
        for (r in records) {
            r.device?.let {
                percent += it.percent
                used += it.usedMah
                capacity = maxOf(capacity, it.capacityMah)
                screenOn += it.onMah
                screenOff += it.offMah
                inner += it.innerMah
                cover += it.coverMah
                if (it.hasScreens) {
                    hasScreens = true
                    innerMs += it.innerMs
                    coverMs += it.coverMs
                    offMs += it.offMs
                }
            }
            for (a in r.apps) {
                add(
                    a.key, { Merge(null, a.pkg, a.key == "system", emptyList()) },
                    a.onMah, a.offMah, a.backgroundMah, a.innerMah, a.coverMah,
                    a.foregroundMs, a.backgroundMs, a.innerForegroundMs, a.coverForegroundMs,
                )
            }
        }

        val apps = merged.map { (key, m) ->
            AppUsage(
                key = key,
                label = m.label ?: labelOf(app, key, m.pkg),
                iconPackage = m.pkg,
                system = m.system,
                onMah = m.on,
                offMah = m.off,
                backgroundMah = m.background,
                innerMah = m.inner,
                coverMah = m.cover,
                innerForegroundMs = m.innerForegroundMs,
                coverForegroundMs = m.coverForegroundMs,
                foregroundMs = m.foregroundMs,
                backgroundMs = m.backgroundMs,
                components = m.components,
            )
        // В старых записях ещё есть строка «Система Android»: прячем её, как и в свежих данных
        }.filter { !it.system }.sortedByDescending { it.totalMah }
        // Ни расхода, ни приложений (например, сразу после зарядки) — для экрана то же, что отсутствие данных
        if (apps.isEmpty() && used <= 0.0 && percent == 0) return BatteryUsageResult(null, null, access)
        val usage = BatteryUsage(
            startMs = from,
            nowMs = end,
            dischargePercent = percent,
            usedMah = used,
            capacityMah = capacity,
            screenOnMah = screenOn,
            screenOffMah = screenOff,
            screens = if (hasScreens) ScreenTimes(innerMs, coverMs, offMs) else null,
            innerMah = inner,
            coverMah = cover,
            apps = apps,
        )
        return BatteryUsageResult(usage, null, access)
    }
}
