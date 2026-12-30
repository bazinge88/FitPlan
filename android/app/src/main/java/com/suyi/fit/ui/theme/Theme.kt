package com.suyi.fit.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val FitDarkScheme = darkColorScheme(
    primary = FitColors.Signal,
    onPrimary = FitColors.Black,
    secondary = FitColors.Info,
    onSecondary = FitColors.Black,
    tertiary = FitColors.Success,
    background = FitColors.Background,
    primaryContainer = FitColors.SignalDeep,
    onPrimaryContainer = FitColors.Signal,
    surfaceContainer = FitColors.SurfaceHigh,
    surfaceContainerHigh = FitColors.SurfaceHigh,
    surfaceContainerHighest = FitColors.SurfaceTop,
    surfaceTint = FitColors.Signal,
    outlineVariant = FitColors.Hairline,
    onBackground = FitColors.TextPrimary,
    surface = FitColors.Surface,
    onSurface = FitColors.TextPrimary,
    surfaceVariant = FitColors.SurfaceHigh,
    onSurfaceVariant = FitColors.TextSecondary,
    outline = FitColors.TextTertiary,
    error = FitColors.Danger,
    onError = FitColors.Black
)

/**
 * 应用永远走纯黑 OLED 主题，不跟随系统浅色 —— 健身房弱光下的唯一正确解。
 */
@Composable
fun FitTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
    MaterialTheme(colorScheme = FitDarkScheme, typography = FitTypography, content = content)
}
