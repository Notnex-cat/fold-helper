@file:OptIn(ExperimentalMaterial3Api::class)

package com.notnex.foldhelper.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.BatteryHistoryStore
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.BatteryUsageReader
import com.notnex.foldhelper.R
import com.notnex.foldhelper.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Gutter = 20.dp
private const val BUCKET_MS = 30 * 60_000L

/** Заряд и подключение зарядки сейчас; [level] -1 — система не ответила. */
internal class ChargeState(val level: Int, val plugged: Boolean)

/**
 * Данные режима «С момента последней зарядки»; [unplugAt] -1 — отключение зарядки неизвестно.
 * [reason] — почему не удалось прочитать [usage] (если запрос вообще делался).
 */
internal class SinceData(
    val unplugAt: Long,
    val unplugLevel: Int,
    val nowMs: Long,
    val buckets: List<BatteryBucket>,
    val usage: BatteryUsage?,
    val reason: String? = null,
)

/** Точка графика уровня; [charging] — отрезок, который кончается в этой точке, шёл на зарядке. */
internal class ChargePoint(val time: Long, val level: Float, val charging: Boolean)

internal fun readCharge(context: Context): ChargeState {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return ChargeState(-1, false)
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return ChargeState(
        if (level >= 0 && scale > 0) level * 100 / scale else -1,
        intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
    )
}

internal suspend fun loadSince(context: Context): SinceData = withContext(Dispatchers.IO) {
    val cycle = BatteryHistoryStore.cycle(context)
    val unplugAt = cycle?.unplugAt ?: -1L
    val now = System.currentTimeMillis()
    val result = if (unplugAt > 0) BatteryUsageReader.load(context, unplugAt, now) else null
    SinceData(unplugAt, cycle?.unplugLevel ?: -1, now, BatteryHistoryStore.read(context), result?.usage, result?.reason)
}

/** Точки графика уровня: от отключения зарядки по концам полу-часовых корзин и до «сейчас». */
internal fun chargePoints(data: SinceData, currentLevel: Int, plugged: Boolean): List<ChargePoint> {
    val points = ArrayList<ChargePoint>()
    points += ChargePoint(data.unplugAt, data.unplugLevel.toFloat(), false)
    for (bucket in data.buckets) {
        val end = minOf(bucket.start + BUCKET_MS, data.nowMs)
        if (end > points.last().time) points += ChargePoint(end, bucket.level.toFloat(), bucket.charging)
    }
    if (currentLevel >= 0) {
        val last = points.last()
        // Корзин за последние минуты ещё нет: хвост до «сейчас» красится по состоянию зарядки сейчас
        if (data.nowMs > last.time) points += ChargePoint(data.nowMs, currentLevel.toFloat(), plugged)
        else points[points.lastIndex] = ChargePoint(last.time, currentLevel.toFloat(), last.charging)
    }
    return points
}

/** Время с экраном и без него с момента отключения зарядки; null — данных нет. */
private fun screenTimes(data: SinceData): Pair<Long, Long>? {
    data.usage?.screens?.let { return (it.innerMs + it.coverMs) to it.offMs }
    if (data.unplugAt <= 0) return null
    // Первую корзину, начатую до отключения, не обрезаем: ошибка не больше получаса
    val used = data.buckets.filter { it.start >= data.unplugAt - BUCKET_MS }
    if (used.isEmpty()) return null
    return used.sumOf { it.screenOnMs } to used.sumOf { it.screenOffMs }
}

/**
 * «Использовано N % за …», время экрана и график уровня с легендой: как верх страницы «С момента последней зарядки» у Samsung.
 * Общий для сводки «Батареи» и подстраницы. [remaining] — оценка системы, мс; на зарядке не используется.
 */
