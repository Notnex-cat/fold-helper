package com.notnex.foldhelper.ui

import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import com.notnex.foldhelper.Animations
import com.notnex.foldhelper.R
import com.notnex.foldhelper.StatusIcons
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import com.notnex.foldhelper.BatteryWidget
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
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
import com.notnex.foldhelper.BatteryHealth
import com.notnex.foldhelper.Restore
import com.notnex.foldhelper.AppDisable
import com.notnex.foldhelper.AppList
import com.notnex.foldhelper.AppEntry
import com.notnex.foldhelper.NetBlock
import com.notnex.foldhelper.Screens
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
    val batteryBackground: Boolean,
    val passThrough: Boolean,
    /** Окна, переходы, длительность анимаций. */
    val animationScales: List<Float>,
    /** Слоты строки состояния, которые сейчас скрыты. */
    val hiddenIcons: Set<String>,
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
    /** Отключённых приложений; null — ещё не посчитано. */
    val disabledApps: Int?,
    /** Сколько ждёт восстановления из файла настроек и чего для этого не хватает. */
    val restorePending: Int,
    val restoreNeed: Restore.Need,
    val restoring: Boolean,
    /** Пакеты, которым закрыт интернет. */
    val netBlocked: Set<String>,
    /** Открытые, но с интернетом только после перезагрузки. */
    val netWaitingReboot: Set<String>,
)

/** 0 в [savedDpi] и [brightness] означает «не менять»; seen — последние значения на самом экране. */
data class ScreenState(val savedDpi: Int, val seenDpi: Int, val brightness: Int, val seenBrightness: Int)

interface Actions {
    fun setBlockLeft(on: Boolean)
    fun addTile()
    fun addPassThroughTile()
    fun setGestureHint(shown: Boolean)
    fun setNetSpeed(shown: Boolean)
    fun setBatteryBackground(shown: Boolean)
    fun setPassThrough(on: Boolean)
    fun setAnimationScale(index: Int, scale: Float)
    fun setIconHidden(icon: StatusIcons.Icon, hidden: Boolean)
    fun setAutoScreens(on: Boolean)
    fun applyDpi(screen: String, text: String, range: IntRange)
    fun resetDpi(screen: String)
    fun setBrightness(screen: String, value: Int)
    fun requestShizuku()
    fun openShizuku()
    fun setAutoLinks(on: Boolean)
    fun enableAllLinks()
    fun setNetBlocked(packageName: String, blocked: Boolean)
    fun setAppDisabled(packageName: String, disabled: Boolean, done: (Boolean) -> Unit)
    fun exportSettings()
    fun importSettings()
    fun installShizuku()
    fun forgetRestore()
    fun addWidget()
}

/** Разделы главного экрана, как в настройках One UI. */
enum class Section(val title: String, val icon: Int, val tint: Long) {
    GESTURES("Жесты", R.drawable.ic_cat_gestures, 0xFF3E91FF),
    DISPLAY("Дисплей", R.drawable.ic_cat_display, 0xFF5AAE4B),
    STATUS_BAR("Строка состояния", R.drawable.ic_cat_statusbar, 0xFF8C6BF1),
    LINKS("Ссылки в приложениях", R.drawable.ic_cat_links, 0xFFF29A38),
    NETWORK("Интернет приложениям", R.drawable.ic_cat_network, 0xFFE5534B),
    APPS("Отключение приложений", R.drawable.ic_cat_apps, 0xFF6E7B8B),
    BATTERY("Аккумулятор", R.drawable.ic_cat_battery, 0xFF34B78F),
}

