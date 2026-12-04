package com.notnex.foldhelper.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.BatteryAppDayStore
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.BatteryHistoryStore
import com.notnex.foldhelper.AppUsage
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.BatteryUsageReader
import com.notnex.foldhelper.Key
import com.notnex.foldhelper.R
import com.notnex.foldhelper.TAG
import com.notnex.foldhelper.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val Gutter = 20.dp
private const val MODE_DAILY = 0
private const val MODE_SINCE_CHARGE = 1
private const val BUCKET_MS = 30 * 60_000L

/** Заряд и подключение зарядки сейчас; [level] -1 — система не ответила. */
private class ChargeState(val level: Int, val plugged: Boolean)

/** Данные режима «Дневное потребление»: недельный график и расход за сегодня. */
private class DailyData(val days: List<DayHistory>, val usage: BatteryUsage?)

/** Данные режима «С момента последней зарядки»; [unplugAt] -1 — отключение зарядки неизвестно. */
private class SinceData(
    val unplugAt: Long,
    val unplugLevel: Int,
    val nowMs: Long,
    val buckets: List<BatteryBucket>,
    val usage: BatteryUsage?,
)

private fun readCharge(context: Context): ChargeState {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return ChargeState(-1, false)
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return ChargeState(
        if (level >= 0 && scale > 0) level * 100 / scale else -1,
        intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
    )
}

/** Неделя и расход за день, отстоящий от сегодня на [daysAgo]. */
private suspend fun loadDaily(context: Context, daysAgo: Int): DailyData = withContext(Dispatchers.IO) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val days = historyDays(BatteryHistoryStore.read(context), today, zone)
    val day = today.minusDays(daysAgo.coerceIn(0, HISTORY_DAYS - 1).toLong())
    DailyData(days, BatteryAppDayStore.loadDay(context, day.atStartOfDay(zone).toInstant().toEpochMilli()).usage)
}

private suspend fun loadSince(context: Context): SinceData = withContext(Dispatchers.IO) {
    val cycle = BatteryHistoryStore.cycle(context)
    val unplugAt = cycle?.unplugAt ?: -1L
    val now = System.currentTimeMillis()
    val usage = if (unplugAt > 0) BatteryUsageReader.load(context, unplugAt, now).usage else null
    SinceData(unplugAt, cycle?.unplugLevel ?: -1, now, BatteryHistoryStore.read(context), usage)
}

/** Точки графика уровня: от отключения зарядки по концам полу-часовых корзин и до «сейчас». */
private fun chargePoints(data: SinceData, currentLevel: Int): List<Pair<Long, Float>> {
    val points = ArrayList<Pair<Long, Float>>()
    points += data.unplugAt to data.unplugLevel.toFloat()
    for (bucket in data.buckets) {
        val end = minOf(bucket.start + BUCKET_MS, data.nowMs)
        if (end > points.last().first) points += end to bucket.level.toFloat()
    }
    if (currentLevel >= 0) {
        if (data.nowMs > points.last().first) points += data.nowMs to currentLevel.toFloat()
        else points[points.lastIndex] = points.last().first to currentLevel.toFloat()
    }
    return points
}

/** Время для подписи оси; не сегодняшнее — с коротким днём недели. */
private fun timeLabel(ms: Long, zone: ZoneId, locale: Locale): String {
    val moment = Instant.ofEpochMilli(ms).atZone(zone)
    val time = moment.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
    return if (moment.toLocalDate() == LocalDate.now(zone)) time else moment.format(DateTimeFormatter.ofPattern("EEE", locale)) + " " + time
}

/**
 * Сводка в начале раздела «Батарея»: заряд с оценкой остатка и карточка с переключателем
 * «Дневное потребление» / «С момента последней зарядки». [openDetails] открывает подробный экран.
 */
