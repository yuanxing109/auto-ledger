package com.eta.autoledger.ui.theme

import androidx.compose.foundation.background
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import com.eta.autoledger.ui.rememberMotionDuration

val LocalOilColors = staticCompositionLocalOf { OilPalette.light }
val LocalOilDimens = staticCompositionLocalOf { OilDimens.default }
val LocalOilTypography = staticCompositionLocalOf { OilTypography() }
val LocalOilShapes = staticCompositionLocalOf { OilShapes() }
val LocalOilWallpaperActive = staticCompositionLocalOf { false }

/**
 * 页面正文的实色账页。自定义壁纸开启时只在两侧露出壁纸，正文仍保持实色背景。
 */
@Composable
fun Modifier.oilPageSurface(): Modifier {
    val active = LocalOilWallpaperActive.current
    return if (active) {
        padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(OilTheme.colors.canvas)
    } else {
        background(OilTheme.colors.canvas)
    }
}

/** Oil UI 的单一主题入口。页面与基础组件只从这里读取视觉 Token。 */
object OilTheme {
    var dark: Boolean = false
        internal set

    val colors: OilColors
        @Composable @ReadOnlyComposable get() = LocalOilColors.current

    val dimens: OilDimens
        @Composable @ReadOnlyComposable get() = LocalOilDimens.current

    val typography: OilTypography
        @Composable @ReadOnlyComposable get() = LocalOilTypography.current

    val shapes: OilShapes
        @Composable @ReadOnlyComposable get() = LocalOilShapes.current
}

@Composable
fun OilThemeProvider(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val light = OilPalette.light
    val darkPalette = OilPalette.dark
    val motion = rememberMotionDuration(240)
    val transition = updateTransition(targetState = dark, label = "oil-theme-colors")
    @Composable
    fun androidx.compose.animation.core.Transition<Boolean>.color(
        lightValue: androidx.compose.ui.graphics.Color,
        darkValue: androidx.compose.ui.graphics.Color,
    ) = animateColor(transitionSpec = { tween(motion) }) { isDark ->
        if (isDark) darkValue else lightValue
    }
    val colors = OilColors(
        canvas = transition.color(light.canvas, darkPalette.canvas).value,
        surface = transition.color(light.surface, darkPalette.surface).value,
        surfaceRaised = transition.color(light.surfaceRaised, darkPalette.surfaceRaised).value,
        surfaceMuted = transition.color(light.surfaceMuted, darkPalette.surfaceMuted).value,
        surfacePressed = transition.color(light.surfacePressed, darkPalette.surfacePressed).value,
        line = transition.color(light.line, darkPalette.line).value,
        divider = transition.color(light.divider, darkPalette.divider).value,
        ink = transition.color(light.ink, darkPalette.ink).value,
        inkMuted = transition.color(light.inkMuted, darkPalette.inkMuted).value,
        inkFaint = transition.color(light.inkFaint, darkPalette.inkFaint).value,
        accent = transition.color(light.accent, darkPalette.accent).value,
        accentPressed = transition.color(light.accentPressed, darkPalette.accentPressed).value,
        onAccent = transition.color(light.onAccent, darkPalette.onAccent).value,
        heroSurface = transition.color(light.heroSurface, darkPalette.heroSurface).value,
        heroMuted = transition.color(light.heroMuted, darkPalette.heroMuted).value,
        onHero = transition.color(light.onHero, darkPalette.onHero).value,
        onHeroMuted = transition.color(light.onHeroMuted, darkPalette.onHeroMuted).value,
        income = transition.color(light.income, darkPalette.income).value,
        expense = transition.color(light.expense, darkPalette.expense).value,
        danger = transition.color(light.danger, darkPalette.danger).value,
        warning = transition.color(light.warning, darkPalette.warning).value,
        scrim = transition.color(light.scrim, darkPalette.scrim).value,
        shadow = transition.color(light.shadow, darkPalette.shadow).value,
        chartGrid = transition.color(light.chartGrid, darkPalette.chartGrid).value,
        chartMuted = transition.color(light.chartMuted, darkPalette.chartMuted).value,
        incomeMuted = transition.color(light.incomeMuted, darkPalette.incomeMuted).value,
        expenseMuted = transition.color(light.expenseMuted, darkPalette.expenseMuted).value,
        chart1 = transition.color(light.chart1, darkPalette.chart1).value,
        chart2 = transition.color(light.chart2, darkPalette.chart2).value,
        chart3 = transition.color(light.chart3, darkPalette.chart3).value,
        chart4 = transition.color(light.chart4, darkPalette.chart4).value,
        chart5 = transition.color(light.chart5, darkPalette.chart5).value,
        chart6 = transition.color(light.chart6, darkPalette.chart6).value,
    )
    val dimens = remember { OilDimens.default }
    val typography = remember { OilTypography() }
    val shapes = remember { OilShapes() }
    OilTheme.dark = dark
    CompositionLocalProvider(
        LocalOilColors provides colors,
        LocalOilDimens provides dimens,
        LocalOilTypography provides typography,
        LocalOilShapes provides shapes,
        content = content,
    )
}
