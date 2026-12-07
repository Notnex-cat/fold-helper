package com.notnex.foldhelper.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.composed
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.R

private val CardShape = RoundedCornerShape(26.dp)
private val RowPadding = 20.dp

@Composable
fun OneCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(LocalOneColors.current.card).then(modifier),
        content = content,
    )
}

/** Подпись над группой карточек или под ней. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalOneColors.current.caption,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = modifier.padding(horizontal = RowPadding, vertical = 8.dp),
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        color = LocalOneColors.current.secondary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = RowPadding, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
fun RowDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = RowPadding),
        thickness = 1.dp,
        color = LocalOneColors.current.divider,
    )
}

@Composable
private fun RowTexts(title: String, subtitle: String?, subtitleColor: Color, modifier: Modifier) {
    Column(modifier) {
        Text(title, color = LocalOneColors.current.text, fontSize = 17.sp, lineHeight = 22.sp)
        if (subtitle != null) {
            Text(subtitle, color = subtitleColor, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
fun InfoRow(title: String, subtitle: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = RowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, subtitle, LocalOneColors.current.accent, Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun ActionRow(title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp)
            .padding(horizontal = RowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, subtitle, LocalOneColors.current.secondary, Modifier.weight(1f))
        Text("›", color = LocalOneColors.current.secondary, fontSize = 24.sp)
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) =
    SwitchRow(title, checked, subtitle, leading = null, onChange = onChange)

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String?,
    leading: (@Composable () -> Unit)?,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = RowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(16.dp))
        }
        RowTexts(title, subtitle, LocalOneColors.current.secondary, Modifier.weight(1f).padding(end = 12.dp))
        OneSwitch(checked)
    }
}

/** Заголовок сворачиваемой группы: стрелка показывает, раскрыта ли она. */
@Composable
fun ExpandRow(title: String, subtitle: String?, expanded: Boolean, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (expanded) 90f else 0f, label = "expand")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp)
            .padding(horizontal = RowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, subtitle, LocalOneColors.current.secondary, Modifier.weight(1f))
        Text("›", color = LocalOneColors.current.secondary, fontSize = 24.sp, modifier = Modifier.rotate(turn))
    }
}

/**
 * Поле получает фокус только после касания пальцем. Без этого после поворота экрана активность
 * пересоздаётся, Compose сам отдаёт фокус первому полю ввода, и выезжает клавиатура.
 * Ставить в modifier самого текстового поля: focusProperties действует на его внутреннюю фокус-цель.
 * Флаг взводится в проходе Initial, раньше, чем поле запросит фокус по касанию, а сбрасывается при
 * потере фокуса (и при пересоздании окна, поэтому после поворота поле снова «закрыто»).
 */
internal fun Modifier.focusOnTap(): Modifier = composed {
    var armed by remember { mutableStateOf(false) }
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                armed = true
            }
        }
        .focusProperties { canFocus = armed }
        .onFocusChanged { if (!it.hasFocus && !it.isFocused) armed = false }
}

/** Поле поиска в стиле One UI: скруглённая плашка с подсказкой и крестиком очистки. */
@Composable
fun SearchField(value: String, hint: String, onChange: (String) -> Unit) {
    val colors = LocalOneColors.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(colors.card)
            .heightIn(min = 52.dp).padding(start = RowPadding, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("⌕", color = colors.secondary, fontSize = 22.sp)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, color = colors.caption, fontSize = 17.sp)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                cursorBrush = SolidColor(colors.control),
                modifier = Modifier.fillMaxWidth().focusOnTap(),
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = stringResource(R.string.clear), role = Role.Button) { onChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", color = colors.secondary, fontSize = 22.sp)
            }
        }
    }
}

/** Только рисунок: нажатие и семантику даёт строка целиком. */
@Composable
private fun OneSwitch(checked: Boolean) {
    val colors = LocalOneColors.current
    val track by animateColorAsState(if (checked) colors.control else colors.switchOff, label = "track")
    val position by animateDpAsState(if (checked) 18.dp else 2.dp, label = "thumb")
    Box(Modifier.size(width = 38.dp, height = 22.dp).clip(CircleShape).background(track)) {
        Box(
            Modifier.offset { IntOffset(position.roundToPx(), 0) }.align(Alignment.CenterStart).size(18.dp)
                .clip(CircleShape).background(Color.White),
        )
    }
}

/** Толстая дорожка и полый бегунок, как у яркости в настройках. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onFinished: () -> Unit = {},
) {
    val colors = LocalOneColors.current
    Slider(
        value = value,
        onValueChange = onChange,
        onValueChangeFinished = onFinished,
        valueRange = range,
        modifier = modifier,
        thumb = {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(colors.card)
                    .border(2.5.dp, colors.control, CircleShape),
            )
        },
        track = { state ->
            val span = state.valueRange.endInclusive - state.valueRange.start
            val fraction = ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(colors.trackOff)) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(colors.control))
            }
        },
    )
}

@Composable
fun PillButton(
    text: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    minHeight: Dp = 44.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalOneColors.current
    Box(
        modifier.heightIn(min = minHeight).alpha(if (enabled) 1f else 0.4f).clip(CircleShape)
            .background(if (filled) colors.control else colors.field)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (filled) colors.onControl else colors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun RoundButton(symbol: String, description: String, size: Dp = 44.dp, onClick: () -> Unit) {
    val colors = LocalOneColors.current
    Box(
        Modifier.size(size).clip(CircleShape).background(colors.field)
            .clickable(onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = colors.text, fontSize = (size.value / 2).sp)
    }
}

@Composable
fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    height: Dp = 40.dp,
    onSelect: (T) -> Unit,
) {
    val colors = LocalOneColors.current
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(colors.card).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (key, label) ->
            val active = key == selected
            // Гаснет в прозрачный того же цвета: через Color.Transparent заливка темнела бы по пути
            val fill by animateColorAsState(if (active) colors.field else colors.field.copy(alpha = 0f), label = "segment")
            val ink by animateColorAsState(if (active) colors.accent else colors.secondary, label = "segmentText")
            Box(
                Modifier.weight(1f).height(height).clip(CircleShape)
                    .background(fill)
                    .selectable(selected = active, role = Role.Tab) { onSelect(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = LocalOneColors.current.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(label, color = LocalOneColors.current.secondary, fontSize = 13.sp)
    }
}

@Composable
fun VerticalDivider() {
    Box(Modifier.width(1.dp).height(44.dp).background(LocalOneColors.current.divider))
}

/** Строка раздела на главном экране: цветной круглый значок, название и краткое состояние. */
@Composable
fun CategoryRow(section: Section, summary: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalOneColors.current
    val fill by animateColorAsState(if (selected) colors.field else colors.field.copy(alpha = 0f), label = "category")
    Row(
        Modifier.fillMaxWidth()
            .background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = RowPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Color(section.tint)),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(section.icon), contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(16.dp))
        RowTexts(stringResource(section.title), summary, colors.secondary, Modifier.weight(1f))
    }
}