@Composable
internal fun BatterySummary(refresh: Int, openDetails: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var mode by remember { mutableIntStateOf(prefs(context).getInt(Key.BATTERY_SUMMARY_MODE, MODE_DAILY)) }
    var charge by remember { mutableStateOf<ChargeState?>(null) }
    var remaining by remember { mutableLongStateOf(-1L) }
    var daily by remember { mutableStateOf<DailyData?>(null) }
    var since by remember { mutableStateOf<SinceData?>(null) }
    // День недельного графика: 0 — сегодня; не запоминается между открытиями
    var dailyAgo by remember { mutableIntStateOf(0) }
    // Приложение, чья статистика открыта в шторке
    var sheet by remember { mutableStateOf<Pair<AppUsage, BatteryUsage>?>(null) }
    // Подробности открываются на том же дне, что выбран в сводке
    val openDay = {
        pendingUsageDay = if (mode == MODE_DAILY) dailyAgo else 0
        openDetails()
    }
    // refresh, для которого история уже снята: при смене режима её заново снимать не нужно
    val synced = remember { intArrayOf(-1) }

    LaunchedEffect(refresh, mode, dailyAgo) {
        // refresh растёт пачкой при возврате в приложение: ждём, пока он уляжется
        if (synced[0] != refresh) delay(250)
        try {
            val state = withContext(Dispatchers.IO) { readCharge(context) }
            charge = state
            if (synced[0] != refresh) {
                BatteryHistoryStore.collect(context)
                // Оценку остатка отдаёт обычный запрос с последней зарядки: у запроса за отрезок её может не быть
                val base = BatteryUsageReader.load(context).usage
                remaining = (if (state.plugged) base?.chargeRemainingMs else base?.timeRemainingMs) ?: -1L
                synced[0] = refresh
            }
            if (mode == MODE_DAILY) daily = loadDaily(context, dailyAgo) else since = loadSince(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "battery summary: load failed", e)
            val zone = ZoneId.systemDefault()
            if (mode == MODE_DAILY) daily = DailyData(historyDays(emptyList(), LocalDate.now(zone), zone), null)
            else since = SinceData(-1L, -1, System.currentTimeMillis(), emptyList(), null)
        }
    }

    ChargeCard(charge, remaining)
    Spacer(Modifier.height(12.dp))
    OneCard {
        ModeHeader(mode) {
            mode = it
            prefs(context).edit().putInt(Key.BATTERY_SUMMARY_MODE, it).apply()
        }
        RowDivider()
        // Как у Samsung: верх карточки (график и «Использование аккумулятора») открывает подробности без подсветки,
        // столбики недели выбирают день, а приложение открывает свою статистику
        val onApp: (AppUsage, BatteryUsage) -> Unit = { app, usage -> sheet = app to usage }
        if (mode == MODE_DAILY) DailyBody(daily, dailyAgo, openDay, onApp) { dailyAgo = it }
        else SinceBody(since, charge, remaining, openDay, onApp)
        RowDivider()
        ActionRow(stringResource(R.string.battery_view_details), onClick = openDay)
    }

    sheet?.let { (app, usage) ->
        val locale = LocalConfiguration.current.locales[0]
        val period = if (mode == MODE_DAILY) {
            LocalDate.now().minusDays(dailyAgo.toLong()).format(DateTimeFormatter.ofPattern("d MMMM", locale))
        } else {
            stringResource(R.string.battery_mode_since_charge)
        }
        AppUsageSheet(app, usage, period) { sheet = null }
    }
}

/** Нажатие без подсветки: так у Samsung ведёт себя верх карточки сводки. */
@Composable
private fun Modifier.quietClick(onClick: () -> Unit): Modifier =
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)

/** Заряд крупно, справа оценка остатка (на зарядке — до полной), ниже полоска уровня. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargeCard(charge: ChargeState?, remaining: Long) {
    val colors = LocalOneColors.current
    val fill = if (charge?.plugged == true) BatteryPalette.charging else BatteryPalette.level
    OneCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
            // Оценка остатка справа от заряда, а если рядом не помещается целиком — строкой ниже, а не обрезанной
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (charge != null && charge.level >= 0) stringResource(R.string.battery_usage_percent, charge.level) else "…",
                    color = colors.text,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp),
                )
                if (charge != null && remaining > 0) {
                    Text(
                        stringResource(
                            if (charge.plugged) R.string.battery_until_full else R.string.battery_remaining,
                            durationText(remaining),
                        ),
                        color = colors.secondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.field)) {
                Box(
                    Modifier.fillMaxWidth(((charge?.level ?: 0).coerceIn(0, 100)) / 100f)
                        .fillMaxHeight().clip(CircleShape).background(fill),
                )
            }
        }
    }
}

/** Заголовок карточки: название режима со стрелкой, по нажатию — меню выбора. */
@Composable
private fun ModeHeader(mode: Int, onMode: (Int) -> Unit) {
    val colors = LocalOneColors.current
    var open by remember { mutableStateOf(false) }
    val titles = listOf(R.string.battery_mode_daily, R.string.battery_mode_since_charge)
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.padding(horizontal = Gutter, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(titles[mode.coerceIn(0, titles.lastIndex)]),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(6.dp))
            Text("▾", color = colors.secondary, fontSize = 15.sp)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
        ) {
            titles.forEachIndexed { index, title ->
                DropdownMenuItem(
                    text = { Text(stringResource(title), color = colors.text) },
                    onClick = {
                        open = false
                        onMode(index)
                    },
                )
            }
        }
    }
}

