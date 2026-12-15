@file:OptIn(ExperimentalMaterial3Api::class)

package com.notnex.foldhelper.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.Key
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Restore
import com.notnex.foldhelper.StatusIcons
import com.notnex.foldhelper.prefs
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    fun addDesktopTile()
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
    fun openAndroidData()
    fun setAutoLinks(on: Boolean)
    fun enableAllLinks()
    fun setNetBlocked(packageName: String, blocked: Boolean)
    fun setAppDisabled(packageName: String, disabled: Boolean, done: (Boolean) -> Unit)
    fun exportSettings()
    fun importSettings()
    fun installShizuku()
    fun forgetRestore()
    fun addWidget()
    fun setUpdateCheck(on: Boolean)
    fun checkUpdates()
    fun installUpdate()
    fun dismissUpdate()
    fun openUpdatePage()
    fun openShizukuForUpdate()
}

/** Разделы главного экрана, как в настройках One UI. */
enum class Section(@StringRes val title: Int, val icon: Int, val tint: Long) {
    GESTURES(R.string.section_gestures, R.drawable.ic_cat_gestures, 0xFF3E91FF),
    DISPLAY(R.string.section_display, R.drawable.ic_cat_display, 0xFF5AAE4B),
    STATUS_BAR(R.string.section_status_bar, R.drawable.ic_cat_statusbar, 0xFF8C6BF1),
    LINKS(R.string.section_links, R.drawable.ic_cat_links, 0xFFF29A38),
    FILES(R.string.section_files, R.drawable.ic_cat_files, 0xFFD4A72C),
    DESKTOP(R.string.section_desktop, R.drawable.ic_cat_display, 0xFF2AA7C9),
    NETWORK(R.string.section_network, R.drawable.ic_cat_network, 0xFFE5534B),
    APPS(R.string.section_apps, R.drawable.ic_cat_apps, 0xFF6E7B8B),
    BATTERY(R.string.section_battery, R.drawable.ic_cat_battery, 0xFF34B78F),

    /** Подстраница раздела «Аккумулятор»: в списке разделов не показывается, назад ведёт в родителя. */
    BATTERY_USAGE(R.string.section_battery_usage, R.drawable.ic_cat_battery, 0xFF34B78F),
    BATTERY_SINCE(R.string.battery_mode_since_charge, R.drawable.ic_cat_battery, 0xFF34B78F);

    val parent: Section? get() = if (this == BATTERY_USAGE || this == BATTERY_SINCE) BATTERY else null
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
    // Подстраница закрывается назад в свой раздел
    shown.parent?.let { parent -> BackHandler { onOpen(parent) } }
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
                SectionPane(section, Modifier.fillMaxWidth(), state, refresh, actions, onOpen)
            }
        }
    }
}

/**
 * Один столбец, переходы как в настройках One UI: раздел наезжает на список справа, а при жесте «назад»
 * уезжает за пальцем и открывает список под собой. [shown] — сколько раздела видно, от 0 до 1.
 * Если система не присылает ход жеста, раздел так же уезжает по его окончании.
 * Подстраница (например, расход батареи) так же наезжает на свой раздел: у неё свой [subShown], а раздел под ней остаётся на месте.
 */
@Composable
private fun StackScreen(state: UiState, refresh: Int, actions: Actions, open: Section?, setOpen: (Section?) -> Unit) {
    val base = open?.parent ?: open
    val sub = open?.takeIf { it.parent != null }
    val shown = remember { Animatable(if (open != null) 1f else 0f) }
    val subShown = remember { Animatable(if (sub != null) 1f else 0f) }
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

    fun closeSub() {
        scope.launch {
            subShown.animateTo(0f, tween(260))
            setOpen(base)
        }
    }

    SlideBackHandler(enabled = open != null && sub == null, shown, scope, ::close)
    SlideBackHandler(enabled = sub != null, subShown, scope, ::closeSub)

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
        if (base != null) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        // Под подстраницей раздел чуть сдвигается влево, как список под разделом
                        translationX = size.width * (1f - shown.value) - 0.25f * size.width * subShown.value
                        if (shown.value < 1f) {
                            shape = RoundedCornerShape(28.dp)
                            clip = true
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(Color.Black, alpha = 0.45f * subShown.value)
                    }
                    // Нажатия по пустому месту раздела не должны доходить до списка под ним
                    .pointerInput(Unit) {},
            ) {
                key(base) {
                    ScreenScaffold(section = base, actions = actions, onBack = ::close) {
                        SectionPane(base, Modifier.fillMaxSize().padding(horizontal = 12.dp), state, refresh, actions) { section ->
                            setOpen(section)
                            scope.launch { subShown.animateTo(1f, tween(300)) }
                        }
                    }
                }
            }
        }
        if (sub != null) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        translationX = size.width * (1f - subShown.value)
                        if (subShown.value < 1f) {
                            shape = RoundedCornerShape(28.dp)
                            clip = true
                        }
                    }
                    .pointerInput(Unit) {},
            ) {
                key(sub) {
                    ScreenScaffold(section = sub, actions = actions, onBack = ::closeSub) {
                        SectionPane(sub, Modifier.fillMaxSize().padding(horizontal = 12.dp), state, refresh, actions) {}
                    }
                }
            }
        }
    }
}

