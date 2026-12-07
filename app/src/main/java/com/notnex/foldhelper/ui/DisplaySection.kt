package com.notnex.foldhelper.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.Animations
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Screens
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val scaleFormat: DecimalFormat
    get() = DecimalFormat("0.##", DecimalFormatSymbols(Locale.getDefault())).apply { roundingMode = RoundingMode.HALF_UP }

@Composable
internal fun scaleLabel(scale: Float): String =
    if (scale == 0f) {
        stringResource(R.string.scale_off)
    } else {
        stringResource(R.string.scale_value, scaleFormat.format(scale))
    }

@Composable
internal fun AnimationsSection(state: UiState, actions: Actions) {
    SectionTitle(stringResource(R.string.animations))
    OneCard {
        state.animationScales.forEachIndexed { index, scale ->
            if (index > 0) RowDivider()
            AnimationSlider(stringResource(Animations.TITLES[index]), stringResource(Animations.DESCRIPTIONS[index]), scale) {
                actions.setAnimationScale(index, it)
            }
        }
    }
    Caption(stringResource(R.string.animations_note))
}

@Composable
private fun AnimationSlider(title: String, description: String, scale: Float, onSet: (Float) -> Unit) {
    // Пока палец на ползунке, значение живёт здесь, а в систему пишется по отпусканию
    var level by remember(scale) { mutableFloatStateOf(scale.coerceIn(0f, Animations.MAX)) }
    InfoRow(title, scaleLabel(level))
    Text(
        description,
        Modifier.padding(start = 20.dp, end = 20.dp).pullUp(6.dp),
        color = LocalOneColors.current.secondary,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    OneSlider(
        value = level,
        range = 0f..Animations.MAX,
        // Целые сотые, чтобы в систему не попало 0.85000004
        onChange = { level = (it / Animations.STEP).roundToInt() * (Animations.STEP * 100).roundToInt() / 100f },
        onFinished = { onSet(level) },
        // У ползунка высота под палец больше видимой дорожки: подтягиваем его к описанию
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp).pullUp(7.dp),
    )
}

/** Сдвигает элемент вверх и уменьшает занятое им место на ту же величину, в отличие от offset. */
private fun Modifier.pullUp(amount: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = amount.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}

@Composable
internal fun ScreensSection(state: UiState, actions: Actions) {
    SectionTitle(stringResource(R.string.screens))
    OneCard {
        val shortSide = minOf(state.widthPx, state.heightPx)
        val dpi = if (state.currentDpi > 0) {
            stringResource(R.string.screen_density, state.currentDpi, shortSide * 160 / state.currentDpi)
        } else {
            ""
        }
        InfoRow(
            stringResource(if (state.here == Screens.INNER) R.string.screen_now_inner else R.string.screen_now_outer),
            stringResource(R.string.screen_size, state.widthPx, state.heightPx, dpi),
        )
        RowDivider()
        SwitchRow(
            stringResource(R.string.screens_own),
            state.autoScreens,
            stringResource(R.string.screens_own_note),
            actions::setAutoScreens,
        )
    }
    Spacer(Modifier.height(12.dp))

    // После складывания открывается вкладка того экрана, на котором пользователь сейчас.
    // Не rememberSaveable: при пересоздании окна он вернул бы вкладку прежнего экрана
    var selected by remember(state.here) { mutableStateOf(state.here) }
    // Выключено — работают настройки системы, один DPI и одна яркость на оба экрана: свои значения не трогаем
    val on = state.autoScreens
    val dim by animateFloatAsState(if (on) 1f else 0.38f, label = "screens")
    Box(Modifier.alpha(dim)) {
        Column {
            Segmented(
                listOf(Screens.INNER to stringResource(R.string.screen_inner), Screens.OUTER to stringResource(R.string.screen_outer)),
                selected,
            ) { selected = it }
            Spacer(Modifier.height(12.dp))
            // Высота вкладок разная (своя яркость есть не у каждой): меняется плавно
            OneCard(Modifier.animateContentSize()) {
                DpiControls(selected, state, actions)
                RowDivider()
                FontControls(selected, state, actions)
                RowDivider()
                BrightnessControls(selected, state, actions)
                RowDivider()
                RotationControls(selected, state, actions)
                RowDivider()
                RefreshControls(selected, state, actions)
            }
        }
        if (!on) {
            // Поверх всего: нажатия до вкладок, ползунков и полей не доходят
            Box(
                Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                },
            )
        }
    }
    Caption(
        stringResource(if (on) R.string.screens_brightness_note else R.string.screens_system_note)
    )
}