/** С этой ширины список разделов и открытый раздел стоят рядом, как в настройках на внутреннем экране. */
private const val TWO_PANE_DP = 600

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(state: UiState, refresh: Int, actions: Actions) {
    val colors = LocalOneColors.current
    val twoPane = LocalConfiguration.current.screenWidthDp >= TWO_PANE_DP
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openName?.let { Section.valueOf(it) }
    // В два столбца какой-то раздел открыт всегда
    val shown = open ?: if (twoPane) Section.GESTURES else null
    BackHandler(enabled = !twoPane && open != null) { openName = null }

    // Своё состояние вместо сохраняемого: свёрнутый на одном экране заголовок после складывания
    // восстанавливался под чужие размеры, высота уходила в минус, и Material3 падал
    val configuration = LocalConfiguration.current
    val barState = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        TopAppBarState(initialHeightOffsetLimit = -Float.MAX_VALUE, initialHeightOffset = 0f, initialContentOffset = 0f)
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(barState)
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = colors.background,
        topBar = {
            val inSection = !twoPane && shown != null
            LargeTopAppBar(
                title = {
                    Text(
                        if (inSection) shown!!.title else "Fold Helper",
                        Modifier.fillMaxWidth().padding(end = 16.dp),
                        textAlign = if (inSection) TextAlign.Start else TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                        color = if (inSection) colors.text else colors.accent,
                    )
                },
                navigationIcon = {
                    if (inSection) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .clickable(onClickLabel = "Назад", role = Role.Button) { openName = null },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("‹", color = colors.text, fontSize = 34.sp)
                        }
                    }
                },
                actions = {
                    // На главном экране: в разделе место справа занимать нечем, а меню там не к месту
                    if (!inSection) SettingsMenu(actions)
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
            if (twoPane) {
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    Pane(Modifier.weight(0.42f)) { SectionList(state, shown, actions) { openName = it.name } }
                    Spacer(Modifier.width(12.dp))
                    Pane(Modifier.weight(0.58f)) { SectionContent(shown!!, state, refresh, actions) }
                }
            } else {
                Pane(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    if (shown == null) SectionList(state, null, actions) { openName = it.name }
                    else SectionContent(shown, state, refresh, actions)
                }
            }
        }
    }
}

/** Три точки справа вверху: экспорт и импорт настроек. */
@Composable
private fun SettingsMenu(actions: Actions) {
    val colors = LocalOneColors.current
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .clickable(onClickLabel = "Меню", role = Role.Button) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Text("⋮", color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
        ) {
            DropdownMenuItem(
                text = { Text("Экспорт настроек", color = colors.text) },
                onClick = {
                    open = false
                    actions.exportSettings()
                },
            )
            DropdownMenuItem(
                text = { Text("Импорт настроек", color = colors.text) },
                onClick = {
                    open = false
                    actions.importSettings()
                },
            )
        }
    }
}

