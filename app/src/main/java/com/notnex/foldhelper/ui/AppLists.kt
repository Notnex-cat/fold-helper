package com.notnex.foldhelper.ui

import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.AppDisable
import com.notnex.foldhelper.AppEntry
import com.notnex.foldhelper.AppList
import com.notnex.foldhelper.NetBlock
import com.notnex.foldhelper.R

@Composable
internal fun NetworkSection(modifier: Modifier, state: UiState, actions: Actions) {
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
internal fun AppsSection(modifier: Modifier, state: UiState, actions: Actions) {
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
internal fun LazyListScope.wide(key: Any, content: @Composable () -> Unit) {
    item(key = key) { Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) { content() } }
}

/** Одна строка карточки: у первой скруглены верхние углы, у последней нижние. */
@Composable
internal fun CardCell(top: Boolean, bottom: Boolean, divider: Boolean, content: @Composable () -> Unit) {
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
internal fun AppIcon(packageName: String) {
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
