@file:OptIn(ExperimentalMaterial3Api::class)

package com.notnex.foldhelper.ui

import android.util.LruCache
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.Animations
import com.notnex.foldhelper.AppDisable
import com.notnex.foldhelper.AppEntry
import com.notnex.foldhelper.AppList
import com.notnex.foldhelper.BatteryHealth
import com.notnex.foldhelper.BatteryWidget
import com.notnex.foldhelper.NetBlock
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Restore
import com.notnex.foldhelper.Screens
import com.notnex.foldhelper.StatusIcons
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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

/**
 * 0 в [savedDpi] и [brightness] означает «не менять»; seen — последние значения на самом экране.
 * [rotation]: -1 — не менять, 0 — выключен, 1 — включён.
 */
data class ScreenState(
    val savedDpi: Int,
    val seenDpi: Int,
    val brightness: Int,
    val seenBrightness: Int,
    /** Масштаб шрифта; 0 — «Не менять». */
    val fontScale: Float,
    val rotation: Int,
    /** Пределы частоты в Гц, 0 — «Авто». */
    val minRefresh: Int,
    val maxRefresh: Int,
)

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
    fun setFontScale(screen: String, value: Float)
    fun setRotation(screen: String, value: Int)
    fun setRefreshRate(screen: String, max: Boolean, hz: Int)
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
enum class Section(@StringRes val title: Int, val icon: Int, val tint: Long) {
    GESTURES(R.string.section_gestures, R.drawable.ic_cat_gestures, 0xFF3E91FF),
    DISPLAY(R.string.section_display, R.drawable.ic_cat_display, 0xFF5AAE4B),
    STATUS_BAR(R.string.section_status_bar, R.drawable.ic_cat_statusbar, 0xFF8C6BF1),
    LINKS(R.string.section_links, R.drawable.ic_cat_links, 0xFFF29A38),
    NETWORK(R.string.section_network, R.drawable.ic_cat_network, 0xFFE5534B),
    APPS(R.string.section_apps, R.drawable.ic_cat_apps, 0xFF6E7B8B),
    BATTERY(R.string.section_battery, R.drawable.ic_cat_battery, 0xFF34B78F),
}

/** С этой ширины список разделов и открытый раздел стоят рядом, как в настройках на внутреннем экране. */
private const val TWO_PANE_DP = 600

@Composable
fun MainScreen(state: UiState, refresh: Int, actions: Actions) {
    val twoPane = LocalConfiguration.current.screenWidthDp >= TWO_PANE_DP
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openName?.let { Section.valueOf(it) }
    if (twoPane) {
        TwoPaneScreen(state, refresh, actions, open ?: Section.GESTURES) { openName = it.name }
    } else {
        StackScreen(state, refresh, actions, open) { openName = it?.name }
    }
}

/** Два столбца: какой-то раздел открыт всегда. */
@Composable
private fun TwoPaneScreen(state: UiState, refresh: Int, actions: Actions, shown: Section, onOpen: (Section) -> Unit) {
    ScreenScaffold(section = null, actions = actions) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Pane(Modifier.weight(0.42f)) { SectionList(state, shown, actions, onOpen) }
            Spacer(Modifier.width(12.dp))
            // У каждого раздела своя панель: новый открывается с начала и проявляется
            AnimatedContent(
                targetState = shown,
                modifier = Modifier.weight(0.58f),
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 24 }) togetherWith fadeOut(tween(90))
                },
                label = "pane",
            ) { section ->
                SectionPane(section, Modifier.fillMaxWidth(), state, refresh, actions)
            }
        }
    }
}

/**
 * Один столбец, переходы как в настройках One UI: раздел наезжает на список справа, а при жесте «назад»
 * уезжает за пальцем и открывает список под собой. [shown] — сколько раздела видно, от 0 до 1.
 * Если система не присылает ход жеста, раздел так же уезжает по его окончании.
 */