/** Прокручиваемая колонка; на широком экране строки не растягиваются бесконечно. */
@Composable
private fun Pane(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            content()
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

@Composable
private fun SectionList(state: UiState, selected: Section?, actions: Actions, onOpen: (Section) -> Unit) {
    Permissions(state)
    RestoreCard(state, actions)
    OneCard {
        Section.entries.forEachIndexed { index, section ->
            if (index > 0) RowDivider()
            CategoryRow(section, summary(section, state), section == selected) { onOpen(section) }
        }
    }
}

private fun summary(section: Section, state: UiState): String = when (section) {
    Section.GESTURES -> listOf(
        if (state.blockLeft) "Жест слева выключен" else "Жест слева работает",
        if (state.gestureHint) "полоска видна" else "полоска скрыта",
    ).joinToString(" · ")
    Section.DISPLAY -> "Анимации ${scaleLabel(state.animationScales.last())} · DPI ${state.currentDpi}"
    Section.STATUS_BAR -> {
        val hidden = StatusIcons.ALL.count { StatusIcons.isHidden(state.hiddenIcons, it) }
        listOf(
            if (state.netSpeed) "Скорость сети показана" else "Скорость сети скрыта",
            if (hidden > 0) "скрыто значков: $hidden" else "все значки видны",
        ).joinToString(" · ")
    }
    Section.LINKS -> when {
        !state.shizukuRunning -> "Shizuku не запущен"
        state.autoLinks -> "Включаются новым приложениям"
        else -> "Shizuku готов"
    }
    Section.NETWORK -> when {
        state.netBlocked.isEmpty() -> "Всем разрешён"
        !state.shizukuRunning -> "Закрыт ${state.netBlocked.size} · Shizuku не запущен"
        else -> "Закрыт приложениям: ${state.netBlocked.size}"
    }
    Section.APPS -> listOfNotNull(
        when (state.disabledApps) {
            null -> "Только системные"
            0 -> "Ничего не отключено"
            else -> "Отключено: ${state.disabledApps}"
        },
        "Shizuku не запущен".takeUnless { state.shizukuRunning },
    ).joinToString(" · ")
    Section.BATTERY -> if (state.passThrough) "Питание мимо аккумулятора" else "Ёмкость и циклы"
}

private fun scaleLabel(scale: Float): String =
    if (scale == 0f) "выкл" else "%.2f".format(scale).trimEnd('0').trimEnd(',', '.').replace('.', ',') + "×"

@Composable
private fun SectionContent(section: Section, state: UiState, refresh: Int, actions: Actions) {
    when (section) {
        Section.GESTURES -> Gesture(state, actions)
        Section.DISPLAY -> {
            AnimationsSection(state, actions)
            ScreensSection(state, actions)
        }
        Section.STATUS_BAR -> StatusBarSection(state, actions)
        Section.LINKS -> LinksSection(state, actions)
        Section.NETWORK -> NetworkSection(state, actions)
        Section.APPS -> AppsSection(state, actions)
        Section.BATTERY -> BatterySection(state, refresh, actions)
    }
}

@Composable
private fun AnimationsSection(state: UiState, actions: Actions) {
    SectionTitle("Анимации")
    OneCard {
        state.animationScales.forEachIndexed { index, scale ->
            if (index > 0) RowDivider()
            AnimationSlider(Animations.TITLES[index], Animations.DESCRIPTIONS[index], scale) {
                actions.setAnimationScale(index, it)
            }
        }
    }
    Caption("Меньше — быстрее, 0 — без анимаций. Без них некоторые приложения теряют индикаторы загрузки.")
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

/** После импорта: отключённые приложения и запреты интернета ждут Shizuku или установки самих приложений. */
@Composable
private fun RestoreCard(state: UiState, actions: Actions) {
    if (state.restorePending == 0) return
    val count = "${state.restorePending} ${plural(state.restorePending, "приложение", "приложения", "приложений")}"
    OneCard {
        val subtitle = when {
            state.restoring -> "Восстанавливаю: $count…"
            state.restoreNeed == Restore.Need.INSTALL_SHIZUKU -> "Чтобы отключить приложения и закрыть интернет ($count), нужен Shizuku"
            state.restoreNeed == Restore.Need.START_SHIZUKU -> "Запустите Shizuku, и я верну остальное: $count"
            state.restoreNeed == Restore.Need.ALLOW_SHIZUKU -> "Разрешите доступ к Shizuku, и я верну остальное: $count"
            else -> "Ждут установки: $count. Верну, когда поставите их и откроете Fold Helper"
        }
        InfoRow("Восстановление настроек", subtitle) {
            when (state.restoreNeed) {
                Restore.Need.INSTALL_SHIZUKU -> PillButton("Установить", filled = true, onClick = actions::installShizuku)
                Restore.Need.START_SHIZUKU -> PillButton("Открыть", filled = true, onClick = actions::openShizuku)
                Restore.Need.ALLOW_SHIZUKU -> PillButton("Разрешить", filled = true, onClick = actions::requestShizuku)
                else -> if (!state.restoring) PillButton("Забыть", onClick = actions::forgetRestore)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

private fun plural(n: Int, one: String, few: String, many: String): String {
    val tens = n % 100
    return when {
        tens in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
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
    OneCard {
        SwitchRow("Скорость сети", state.netSpeed, "Как в QuickStar из Good Lock", actions::setNetSpeed)
        RowDivider()
        SwitchRow("Отключить фон батареи", !state.batteryBackground, "Вместо пилюли — просто процент заряда") { off ->
            actions.setBatteryBackground(!off)
        }
    }
    SectionTitle("Скрыть значки")
    OneCard {
        StatusIcons.ALL.forEachIndexed { index, icon ->
            if (index > 0) RowDivider()
            SwitchRow(icon.title, StatusIcons.isHidden(state.hiddenIcons, icon)) { actions.setIconHidden(icon, it) }
        }
    }
    Caption("Включённый переключатель прячет значок, даже когда тот должен появиться.")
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
            "Свои DPI и яркость для каждого экрана",
            state.autoScreens,
            "Переключаются сами при складывании",
            actions::setAutoScreens,
        )
    }
    Spacer(Modifier.height(12.dp))

    // После складывания открывается вкладка того экрана, на котором пользователь сейчас.
    // Не rememberSaveable: при пересоздании окна он вернул бы вкладку прежнего экрана
    var selected by remember(state.here) { mutableStateOf(state.here) }
    // Выключено — работают настройки системы, один DPI и одна яркость на оба экрана: свои значения не трогаем
    val on = state.autoScreens
    Box(Modifier.alpha(if (on) 1f else 0.38f)) {
        Column {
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
        if (on) "Яркость действует только при выключенной автояркости."
        else "Сейчас DPI и яркость общие для обоих экранов, как в настройках системы."
    )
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
private fun ShizukuRow(state: UiState, actions: Actions) {
    InfoRow(
        "Shizuku",
        when {
            !state.shizukuRunning -> "Не запущен"
            !state.shizukuAllowed -> "Нет разрешения"
            else -> "Готов"
        },
    ) {
        when {
            // Сервер Shizuku запускается только из самого Shizuku: открываем его
            !state.shizukuRunning -> PillButton("Открыть", filled = true, onClick = actions::openShizuku)
            !state.shizukuAllowed -> PillButton("Разрешить", filled = true, onClick = actions::requestShizuku)
        }
    }
}

@Composable
private fun LinksSection(state: UiState, actions: Actions) {
    OneCard {
        ShizukuRow(state, actions)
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
private fun NetworkSection(state: UiState, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    // Порядок задаётся один раз при открытии: иначе строка уезжала бы из-под пальца после переключения
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            NetBlock.sync(context)
            val blocked = NetBlock.blocked(context)
            NetBlock.apps(context).sortedWith(compareBy({ it.packageName !in blocked }, { it.label.lowercase() }))
        }
    }
    OneCard { ShizukuRow(state, actions) }
    Caption(
        "Закрытое приложение не выходит в интернет ни по Wi-Fi, ни по мобильной сети, ни через VPN. " +
            "Запрет действует сразу и остаётся после перезагрузки, Shizuku нужен только для переключения. " +
            "Приложению, закрытому до последней перезагрузки, интернет вернётся после следующей."
    )
    AppPicker(
        apps,
        isOn = { it in state.netBlocked },
        onWord = "закрыто",
        systemNote = "Ядро системы, Shizuku и приложения, которые делят uid с другими, сюда не попадают: " +
            "их запрет задел бы саму систему или соседей.",
    ) { app ->
        val note = if (app.packageName in state.netWaitingReboot) "Интернет вернётся после перезагрузки" else app.packageName
        SwitchRow(app.label, app.packageName in state.netBlocked, note, leading = { AppIcon(app.packageName) }) {
            actions.setNetBlocked(app.packageName, it)
        }
    }
}

@Composable
private fun AppsSection(state: UiState, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var disabled by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val off = AppDisable.disabled(context)
            disabled = off
            apps = AppDisable.apps(context).sortedWith(compareBy({ it.packageName !in off }, { it.label.lowercase() }))
        }
    }
    OneCard { ShizukuRow(state, actions) }
    Caption(
        "Отключённое приложение не запускается и пропадает с рабочего стола, но остаётся в системе вместе " +
            "с данными — включить его обратно можно здесь же."
    )
    AppPicker(
        apps,
        isOn = { it in disabled },
        onWord = "отключено",
        // Свои приложения проще удалить, отключать имеет смысл только системные
        systemOnly = true,
        systemNote = "Ядро Android, системный интерфейс, настройки, телефон, текущий лаунчер и клавиатура, shell и " +
            "Shizuku сюда не попадают: без них телефон не загрузится или его будет не вернуть.",
    ) { app ->
        SwitchRow(app.label, app.packageName in disabled, app.packageName, leading = { AppIcon(app.packageName) }) { off ->
            actions.setAppDisabled(app.packageName, off) { ok ->
                if (ok) disabled = if (off) disabled + app.packageName else disabled - app.packageName
            }
        }
    }
}

private enum class AppFilter(val title: String) {
    ALL("Все"),
    ENABLED("Включённые"),
    DISABLED("Отключённые"),
}

/** Выпадающий фильтр справа от заголовка группы. */
@Composable
private fun FilterMenu(selected: AppFilter, onSelect: (AppFilter) -> Unit) {
    val colors = LocalOneColors.current
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp, end = 8.dp)) {
        Text(
            "${selected.title} ▾",
            color = colors.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(14.dp))
                .clickable(onClickLabel = "Фильтр", role = Role.DropdownList) { open = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
        ) {
            AppFilter.entries.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            item.title,
                            color = if (item == selected) colors.accent else colors.text,
                            fontWeight = if (item == selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelect(item)
                        open = false
                    },
                )
            }
        }
    }
}

/** Поиск, свои приложения и сворачиваемые системные. onWord — как назвать включённые в подписи группы. */
@Composable
private fun AppPicker(
    apps: List<AppEntry>?,
    isOn: (String) -> Boolean,
    onWord: String,
    systemNote: String,
    systemOnly: Boolean = false,
    row: @Composable (AppEntry) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    SearchField(query, "Поиск приложений") { query = it }

    if (apps == null) {
        Spacer(Modifier.height(12.dp))
        OneCard { InfoRow("Загрузка…") }
        return
    }
    val search = query.trim()
    val found = if (search.isEmpty()) apps else apps.filter {
        it.label.contains(search, ignoreCase = true) || it.packageName.contains(search, ignoreCase = true)
    }
    val (system, own) = found.partition { it.system }

    if (systemOnly) {
        var filterName by rememberSaveable { mutableStateOf(AppFilter.ALL.name) }
        val filter = AppFilter.valueOf(filterName)
        val shown = system.filter {
            when (filter) {
                AppFilter.ALL -> true
                AppFilter.ENABLED -> !isOn(it.packageName)
                AppFilter.DISABLED -> isOn(it.packageName)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle("Системные") }
            FilterMenu(filter) { filterName = it.name }
        }
        OneCard {
            if (shown.isEmpty()) InfoRow("Ничего не найдено")
            shown.forEachIndexed { index, app ->
                if (index > 0) RowDivider()
                row(app)
            }
        }
        Caption(systemNote)
        return
    }

    SectionTitle("Мои приложения")
    OneCard {
        if (own.isEmpty()) InfoRow("Ничего не найдено")
        own.forEachIndexed { index, app ->
            if (index > 0) RowDivider()
            row(app)
        }
    }

    SectionTitle("Системные")
    OneCard {
        // При поиске совпадения среди системных видны сразу
        val open = showSystem || search.isNotEmpty()
        val on = system.count { isOn(it.packageName) }
        if (search.isEmpty()) {
            ExpandRow(
                "Показать системные",
                listOfNotNull("${system.size} приложений", "$onWord: $on".takeIf { on > 0 }).joinToString(" · "),
                open,
            ) { showSystem = !showSystem }
        }
        if (open) {
            if (system.isEmpty()) InfoRow("Ничего не найдено")
            system.forEachIndexed { index, app ->
                if (index > 0 || search.isEmpty()) RowDivider()
                row(app)
            }
        }
    }
    if (showSystem && search.isEmpty()) Caption(systemNote)
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current.applicationContext
    val sizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
    var icon by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        icon = withContext(Dispatchers.IO) { AppList.icon(context, packageName, sizePx)?.asImageBitmap() }
    }
    Box(Modifier.size(40.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(40.dp)) }
    }
}