@Composable
internal fun SinceOverview(data: SinceData, charge: ChargeState?, remaining: Long) {
    val colors = LocalOneColors.current
    val plugged = charge?.plugged == true
    val level = charge?.level ?: -1
    val known = data.unplugAt > 0 && data.unplugLevel >= 0
    // Расход — разница уровней; если один из них неизвестен, берём оценку системы
    val used = if (known && level >= 0) (data.unplugLevel - level).coerceAtLeast(0) else data.usage?.dischargePercent
    val screens = screenTimes(data)
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
        if (plugged) {
            Text(stringResource(R.string.battery_charging), color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        } else if (used != null && data.unplugAt > 0) {
            Text(
                stringResource(R.string.battery_since_used, used, durationText(data.nowMs - data.unplugAt)),
                color = colors.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (screens != null) {
            Text(
                stringResource(R.string.battery_since_screen_on, durationText(screens.first)),
                color = colors.secondary,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(stringResource(R.string.battery_since_screen_off, durationText(screens.second)), color = colors.secondary, fontSize = 15.sp)
        }
    }
    if (known) {
        // Оценка системы — до полного разряда; на зарядке оценка относится к зарядке, проекции разряда нет
        val estimate = if (!plugged && remaining > 0) remaining else -1L
        ChartBox {
            ChargeChart(
                points = chargePoints(data, level, plugged),
                startLevel = data.unplugLevel,
                nowMs = data.nowMs,
                plugged = plugged,
                remainingMs = estimate,
            )
        }
    }
}

/** Подстраница «С момента последней зарядки»: обзор, как у Samsung, и полный список приложений. */
@Composable
internal fun BatterySinceSection(modifier: Modifier, refresh: Int) {
    val context = LocalContext.current.applicationContext
    var data by remember { mutableStateOf<SinceData?>(null) }
    var charge by remember { mutableStateOf<ChargeState?>(null) }
    var remaining by remember { mutableLongStateOf(-1L) }
    var loading by remember { mutableStateOf(true) }
    var manual by remember { mutableIntStateOf(0) }
    // Приложение, чьи подробности открыты в листе; переживает поворот
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // refresh, для которого история уже снята
    val synced = remember { intArrayOf(-1) }

    LaunchedEffect(refresh, manual) {
        loading = true
        // refresh растёт пачкой при возврате в приложение: ждём, пока он уляжется
        if (synced[0] != refresh) delay(250)
        try {
            charge = withContext(Dispatchers.IO) { readCharge(context) }
            // Без свежего сбора цикл (отключение зарядки) может быть устаревшим
            BatteryHistoryStore.collect(context)
            // Оценку остатка отдаёт обычный запрос с последней зарядки: у запроса за отрезок её может не быть
            remaining = BatteryUsageReader.load(context).usage?.timeRemainingMs ?: -1L
            data = loadSince(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "battery since: load failed", e)
            data = SinceData(-1L, -1, System.currentTimeMillis(), emptyList(), null)
        }
        synced[0] = refresh
        loading = false
    }

    val loaded = data
    PullToRefreshBox(
        isRefreshing = loading && loaded != null,
        onRefresh = { manual++ },
        modifier = modifier.fillMaxHeight(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (loaded == null) {
                wide("#loading") {
                    Spacer(Modifier.height(12.dp))
                    OneCard {
                        InfoRow(stringResource(R.string.loading)) {
                            CircularProgressIndicator(Modifier.size(24.dp), color = LocalOneColors.current.accent, strokeWidth = 3.dp)
                        }
                    }
                }
            } else if (loaded.unplugAt <= 0 && charge?.plugged != true) {
                wide("#empty") {
                    Spacer(Modifier.height(12.dp))
                    OneCard { InfoRow(stringResource(R.string.battery_history_empty)) }
                }
            } else {
                wide("#overview") {
                    Spacer(Modifier.height(12.dp))
                    OneCard { SinceOverview(loaded, charge, remaining) }
                }
                val usage = loaded.usage
                if (usage == null) {
                    wide("#unavailable") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { InfoRow(stringResource(R.string.battery_usage_unavailable), loaded.reason) }
                    }
                } else {
                    wide("#apps_title") { SectionTitle(stringResource(R.string.battery_since_apps)) }
                    itemsIndexed(usage.apps, key = { _, app -> app.key }) { index, app ->
                        CardCell(top = index == 0, bottom = index == usage.apps.lastIndex, divider = index > 0) {
                            AppUsageRow(app, usage) { opened = app.key }
                        }
                    }
                }
            }
            item(key = "#bottom") { Spacer(Modifier.height(24.dp).navigationBarsPadding()) }
        }
        // Лист вне списка: прокрутка не должна его закрывать
        val sheetUsage = loaded?.usage
        val sheetApp = sheetUsage?.apps?.firstOrNull { it.key == opened }
        if (sheetUsage != null && sheetApp != null) {
            AppUsageSheet(sheetApp, sheetUsage, stringResource(R.string.battery_mode_since_charge)) { opened = null }
        }
    }
}
