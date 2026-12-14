package com.suyi.fit.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val FitDarkScheme = darkColorScheme(
    primary = FitColors.Signal,
    onPrimary = FitColors.Black,
    secondary = FitColors.TextSecondary,
    onSecondary = FitColors.Black,
    background = FitColors.Black,
    onBackground = FitColors.TextPrimary,
    surface = FitColors.Surface,
    onSurface = FitColors.TextPrimary,
    surfaceVariant = FitColors.SurfaceHigh,
    onSurfaceVariant = FitColors.TextSecondary,
    outline = FitColors.Hairline,
    error = FitColors.Danger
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
