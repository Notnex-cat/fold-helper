package com.notnex.foldhelper

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.TreeMap

/** Записывает [text] в файл [name] каталога [dir] атомарно: во временный файл, затем переименование. */
internal fun writeAtomic(dir: File, name: String, text: String) {
    val temp = File(dir, "$name.tmp")
    temp.writeText(text)
    Files.move(temp.toPath(), File(dir, name).toPath(), StandardCopyOption.ATOMIC_MOVE)
}

/**
 * Полчаса истории: [level] — последний уровень заряда в корзине, [charging] — была ли зарядка,
 * [drop] — на сколько процентов упал заряд, [screenOnMs] и [screenOffMs] — сколько экран был включён и выключен.
 * [start] — начало корзины, мс, по местному времени (кратно 30 минутам от полуночи).
 */
class BatteryBucket(
    val start: Long,
    val level: Int,
    val charging: Boolean,
    val drop: Int,
    val screenOnMs: Long,
    val screenOffMs: Long,
)

/**
 * Чтение истории batterystats (скрытый API, рефлексия) и раскладка по корзинам [BatteryBucket].
 * Система хранит историю только с последней полной зарядки, поэтому её надо снимать до сброса: см. [BatteryHistoryStore].
 */
private object BatteryHistoryReader {
    const val BUCKET_MS = 30 * 60_000L

    /** Примитивы одной записи истории: итератор переиспользует один HistoryItem, ссылки на него хранить нельзя. */
    private class Item(val time: Long, val cmd: Int, val currentTime: Long, val level: Int, val states: Int)

    private class Sample(val wall: Long, val level: Int, val screenOn: Boolean, val plugged: Boolean)

    /** Записи между перезагрузками; время через промежуток выключения не начисляется. */
    private class Segment(val samples: ArrayList<Sample> = ArrayList())

    /**
     * [monoOffset] — разница монотонного времени системы и стенного по последней опоре: mono = wall + monoOffset;
     * [cycleStart] — стенное время начала цикла (последней полной зарядки), стабильно в пределах цикла;
     * [unplugAt] и [unplugLevel] — когда и при каком уровне в последний раз отключили зарядку (-1, если в истории такого нет).
     */
    class Result(
        val items: Int, val fromMs: Long, val toMs: Long, val buckets: List<BatteryBucket>,
        val monoOffset: Long, val cycleStart: Long, val unplugAt: Long, val unplugLevel: Int,
    )

    private class Acc(var level: Int, var charging: Boolean) {
        var drop = 0
        var on = 0L
        var off = 0L
    }

    private class Constants(
        val cmdUpdate: Int, val cmdCurrentTime: Int, val cmdReset: Int, val cmdStart: Int, val cmdShutdown: Int,
        val screenOn: Int, val plugged: Int,
    )

