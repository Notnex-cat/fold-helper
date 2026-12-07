@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.notnex.foldhelper.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.AppUsage
import com.notnex.foldhelper.BatteryAppDayStore
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.BatteryHistoryStore
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.BatteryUsageReader
import com.notnex.foldhelper.BatteryUsageResult
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Shell
import com.notnex.foldhelper.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val Gutter = 20.dp

/** День (сколько дней назад), который сводка просит открыть в подробностях; -1 — сегодня. */
internal var pendingUsageDay = -1

/** Подстраница «Расход батареи»: за выбранный день по экранам Fold и по приложениям. */
@Composable
internal fun BatteryUsageSection(modifier: Modifier, state: UiState, refresh: Int) {
    val activity = LocalContext.current
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<BatteryUsageResult?>(null) }
    var loading by remember { mutableStateOf(true) }
    var manual by remember { mutableIntStateOf(0) }
    var grantError by remember { mutableStateOf<String?>(null) }
    // Приложение, чьи подробности открыты в листе; переживает поворот
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // Корзины истории заряда из хранилища и выбранный день: 0 — сегодня, 1 — вчера и так далее
    var history by remember { mutableStateOf<List<BatteryBucket>>(emptyList()) }
    // День, выбранный в сводке «Батареи», открывается сразу; дальше живёт своим состоянием
    var daysAgo by rememberSaveable { mutableIntStateOf(pendingUsageDay.coerceAtLeast(0).also { pendingUsageDay = -1 }) }
    // Выбранное двухчасовое окно выбранного дня (0..11), -1 — весь день; сбрасывается при смене дня
    var window by rememberSaveable { mutableIntStateOf(-1) }
    // Начало текущего цикла заряда: раньше него данных по окнам нет
    var cycleStart by remember { mutableLongStateOf(Long.MAX_VALUE) }
    // refresh и manual, для которых история уже снята: при смене дня её заново снимать не нужно
    val synced = remember { intArrayOf(-1, -1) }

    // refresh растёт пачкой при возврате в приложение (например, из настроек доступа): ждём, пока он уляжется
    var remaining by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(refresh, manual, daysAgo, window) {
        loading = true
        if (synced[0] != refresh || synced[1] != manual) {
            delay(250)
            // История заряда и расход по суткам копятся для графиков; сбой не должен ломать остальной экран
            try {
                history = withContext(Dispatchers.IO) {
                    BatteryHistoryStore.collect(context)
                    BatteryHistoryStore.schedule(context)
                    BatteryHistoryStore.read(context)
                }
                // Оценка остатка для проекции на графике уровня есть только в запросе «с последней зарядки»
                remaining = withContext(Dispatchers.IO) { BatteryUsageReader.load(context).usage?.timeRemainingMs ?: -1L }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "battery history: collect failed", e)
            }
            synced[0] = refresh
            synced[1] = manual
        }
        cycleStart = BatteryHistoryStore.cycle(context)?.start ?: Long.MAX_VALUE
        val day = LocalDate.now(ZoneId.systemDefault()).minusDays(daysAgo.coerceIn(0, HISTORY_DAYS - 1).toLong())
        val dayStart = day.atStartOfDay(ZoneId.systemDefault())
        result = if (window in 0 until 24 / WINDOW_HOURS) {
            BatteryAppDayStore.loadWindow(context, dayStart.plusHours((window * WINDOW_HOURS).toLong()).toInstant().toEpochMilli())
        } else {
            BatteryAppDayStore.loadDay(context, dayStart.toInstant().toEpochMilli())
        }
        loading = false
    }

    val failedText = stringResource(R.string.battery_usage_access_failed)
    fun allow() {
        grantError = null
        if (state.shizukuAllowed) {
            scope.launch {
                try {
                    val code = Shell.use(context) { it.setAppOp(context.packageName, "GET_USAGE_STATS", "allow") }
                    if (code == 0) manual++ else grantError = failedText
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "usage access grant failed", e)
                    grantError = e.message ?: failedText
                }
            }
        } else {
            val page = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            try {
                activity.startActivity(Intent(page).setData(Uri.parse("package:${context.packageName}")))
            } catch (e: ActivityNotFoundException) {
                // Не на всех прошивках страница принимает пакет; нет и общей — сказать, а не упасть
                try {
                    activity.startActivity(page)
                } catch (missing: ActivityNotFoundException) {
                    grantError = failedText
                }
            }
        }
    }

    val zone = ZoneId.systemDefault()
    val locale = LocalConfiguration.current.locales[0]
    val days = remember(history) { historyDays(history, LocalDate.now(zone), zone) }
    val selected = (days.lastIndex - daysAgo).coerceIn(0, days.lastIndex)
    fun selectDay(index: Int) {
        daysAgo = days.lastIndex - index
        window = -1
    }
    val dayStart = days[selected].date.atStartOfDay(zone)
    // Окно доступно, если оно начинается внутри текущего цикла и уже началось
    fun windowAvailable(w: Int): Boolean {
        val start = dayStart.plusHours((w * WINDOW_HOURS).toLong()).toInstant().toEpochMilli()
        return start >= cycleStart && start < System.currentTimeMillis()
    }

    val loaded = result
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
            } else {
                if (!loaded.usageAccess) {
                    wide("#access") {
                        Spacer(Modifier.height(12.dp))
                        OneCard {
                            InfoRow(
                                stringResource(R.string.battery_usage_access_title),
                                grantError ?: stringResource(R.string.battery_usage_access_note),
                            ) {
                                PillButton(stringResource(R.string.allow), filled = true, onClick = ::allow)
                            }
                        }
                    }
                }
                if (history.isEmpty()) {
                    wide("#history_empty") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { InfoRow(stringResource(R.string.battery_history_empty)) }
                    }
                } else {
                    // Выбор дня остаётся наверху при прокрутке; фон закрывает проходящие под ним карточки
                    stickyHeader(key = "#days") {
                        Box(Modifier.fillMaxWidth().background(LocalOneColors.current.background), contentAlignment = Alignment.TopCenter) {
                            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                                OneCard { DayPicker(days, selected, locale, ::selectDay) }
                            }
                        }
                    }
                    wide("#level") {
                        Spacer(Modifier.height(12.dp))
                        OneCard {
                            ChartTitle(stringResource(R.string.battery_level_title))
                            ChartBox { LevelChart(days[selected], loaded.usage, remaining) }
                        }
                    }
                    wide("#day_usage") {
                        Spacer(Modifier.height(12.dp))
                        OneCard {
                            DayUsageCard(
                                days, selected, locale, window, ::windowAvailable, ::selectDay,
                                usage = loaded.usage,
                                caption = loaded.usage?.takeIf { window >= 0 }
                                    ?.let { periodText(it, days[selected].date, window, locale, "d MMMM") },
                                onWindow = { window = if (window == it) -1 else it },
                            )
                        }
                    }
                }
                val usage = loaded.usage
                if (usage == null) {
                    wide("#unavailable") {
                        Spacer(Modifier.height(12.dp))
                        OneCard {
                            // Причины нет — запрос удался, но за этот день данных нет
                            if (loaded.reason != null) {
                                InfoRow(stringResource(R.string.battery_usage_unavailable), loaded.reason)
                            } else {
                                InfoRow(stringResource(if (window >= 0) R.string.battery_period_no_data else R.string.battery_day_no_data))
                            }
                        }
                    }
                } else {
                    wide("#screens") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { ScreensCard(usage) }
                    }
                    wide("#apps_title") { SectionTitle(stringResource(R.string.battery_usage_apps)) }
                    itemsIndexed(usage.apps, key = { _, app -> app.key }) { index, app ->
                        CardCell(top = index == 0, bottom = index == usage.apps.lastIndex, divider = index > 0) {
                            AppUsageRow(app, usage) { opened = app.key }
                        }
                    }
                    if (usage.screens != null) wide("#note") { Caption(stringResource(R.string.battery_usage_estimate_note)) }
                }
            }
            item(key = "#bottom") { Spacer(Modifier.height(24.dp).navigationBarsPadding()) }
        }
        // Лист вне списка: прокрутка не должна его закрывать
        val sheetUsage = loaded?.usage
        val sheetApp = sheetUsage?.apps?.firstOrNull { it.key == opened }
        if (sheetUsage != null && sheetApp != null) {
            AppUsageSheet(sheetApp, sheetUsage, periodText(sheetUsage, days[selected].date, window, locale, "d MMM")) { opened = null }
        }
    }
}

