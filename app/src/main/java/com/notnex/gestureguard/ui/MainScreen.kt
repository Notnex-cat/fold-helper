package com.notnex.gestureguard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.gestureguard.BatteryHealth
import com.notnex.gestureguard.Screens
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Снимок всего, что показывает экран. */
data class UiState(
    val canWriteSecure: Boolean,
    val canWriteSystem: Boolean,
    val blockLeft: Boolean,
    val gestureHint: Boolean,
    val netSpeed: Boolean,
    val autoScreens: Boolean,
    val here: String,
    val widthPx: Int,
    val heightPx: Int,
    val currentDpi: Int,
    val screens: Map<String, ScreenState>,
    val shizukuRunning: Boolean,
    val shizukuAllowed: Boolean,
    val autoLinks: Boolean,
    val linksStatus: String?,
)

/** 0 в [savedDpi] и [brightness] означает «не менять»; seen — последние значения на самом экране. */
data class ScreenState(val savedDpi: Int, val seenDpi: Int, val brightness: Int, val seenBrightness: Int)

interface Actions {
    fun setBlockLeft(on: Boolean)
    fun addTile()
    fun setGestureHint(shown: Boolean)
    fun setNetSpeed(shown: Boolean)
    fun setAutoScreens(on: Boolean)
    fun applyDpi(screen: String, text: String, range: IntRange)
    fun resetDpi(screen: String)
    fun setBrightness(screen: String, value: Int)
    fun requestShizuku()
    fun setAutoLinks(on: Boolean)
    fun enableAllLinks()
    fun addWidget()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(state: UiState, refresh: Int, actions: Actions) {
    val colors = LocalOneColors.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = colors.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        "Gesture Guard",
                        Modifier.fillMaxWidth().padding(end = 16.dp),
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                        color = colors.accent,
                    )
                },
                expandedHeight = 168.dp,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.background,
                    scrolledContainerColor = colors.background,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // На внутреннем экране строки не растягиваются на всю ширину
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp)) {
                    Permissions(state)
                    Gesture(state, actions)
                    StatusBarSection(state, actions)
                    ScreensSection(state, actions)
                    LinksSection(state, actions)
                    BatterySection(refresh, actions)
                    Spacer(Modifier.height(24.dp).navigationBarsPadding())
                }
            }
        }
    }
}