/** Пока данные грузятся, карточка не меняет высоту. */
@Composable
private fun Loading(height: Dp) {
    Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(24.dp), color = LocalOneColors.current.accent, strokeWidth = 3.dp)
    }
}

@Composable
private fun DailyBody(
    data: DailyData?,
    daysAgo: Int,
    openDetails: () -> Unit,
    onApp: (AppUsage, BatteryUsage) -> Unit,
    onDaysAgo: (Int) -> Unit,
) {
    if (data == null) {
        Loading(300.dp)
        return
    }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth().quietClick(openDetails)) {
        if (data.days.any { it.hasData }) {
            Spacer(Modifier.height(16.dp))
            val last = data.days.lastIndex
            // Первое нажатие выбирает день, повторное по выбранному открывает подробности за него
            ChartBox {
                WeekChart(
                    data.days, (last - daysAgo).coerceIn(0, last), locale,
                    onSelect = { if (last - it == daysAgo) openDetails() else onDaysAgo(last - it) },
                    onAxisClick = openDetails,
                )
            }
        } else {
            InfoRow(stringResource(R.string.battery_history_empty))
        }
    }
    data.usage?.let { UsageSummary(it, openDetails, onApp) }
}

@Composable
private fun SinceBody(
    data: SinceData?,
    charge: ChargeState?,
    remaining: Long,
    openDetails: () -> Unit,
    onApp: (AppUsage, BatteryUsage) -> Unit,
) {
    if (data == null) {
        Loading(360.dp)
        return
    }
    val colors = LocalOneColors.current
    val plugged = charge?.plugged == true
    if (data.unplugAt <= 0 && !plugged) {
        InfoRow(stringResource(R.string.battery_history_empty))
        return
    }
    Column(Modifier.fillMaxWidth().quietClick(openDetails)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
        if (data.unplugAt > 0 && data.unplugLevel >= 0) {
            Text(stringResource(R.string.battery_last_charge_level, data.unplugLevel), color = colors.text, fontSize = 17.sp)
        }
        Text(
            if (plugged) stringResource(R.string.battery_charging)
            else stringResource(R.string.battery_charge_stopped, durationText(data.nowMs - data.unplugAt)),
            color = colors.secondary,
            fontSize = 15.sp,
        )
    }
    if (data.unplugAt > 0 && data.unplugLevel >= 0) {
        val zone = ZoneId.systemDefault()
        val locale = LocalConfiguration.current.locales[0]
        val points = chargePoints(data, charge?.level ?: -1)
        // Оценка системы — до полного разряда; на зарядке оценка относится к зарядке, проекции разряда нет
        val end = if (!plugged && remaining > 0) data.nowMs + remaining else data.nowMs
        ChartBox {
            ChargeChart(
                points = points,
                startMs = data.unplugAt,
                nowMs = data.nowMs,
                endMs = end,
                startLabel = timeLabel(data.unplugAt, zone, locale),
                endLabel = timeLabel(end, zone, locale),
            )
        }
    }
    }
    data.usage?.let { UsageSummary(it, openDetails, onApp) }
}

/** «Использование аккумулятора: N %» и три самых прожорливых приложения. */
@Composable
private fun UsageSummary(usage: BatteryUsage, openDetails: () -> Unit, onApp: (AppUsage, BatteryUsage) -> Unit) {
    val colors = LocalOneColors.current
    RowDivider()
    Text(
        stringResource(R.string.battery_summary_used, usage.dischargePercent),
        color = colors.text,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().quietClick(openDetails).padding(horizontal = Gutter, vertical = 16.dp),
    )
    for (app in usage.apps.take(3)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { onApp(app, usage) }.padding(horizontal = Gutter, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(app.iconPackage)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, color = colors.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(appTimeText(app), color = colors.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            AppUsageValue(app, usage)
        }
    }
    Spacer(Modifier.height(10.dp))
}
