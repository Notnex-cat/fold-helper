package com.notnex.gestureguard.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class OneColors(
    val background: Color,
    val card: Color,
    val divider: Color,
    val text: Color,
    val secondary: Color,
    val caption: Color,
    /** Заголовки и подписи-значения. */
    val accent: Color,
    /** Заливка переключателей, ползунков и главных кнопок. */
    val control: Color,
    val onControl: Color,
    val switchOff: Color,
    val trackOff: Color,
    val field: Color,
)

val LocalOneColors = staticCompositionLocalOf<OneColors> { error("OneUiTheme не задана") }

/** Акцент берётся из палитры обоев, как в настройках One UI. */
@Composable
fun OneUiTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    val colors = if (dark) {
        // Поверхности сняты с экрана «Дисплей» на SM-F966B
        OneColors(
            background = Color(0xFF010101),
            card = Color(0xFF1B1B1B),
            divider = Color(0xFF3A3A3D),
            text = Color(0xFFFCFCFF),
            secondary = Color(0xFF979799),
            caption = Color(0xFFA2ACBA),
            accent = scheme.primary,
            control = colorResource(android.R.color.system_accent1_300),
            onControl = Color(0xFF0B1220),
            switchOff = Color(0xFF636368),
            trackOff = colorResource(android.R.color.system_accent2_700),
            field = Color(0xFF2B2B2E),
        )
    } else {
        OneColors(
            background = scheme.surfaceContainer,
            card = scheme.surfaceContainerLowest,
            divider = scheme.outlineVariant,
            text = scheme.onSurface,
            secondary = scheme.onSurfaceVariant,
            caption = scheme.onSurfaceVariant,
            accent = scheme.primary,
            control = colorResource(android.R.color.system_accent1_500),
            onControl = Color.White,
            switchOff = scheme.outline,
            trackOff = colorResource(android.R.color.system_accent2_100),
            field = scheme.surfaceContainerHigh,
        )
    }
    CompositionLocalProvider(LocalOneColors provides colors) {
        MaterialTheme(
            colorScheme = scheme.copy(background = colors.background),
            typography = oneUiTypography(),
        ) {
            // Без разрядки между буквами, которую Material добавляет по умолчанию
            ProvideTextStyle(TextStyle(fontFamily = OneUiFont, letterSpacing = 0.sp), content)
        }
    }
}

/** Системный шрифт One UI. На других прошивках семейства `sec` нет, и берётся обычный. */
private val OneUiFont = FontFamily(
    listOf(FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(DeviceFontFamilyName("sec"), weight = it)
    },
)

/** Нужна заголовку: [LargeTopAppBar] берёт стиль из типографики, а не из окружения. */
private fun oneUiTypography(): Typography {
    val base = Typography()
    fun TextStyle.oneUi() = copy(fontFamily = OneUiFont, letterSpacing = 0.sp)
    return base.copy(
        headlineMedium = base.headlineMedium.oneUi(),
        titleLarge = base.titleLarge.oneUi(),
    )
}