    fun read(context: Context): Result {
        HiddenApiBypass.addHiddenApiExemptions("Landroid/os/", "Lcom/android/internal/os/")
        val itemClass = Class.forName("android.os.BatteryStats\$HistoryItem")
        // Значения констант берутся у системы, а не зашиваются
        fun const(name: String): Int = (itemClass.getField(name).get(null) as Number).toInt()
        val constants = Constants(
            cmdUpdate = const("CMD_UPDATE"),
            cmdCurrentTime = const("CMD_CURRENT_TIME"),
            cmdReset = const("CMD_RESET"),
            cmdStart = const("CMD_START"),
            cmdShutdown = const("CMD_SHUTDOWN"),
            screenOn = const("STATE_SCREEN_ON_FLAG"),
            plugged = const("STATE_BATTERY_PLUGGED_FLAG"),
        )
        val timeField = itemClass.getField("time")
        val cmdField = itemClass.getField("cmd")
        val currentTimeField = itemClass.getField("currentTime")
        val levelField = itemClass.getField("batteryLevel")
        val statesField = itemClass.getField("states")

        val statsClass = Class.forName("android.os.BatteryUsageStats")
        val queryClass = Class.forName("android.os.BatteryUsageStatsQuery")
        val builderClass = Class.forName("android.os.BatteryUsageStatsQuery\$Builder")
        val managerClass = Class.forName("android.os.BatteryStatsManager")
        val iteratorClass = Class.forName("com.android.internal.os.BatteryStatsHistoryIterator")

        // Класс скрыт, поэтому службу берут по имени, а не по классу
        val manager = context.getSystemService("batterystats")
        check(managerClass.isInstance(manager)) { "BatteryStatsManager is missing" }
        val builder = builderClass.getConstructor().newInstance()
        builderClass.getMethod("includeBatteryHistory").invoke(builder)
        // По умолчанию система отдаёт лишь последние часы истории; просим всё, что хранится (до 8 суток)
        builderClass.getMethod("setPreferredHistoryDurationMs", Long::class.javaPrimitiveType).invoke(builder, 8 * 86_400_000L)
        // Свежие данные, а не снимок возрастом до пяти минут
        builderClass.getMethod("setMaxStatsAgeMs", Long::class.javaPrimitiveType).invoke(builder, 0L)
        val query = builderClass.getMethod("build").invoke(builder)
        val stats = managerClass.getMethod("getBatteryUsageStats", queryClass).invoke(manager, query)
            ?: error("getBatteryUsageStats returned null")

        val items = ArrayList<Item>()
        var statsStart = -1L
        try {
            statsStart = statsClass.getMethod("getStatsStartTimestamp").invoke(stats) as Long
            val iterator = statsClass.getMethod("iterateBatteryStatsHistory").invoke(stats)
                ?: error("iterateBatteryStatsHistory returned null")
            try {
                val hasNext = iteratorClass.getMethod("hasNext")
                val next = iteratorClass.getMethod("next")
                while (hasNext.invoke(iterator) as Boolean) {
                    val item = next.invoke(iterator) ?: break
                    items += Item(
                        time = (timeField.get(item) as Number).toLong(),
                        cmd = (cmdField.get(item) as Number).toInt(),
                        currentTime = (currentTimeField.get(item) as Number).toLong(),
                        level = (levelField.get(item) as Number).toInt(),
                        states = (statesField.get(item) as Number).toInt(),
                    )
                }
            } finally {
                iteratorClass.getMethod("close").invoke(iterator)
            }
        } finally {
            statsClass.getMethod("close").invoke(stats)
        }
        return layout(items, constants, System.currentTimeMillis(), statsStart)
    }

    /**
     * Записи переводятся в стенное время как в dumpsys: CURRENT_TIME и RESET задают опору (стенное и «uptime»),
     * остальные считаются от неё. До первой опоры и после перезагрузки записи пропускаются.
     */
    private fun layout(items: List<Item>, c: Constants, now: Long, statsStart: Long): Result {
        val segments = ArrayList<Segment>()
        var segment = Segment()
        var baseWall = -1L
        var baseElapsed = 0L
        var monoOffset = 0L
        var open = false // последний отрезок ещё идёт (после выключения нет)
        var firstWall = -1L
        var lastWall = -1L

        for (item in items) {
            when (item.cmd) {
                c.cmdStart, c.cmdShutdown -> {
                    if (segment.samples.isNotEmpty()) segments += segment
                    segment = Segment()
                    baseWall = -1L
                    open = false
                    continue
                }
                c.cmdCurrentTime, c.cmdReset -> {
                    baseWall = item.currentTime
                    baseElapsed = item.time
                    // Время записей — монотонное; опора связывает его со стенным
                    monoOffset = item.time - item.currentTime
                }
                c.cmdUpdate -> {}
                else -> continue
            }
            if (baseWall < 0) continue
            val wall = baseWall + (item.time - baseElapsed)
            segment.samples += Sample(wall, item.level, item.states and c.screenOn != 0, item.states and c.plugged != 0)
            open = true
            if (firstWall < 0) firstWall = wall
            lastWall = wall
        }
        if (segment.samples.isNotEmpty()) segments += segment

        val acc = TreeMap<Long, Acc>()
        val zone = ZoneId.systemDefault()
        fun bucketStart(t: Long): Long {
            val local = Instant.ofEpochMilli(t).atZone(zone)
            val hour = local.truncatedTo(ChronoUnit.HOURS)
            return (if (local.minute >= 30) hour.plusMinutes(30) else hour).toInstant().toEpochMilli()
        }

        for ((index, seg) in segments.withIndex()) {
            val samples = seg.samples
            // Тянется до «сейчас» только последний отрезок, и только если его не оборвало выключение
            val extend = open && index == segments.lastIndex
            for (i in samples.indices) {
                val s0 = samples[i]
                val s1 = samples.getOrNull(i + 1)
                val t1 = s1?.wall ?: if (extend) now else s0.wall
                val first = acc.getOrPut(bucketStart(s0.wall)) { Acc(s0.level, s0.plugged) }
                first.level = s0.level
                if (s0.plugged) first.charging = true
                if (s1 != null && s1.level < s0.level && !s0.plugged) {
                    acc.getOrPut(bucketStart(s1.wall)) { Acc(s1.level, s1.plugged) }.drop += s0.level - s1.level
                }
                if (t1 <= s0.wall) continue
                // Время [t0, t1) делится по корзинам; пустым корзинам внутри промежутка достаётся состояние в t0
                var from = s0.wall
                while (from < t1) {
                    val start = bucketStart(from)
                    val to = minOf(t1, start + BUCKET_MS)
                    val bucket = acc.getOrPut(start) { Acc(s0.level, s0.plugged) }
                    // Как у Samsung, время экрана считается только от батареи
                    if (!s0.plugged) {
                        if (s0.screenOn) bucket.on += to - from else bucket.off += to - from
                    }
                    from = to
                }
            }
        }

        // Последний переход «на зарядке» → «не на зарядке»; через перезагрузку переходы не ищутся
        var unplugAt = -1L
        var unplugLevel = -1
        for (seg in segments) {
            for (i in 1 until seg.samples.size) {
                val before = seg.samples[i - 1]
                val after = seg.samples[i]
                if (before.plugged && !after.plugged) {
                    unplugAt = after.wall
                    unplugLevel = after.level
                }
            }
        }
        // Полная зарядка сбрасывает историю ровно в момент отключения кабеля: история начинается уже без зарядки,
        // перехода в ней нет. Тогда отключение — её начало (с защитой аккумулятора это 90 %, а не 100 %)
        if (unplugAt < 0) {
            segments.firstOrNull()?.samples?.firstOrNull()?.takeIf { !it.plugged }?.let {
                unplugAt = it.wall
                unplugLevel = it.level
            }
        }

        val buckets = acc.map { (start, a) -> BatteryBucket(start, a.level, a.charging, a.drop, a.on, a.off) }
        return Result(
            items.size, firstWall, lastWall, buckets, monoOffset, if (statsStart > 0) statsStart else firstWall,
            unplugAt, unplugLevel,
        )
    }
}

