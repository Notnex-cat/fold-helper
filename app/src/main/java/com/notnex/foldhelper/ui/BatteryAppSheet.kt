@file:OptIn(ExperimentalMaterial3Api::class)

package com.notnex.foldhelper.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notnex.foldhelper.AppUsage
import com.notnex.foldhelper.BatteryUsage
import com.notnex.foldhelper.R
import com.notnex.foldhelper.TAG

/** Лист с подробностями приложения: время, расход по состояниям и компонентам, переход к настройкам приложения. */
@Composable
internal fun AppUsageSheet(app: AppUsage, usage: BatteryUsage, period: String, onDismiss: () -> Unit) {
    val colors = LocalOneColors.current
    val activity = LocalContext.current
    val share = if (usage.deviceMah > 0) (app.totalMah / usage.deviceMah * 100).toInt() else 0
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.background,
        contentColor = colors.text,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.iconPackage)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.label, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp)
                    Text(period, color = colors.secondary, fontSize = 13.sp)
                    Text(
                        stringResource(
                            R.string.battery_two_parts,
                            mahText(app.totalMah),
                            stringResource(R.string.battery_usage_percent, share),
                        ),
                        color = colors.secondary,
                        fontSize = 15.sp,
                    )
                }
            }

            if (app.foregroundMs + app.backgroundMs + app.innerForegroundMs + app.coverForegroundMs > 0) {
                SectionTitle(stringResource(R.string.battery_app_time))
                OneCard {
                    SheetRow(stringResource(R.string.battery_app_total_time), durationText(app.foregroundMs + app.backgroundMs))
                    RowDivider()
                    SheetRow(stringResource(R.string.battery_app_screen_on_time), durationText(app.foregroundMs))
                    RowDivider()
                    SheetRow(stringResource(R.string.battery_app_bg_time), durationText(app.backgroundMs))
                    if (usage.screens != null) {
                        RowDivider()
                        SheetRow(stringResource(R.string.battery_usage_inner), durationText(app.innerForegroundMs))
                        RowDivider()
                        SheetRow(stringResource(R.string.battery_usage_cover), durationText(app.coverForegroundMs))
                    }
                }
            }

            SectionTitle(stringResource(R.string.battery_app_power))
            OneCard {
                SheetRow(stringResource(R.string.battery_usage_screen_on), mahText(app.onMah))
                if (usage.screens != null) {
                    RowDivider()
                    SheetRow(stringResource(R.string.battery_usage_inner), mahText(app.innerMah))
                    RowDivider()
                    SheetRow(stringResource(R.string.battery_usage_cover), mahText(app.coverMah))
                }
                RowDivider()
                SheetRow(stringResource(R.string.battery_usage_sleep), mahText(app.offMah))
                RowDivider()
                SheetRow(stringResource(R.string.battery_app_background), mahText(app.backgroundMah))
            }

            if (app.components.isNotEmpty()) {
                SectionTitle(stringResource(R.string.battery_app_components))
                OneCard {
                    app.components.forEachIndexed { index, component ->
                        if (index > 0) RowDivider()
                        SheetRow(
                            component.label,
                            if (component.durationMs > 0) {
                                stringResource(R.string.battery_two_parts, mahText(component.mah), durationText(component.durationMs))
                            } else {
                                mahText(component.mah)
                            },
                            dot = BatteryPalette.component(index),
                        )
                    }
                }
            }

            if (!app.system) {
                Spacer(Modifier.height(16.dp))
                PillButton(
                    stringResource(R.string.battery_app_info),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.iconPackage}"))
                        try {
                            activity.startActivity(intent)
                        } catch (e: ActivityNotFoundException) {
                            Log.e(TAG, "app details settings missing", e)
                        }
                    },
                )
            }
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

/** Название слева (с цветной точкой [dot], если задана), значение справа; длинное значение переносится, название сжимается. */
@Composable
private fun SheetRow(title: String, value: String, dot: Color? = null) {
    val colors = LocalOneColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(10.dp))
        }
        Text(title, Modifier.weight(1f), color = colors.text, fontSize = 17.sp, lineHeight = 22.sp)
        Spacer(Modifier.width(12.dp))
        Text(value, color = colors.secondary, fontSize = 17.sp, lineHeight = 22.sp)
    }
}
