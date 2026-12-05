package com.notnex.foldhelper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Сколько дней показывает выбор дня и график недели (сегодня и шесть предыдущих). */
internal const val HISTORY_DAYS = 7

private const val SLOTS_PER_DAY = 48

/** Окно выбора по графику часов: два часа, 12 окон в сутках. */
internal const val WINDOW_HOURS = 2

/**
 * Цвета экранов батареи: роли динамической схемы Material You (не одно primary, иначе при сером акценте всё
 * чёрно-белое). Читаются в composable и передаются в Canvas значениями.
 */
internal object BatteryPalette {
    /** Расход: столбик сверху primary, к низу бледнее ([fade]). */
    val usage: Color @Composable get() = MaterialTheme.colorScheme.primary

    /** Сегодняшний день в неделе. */
    val today: Color @Composable get() = MaterialTheme.colorScheme.tertiary
    val level: Color @Composable get() = MaterialTheme.colorScheme.primary
    /** Зарядка — смысловой зелёный, как у Samsung: роли Material You бывают слишком близки к уровню. */
    val charging: Color @Composable get() = Color(0xFF34B78F)

    /** Внутренний экран, внешний экран, сон. */
    val inner: Color @Composable get() = MaterialTheme.colorScheme.primary
    val cover: Color @Composable get() = MaterialTheme.colorScheme.tertiary
    val sleep: Color @Composable get() = MaterialTheme.colorScheme.secondary

    /** Выбранный день (кружок) и подсветка выбранного часа. */
    val selected: Color @Composable get() = MaterialTheme.colorScheme.primary
    val onSelected: Color @Composable get() = MaterialTheme.colorScheme.onPrimary

    /** Низ градиента столбика. */
    fun fade(color: Color): Color = color.copy(alpha = color.alpha * 0.6f)

    /** Точки компонентов в листе приложения: роли схемы по кругу. */
    @Composable
    fun component(index: Int): Color {
        val scheme = MaterialTheme.colorScheme
        val roles = listOf(
            scheme.primary, scheme.tertiary, scheme.secondary,
            scheme.primaryContainer, scheme.tertiaryContainer, scheme.secondaryContainer,
        )
        return roles[index % roles.size]
    }
}

/** Полчаса суток по местному времени: 0..47. */
private fun slotOf(bucket: BatteryBucket, zone: ZoneId): Int {
    val local = Instant.ofEpochMilli(bucket.start).atZone(zone)
    return local.hour * 2 + local.minute / 30
}

/** Корзины одного календарного дня и итоги по ним. */
internal class DayHistory(val date: LocalDate, val buckets: List<BatteryBucket>, zone: ZoneId) {
    val hasData: Boolean get() = buckets.isNotEmpty()
    val drop: Int = buckets.sumOf { it.drop }
    val screenOnMs: Long = buckets.sumOf { it.screenOnMs }
    val screenOffMs: Long = buckets.sumOf { it.screenOffMs }

    /** Корзины по полу-часам суток; null — данных нет. */
    val slots: List<BatteryBucket?> = ArrayList<BatteryBucket?>(SLOTS_PER_DAY).also { list ->
        repeat(SLOTS_PER_DAY) { list.add(null) }
        for (bucket in buckets) list[slotOf(bucket, zone)] = bucket
    }
}

/** Последние [HISTORY_DAYS] дней, старый первым: корзины хранилища разложены по дням по местному времени. */
internal fun historyDays(buckets: List<BatteryBucket>, today: LocalDate, zone: ZoneId): List<DayHistory> {
    val byDay = buckets.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
    return (HISTORY_DAYS - 1 downTo 0).map { ago ->
        val date = today.minusDays(ago.toLong())
        DayHistory(date, byDay[date].orEmpty(), zone)
    }
}