/**
 * Хранилище корзин истории заряда: файл battery_history.csv, строки `start,level,charging,drop,on,off`.
 * Система держит историю только с последней полной зарядки, поэтому [collect] сливает её с накопленным
 * и хранит [KEEP_DAYS] суток.
 */
object BatteryHistoryStore {
    private const val FILE = "battery_history.csv"
    private const val CYCLE_FILE = "battery_cycle.csv"
    private const val KEEP_DAYS = 8
    private const val PERIOD_MS = 6 * 3_600_000L
    private const val FLEX_MS = 2 * 3_600_000L
    private val lock = Any()
    private val collectLock = Mutex()

    /** Прочитанные корзины, по возрастанию начала. Пустой список, если файла нет. */
    fun read(context: Context): List<BatteryBucket> = synchronized(lock) { readLocked(context).values.toList() }

    private fun readLocked(context: Context): TreeMap<Long, BatteryBucket> {
        val result = TreeMap<Long, BatteryBucket>()
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return result
        for (line in file.readLines()) {
            val p = line.split(',')
            if (p.size != 6) continue
            try {
                val start = p[0].toLong()
                result[start] = BatteryBucket(start, p[1].toInt(), p[2] == "1", p[3].toInt(), p[4].toLong(), p[5].toLong())
            } catch (e: NumberFormatException) {
                // Битая строка не должна терять остальные
            }
        }
        return result
    }

    private fun writeLocked(context: Context, buckets: Collection<BatteryBucket>) {
        writeAtomic(context.filesDir, FILE, buckets.joinToString("") {
            "${it.start},${it.level},${if (it.charging) 1 else 0},${it.drop},${it.screenOnMs},${it.screenOffMs}\n"
        })
    }

    /**
     * Цикл заряда: [monoOffset] связывает стенное время с монотонным (mono = wall + monoOffset), [start] — начало цикла,
     * [unplugAt] и [unplugLevel] — последнее отключение зарядки (-1, если неизвестно).
     */
    class Cycle(val monoOffset: Long, val start: Long, val unplugAt: Long = -1L, val unplugLevel: Int = -1)

