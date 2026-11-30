package com.notnex.foldhelper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.BatteryBucket
import com.notnex.foldhelper.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Сколько дней показывает выбор дня и график недели (сегодня и шесть предыдущих). */
internal const val HISTORY_DAYS = 7

private const val SLOTS_PER_DAY = 48
private val ChargingColor = Color(0xFF34B78F)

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
                            .background(if (chosen) colors.accent else Color.Transparent)
                            .clickable(role = Role.Button) { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            day.date.dayOfMonth.toString(),
                            color = when {
                                chosen -> colors.background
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

/** Столбик графика; [empty] — данных нет, рисуется тонкая заглушка. */
internal class Bar(val value: Float, val color: Color, val empty: Boolean = false)

/** Пунктирная линия на уровне [value] с подписью справа. */
internal class Guide(val value: Float, val label: String? = null)

private val AxisWidth = 38.dp
private val LabelsHeight = 20.dp

/**
 * Столбчатый график на Canvas. Справа поле под подписи оси Y ([yLabels] — значения, у которых проведены линии)
 * и подписи пунктиров; снизу — подписи оси X ([xLabels]: номер столбика и текст). Нажатие на столбик — [onBarClick].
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
    onBarClick: ((Int) -> Unit)? = null,
) {
    val colors = LocalOneColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.secondary, fontSize = 11.sp)
    val click by rememberUpdatedState(onBarClick)
    var chart = modifier.fillMaxWidth().height(height)
    if (onBarClick != null) {
        chart = chart.pointerInput(bars.size) {
            detectTapGestures { tap ->
                val slot = (size.width - AxisWidth.toPx()) / bars.size
                val index = (tap.x / slot).toInt()
                if (tap.x >= 0 && index in bars.indices) click?.invoke(index)
            }
        }
    }
    Canvas(chart) {
        val axis = AxisWidth.toPx()
        val top = 6.dp.toPx()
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
        val radius = CornerRadius(min(barW / 2f, 3.dp.toPx()))
        bars.forEachIndexed { index, bar ->
            val barH = if (bar.empty) minHeight else max(plotH * (bar.value / maxValue).coerceIn(0f, 1f), minHeight)
            drawRoundRect(
                color = if (bar.empty) colors.field else bar.color,
                topLeft = Offset(index * slotW + (slotW - barW) / 2f, bottom - barH),
                size = Size(barW, barH),
                cornerRadius = radius,
            )
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (guide in guides) {
            val y = yOf(guide.value)
            drawLine(colors.secondary, Offset(0f, y), Offset(plotW, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            if (guide.label != null) label(guide.label, plotW + 6.dp.toPx(), y)
        }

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

/** Уровень заряда по полчасам выбранного дня: зарядка зелёная, пунктир на 90 %. */
@Composable
internal fun LevelChart(day: DayHistory) {
    val colors = LocalOneColors.current
    val bars = day.slots.map { bucket ->
        if (bucket == null) Bar(0f, colors.accent, empty = true)
        else Bar(bucket.level.toFloat(), if (bucket.charging) ChargingColor else colors.accent)
    }
    BarChart(
        bars = bars,
        maxValue = 100f,
        yLabels = listOf(0f, 50f, 100f),
        xLabels = listOf(0, 12, 24, 36).map { it to (it / 2).toString() },
        guides = listOf(Guide(90f)),
        barFill = 0.6f,
    )
}

/** Расход по дням недели (без [onSelect] — только показ); выбранный день ярче остальных, пунктир — среднее по дням с данными, кроме сегодняшнего. */
@Composable
internal fun WeekChart(days: List<DayHistory>, selected: Int, locale: Locale, onSelect: ((Int) -> Unit)? = null) {
    val colors = LocalOneColors.current
    val top = niceMax(days.maxOf { it.drop }, 10, 5)
    val past = days.dropLast(1).filter { it.hasData }
    BarChart(
        bars = days.mapIndexed { index, day ->
            Bar(day.drop.toFloat(), colors.accent.copy(alpha = if (index == selected) 1f else 0.4f), empty = !day.hasData)
        },
        maxValue = top.toFloat(),
        yLabels = listOf(0f, top.toFloat()),
        xLabels = days.mapIndexed { index, day -> index to day.date.dayOfWeek.getDisplayName(DateTextStyle.SHORT, locale) },
        centerLabels = true,
        guides = if (past.isEmpty()) emptyList() else {
            listOf(Guide(past.sumOf { it.drop }.toFloat() / past.size, stringResource(R.string.battery_average)))
        },
        barFill = 0.5f,
        onBarClick = onSelect,
    )
}

/** Расход по часам выбранного дня. */
@Composable
internal fun HoursChart(day: DayHistory) {
    val colors = LocalOneColors.current
    val hours = (0 until 24).map { hour ->
        val a = day.slots[hour * 2]
        val b = day.slots[hour * 2 + 1]
        Pair(if (a == null && b == null) null else (a?.drop ?: 0) + (b?.drop ?: 0), hour)
    }
    val top = niceMax(hours.maxOf { it.first ?: 0 }, 4, 2)
    BarChart(
        bars = hours.map { (drop, _) -> Bar((drop ?: 0).toFloat(), colors.accent, empty = drop == null) },
        maxValue = top.toFloat(),
        yLabels = listOf(0f, top.toFloat()),
        xLabels = listOf(0, 6, 12, 18).map { it to it.toString() },
        barFill = 0.6f,
    )
}

/**
 * Уровень заряда с момента отключения зарядки: площадь по [points] (время мс и уровень %, по возрастанию, последняя —
 * «сейчас») и, если [endMs] позже [nowMs], пунктирная оценка до 0 %. Ось Y справа: 0, 90 и 100, пунктир на 90.
 * [startLabel] и [endLabel] — подписи начала и конца оси времени.
 */
@Composable
internal fun ChargeChart(
    points: List<Pair<Long, Float>>,
    startMs: Long,
    nowMs: Long,
    endMs: Long,
    startLabel: String,
    endLabel: String,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
) {
    val colors = LocalOneColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.secondary, fontSize = 11.sp)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val top = 6.dp.toPx()
        val plotW = size.width - AxisWidth.toPx()
        val plotH = size.height - LabelsHeight.toPx() - top
        val bottom = top + plotH
        val span = max(endMs - startMs, 60_000L).toFloat()
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        fun xOf(time: Long) = plotW * ((time - startMs) / span).coerceIn(0f, 1f)
        fun yOf(level: Float) = top + plotH * (1f - (level / 100f).coerceIn(0f, 1f))

        fun label(text: String, x: Float, centerY: Float) {
            val measured = measurer.measure(text, labelStyle)
            drawText(measurer, text, Offset(x, centerY - measured.size.height / 2f), labelStyle)
        }

        for (level in listOf(0f, 100f)) {
            drawLine(colors.divider, Offset(0f, yOf(level)), Offset(plotW, yOf(level)), strokeWidth = 1.dp.toPx())
        }
        for (level in listOf(0f, 90f, 100f)) label(level.toInt().toString(), plotW + 6.dp.toPx(), yOf(level))

        if (points.isNotEmpty()) {
            val first = points.first()
            val last = points.last()
            val line = Path().apply {
                moveTo(xOf(first.first), yOf(first.second))
                for ((time, level) in points.drop(1)) lineTo(xOf(time), yOf(level))
            }
            val area = Path().apply {
                moveTo(xOf(first.first), bottom)
                for ((time, level) in points) lineTo(xOf(time), yOf(level))
                lineTo(xOf(last.first), bottom)
                close()
            }
            drawPath(area, colors.accent.copy(alpha = 0.3f))
            drawPath(line, colors.accent, style = Stroke(width = 2.dp.toPx()))
            // Оценка: прямая от текущего уровня до нуля к моменту, который назвала система
            if (endMs > last.first) {
                val fill = Path().apply {
                    moveTo(xOf(last.first), yOf(last.second))
                    lineTo(xOf(endMs), bottom)
                    lineTo(xOf(last.first), bottom)
                    close()
                }
                val estimate = Path().apply {
                    moveTo(xOf(last.first), yOf(last.second))
                    lineTo(xOf(endMs), bottom)
                }
                drawPath(fill, colors.accent.copy(alpha = 0.1f))
                drawPath(
                    estimate, colors.accent.copy(alpha = 0.7f),
                    style = Stroke(width = 2.dp.toPx(), pathEffect = dash),
                )
            }
        }

        drawLine(colors.secondary, Offset(0f, yOf(90f)), Offset(plotW, yOf(90f)), strokeWidth = 1.dp.toPx(), pathEffect = dash)

        drawText(measurer, startLabel, Offset(0f, bottom + 4.dp.toPx()), labelStyle)
        val endWidth = measurer.measure(endLabel, labelStyle).size.width
        drawText(measurer, endLabel, Offset(plotW - endWidth, bottom + 4.dp.toPx()), labelStyle)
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
