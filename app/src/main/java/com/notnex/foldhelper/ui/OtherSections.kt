package com.notnex.foldhelper.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.BatteryHealth
import com.notnex.foldhelper.BatteryWidget
import com.notnex.foldhelper.CpuLimit
import com.notnex.foldhelper.Desktop
import com.notnex.foldhelper.DesktopActivity
import com.notnex.foldhelper.Key
import com.notnex.foldhelper.R
import com.notnex.foldhelper.Restore
import com.notnex.foldhelper.StatusIcons
import com.notnex.foldhelper.prefs

/** После импорта: отключённые приложения и запреты интернета ждут Shizuku или установки самих приложений. */
@Composable
internal fun RestoreCard(state: UiState, actions: Actions) {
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
internal fun Permissions(state: UiState) {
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
internal fun Gesture(state: UiState, actions: Actions) {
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
internal fun StatusBarSection(state: UiState, actions: Actions) {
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
internal fun ShizukuRow(state: UiState, actions: Actions) {
    InfoRow(
        stringResource(R.string.shizuku),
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
internal fun LinksSection(state: UiState, actions: Actions) {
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
internal fun FilesSection(state: UiState, actions: Actions) {
    OneCard {
        ShizukuRow(state, actions)
        RowDivider()
        InfoRow(stringResource(R.string.android_data_title), stringResource(R.string.android_data_summary)) {
            PillButton(stringResource(R.string.open), filled = true, onClick = actions::openAndroidData)
        }
    }
}

@Composable
internal fun DesktopSection(state: UiState, actions: Actions) {
    val context = LocalContext.current
    OneCard {
        ShizukuRow(state, actions)
        RowDivider()
        InfoRow(stringResource(R.string.section_desktop), stringResource(R.string.desktop_note)) {
            val running by Desktop.running.collectAsState()
            // Запущенный рабочий стол подложка возвращает сама (onResume → showDesktop)
            PillButton(stringResource(if (running) R.string.desktop_return else R.string.desktop_start), filled = true) {
                context.startActivity(Intent(context, DesktopActivity::class.java))
            }
        }
        RowDivider()
        ActionRow(stringResource(R.string.add_tile), onClick = actions::addDesktopTile)
        RowDivider()
        InfoRow(stringResource(R.string.desktop_gestures_title), stringResource(R.string.desktop_gestures))
        RowDivider()
        var modifierGestures by remember { mutableStateOf(prefs(context).getBoolean(Key.DESKTOP_MODIFIER_GESTURES, true)) }
        SwitchRow(stringResource(R.string.desktop_modifier_gestures), modifierGestures, stringResource(R.string.desktop_modifier_gestures_note)) {
            prefs(context).edit().putBoolean(Key.DESKTOP_MODIFIER_GESTURES, it).apply()
            modifierGestures = it
        }
    }
}

@Composable
internal fun BatterySection(state: UiState, refresh: Int, actions: Actions, openSection: (Section) -> Unit) {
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
    BatterySummary(refresh, { openSection(Section.BATTERY_USAGE) }, { openSection(Section.BATTERY_SINCE) })
    Spacer(Modifier.height(12.dp))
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
        var cpuLimit by remember { mutableStateOf(CpuLimit.isOn(context)) }
        SwitchRow(stringResource(R.string.cpu_limit), cpuLimit, stringResource(R.string.cpu_limit_note)) {
            CpuLimit.set(context, it)
            cpuLimit = it
        }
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