@Composable
private fun StackScreen(state: UiState, refresh: Int, actions: Actions, open: Section?, setOpen: (Section?) -> Unit) {
    val shown = remember { Animatable(if (open != null) 1f else 0f) }
    val scope = rememberCoroutineScope()
    // Прокрутка и заголовок списка переживают заход в раздел, пока сам список не нарисован
    val listScroll = rememberScrollState()
    val listBar = rememberBarState()

    fun close() {
        scope.launch {
            shown.animateTo(0f, tween(260))
            setOpen(null)
        }
    }

    PredictiveBackHandler(enabled = open != null) { events ->
        try {
            // Как в настройках: экран идёт за пальцем, но не уезжает целиком, пока жест не отпущен
            events.collect { shown.snapTo(1f - 0.7f * it.progress) }
            close()
        } catch (e: CancellationException) {
            scope.launch { shown.animateTo(1f, tween(200)) }
            throw e
        }
    }

    // Полностью закрытый разделом список не рисуется; перерисовка на каждый кадр идёт только в graphicsLayer
    val listVisible by remember(open) { derivedStateOf { open == null || shown.value < 1f } }
    Box(Modifier.fillMaxSize()) {
        if (listVisible) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { translationX = -0.25f * size.width * shown.value }
                    .drawWithContent {
                        drawContent()
                        drawRect(Color.Black, alpha = 0.45f * shown.value)
                    },
            ) {
                ScreenScaffold(section = null, actions = actions, barState = listBar) {
                    Pane(Modifier.fillMaxSize().padding(horizontal = 12.dp), listScroll) {
                        SectionList(state, null, actions) { section ->
                            setOpen(section)
                            scope.launch { shown.animateTo(1f, tween(300)) }
                        }
                    }
                }
            }
        }
        if (open != null) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        translationX = size.width * (1f - shown.value)
                        if (shown.value < 1f) {
                            shape = RoundedCornerShape(28.dp)
                            clip = true
                        }
                    }
                    // Нажатия по пустому месту раздела не должны доходить до списка под ним
                    .pointerInput(Unit) {},
            ) {
                key(open) {
                    ScreenScaffold(section = open, actions = actions, onBack = ::close) {
                        SectionPane(open, Modifier.fillMaxSize().padding(horizontal = 12.dp), state, refresh, actions)
                    }
                }
            }
        }
    }
}

/**
 * Своё состояние вместо сохраняемого: свёрнутый на одном экране заголовок после складывания
 * восстанавливался под чужие размеры, высота уходила в минус, и Material3 падал.
 */
@Composable
private fun rememberBarState(): TopAppBarState {
    val configuration = LocalConfiguration.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        TopAppBarState(initialHeightOffsetLimit = -Float.MAX_VALUE, initialHeightOffset = 0f, initialContentOffset = 0f)
    }
}