@Composable
private fun DpiControls(screen: String, state: UiState, actions: Actions) {
    val colors = LocalOneColors.current
    val values = state.screens.getValue(screen)
    val shortSide = if (screen == Screens.INNER) Screens.INNER_SHORT_SIDE_PX else Screens.OUTER_SHORT_SIDE_PX
    // На внешнем экране выше 540 ширина меньше 320 dp, и часть интерфейсов может поехать
    val range = 280..(if (screen == Screens.INNER) 640 else 600)
    val start = when {
        values.savedDpi > 0 -> values.savedDpi
        screen == state.here && state.currentDpi > 0 -> state.currentDpi
        else -> values.seenDpi
    }.coerceIn(range)

    var text by remember(screen, start) { mutableStateOf(start.toString()) }
    val shown = text.toIntOrNull()?.takeIf { it in range }
    // Пока число в поле набрано не целиком, ползунок стоит на последнем допустимом
    val position = shown ?: start
    fun step(delta: Int) {
        text = (position + delta).coerceIn(range).toString()
    }

    InfoRow(
        stringResource(R.string.dpi),
        if (values.savedDpi > 0) stringResource(R.string.dpi_set, values.savedDpi) else stringResource(R.string.dpi_unchanged),
    ) {
        BasicTextField(
            value = text,
            onValueChange = { input -> text = input.filter(Char::isDigit).take(3) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = LocalTextStyle.current.merge(
                TextStyle(
                    color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
            ),
            cursorBrush = SolidColor(colors.control),
            modifier = Modifier.focusOnTap().width(72.dp).clip(RoundedCornerShape(14.dp))
                .background(colors.field).padding(vertical = 4.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            if (shown != null) stringResource(R.string.dpi_approx, shortSide * 160 / shown) else stringResource(R.string.dpi_range, range.first, range.last),
            color = colors.secondary,
            fontSize = 14.sp,
            modifier = Modifier.width(84.dp),
        )
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton("−", stringResource(R.string.dpi_decrease), size = 36.dp) { step(-1) }
            OneSlider(
                value = position.toFloat(),
                range = range.first.toFloat()..range.last.toFloat(),
                onChange = { text = it.roundToInt().toString() },
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            )
            RoundButton("+", stringResource(R.string.dpi_increase), size = 36.dp) { step(1) }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(stringResource(R.string.reset), Modifier.weight(1f), minHeight = 38.dp) { actions.resetDpi(screen) }
            PillButton(stringResource(R.string.apply), Modifier.weight(1f), filled = true, minHeight = 38.dp) {
                actions.applyDpi(screen, text, range)
            }
        }
    }
}

@Composable
private fun RotationControls(screen: String, state: UiState, actions: Actions) {
    val rotation = state.screens.getValue(screen).rotation
    InfoRow(stringResource(R.string.auto_rotate))
    Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).pullUp(8.dp)) {
        Segmented(
            listOf(
                -1 to stringResource(R.string.rotate_keep),
                1 to stringResource(R.string.rotate_on),
                0 to stringResource(R.string.rotate_off),
            ),
            rotation,
            height = 34.dp,
        ) { actions.setRotation(screen, it) }
    }
}