/** Жест «назад»: экран идёт за пальцем ([shown] от 1 вниз), а по отпусканию [close] уводит его до конца. */
@Composable
private fun SlideBackHandler(enabled: Boolean, shown: Animatable<Float, AnimationVector1D>, scope: CoroutineScope, close: () -> Unit) {
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            // Как в настройках: экран идёт за пальцем, но не уезжает целиком, пока жест не отпущен
            events.collect { shown.snapTo(1f - 0.7f * it.progress) }
            close()
        } catch (e: CancellationException) {
            scope.launch { shown.animateTo(1f, tween(200)) }
            throw e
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

/** Три точки справа вверху: экспорт и импорт настроек, обновления. */
@Composable
private fun SettingsMenu(actions: Actions) {
    val colors = LocalOneColors.current
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    // Перечитывается при каждом открытии меню: настройку мог поменять и импорт
    val autoUpdates = remember(open) { prefs(context).getBoolean(Key.UPDATE_CHECK, true) }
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
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_check_updates), color = colors.text) },
                onClick = {
                    open = false
                    actions.checkUpdates()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_auto_updates), color = colors.text) },
                trailingIcon = { if (autoUpdates) Text("✓", color = colors.accent, fontWeight = FontWeight.Bold) },
                onClick = {
                    open = false
                    actions.setUpdateCheck(!autoUpdates)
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

/** Разделы со списками приложений (и подстраницы с ними) — на LazyColumn, остальные — в обычной прокручиваемой колонке. */
@Composable
private fun SectionPane(
    section: Section,
    modifier: Modifier,
    state: UiState,
    refresh: Int,
    actions: Actions,
    openSection: (Section) -> Unit,
) {
    when (section) {
        Section.NETWORK -> NetworkSection(modifier, state, actions)
        Section.APPS -> AppsSection(modifier, state, actions)
        Section.BATTERY_USAGE -> BatteryUsageSection(modifier, state, refresh)
        Section.BATTERY_SINCE -> BatterySinceSection(modifier, refresh)
        else -> Pane(modifier) { SectionContent(section, state, refresh, actions, openSection) }
    }
}

@Composable
private fun SectionList(state: UiState, selected: Section?, actions: Actions, onOpen: (Section) -> Unit) {
    UpdateCard(state, actions)
    Permissions(state)
    RestoreCard(state, actions)
    OneCard {
        // Открытая подстраница подсвечивает свой раздел
        val current = selected?.parent ?: selected
        Section.entries.filter { it.parent == null }.forEachIndexed { index, section ->
            if (index > 0) RowDivider()
            CategoryRow(section, summary(section, state), section == current) { onOpen(section) }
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
        Section.FILES ->
            if (state.shizukuRunning) stringResource(R.string.android_data_title) else stringResource(R.string.shizuku_not_running)
        Section.DESKTOP -> stringResource(R.string.summary_desktop)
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
        // В списке разделов не показывается
        Section.BATTERY_USAGE, Section.BATTERY_SINCE -> ""
    }
}

@Composable
private fun SectionContent(section: Section, state: UiState, refresh: Int, actions: Actions, openSection: (Section) -> Unit) {
    when (section) {
        Section.GESTURES -> Gesture(state, actions)
        Section.DISPLAY -> {
            AnimationsSection(state, actions)
            ScreensSection(state, actions)
        }
        Section.STATUS_BAR -> StatusBarSection(state, actions)
        Section.LINKS -> LinksSection(state, actions)
        Section.FILES -> FilesSection(state, actions)
        Section.DESKTOP -> DesktopSection(state, actions)
        // Рисуются в SectionPane, на LazyColumn
        Section.NETWORK, Section.APPS, Section.BATTERY_USAGE, Section.BATTERY_SINCE -> Unit
        Section.BATTERY -> BatterySection(state, refresh, actions, openSection)
    }
}