/**
 * Период, за который собран [usage]: дата выбранного дня по шаблону [dayPattern] или, если выбрано окно [window]
 * (-1 — день целиком), дата и часы окна («30 нояб., 14:00–16:00»).
 */
@Composable
internal fun periodText(usage: BatteryUsage, date: LocalDate, window: Int, locale: Locale, dayPattern: String): String {
    if (window !in 0 until 24 / WINDOW_HOURS) return date.format(DateTimeFormatter.ofPattern(dayPattern, locale))
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    val zone = ZoneId.systemDefault()
    fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(time)
    val start = usage.startMs
    return stringResource(
        R.string.battery_period_range,
        date.format(DateTimeFormatter.ofPattern("d MMM", locale)), at(start), at(start + WINDOW_HOURS * 3_600_000L),
    )
}

/** Внутренний экран, внешний экран и сон; без доступа к статистике использования — только экран и сон. */
@Composable
private fun ScreensCard(usage: BatteryUsage) {
    val screens = usage.screens
    if (screens != null) {
        val total = usage.innerMah + usage.coverMah + usage.screenOffMah
        ScreenRow(stringResource(R.string.battery_usage_inner), durationText(screens.innerMs), usage.innerMah, total, BatteryPalette.inner)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_cover), durationText(screens.coverMs), usage.coverMah, total, BatteryPalette.cover)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_sleep), durationText(screens.offMs), usage.screenOffMah, total, BatteryPalette.sleep)
    } else {
        val total = usage.deviceMah
        ScreenRow(stringResource(R.string.battery_usage_screen_on), null, usage.screenOnMah, total, BatteryPalette.inner)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_sleep), null, usage.screenOffMah, total, BatteryPalette.sleep)
    }
}