/** Ползунок по позициям: 0 — «Не менять», дальше [Screens.FONT_SCALES]; значение применяется по отпусканию. */
@Composable
private fun FontControls(screen: String, state: UiState, actions: Actions) {
    val options = listOf(0f) + Screens.FONT_SCALES
    val saved = state.screens.getValue(screen).fontScale
    // Масштаб, заданный в настройках телефона и не совпадающий со списком, показываем ближайшей позицией
    val savedIndex = if (saved <= 0f) 0 else options.indices.drop(1).minBy { abs(options[it] - saved) }
    var index by remember(screen, savedIndex) { mutableIntStateOf(savedIndex) }
    val scale = options[index]
    ValueSlider(
        stringResource(R.string.font_size),
        if (scale == 0f) stringResource(R.string.dpi_unchanged) else stringResource(R.string.font_percent, (scale * 100).roundToInt()),
        index.toFloat(),
        0f..(options.size - 1).toFloat(),
        onChange = { index = it.roundToInt() },
        onFinished = { actions.setFontScale(screen, options[index]) },
    )
}

@Composable
private fun RefreshControls(screen: String, state: UiState, actions: Actions) {
    val values = state.screens.getValue(screen)
    val context = LocalContext.current
    val rates = remember(state.here, state.widthPx, state.heightPx) { Screens.supportedRates(context) }
    if (rates.isEmpty()) return
    RefreshSlider(screen, false, values.minRefresh, rates, actions)
    RefreshSlider(screen, true, values.maxRefresh, rates, actions)
    Caption(stringResource(R.string.refresh_note))
}

/**
 * Дискретный ползунок по индексам: 0 — «Авто», дальше режимы экрана из [rates]. Значение применяется по отпусканию.
 * Сохранённое значение вне списка показывается ближайшим режимом снизу.
 */
@Composable
private fun RefreshSlider(screen: String, max: Boolean, saved: Int, rates: List<Int>, actions: Actions) {
    val options = listOf(0) + rates
    val savedIndex = options.indexOf(Screens.snapRate(rates, saved))
    // Сохранённое значение может измениться само: минимум выше максимума подтягивает максимум
    var index by remember(screen, savedIndex, rates) { mutableIntStateOf(savedIndex) }
    val hz = options[index]
    ValueSlider(
        stringResource(if (max) R.string.refresh_max else R.string.refresh_min),
        if (hz == 0) stringResource(R.string.refresh_auto) else stringResource(R.string.refresh_hz, hz),
        index.toFloat(),
        0f..(options.size - 1).toFloat(),
        onChange = { index = it.roundToInt() },
        onFinished = { actions.setRefreshRate(screen, max, options[index]) },
    )
}

/** Компактные «подпись, значение и ползунок» в плотности блока анимаций; значение применяется по отпусканию. */
@Composable
private fun ValueSlider(
    title: String,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    InfoRow(title, label)
    // У ползунка высота под палец больше видимой дорожки: подтягиваем его к подписи
    OneSlider(
        value = value,
        range = range,
        onChange = onChange,
        onFinished = onFinished,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp).pullUp(10.dp),
    )
}

@Composable
private fun BrightnessControls(screen: String, state: UiState, actions: Actions) {
    val saved = state.screens.getValue(screen).brightness
    var level by remember(screen, saved) {
        mutableFloatStateOf((if (saved > 0) saved else state.screens.getValue(screen).seenBrightness).toFloat())
    }
    SwitchRow(stringResource(R.string.own_brightness), saved > 0) { on ->
        actions.setBrightness(screen, if (on) level.roundToInt() else 0)
    }
    AnimatedVisibility(saved > 0, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        OneSlider(
            value = level,
            range = 1f..255f,
            onChange = { level = it },
            onFinished = { actions.setBrightness(screen, level.roundToInt()) },
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp).pullUp(10.dp),
        )
    }
}
