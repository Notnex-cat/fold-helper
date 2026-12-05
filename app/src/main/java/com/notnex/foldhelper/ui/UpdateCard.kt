package com.notnex.foldhelper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.R
import com.notnex.foldhelper.SHIZUKU_PACKAGE
import com.notnex.foldhelper.UpdateInfo
import com.notnex.foldhelper.UpdateState
import com.notnex.foldhelper.Updates

/** Команда для установки с компьютера: обычный установщик приложение с targetSdk 22 не примет. */
private const val ADB_INSTALL = "adb install -r --bypass-low-target-sdk-block FoldHelper.apk"

/** Сколько строк списка изменений видно, пока он свёрнут. */
private const val COLLAPSED_LINES = 6

/** Карточка над списком разделов: вышла новая версия. Без Shizuku кнопка открывает страницу релиза. */
@Composable
internal fun UpdateCard(state: UiState, actions: Actions) {
    val update by Updates.state.collectAsState()
    val current = update
    val info: UpdateInfo = when (current) {
        UpdateState.None -> return
        is UpdateState.Available -> current.info
        is UpdateState.Downloading -> current.info
        is UpdateState.Downloaded -> current.info
        is UpdateState.Installing -> current.info
        is UpdateState.Failed -> current.info
    }
    val colors = LocalOneColors.current
    // Есть APK и установлен Shizuku — кнопка качает и ставит (не запущен — файл ждёт его в состоянии «Скачано»).
    // Shizuku нет вовсе — человек обновляется с ПК: страница релиза и команда adb, как раньше
    val packages = LocalContext.current.packageManager
    val hasShizuku = remember { runCatching { packages.getPackageInfo(SHIZUKU_PACKAGE, 0) }.isSuccess }
    val canDownload = info.apkUrl != null && (state.shizukuRunning || hasShizuku)
    OneCard {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                stringResource(R.string.update_title, info.version),
                color = colors.text,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            if (info.body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Changelog(info)
            }
            Spacer(Modifier.height(12.dp))
            when (current) {
                is UpdateState.Downloading -> {
                    val fraction = if (info.size > 0) (current.done.toFloat() / info.size).coerceIn(0f, 1f) else null
                    Text(
                        stringResource(R.string.update_downloading, ((fraction ?: 0f) * 100).toInt()),
                        color = colors.secondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (fraction != null) {
                        LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth(), color = colors.control, trackColor = colors.trackOff)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.control, trackColor = colors.trackOff)
                    }
                }
                is UpdateState.Installing -> {
                    Text(stringResource(R.string.update_installing), color = colors.secondary, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.control, trackColor = colors.trackOff)
                }
                is UpdateState.Downloaded -> {
                    Text(
                        stringResource(
                            when {
                                state.shizukuAllowed -> R.string.update_downloaded_ready
                                state.shizukuRunning -> R.string.update_downloaded_allow
                                else -> R.string.update_downloaded_start
                            },
                        ),
                        color = colors.secondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            stringResource(R.string.update_install_now),
                            filled = true,
                            enabled = state.shizukuAllowed,
                            onClick = actions::installUpdate,
                        )
                        if (!state.shizukuAllowed) {
                            if (state.shizukuRunning) {
                                PillButton(stringResource(R.string.allow), onClick = actions::requestShizuku)
                            } else {
                                PillButton(stringResource(R.string.update_open_shizuku), onClick = actions::openShizukuForUpdate)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TextLink(stringResource(R.string.update_release_page), actions::openUpdatePage)
                        TextLink(stringResource(R.string.update_later), actions::dismissUpdate)
                    }
                    if (!state.shizukuAllowed) AdbHint()
                }
                else -> {
                    if (current is UpdateState.Failed) {
                        Text(current.message, color = colors.secondary, fontSize = 13.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            stringResource(if (canDownload) R.string.update_install else R.string.update_download),
                            filled = true,
                            onClick = if (canDownload) actions::installUpdate else actions::openUpdatePage,
                        )
                        PillButton(stringResource(R.string.update_later), onClick = actions::dismissUpdate)
                    }
                    if (!canDownload) AdbHint()
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

/** Установка с компьютера: пояснение и команда, которую можно выделить и скопировать. */
@Composable
private fun AdbHint() {
    val colors = LocalOneColors.current
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.update_adb_note), color = colors.secondary, fontSize = 13.sp, lineHeight = 18.sp)
    // Долгое нажатие выделяет команду, и её можно скопировать
    SelectionContainer {
        Text(
            ADB_INSTALL,
            Modifier.padding(top = 4.dp),
            color = colors.text,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
        )
    }
}

/** Вторичное действие карточки: акцентный текст без подложки. */
@Composable
private fun TextLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        color = LocalOneColors.current.accent,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Список изменений из описания релиза, свёрнутый до нескольких строк. */
@Composable
private fun Changelog(info: UpdateInfo) {
    val colors = LocalOneColors.current
    val text = remember(info.body) { markdownText(info.body) }
    var expanded by remember(info.version) { mutableStateOf(false) }
    var overflow by remember(info.version) { mutableStateOf(false) }
    Text(
        text,
        Modifier.fillMaxWidth(),
        color = colors.secondary,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
    )
    if (overflow || expanded) {
        Text(
            stringResource(if (expanded) R.string.update_show_less else R.string.update_show_all),
            Modifier.clickable(role = Role.Button) { expanded = !expanded }.padding(vertical = 6.dp),
            color = colors.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private val HEADING = Regex("^#{1,6}\\s+(.*)$")
private val BULLET = Regex("^\\s*[-*+]\\s+(.*)$")
private val BOLD = Regex("\\*\\*(.+?)\\*\\*")

/** Простой markdown: «- » в «• », **жирный** и заголовки «#» жирным, обратные кавычки убираются, пустые строки не множатся. */
internal fun markdownText(body: String): AnnotatedString = buildAnnotatedString {
    fun inline(line: String) {
        val clean = line.replace("`", "")
        var from = 0
        for (match in BOLD.findAll(clean)) {
            append(clean.substring(from, match.range.first))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[1]) }
            from = match.range.last + 1
        }
        append(clean.substring(from))
    }

    var blank = false
    for (raw in body.replace("\r", "").trim().lines()) {
        val line = raw.trimEnd()
        if (line.isBlank()) {
            blank = true
            continue
        }
        if (length > 0) append(if (blank) "\n\n" else "\n")
        blank = false
        val heading = HEADING.matchEntire(line)
        val bullet = BULLET.matchEntire(line)
        when {
            heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(heading.groupValues[1]) }
            bullet != null -> {
                append("• ")
                inline(bullet.groupValues[1])
            }
            else -> inline(line)
        }
    }
}