/** Экран с большим заголовком: [section] null — главный, с названием приложения и меню. */
@Composable
private fun ScreenScaffold(
    section: Section?,
    actions: Actions,
    barState: TopAppBarState = rememberBarState(),
    onBack: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val colors = LocalOneColors.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(barState)
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = colors.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(section?.title ?: R.string.app_name),
                        Modifier.fillMaxWidth().padding(end = 16.dp),
                        textAlign = if (section != null) TextAlign.Start else TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                        color = if (section != null) colors.text else colors.accent,
                    )
                },
                navigationIcon = {
                    if (section != null) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .clickable(onClickLabel = stringResource(R.string.back), role = Role.Button, onClick = onBack),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("‹", color = colors.text, fontSize = 34.sp)
                        }
                    }
                },
                actions = {
                    // На главном экране: в разделе место справа занимать нечем, а меню там не к месту
                    if (section == null) SettingsMenu(actions)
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
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) { content() }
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
                .clickable(onClickLabel = stringResource(R.string.menu), role = Role.Button) { open = true },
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
                text = { Text(stringResource(R.string.menu_export), color = colors.text) },
                onClick = {
                    open = false
                    actions.exportSettings()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_import), color = colors.text) },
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
private fun Pane(modifier: Modifier, scroll: ScrollState = rememberScrollState(), content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxHeight().verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            content()
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

/** Разделы со списками приложений — на LazyColumn, остальные — в обычной прокручиваемой колонке. */
@Composable
private fun SectionPane(section: Section, modifier: Modifier, state: UiState, refresh: Int, actions: Actions) {
    when (section) {
        Section.NETWORK -> NetworkSection(modifier, state, actions)
        Section.APPS -> AppsSection(modifier, state, actions)
        else -> Pane(modifier) { SectionContent(section, state, refresh, actions) }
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

@Composable
private fun summary(section: Section, state: UiState): String {
    val separator = stringResource(R.string.separator)
    return when (section) {
        Section.GESTURES -> listOf(
            stringResource(if (state.blockLeft) R.string.summary_left_off else R.string.summary_left_on),
            stringResource(if (state.gestureHint) R.string.summary_hint_shown else R.string.summary_hint_hidden),
        ).joinToString(separator)
        Section.DISPLAY -> stringResource(R.string.summary_display, scaleLabel(state.animationScales.last()), state.currentDpi)
        Section.STATUS_BAR -> {
            val hidden = StatusIcons.ALL.count { StatusIcons.isHidden(state.hiddenIcons, it) }
            listOf(
                stringResource(if (state.netSpeed) R.string.summary_net_speed_shown else R.string.summary_net_speed_hidden),
                if (hidden > 0) stringResource(R.string.summary_icons_hidden, hidden) else stringResource(R.string.summary_icons_all),
            ).joinToString(separator)
        }
        Section.LINKS -> when {
            !state.shizukuRunning -> stringResource(R.string.shizuku_not_running)
            state.autoLinks -> stringResource(R.string.summary_links_auto)
            else -> stringResource(R.string.shizuku_ready)
        }
        Section.NETWORK -> when {
            state.netBlocked.isEmpty() -> stringResource(R.string.summary_net_none)
            !state.shizukuRunning -> stringResource(R.string.summary_net_blocked_no_shizuku, state.netBlocked.size)
            else -> stringResource(R.string.summary_net_blocked, state.netBlocked.size)
        }
        Section.APPS -> listOfNotNull(
            when (state.disabledApps) {
                null -> stringResource(R.string.summary_apps_system_only)
                0 -> stringResource(R.string.summary_apps_none)
                else -> stringResource(R.string.summary_apps_disabled, state.disabledApps)
            },
            stringResource(R.string.shizuku_not_running).takeUnless { state.shizukuRunning },
        ).joinToString(separator)
        Section.BATTERY ->
            stringResource(if (state.passThrough) R.string.summary_battery_pass_through else R.string.summary_battery)
    }
}

@Composable
private fun scaleLabel(scale: Float): String =
    if (scale == 0f) {
        stringResource(R.string.scale_off)
    } else {
        stringResource(R.string.scale_value, "%.2f".format(scale).trimEnd('0').trimEnd(',', '.').replace('.', ','))
    }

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
        // Рисуются в SectionPane, на LazyColumn
        Section.NETWORK, Section.APPS -> Unit
        Section.BATTERY -> BatterySection(state, refresh, actions)
    }
}

@Composable
private fun AnimationsSection(state: UiState, actions: Actions) {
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

/** После импорта: отключённые приложения и запреты интернета ждут Shizuku или установки самих приложений. */
@Composable
private fun RestoreCard(state: UiState, actions: Actions) {
    if (state.restorePending == 0) return
    val count = pluralStringResource(R.plurals.apps_count, state.restorePending, state.restorePending)
    OneCard {
        val subtitle = when {
            state.restoring -> stringResource(R.string.restore_running, count)
            state.restoreNeed == Restore.Need.INSTALL_SHIZUKU -> stringResource(R.string.restore_install_shizuku, count)
            state.restoreNeed == Restore.Need.START_SHIZUKU -> stringResource(R.string.restore_start_shizuku, count)
            state.restoreNeed == Restore.Need.ALLOW_SHIZUKU -> stringResource(R.string.restore_allow_shizuku, count)
            else -> stringResource(R.string.restore_waiting_install, count)
        }
        InfoRow(stringResource(R.string.restore_title), subtitle) {
            when (state.restoreNeed) {
                Restore.Need.INSTALL_SHIZUKU -> PillButton(stringResource(R.string.restore_install), filled = true, onClick = actions::installShizuku)
                Restore.Need.START_SHIZUKU -> PillButton(stringResource(R.string.open), filled = true, onClick = actions::openShizuku)
                Restore.Need.ALLOW_SHIZUKU -> PillButton(stringResource(R.string.allow), filled = true, onClick = actions::requestShizuku)
                else -> if (!state.restoring) PillButton(stringResource(R.string.restore_forget), onClick = actions::forgetRestore)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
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
        InfoRow(stringResource(R.string.permissions_missing), stringResource(R.string.permissions_run_from_pc))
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
        SwitchRow(stringResource(R.string.gesture_left_off), state.blockLeft, onChange = actions::setBlockLeft)
        RowDivider()
        SwitchRow(stringResource(R.string.gesture_hint_off), !state.gestureHint, stringResource(R.string.gesture_hint_off_note)) { off ->
            actions.setGestureHint(!off)
        }
        RowDivider()
        ActionRow(stringResource(R.string.add_tile), onClick = actions::addTile)
    }
}

@Composable
private fun StatusBarSection(state: UiState, actions: Actions) {
    OneCard {
        SwitchRow(stringResource(R.string.net_speed), state.netSpeed, stringResource(R.string.net_speed_note), actions::setNetSpeed)
        RowDivider()
        SwitchRow(stringResource(R.string.battery_background_off), !state.batteryBackground, stringResource(R.string.battery_background_off_note)) { off ->
            actions.setBatteryBackground(!off)
        }
    }
    SectionTitle(stringResource(R.string.hide_icons))
    OneCard {
        StatusIcons.ALL.forEachIndexed { index, icon ->
            if (index > 0) RowDivider()
            SwitchRow(stringResource(icon.title), StatusIcons.isHidden(state.hiddenIcons, icon)) { actions.setIconHidden(icon, it) }
        }
    }
    Caption(stringResource(R.string.hide_icons_note))
}

@Composable
private fun ScreensSection(state: UiState, actions: Actions) {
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
            modifier = Modifier.width(72.dp).clip(RoundedCornerShape(14.dp))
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
                onChange = {
                    position = it.roundToInt()
                    text = position.toString()
                },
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
                "-1" to stringResource(R.string.rotate_keep),
                "1" to stringResource(R.string.rotate_on),
                "0" to stringResource(R.string.rotate_off),
            ),
            rotation.toString(),
            height = 34.dp,
        ) { actions.setRotation(screen, it.toInt()) }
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

@Composable
private fun ShizukuRow(state: UiState, actions: Actions) {
    InfoRow(
        "Shizuku",
        when {
            !state.shizukuRunning -> stringResource(R.string.shizuku_state_not_running)
            !state.shizukuAllowed -> stringResource(R.string.shizuku_state_no_permission)
            else -> stringResource(R.string.shizuku_state_ready)
        },
    ) {
        when {
            // Сервер Shizuku запускается только из самого Shizuku: открываем его
            !state.shizukuRunning -> PillButton(stringResource(R.string.open), filled = true, onClick = actions::openShizuku)
            !state.shizukuAllowed -> PillButton(stringResource(R.string.allow), filled = true, onClick = actions::requestShizuku)
        }
    }
}

@Composable
private fun LinksSection(state: UiState, actions: Actions) {
    OneCard {
        ShizukuRow(state, actions)
        RowDivider()
        SwitchRow(
            stringResource(R.string.links_auto),
            state.autoLinks,
            stringResource(R.string.links_auto_note),
            actions::setAutoLinks,
        )
        RowDivider()
        ActionRow(stringResource(R.string.links_all), onClick = actions::enableAllLinks)
    }
    state.linksStatus?.let { Caption(it) }
}

@Composable
private fun NetworkSection(modifier: Modifier, state: UiState, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    // Порядок задаётся один раз при открытии: иначе строка уезжала бы из-под пальца после переключения
    LaunchedEffect(Unit) {
        NetBlock.sync(context)
        val blocked = NetBlock.blocked(context)
        apps = NetBlock.apps(context).sortedWith(compareBy({ it.packageName !in blocked }, { it.label.lowercase() }))
    }
    AppListPane(
        modifier, state, actions,
        apps,
        on = state.netBlocked,
        note = stringResource(R.string.net_note),
        onWord = stringResource(R.string.net_on_word),
        systemNote = stringResource(R.string.net_system_note),
    ) { app ->
        val note = if (app.packageName in state.netWaitingReboot) stringResource(R.string.net_after_reboot) else app.packageName
        SwitchRow(app.label, app.packageName in state.netBlocked, note, leading = { AppIcon(app.packageName) }) {
            actions.setNetBlocked(app.packageName, it)
        }
    }
}

@Composable
private fun AppsSection(modifier: Modifier, state: UiState, actions: Actions) {
    val context = LocalContext.current.applicationContext
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var disabled by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) {
        val off = AppDisable.disabled(context)
        disabled = off
        apps = AppDisable.apps(context).sortedWith(compareBy({ it.packageName !in off }, { it.label.lowercase() }))
    }
    AppListPane(
        modifier, state, actions,
        apps,
        on = disabled,
        note = stringResource(R.string.apps_note),
        onWord = stringResource(R.string.apps_on_word),
        systemNote = stringResource(R.string.apps_system_note),
        // Свои приложения проще удалить, отключать имеет смысл только системные
        systemOnly = true,
    ) { app ->
        SwitchRow(app.label, app.packageName in disabled, app.packageName, leading = { AppIcon(app.packageName) }) { off ->
            actions.setAppDisabled(app.packageName, off) { ok ->
                if (ok) disabled = if (off) disabled + app.packageName else disabled - app.packageName
            }
        }
    }
}

private enum class AppFilter(@StringRes val title: Int) {
    ALL(R.string.filter_all),
    ENABLED(R.string.filter_enabled),
    DISABLED(R.string.filter_disabled),
}

/** Выпадающий фильтр справа от заголовка группы. */
@Composable
private fun FilterMenu(selected: AppFilter, onSelect: (AppFilter) -> Unit) {
    val colors = LocalOneColors.current
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp, end = 8.dp)) {
        Text(
            stringResource(R.string.filter_value, stringResource(selected.title)),
            color = colors.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(14.dp))
                .clickable(onClickLabel = stringResource(R.string.filter), role = Role.DropdownList) { open = true }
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
                            stringResource(item.title),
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

private val CardRadius = 26.dp

/** Элемент списка на всю доступную ширину, но не шире 640dp, по центру. */
private fun LazyListScope.wide(key: Any, content: @Composable () -> Unit) {
    item(key = key) { Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) { content() } }
}

/** Одна строка карточки: у первой скруглены верхние углы, у последней нижние. */
@Composable
private fun CardCell(top: Boolean, bottom: Boolean, divider: Boolean, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(
        topStart = if (top) CardRadius else 0.dp,
        topEnd = if (top) CardRadius else 0.dp,
        bottomStart = if (bottom) CardRadius else 0.dp,
        bottomEnd = if (bottom) CardRadius else 0.dp,
    )
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().clip(shape).background(LocalOneColors.current.card)) {
        if (divider) RowDivider()
        content()
    }
}