/** Название с цветной точкой, время и расход, а под ними тонкая полоса доли от всех строк карточки того же цвета. */
@Composable
private fun ScreenRow(title: String, time: String?, mah: Double, total: Double, color: Color) {
    val colors = LocalOneColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Text(title, Modifier.weight(1f), color = colors.text, fontSize = 17.sp)
            if (time != null) Text(time, color = colors.text, fontSize = 17.sp)
        }
        Text(mahText(mah), color = colors.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.field)) {
            Box(
                Modifier.fillMaxWidth(if (total > 0) (mah / total).toFloat().coerceIn(0f, 1f) else 0f)
                    .fillMaxHeight().clip(CircleShape).background(color),
            )
        }
    }
}

/**
 * Подзаголовок строки приложения: время на экране, если оно от минуты; иначе общее время использования
 * (экран и фон), если оно от минуты; иначе «менее минуты на экране».
 */
@Composable
internal fun appTimeText(app: AppUsage): String = when {
    app.screenMs >= 60_000 -> stringResource(R.string.battery_app_on_screen, durationText(app.screenMs))
    app.usedMs >= 60_000 -> stringResource(R.string.battery_app_used_time, durationText(app.usedMs))
    else -> stringResource(R.string.battery_app_less_than_minute)
}

/**
 * База процентов приложений, мА·ч. Как у Samsung, процент приложения — сколько процентов всего аккумулятора оно съело,
 * поэтому сумма по приложениям близка к расходу за день. На Fold7 4 дек.: Галерея 44 мА·ч / 4400 = 1,0 %, как у Samsung.
 * Нет ёмкости — прежняя база, расход устройства.
 */
internal fun shareBaseMah(usage: BatteryUsage): Double =
    if (usage.capacityMah > 0) usage.capacityMah else usage.deviceMah

/** Доля приложения от ёмкости аккумулятора, %. */
internal fun appShare(app: AppUsage, usage: BatteryUsage): Double {
    val base = shareBaseMah(usage)
    return if (base > 0) app.totalMah / base * 100 else 0.0
}