    /** Цикл по последнему сбору; null, если сбор ещё не удался. Файл battery_cycle.csv: `monoOffset,cycleStart,unplugAt,unplugLevel`. */
    fun cycle(context: Context): Cycle? = synchronized(lock) {
        val file = File(context.filesDir, CYCLE_FILE)
        if (!file.exists()) return@synchronized null
        val p = file.readText().trim().split(',')
        try {
            when (p.size) {
                2 -> Cycle(p[0].toLong(), p[1].toLong())
                4 -> Cycle(p[0].toLong(), p[1].toLong(), p[2].toLong(), p[3].toInt())
                else -> null
            }
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** Монотонное время системы для стенного [wall]; null, если цикл ещё не известен. */
    fun mono(context: Context, wall: Long): Long? = cycle(context)?.let { wall + it.monoOffset }

    /**
     * Снимает историю системы и сливает с сохранённой: корзины, которые история покрывает, заменяются,
     * первая корзина (история начинается в её середине) сливается максимумами, всё старше начала истории остаётся.
     * Затем сохраняет расход приложений по суткам ([BatteryAppDayStore.collectDays]).
     * Долгий: сам уходит в Dispatchers.IO, вызывать можно с любого потока. Ошибки логируются, не бросаются.
     */
    suspend fun collect(context: Context) = withContext(Dispatchers.IO) {
        collectLock.withLock { collectLocked(context) }
    }

    private suspend fun collectLocked(context: Context) {
        val app = context.applicationContext
        if (app.checkSelfPermission(Manifest.permission.BATTERY_STATS) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "battery history: no BATTERY_STATS")
            return
        }
        val began = System.currentTimeMillis()
        try {
            val history = BatteryHistoryReader.read(app)
            synchronized(lock) {
                val stored = readLocked(app)
                // Первая корзина истории могла быть начата раньше, чем история: сливаем с тем, что уже накоплено
                val firstStart = history.buckets.firstOrNull()?.start
                for (bucket in history.buckets) {
                    val old = stored[bucket.start]
                    stored[bucket.start] = if (old != null && bucket.start == firstStart) {
                        BatteryBucket(
                            bucket.start, bucket.level, bucket.charging,
                            maxOf(old.drop, bucket.drop),
                            maxOf(old.screenOnMs, bucket.screenOnMs),
                            maxOf(old.screenOffMs, bucket.screenOffMs),
                        )
                    } else {
                        bucket
                    }
                }
                val oldest = began - KEEP_DAYS * 24 * 3_600_000L
                stored.headMap(oldest).clear()
                if (history.buckets.isNotEmpty()) {
                    writeLocked(app, stored.values)
                    writeAtomic(
                        app.filesDir, CYCLE_FILE,
                        "${history.monoOffset},${history.cycleStart},${history.unplugAt},${history.unplugLevel}\n",
                    )
                }
            }
            val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME
            fun wall(t: Long) = if (t < 0) "-" else Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).format(iso)
            Log.i(
                TAG,
                "battery history: items=${history.items}, from=${wall(history.fromMs)}, to=${wall(history.toMs)}, " +
                    "buckets=${history.buckets.size}, took=${System.currentTimeMillis() - began}ms",
            )
            // Без опоры времени (история пуста) расход по суткам запросить нельзя
            if (history.buckets.isNotEmpty()) BatteryAppDayStore.collectDays(app, history.cycleStart)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val cause = (e as? InvocationTargetException)?.cause ?: e
            Log.e(TAG, "battery history: collect failed", cause)
        }
    }

    /** Периодический сбор раз в 6 часов; повторная постановка сбросила бы отсчёт периода, поэтому только если не стоит. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_BATTERY_HISTORY) != null) return
        scheduler.schedule(
            JobInfo.Builder(JOB_BATTERY_HISTORY, ComponentName(context, BatteryHistoryJobService::class.java))
                .setPeriodic(PERIOD_MS, FLEX_MS)
                .setPersisted(true)
                .build()
        )
    }

    /** Разовый сбор сразу, например при подключении зарядки: история обнуляется после полной зарядки. */
    fun collectSoon(context: Context) {
        context.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(JOB_BATTERY_HISTORY_NOW, ComponentName(context, BatteryHistoryJobService::class.java))
                .build()
        )
    }
}

class BatteryHistoryJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        appScope.launch {
            try {
                withContext(Dispatchers.IO) { BatteryHistoryStore.collect(app) }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