private fun LazyListScope.cardCell(key: Any, top: Boolean, bottom: Boolean, content: @Composable () -> Unit) {
    item(key = key) { CardCell(top, bottom, divider = false, content) }
}

/** Приложения как строки карточки. [hasHead] — над ними в той же карточке уже есть строка. */
private fun LazyListScope.cardApps(list: List<AppEntry>, hasHead: Boolean, row: @Composable (AppEntry) -> Unit) {
    itemsIndexed(list, key = { _, app -> app.packageName }) { index, app ->
        CardCell(top = !hasHead && index == 0, bottom = index == list.lastIndex, divider = index > 0 || hasHead) { row(app) }
    }
}

/**
 * Раздел со списком приложений: заметка, поиск, свои приложения и сворачиваемые системные. [on] — включённые
 * (заблокированные или отключённые), onWord — как назвать их в подписи группы. Состояние держится здесь,
 * выше LazyColumn, чтобы не пропадало при прокрутке.
 */
@Composable
private fun AppListPane(
    modifier: Modifier,
    state: UiState,
    actions: Actions,
    apps: List<AppEntry>?,
    on: Set<String>,
    note: String,
    onWord: String,
    systemNote: String,
    systemOnly: Boolean = false,
    row: @Composable (AppEntry) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var filterName by rememberSaveable { mutableStateOf(AppFilter.ALL.name) }
    val filter = AppFilter.valueOf(filterName)
    val search = query.trim()

    val parts = remember(apps, search) {
        val found = when {
            apps == null -> emptyList()
            search.isEmpty() -> apps
            else -> apps.filter { it.label.contains(search, ignoreCase = true) || it.packageName.contains(search, ignoreCase = true) }
        }
        found.partition { it.system }
    }
    val system = parts.first
    val own = parts.second
    val filtered = remember(system, filter, on) {
        system.filter {
            when (filter) {
                AppFilter.ALL -> true
                AppFilter.ENABLED -> it.packageName !in on
                AppFilter.DISABLED -> it.packageName in on
            }
        }
    }
    val onCount = remember(system, on) { system.count { it.packageName in on } }

    LazyColumn(modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        wide("#shizuku") { OneCard { ShizukuRow(state, actions) } }
        wide("#note") { Caption(note) }
        wide("#search") {
            Spacer(Modifier.height(8.dp))
            SearchField(query, stringResource(R.string.search_apps)) { query = it }
        }

        if (apps == null) {
            wide("#loading") {
                Spacer(Modifier.height(12.dp))
                OneCard { InfoRow(stringResource(R.string.loading)) }
            }
        } else if (systemOnly) {
            wide("#title_system") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle(stringResource(R.string.apps_system)) }
                    FilterMenu(filter) { filterName = it.name }
                }
            }
            if (filtered.isEmpty()) {
                cardCell("#empty_system", top = true, bottom = true) { InfoRow(stringResource(R.string.nothing_found)) }
            } else {
                cardApps(filtered, hasHead = false, row)
            }
            wide("#system_note") { Caption(systemNote) }
        } else {
            wide("#title_mine") { SectionTitle(stringResource(R.string.apps_mine)) }
            if (own.isEmpty()) {
                cardCell("#empty_mine", top = true, bottom = true) { InfoRow(stringResource(R.string.nothing_found)) }
            } else {
                cardApps(own, hasHead = false, row)
            }

            wide("#title_system") { SectionTitle(stringResource(R.string.apps_system)) }
            // При поиске совпадения среди системных видны сразу
            val open = showSystem || search.isNotEmpty()
            val hasHead = search.isEmpty()
            if (hasHead) {
                cardCell("#expand", top = true, bottom = !open) {
                    ExpandRow(
                        stringResource(R.string.apps_show_system),
                        listOfNotNull(
                            pluralStringResource(R.plurals.apps_count, system.size, system.size),
                            stringResource(R.string.apps_on_count, onWord, onCount).takeIf { onCount > 0 },
                        ).joinToString(stringResource(R.string.separator)),
                        open,
                    ) { showSystem = !showSystem }
                }
            }
            if (open) {
                if (system.isEmpty()) {
                    cardCell("#empty_system", top = !hasHead, bottom = true) { InfoRow(stringResource(R.string.nothing_found)) }
                } else {
                    cardApps(system, hasHead, row)
                }
            }
            if (showSystem && search.isEmpty()) wide("#system_note") { Caption(systemNote) }
        }
        item(key = "#bottom") { Spacer(Modifier.height(24.dp).navigationBarsPadding()) }
    }
}