@Composable
private fun Permissions(state: UiState) {
    val name = LocalContext.current.packageName
    val commands = listOfNotNull(
        "adb shell pm grant $name android.permission.WRITE_SECURE_SETTINGS".takeUnless { state.canWriteSecure },
        "adb shell appops set $name WRITE_SETTINGS allow".takeUnless { state.canWriteSystem },
    )
    if (commands.isEmpty()) return
    OneCard {
        InfoRow("Не хватает разрешений", "Выполните с компьютера")
        SelectionContainer {
            Text(
                commands.joinToString("\n\n"),
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                color = LocalOneColors.current.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun Gesture(state: UiState, actions: Actions) {
    OneCard {
        SwitchRow("Отключить жест «назад» слева", state.blockLeft, onChange = actions::setBlockLeft)
        RowDivider()
        SwitchRow("Отключить полоску внизу", !state.gestureHint, "Подсказка по жестам") { off ->
            actions.setGestureHint(!off)
        }
        RowDivider()
        ActionRow("Добавить плитку в шторку", onClick = actions::addTile)
    }
}

@Composable
private fun StatusBarSection(state: UiState, actions: Actions) {
    SectionTitle("Строка состояния")
    OneCard {
        SwitchRow("Скорость сети", state.netSpeed, "Как в QuickStar из Good Lock", actions::setNetSpeed)
    }
}

@Composable
private fun ScreensSection(state: UiState, actions: Actions) {
    SectionTitle("Экраны")
    OneCard {
        val shortSide = minOf(state.widthPx, state.heightPx)
        val dpi = if (state.currentDpi > 0) {
            " · ${state.currentDpi} DPI · ${shortSide * 160 / state.currentDpi} dp"
        } else {
            ""
        }
        InfoRow(
            if (state.here == Screens.INNER) "Сейчас внутренний" else "Сейчас внешний",
            "${state.widthPx} × ${state.heightPx}$dpi",
        )
        RowDivider()
        SwitchRow(
            "Менять при складывании",
            state.autoScreens,
            "DPI и яркость своего экрана",
            actions::setAutoScreens,
        )
    }
    Spacer(Modifier.height(12.dp))

    // После складывания открывается вкладка того экрана, на котором пользователь сейчас.
    // Не rememberSaveable: при пересоздании окна он вернул бы вкладку прежнего экрана
    var selected by remember(state.here) { mutableStateOf(state.here) }
    Segmented(
        listOf(Screens.INNER to "Внутренний", Screens.OUTER to "Внешний"),
        selected,
    ) { selected = it }
    Spacer(Modifier.height(12.dp))
    OneCard {
        DpiControls(selected, state, actions)
        RowDivider()
        BrightnessControls(selected, state, actions)
    }
    Caption("Яркость действует только при выключенной автояркости.")
}

@Composable
private fun DpiControls(screen: String, state: UiState, actions: Actions) {
    val colors = LocalOneColors.current
    val values = state.screens.getValue(screen)
    val shortSide = if (screen == Screens.INNER) 1968 else 1080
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
    var position = shown ?: start
    fun step(delta: Int) {
        text = (position + delta).coerceIn(range).toString()
    }

    InfoRow("DPI", if (values.savedDpi > 0) "Задано: ${values.savedDpi}" else "Не меняется")
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = text,
                onValueChange = { input -> text = input.filter(Char::isDigit).take(3) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = LocalTextStyle.current.merge(
                    TextStyle(
                        color = colors.text, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    ),
                ),
                cursorBrush = SolidColor(colors.control),
                modifier = Modifier.width(112.dp).clip(RoundedCornerShape(18.dp))
                    .background(colors.field).padding(vertical = 6.dp),
            )
            Spacer(Modifier.width(14.dp))
            Text(
                shown?.let { "≈ ${shortSide * 160 / it} dp" } ?: "${range.first}–${range.last}",
                color = colors.secondary,
                fontSize = 15.sp,
                modifier = Modifier.width(96.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton("−", "Уменьшить DPI") { step(-1) }
            OneSlider(
                value = position.toFloat(),
                range = range.first.toFloat()..range.last.toFloat(),
                onChange = {
                    position = it.roundToInt()
                    text = position.toString()
                },
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            RoundButton("+", "Увеличить DPI") { step(1) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Сбросить", Modifier.weight(1f)) { actions.resetDpi(screen) }
            PillButton("Применить", Modifier.weight(1f), filled = true) {
                actions.applyDpi(screen, text, range)
            }
        }
    }
}

@Composable
private fun BrightnessControls(screen: String, state: UiState, actions: Actions) {
    val saved = state.screens.getValue(screen).brightness
    var level by remember(screen, saved) {
        mutableFloatStateOf((if (saved > 0) saved else state.screens.getValue(screen).seenBrightness).toFloat())
    }
    SwitchRow("Своя яркость", saved > 0) { on ->
        actions.setBrightness(screen, if (on) level.roundToInt() else 0)
    }
    if (saved > 0) {
        OneSlider(
            value = level,
            range = 1f..255f,
            onChange = { level = it },
            onFinished = { actions.setBrightness(screen, level.roundToInt()) },
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun LinksSection(state: UiState, actions: Actions) {
    SectionTitle("Ссылки в приложениях")
    OneCard {
        InfoRow(
            "Shizuku",
            when {
                !state.shizukuRunning -> "Не запущен"
                !state.shizukuAllowed -> "Нет разрешения"
                else -> "Готов"
            },
        ) {
            if (state.shizukuRunning && !state.shizukuAllowed) {
                PillButton("Разрешить", filled = true, onClick = actions::requestShizuku)
            }
        }
        RowDivider()
        SwitchRow(
            "Включать новым приложениям",
            state.autoLinks,
            "И обновлённым, проверка раз в час",
            actions::setAutoLinks,
        )
        RowDivider()
        ActionRow("Включить всем установленным", onClick = actions::enableAllLinks)
    }
    state.linksStatus?.let { Caption(it) }
}

@Composable
private fun BatterySection(refresh: Int, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var health by remember { mutableStateOf<BatteryHealth?>(null) }
    LaunchedEffect(refresh) {
        health = withContext(Dispatchers.IO) { BatteryHealth.read(context) }
    }
    SectionTitle("Аккумулятор")
    OneCard {
        Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Stat(health?.asocText ?: "…", "Ёмкость (ASOC)", Modifier.weight(1f))
            VerticalDivider()
            Stat(health?.cyclesText ?: "…", "Циклов", Modifier.weight(1f))
        }
        RowDivider()
        ActionRow("Добавить виджет", onClick = actions::addWidget)
    }
    health?.let { Caption("Данные: ${it.readAtText}") }
}
