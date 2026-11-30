@file:OptIn(ExperimentalMaterial3Api::class)

package com.notnex.foldhelper.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.AppUsage
import com.notnex.foldhelper.BatteryAppDayStore
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.BatteryHistoryStore
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.BatteryUsageResult
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Shell
import com.notnex.foldhelper.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Gutter = 20.dp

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
    var daysAgo by rememberSaveable { mutableIntStateOf(0) }
    // refresh и manual, для которых история уже снята: при смене дня её заново снимать не нужно
    val synced = remember { intArrayOf(-1, -1) }

    // refresh растёт пачкой при возврате в приложение (например, из настроек доступа): ждём, пока он уляжется
    LaunchedEffect(refresh, manual, daysAgo) {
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "battery history: collect failed", e)
            }
            synced[0] = refresh
            synced[1] = manual
        }
        val day = LocalDate.now(ZoneId.systemDefault()).minusDays(daysAgo.coerceIn(0, HISTORY_DAYS - 1).toLong())
        result = BatteryAppDayStore.loadDay(context, day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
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
                // Не на всех прошивках страница принимает пакет
                activity.startActivity(page)
            }
        }
    }

    val zone = ZoneId.systemDefault()
    val locale = LocalConfiguration.current.locales[0]
    val days = remember(history) { historyDays(history, LocalDate.now(zone), zone) }
    val selected = (days.lastIndex - daysAgo).coerceIn(0, days.lastIndex)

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
                    wide("#days") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { DayPicker(days, selected, locale) { daysAgo = days.lastIndex - it } }
                    }
                    wide("#level") {
                        Spacer(Modifier.height(12.dp))
                        OneCard {
                            ChartTitle(stringResource(R.string.battery_level_title))
                            ChartBox { LevelChart(days[selected]) }
                        }
                    }
                    wide("#day_usage") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { DayUsageCard(days, selected, locale) { daysAgo = days.lastIndex - it } }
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
                                InfoRow(stringResource(R.string.battery_day_no_data))
                            }
                        }
                    }
                } else {
                    wide("#header") {
                        Spacer(Modifier.height(12.dp))
                        OneCard { UsageHeader(usage, days[selected].date, locale) }
                    }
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
        if (sheetUsage != null && sheetApp != null) AppUsageSheet(sheetApp, sheetUsage) { opened = null }
    }
}

/** Дата выбранного дня и сколько за него израсходовано. */
@Composable
private fun UsageHeader(usage: BatteryUsage, date: LocalDate, locale: Locale) {
    val colors = LocalOneColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
        Text(
            date.format(DateTimeFormatter.ofPattern("d MMMM", locale)),
            color = colors.secondary,
            fontSize = 13.sp,
        )
        Text(
            stringResource(
                R.string.battery_usage_used,
                stringResource(R.string.battery_usage_percent, usage.dischargePercent),
                mahText(usage.usedMah),
            ),
            color = colors.text,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Внутренний экран, внешний экран и сон; без доступа к статистике использования — только экран и сон. */
@Composable
private fun ScreensCard(usage: BatteryUsage) {
    val screens = usage.screens
    if (screens != null) {
        val total = usage.innerMah + usage.coverMah + usage.screenOffMah
        ScreenRow(stringResource(R.string.battery_usage_inner), durationText(screens.innerMs), usage.innerMah, total)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_cover), durationText(screens.coverMs), usage.coverMah, total)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_sleep), durationText(screens.offMs), usage.screenOffMah, total)
    } else {
        val total = usage.deviceMah
        ScreenRow(stringResource(R.string.battery_usage_screen_on), null, usage.screenOnMah, total)
        RowDivider()
        ScreenRow(stringResource(R.string.battery_usage_sleep), null, usage.screenOffMah, total)
    }
}

/** Название, время и расход, а под ними тонкая полоса доли от всех строк карточки. */
@Composable
private fun ScreenRow(title: String, time: String?, mah: Double, total: Double) {
    val colors = LocalOneColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = colors.text, fontSize = 17.sp)
            if (time != null) Text(time, color = colors.text, fontSize = 17.sp)
        }
        Text(mahText(mah), color = colors.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.field)) {
            Box(
                Modifier.fillMaxWidth(if (total > 0) (mah / total).toFloat().coerceIn(0f, 1f) else 0f)
                    .fillMaxHeight().clip(CircleShape).background(colors.accent),
            )
        }
    }
}

/** Строка приложения; по нажатию открывается лист с подробностями. */
@Composable
private fun AppUsageRow(app: AppUsage, usage: BatteryUsage, onClick: () -> Unit) {
    val colors = LocalOneColors.current
    val split = if (usage.screens != null) {
        stringResource(R.string.battery_usage_app_split, plain(app.innerMah), plain(app.coverMah), plain(app.offMah))
    } else {
        stringResource(R.string.battery_usage_app_split_no_access, plain(app.onMah), plain(app.offMah))
    }
    val share = if (usage.deviceMah > 0) (app.totalMah / usage.deviceMah * 100).toInt() else 0
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.iconPackage)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, color = colors.text, fontSize = 17.sp, lineHeight = 22.sp)
            Text(split, color = colors.secondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(mahText(app.totalMah), color = colors.text, fontSize = 17.sp, lineHeight = 22.sp)
            Text(
                stringResource(R.string.battery_usage_percent, share),
                color = colors.secondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

/** Потребление за выбранный день: итог, время экрана, неделя и часы. */
@Composable
private fun DayUsageCard(days: List<DayHistory>, selected: Int, locale: Locale, onSelect: (Int) -> Unit) {
    val colors = LocalOneColors.current
    val day = days[selected]
    if (day.hasData) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp)) {
            Text(
                stringResource(R.string.battery_day_usage, day.drop),
                color = colors.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.battery_day_screen_on, durationText(day.screenOnMs)),
                color = colors.secondary,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                stringResource(R.string.battery_day_screen_off, durationText(day.screenOffMs)),
                color = colors.secondary,
                fontSize = 15.sp,
            )
        }
        RowDivider()
    }
    ChartTitle(stringResource(R.string.battery_week_title))
    ChartBox { WeekChart(days, selected, locale, onSelect) }
    RowDivider()
    ChartTitle(stringResource(R.string.battery_hours_title))
    ChartBox { HoursChart(day) }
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