/** Иконки живут дольше строк: при прокрутке LazyColumn строка создаётся заново, а иконка не должна мигать. */
private val iconCache = LruCache<String, ImageBitmap>(200)

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current.applicationContext
    val sizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
    var icon by remember(packageName) { mutableStateOf(iconCache.get(packageName)) }
    LaunchedEffect(packageName) {
        if (icon != null) return@LaunchedEffect
        AppList.icon(context, packageName, sizePx)?.asImageBitmap()?.let {
            iconCache.put(packageName, it)
            icon = it
        }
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
        health = BatteryHealth.read(context)
    }
    // Нажатие на карточку: перечитать сразу, например после запуска Shizuku
    LaunchedEffect(manual) {
        if (manual == 0) return@LaunchedEffect
        health = null
        health = BatteryHealth.read(context, force = true)
        BatteryWidget.refresh(context)
    }
    OneCard {
        SwitchRow(
            stringResource(R.string.pass_through),
            state.passThrough,
            stringResource(R.string.pass_through_note),
            actions::setPassThrough,
        )
        RowDivider()
        ActionRow(stringResource(R.string.add_tile), stringResource(R.string.pass_through_tile_note), actions::addPassThroughTile)
    }
    Spacer(Modifier.height(12.dp))
    OneCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.refresh), role = Role.Button) { manual++ }
                .padding(vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Stat(health?.asocText ?: "…", stringResource(R.string.battery_asoc), Modifier.weight(1f))
            VerticalDivider()
            Stat(health?.cyclesText ?: "…", stringResource(R.string.battery_cycles), Modifier.weight(1f))
        }
        RowDivider()
        ActionRow(stringResource(R.string.add_widget), onClick = actions::addWidget)
    }
    health?.let {
        val readAt = it.readAtText(LocalContext.current)
        Caption(
            if (state.shizukuAllowed) stringResource(R.string.battery_data, readAt)
            else stringResource(R.string.battery_data_no_shizuku, readAt)
        )
    }
}