/** «30 нояб.» и, у сегодняшнего и вчерашнего дня, «Сегодня» или «Вчера»; ниже ряд чисел месяца, выбранное — в круге. */
@Composable
internal fun DayPicker(days: List<DayHistory>, selected: Int, locale: Locale, onSelect: (Int) -> Unit) {
    val colors = LocalOneColors.current
    val date = days[selected].date
    val marker = when (selected) {
        days.lastIndex -> stringResource(R.string.battery_day_today)
        days.lastIndex - 1 -> stringResource(R.string.battery_day_yesterday)
        else -> null
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp)) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                date.format(DateTimeFormatter.ofPattern("d MMM", locale)),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (marker != null) {
                Spacer(Modifier.width(8.dp))
                Text(marker, color = colors.secondary, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            days.forEachIndexed { index, day ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val chosen = index == selected
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .background(if (chosen) BatteryPalette.selected else Color.Transparent)
                            .clickable(role = Role.Button) { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            day.date.dayOfMonth.toString(),
                            color = when {
                                chosen -> BatteryPalette.onSelected
                                day.hasData -> colors.text
                                else -> colors.secondary
                            },
                            fontSize = 15.sp,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

/** Столбик графика; [empty] — данных нет, рисуется тонкая заглушка. [color] — низ, [top] — верх вертикального градиента. */
internal class Bar(val value: Float, val color: Color, val empty: Boolean = false, val top: Color = color)

/**
 * Пунктирная линия на уровне [value]. С [label] справа рисуются число и под ним плашка с подписью (среднее),
 * между подписями максимума и нуля так, чтобы они не налезали друг на друга.
 */
internal class Guide(val value: Float, val label: String? = null)

private val AxisWidth = 38.dp
private val LabelsHeight = 20.dp

/**
 * Столбчатый график на Canvas. Справа поле под подписи оси Y ([yLabels] — значения, у которых проведены линии)
 * и подписи пунктиров; снизу — подписи оси X ([xLabels]: номер столбика и текст). Нажатие на столбик — [onBarClick], на зону оси справа — [onAxisClick].
 * [overlay] дорисовывает поверх столбиков: получает ширину поля графика, верх и высоту поля.
 */
@Composable
internal fun BarChart(
    bars: List<Bar>,
    maxValue: Float,
    yLabels: List<Float>,
    xLabels: List<Pair<Int, String>>,
    modifier: Modifier = Modifier,
    centerLabels: Boolean = false,
    guides: List<Guide> = emptyList(),
    barFill: Float = 0.7f,
    height: Dp = 150.dp,
    highlight: Int = -1,
    highlightSpan: Int = 1,
    highlightColor: Color = Color.Unspecified,
    axisWidth: Dp = AxisWidth,
    topPadding: Dp = 6.dp,
    overlay: (DrawScope.(plotW: Float, top: Float, plotH: Float) -> Unit)? = null,
    onBarClick: ((Int) -> Unit)? = null,
    onAxisClick: (() -> Unit)? = null,
) {
    val colors = LocalOneColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.secondary, fontSize = 11.sp)
    val click by rememberUpdatedState(onBarClick)
    val axisClick by rememberUpdatedState(onAxisClick)
    var chart = modifier.fillMaxWidth().height(height)
    if (onBarClick != null || onAxisClick != null) {
        chart = chart.pointerInput(bars.size, onBarClick != null, onAxisClick != null) {
            detectTapGestures { tap ->
                // Зона оси справа (подписи максимума, среднего и нуля) — отдельное нажатие
                if (tap.x >= size.width - axisWidth.toPx()) {
                    axisClick?.invoke()
                    return@detectTapGestures
                }
                if (click == null) return@detectTapGestures
                val slot = (size.width - axisWidth.toPx()) / bars.size
                val index = (tap.x / slot).toInt()
                if (tap.x >= 0 && index in bars.indices) click?.invoke(index)
            }
        }
    }
    Canvas(chart) {
        val axis = axisWidth.toPx()
        val top = topPadding.toPx()
        val plotW = size.width - axis
        val plotH = size.height - LabelsHeight.toPx() - top
        val bottom = top + plotH
        fun yOf(value: Float) = top + plotH * (1f - (value / maxValue).coerceIn(0f, 1f))

        fun label(text: String, x: Float, centerY: Float) {
            val measured = measurer.measure(text, labelStyle)
            drawText(measurer, text, Offset(x, centerY - measured.size.height / 2f), labelStyle)
        }

        for (value in yLabels) {
            val y = yOf(value)
            drawLine(colors.divider, Offset(0f, y), Offset(plotW, y), strokeWidth = 1.dp.toPx())
            label(value.toInt().toString(), plotW + 6.dp.toPx(), y)
        }

        val slotW = plotW / bars.size
        val barW = slotW * barFill
        val minHeight = 2.dp.toPx()
        val radius = CornerRadius(min(barW / 2f, 4.dp.toPx()))
        // Подсветка выбранного столбика: полоса за ним на всю высоту графика
        if (highlight in bars.indices) {
            drawRoundRect(
                color = highlightColor,
                topLeft = Offset(highlight * slotW, top),
                size = Size(slotW * min(highlightSpan, bars.size - highlight), plotH),
                cornerRadius = CornerRadius(min(slotW / 2f, 4.dp.toPx())),
            )
        }
        bars.forEachIndexed { index, bar ->
            val barH = if (bar.empty) minHeight else max(plotH * (bar.value / maxValue).coerceIn(0f, 1f), minHeight)
            val y = bottom - barH
            val topLeft = Offset(index * slotW + (slotW - barW) / 2f, y)
            if (bar.empty) {
                drawRoundRect(colors.field, topLeft, Size(barW, barH), radius)
            } else {
                drawRoundRect(Brush.verticalGradient(listOf(bar.top, bar.color), startY = y, endY = bottom), topLeft, Size(barW, barH), radius)
            }
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (guide in guides) {
            val y = yOf(guide.value)
            drawLine(colors.secondary, Offset(0f, y), Offset(plotW, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            if (guide.label != null) {
                val number = measurer.measure(guide.value.roundToInt().toString(), labelStyle)
                val plate = measurer.measure(guide.label, labelStyle)
                val padX = 4.dp.toPx()
                val padY = 2.dp.toPx()
                val gap = 2.dp.toPx()
                val plateH = plate.size.height + padY * 2
                val blockH = number.size.height + gap + plateH
                // Свободно между подписью максимума сверху и подписью нуля снизу; не помещается — подписей среднего нет
                val freeTop = top + number.size.height / 2f + gap
                val freeBottom = bottom - number.size.height / 2f - gap
                if (blockH <= freeBottom - freeTop) {
                    val blockTop = (y - number.size.height / 2f).coerceIn(freeTop, freeBottom - blockH)
                    val x = plotW + 6.dp.toPx()
                    drawText(measurer, guide.value.roundToInt().toString(), Offset(x, blockTop), labelStyle)
                    val plateTop = blockTop + number.size.height + gap
                    drawRoundRect(
                        colors.field, Offset(x - 2.dp.toPx(), plateTop),
                        Size(plate.size.width + padX * 2, plateH), CornerRadius(plateH / 2f),
                    )
                    drawText(measurer, guide.label, Offset(x - 2.dp.toPx() + padX, plateTop + padY), labelStyle)
                }
            }
        }
        overlay?.invoke(this, plotW, top, plotH)

        for ((index, text) in xLabels) {
            val measured = measurer.measure(text, labelStyle)
            val x = if (centerLabels) {
                index * slotW + (slotW - measured.size.width) / 2f
            } else {
                index * slotW
            }
            drawText(measurer, text, Offset(x, bottom + 4.dp.toPx()), labelStyle)
        }
    }
}

/**
 * Уровень заряда по полчасам выбранного дня: зарядка зелёная, пунктир на 90 %. Для сегодняшнего дня — линия «сейчас»
 * с плашкой уровня и бледная проекция разряда по оценке [usage]. Снизу легенда.
 */
@Composable
internal fun LevelChart(day: DayHistory, usage: BatteryUsage?, remainingMs: Long = -1L) {
    val colors = LocalOneColors.current
    val level = BatteryPalette.level
    val charging = BatteryPalette.charging
    val plateColor = BatteryPalette.selected
    val onPlate = BatteryPalette.onSelected
    val measurer = rememberTextMeasurer()
    val zone = ZoneId.systemDefault()
    val isToday = day.date == LocalDate.now(zone)
    val current = if (isToday) day.buckets.maxByOrNull { it.start } else null
    val plateText = when {
        current == null -> ""
        current.charging -> stringResource(R.string.battery_now_charging, current.level)
        else -> current.level.toString()
    }
    val bars = day.slots.map { bucket ->
        if (bucket == null) Bar(0f, level, empty = true)
        else Bar(bucket.level.toFloat(), if (bucket.charging) charging else level)
    }
    Column {
        BarChart(
            bars = bars,
            maxValue = 100f,
            yLabels = listOf(0f, 90f, 100f),
            xLabels = listOf(0, 12, 24, 36).map { it to (it / 2).toString() },
            guides = listOf(Guide(90f)),
            barFill = 0.6f,
            // Сверху место под плашку «сейчас»
            height = if (current != null) 188.dp else 170.dp,
            topPadding = if (current != null) 24.dp else 6.dp,
            overlay = if (current == null) null else { plotW, top, plotH ->
                val now = System.currentTimeMillis()
                val dayStart = day.date.atStartOfDay(zone).toInstant().toEpochMilli()
                val dayEnd = day.date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                fun xOf(time: Long) = plotW * ((time - dayStart).toFloat() / (dayEnd - dayStart)).coerceIn(0f, 1f)
                fun yOf(value: Float) = top + plotH * (1f - (value / 100f).coerceIn(0f, 1f))
                val xNow = xOf(now)
                // Проекция разряда: прямая от текущего уровня до нуля к названному системой моменту или до конца дня
                // Запрос за отрезок дня оценку не отдаёт: её передают отдельно
                val remaining = remainingMs.takeIf { it > 0 } ?: usage?.timeRemainingMs ?: -1L
                if (remaining > 0 && !current.charging) {
                    val end = min(now + remaining, dayEnd)
                    val endLevel = if (now + remaining <= dayEnd) 0f else current.level * (1f - (dayEnd - now).toFloat() / remaining)
                    val projection = Path().apply {
                        moveTo(xNow, yOf(current.level.toFloat()))
                        lineTo(xOf(end), yOf(endLevel))
                        lineTo(xOf(end), top + plotH)
                        lineTo(xNow, top + plotH)
                        close()
                    }
                    drawPath(projection, level.copy(alpha = 0.25f))
                }
                drawLine(colors.text, Offset(xNow, top), Offset(xNow, top + plotH), strokeWidth = 1.dp.toPx())
                val style = TextStyle(color = onPlate, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                val text = measurer.measure(plateText, style)
                val padX = 6.dp.toPx()
                val padY = 2.dp.toPx()
                val w = text.size.width + padX * 2
                val h = text.size.height + padY * 2
                val left = (xNow - w / 2f).coerceIn(0f, max(plotW - w, 0f))
                val plateTop = top - 2.dp.toPx() - h
                drawRoundRect(plateColor, Offset(left, plateTop), Size(w, h), CornerRadius(h / 2f))
                drawText(measurer, plateText, Offset(left + padX, plateTop + padY), style)
            },
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendItem(level, stringResource(R.string.battery_legend_level))
            Spacer(Modifier.width(16.dp))
            LegendItem(charging, stringResource(R.string.battery_legend_charging))
        }
    }
}

/** Точка цвета [color] и подпись легенды. */
@Composable
private fun LegendItem(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, color = LocalOneColors.current.secondary, fontSize = 12.sp)
    }
}

/**
 * Расход по дням недели (без [onSelect] — только показ); выбранный день ярче остальных, пунктир — среднее по дням с данными,
 * кроме сегодняшнего; нет полных прошлых дней или среднее 0 — линии нет.
 */
@Composable
internal fun WeekChart(days: List<DayHistory>, selected: Int, locale: Locale,
    onSelect: ((Int) -> Unit)? = null,
    onAxisClick: (() -> Unit)? = null,
) {
    val usage = BatteryPalette.usage
    val today = BatteryPalette.today
    val top = niceMax(days.maxOf { it.drop }, 10, 5)
    val past = days.dropLast(1).filter { it.hasData }
    val average = if (past.isEmpty()) 0f else past.sumOf { it.drop }.toFloat() / past.size
    BarChart(
        bars = days.mapIndexed { index, day ->
            // Сегодня — другой цвет схемы; невыбранные дни приглушены
            val base = if (index == days.lastIndex) today else usage
            val alpha = if (index == selected) 1f else 0.45f
            Bar(
                day.drop.toFloat(), BatteryPalette.fade(base.copy(alpha = alpha)),
                empty = !day.hasData, top = base.copy(alpha = alpha),
            )
        },
        maxValue = top.toFloat(),
        yLabels = listOf(0f, top.toFloat()),
        // Одна буква дня недели по локали интерфейса
        xLabels = days.mapIndexed { index, day ->
            index to day.date.dayOfWeek.getDisplayName(DateTextStyle.NARROW_STANDALONE, locale).lowercase(locale)
        },
        centerLabels = true,
        guides = if (average.roundToInt() <= 0) emptyList() else listOf(Guide(average, stringResource(R.string.battery_average))),
        barFill = 0.5f,
        axisWidth = 46.dp,
        onBarClick = onSelect,
        onAxisClick = onAxisClick,
    )
}

/**
 * Расход по часам выбранного дня. Выбор — окнами по [WINDOW_HOURS] часа: нажатие на столбик вызывает [onSelect] с
 * номером окна (0..11), если оно [enabled]; [selectedWindow] (-1 — весь день) подсвечивается полосой в ширину окна.
 */
@Composable
internal fun HoursChart(day: DayHistory, selectedWindow: Int, enabled: (Int) -> Boolean, onSelect: (Int) -> Unit) {
    val usage = BatteryPalette.usage
    val secondary = LocalOneColors.current.secondary
    val isToday = day.date == LocalDate.now(ZoneId.systemDefault())
    val hours = (0 until 24).map { hour ->
        val a = day.slots[hour * 2]
        val b = day.slots[hour * 2 + 1]
        Pair(if (a == null && b == null) null else (a?.drop ?: 0) + (b?.drop ?: 0), hour)
    }
    val top = niceMax(hours.maxOf { it.first ?: 0 }, 4, 2)
    BarChart(
        bars = hours.map { (drop, _) -> Bar((drop ?: 0).toFloat(), BatteryPalette.fade(usage), empty = drop == null, top = usage) },
        maxValue = top.toFloat(),
        yLabels = listOf(0f, top.toFloat()),
        xLabels = listOf(0, 6, 12, 18).map { it to it.toString() },
        barFill = 0.6f,
        highlight = if (selectedWindow >= 0) selectedWindow * WINDOW_HOURS else -1,
        highlightSpan = WINDOW_HOURS,
        highlightColor = BatteryPalette.selected.copy(alpha = 0.25f),
        overlay = if (!isToday) null else { plotW, top, plotH ->
            // Тонкая линия текущего времени
            val x = plotW * (LocalTime.now().toSecondOfDay() / 86_400f)
            drawLine(secondary, Offset(x, top), Offset(x, top + plotH), strokeWidth = 1.dp.toPx())
        },
        onBarClick = { hour -> (hour / WINDOW_HOURS).let { if (enabled(it)) onSelect(it) } },
    )
}

/**
 * Уровень заряда с момента отключения зарядки, как у Samsung: сплошная заливка по [points] (по возрастанию времени,
 * последняя — «сейчас», в [nowMs]; участки зарядки зелёные) и, если задана оценка [remainingMs], бледная проекция до 0 %.
 * Над левым краем плашка с уровнем в момент отключения [startLevel], линия «сейчас» с плашкой текущего уровня,
 * справа шкала 100 и 0. Под графиком «Осталось» и легенда.
 */
@Composable
internal fun ChargeChart(
    points: List<ChargePoint>,
    startLevel: Int,
    nowMs: Long,
    plugged: Boolean,
    remainingMs: Long,
    modifier: Modifier = Modifier,
    height: Dp = 200.dp,
) {
    val colors = LocalOneColors.current
    val level = BatteryPalette.level
    val charging = BatteryPalette.charging
    val plateColor = BatteryPalette.selected
    val onPlate = BatteryPalette.onSelected
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.secondary, fontSize = 11.sp)
    val startText = stringResource(R.string.battery_now_charging, startLevel)
    val nowLevel = points.lastOrNull()?.level?.roundToInt() ?: -1
    val nowText = when {
        nowLevel < 0 -> ""
        plugged -> stringResource(R.string.battery_now_charging, nowLevel)
        else -> stringResource(R.string.battery_usage_percent, nowLevel)
    }
    val projected = !plugged && remainingMs > 0
    val startMs = points.firstOrNull()?.time ?: nowMs
    val endMs = if (projected) nowMs + remainingMs else nowMs
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            // Сверху место под плашку начального уровня, снизу под «(%)» и треугольник «сейчас»
            val top = 28.dp.toPx()
            val plotW = size.width - AxisWidth.toPx()
            val plotH = size.height - LabelsHeight.toPx() - top
            val bottom = top + plotH
            val span = max(endMs - startMs, 60_000L).toFloat()
            fun xOf(time: Long) = plotW * ((time - startMs) / span).coerceIn(0f, 1f)
            fun yOf(value: Float) = top + plotH * (1f - (value / 100f).coerceIn(0f, 1f))

            fun label(text: String, x: Float, centerY: Float) {
                val measured = measurer.measure(text, labelStyle)
                drawText(measurer, text, Offset(x, centerY - measured.size.height / 2f), labelStyle)
            }

            // Заливка: подряд идущие отрезки одного цвета — одним контуром, иначе на стыках видны швы
            fun fillRun(from: Int, to: Int, color: Color) {
                val area = Path().apply {
                    moveTo(xOf(points[from].time), bottom)
                    for (i in from..to) lineTo(xOf(points[i].time), yOf(points[i].level))
                    lineTo(xOf(points[to].time), bottom)
                    close()
                }
                drawPath(area, color)
            }
            if (points.size > 1) {
                var runStart = 0
                for (i in 1 until points.size) {
                    val last = i == points.lastIndex
                    if (last || points[i + 1].charging != points[i].charging) {
                        fillRun(runStart, i, if (points[i].charging) charging else level)
                        runStart = i
                    }
                }
            }
            val xNow = xOf(nowMs)
            val yNow = yOf(points.lastOrNull()?.level ?: 0f)
            // Проекция: прямая от текущего уровня до нуля к моменту, который назвала система, та же заливка бледнее
            if (projected && points.isNotEmpty()) {
                val projection = Path().apply {
                    moveTo(xNow, yNow)
                    lineTo(xOf(endMs), bottom)
                    lineTo(xNow, bottom)
                    close()
                }
                drawPath(projection, level.copy(alpha = 0.35f))
            }

            for (value in listOf(0f, 100f)) {
                drawLine(colors.divider, Offset(0f, yOf(value)), Offset(plotW, yOf(value)), strokeWidth = 1.dp.toPx())
            }
            label("100", plotW + 6.dp.toPx(), yOf(100f))
            label("0", plotW + 6.dp.toPx(), yOf(0f))
            label("(%)", plotW + 6.dp.toPx(), bottom + 12.dp.toPx())

            // Плашка уровня в момент отключения зарядки над левым краем графика
            val startStyle = TextStyle(color = colors.secondary, fontSize = 12.sp)
            val start = measurer.measure(startText, startStyle)
            val padX = 6.dp.toPx()
            val padY = 2.dp.toPx()
            val startH = start.size.height + padY * 2
            val startTop = top - 4.dp.toPx() - startH
            drawRoundRect(
                colors.field, Offset(0f, startTop), Size(start.size.width + padX * 2, startH), CornerRadius(startH / 2f),
            )
            drawText(measurer, startText, Offset(padX, startTop + padY), startStyle)

            if (points.isEmpty()) return@Canvas
            // «Сейчас»: линия на всю высоту, точка на уровне, треугольник у оси и плашка уровня сбоку
            drawLine(colors.text, Offset(xNow, top), Offset(xNow, bottom), strokeWidth = 1.dp.toPx())
            drawCircle(colors.text, 3.dp.toPx(), Offset(xNow, yNow))
            val triangle = Path().apply {
                moveTo(xNow, bottom + 1.dp.toPx())
                lineTo(xNow - 4.dp.toPx(), bottom + 7.dp.toPx())
                lineTo(xNow + 4.dp.toPx(), bottom + 7.dp.toPx())
                close()
            }
            drawPath(triangle, colors.text)
            val nowStyle = TextStyle(color = onPlate, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            val now = measurer.measure(nowText, nowStyle)
            val w = now.size.width + padX * 2
            val h = now.size.height + padY * 2
            val gap = 6.dp.toPx()
            // Справа от линии, а если не помещается — слева
            val left = if (xNow + gap + w <= plotW) xNow + gap else xNow - gap - w
            val plateTop = (yNow - h / 2f).coerceIn(top, max(bottom - h, top))
            drawRoundRect(plateColor, Offset(left, plateTop), Size(w, h), CornerRadius(h / 2f))
            drawText(measurer, nowText, Offset(left + padX, plateTop + padY), nowStyle)
        }
        if (projected) {
            Text(
                stringResource(R.string.battery_remaining, durationText(remainingMs)),
                color = colors.secondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LegendItem(level, stringResource(R.string.battery_legend_battery_level))
            if (projected) LegendItem(level.copy(alpha = 0.35f), stringResource(R.string.battery_legend_estimate))
        }
    }
}

/** Верх шкалы: не меньше [minimum], округлено вверх до кратного [step]. */
private fun niceMax(value: Int, minimum: Int, step: Int): Int = max(minimum, ceil(value / step.toDouble()).toInt() * step)

/** Заголовок графика внутри карточки. */
@Composable
internal fun ChartTitle(text: String) {
    Text(
        text,
        color = LocalOneColors.current.secondary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
    )
}

/** Поля вокруг графика внутри карточки: справа поменьше, подписи оси Y уже занимают место. */
@Composable
internal fun ChartBox(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 12.dp, top = 0.dp)) { content() }
}