/** Процент с одним знаком после запятой по локали интерфейса: «16,4 %». */
@Composable
internal fun percentText(value: Double): String {
    val locale = LocalConfiguration.current.locales[0]
    return stringResource(R.string.battery_usage_percent_decimal, String.format(locale, "%.1f", value))
}

/** Справа в строке приложения: доля крупно и под ней мелко мА·ч. */
@Composable
internal fun AppUsageValue(app: AppUsage, usage: BatteryUsage) {
    val colors = LocalOneColors.current
    Column(horizontalAlignment = Alignment.End) {
        Text(percentText(appShare(app, usage)), color = colors.text, fontSize = 17.sp, lineHeight = 22.sp, maxLines = 1)
        Text(mahText(app.totalMah), color = colors.secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1)
    }
}

/** Строка приложения; по нажатию открывается лист с подробностями. */
@Composable
internal fun AppUsageRow(app: AppUsage, usage: BatteryUsage, onClick: () -> Unit) {
    val colors = LocalOneColors.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.iconPackage)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, color = colors.text, fontSize = 17.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(appTimeText(app), color = colors.secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        AppUsageValue(app, usage)
    }
}

/**
 * Потребление за выбранный день: итог, время экрана, неделя и часы; [window] — выбранное окно по часам (-1 — нет).
 * Процент берётся из [usage] (как в сводке и у Samsung), пока он не загружен — из корзин истории; [caption] — период окна.
 */
@Composable
private fun DayUsageCard(
    days: List<DayHistory>,
    selected: Int,
    locale: Locale,
    window: Int,
    windowAvailable: (Int) -> Boolean,
    onSelect: (Int) -> Unit,
    usage: BatteryUsage?,
    caption: String?,
    onWindow: (Int) -> Unit,
) {
    val colors = LocalOneColors.current
    val day = days[selected]
    // С выбранным окном время экрана и расход по истории — за полчаса этого окна, а не за весь день
    val windowSlots = if (window in 0 until 24 / WINDOW_HOURS) {
        day.slots.subList(window * WINDOW_HOURS * 2, (window + 1) * WINDOW_HOURS * 2).filterNotNull()
    } else {
        null
    }
    val drop = windowSlots?.sumOf { it.drop } ?: day.drop
    val screenOnMs = windowSlots?.sumOf { it.screenOnMs } ?: day.screenOnMs
    val screenOffMs = windowSlots?.sumOf { it.screenOffMs } ?: day.screenOffMs
    if (day.hasData) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
            if (caption != null) Text(caption, color = colors.secondary, fontSize = 13.sp)
            Text(
                stringResource(R.string.battery_day_usage, usage?.dischargePercent ?: drop),
                color = colors.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.battery_day_screen_on, durationText(screenOnMs)),
                color = colors.secondary,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                stringResource(R.string.battery_day_screen_off, durationText(screenOffMs)),
                color = colors.secondary,
                fontSize = 15.sp,
            )
            if (usage != null) {
                Text(
                    stringResource(R.string.battery_day_used_mah, mahText(usage.usedMah)),
                    color = colors.secondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        RowDivider()
    }
    ChartTitle(stringResource(R.string.battery_week_title))
    ChartBox { WeekChart(days, selected, locale, onSelect) }
    RowDivider()
    ChartTitle(stringResource(R.string.battery_hours_title))
    ChartBox { HoursChart(day, window, windowAvailable, onWindow) }
}

/** Число мА·ч: без дробной части от 10, иначе с одним знаком. */
internal fun plain(mah: Double): String = String.format(Locale.getDefault(), if (mah >= 10) "%.0f" else "%.1f", mah)

@Composable
internal fun mahText(mah: Double): String = stringResource(R.string.battery_unit_mah, plain(mah))

@Composable
internal fun durationText(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(0)
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours > 0 && rest > 0 -> stringResource(R.string.duration_h_m, hours, rest)
        hours > 0 -> stringResource(R.string.duration_h, hours)
        else -> stringResource(R.string.duration_m, rest)
    }
}