@Composable
private fun BatterySection(state: UiState, refresh: Int, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var health by remember { mutableStateOf<BatteryHealth?>(null) }
    var manual by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        health = withContext(Dispatchers.IO) { BatteryHealth.read(context) }
    }
    // Нажатие на карточку: перечитать сразу, например после запуска Shizuku
    LaunchedEffect(manual) {
        if (manual == 0) return@LaunchedEffect
        health = null
        health = withContext(Dispatchers.IO) { BatteryHealth.read(context, force = true) }
        BatteryWidget.refresh(context)
    }
    OneCard {
        SwitchRow(
            "Питание мимо аккумулятора",
            state.passThrough,
            "Пока подключён кабель, телефон работает от него, а аккумулятор не заряжается",
            actions::setPassThrough,
        )
        RowDivider()
        ActionRow("Добавить плитку в шторку", "Переключать прямое питание и зарядку через аккумулятор", actions::addPassThroughTile)
    }
    Spacer(Modifier.height(12.dp))
    OneCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Обновить", role = Role.Button) { manual++ }
                .padding(vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Stat(health?.asocText ?: "…", "Ёмкость (ASOC)", Modifier.weight(1f))
            VerticalDivider()
            Stat(health?.cyclesText ?: "…", "Циклов", Modifier.weight(1f))
        }
        RowDivider()
        ActionRow("Добавить виджет", onClick = actions::addWidget)
    }
    health?.let {
        val note = if (state.shizukuAllowed) "" else ". Для числа циклов нужен Shizuku"
        Caption("Данные: ${it.readAtText}$note")
    }
}
