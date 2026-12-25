// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// iOS-like Light Color Palette
val LightBackground = Color(0xFFF2F2F7) // iOS grouped background
val LightSurface = Color(0xFFFFFFFF)    // Card white
val LightPrimary = Color(0xFF007AFF)    // iOS blue
val LightTextPrimary = Color(0xFF000000)
val LightTextSecondary = Color(0xFF8E8E93)
val LightBorder = Color(0x33000000)
val LightRed = Color(0xFFFF3B30)

// iOS-like Dark Color Palette
val DarkBackground = Color(0xFF000000)  // iOS true black
val DarkSurface = Color(0xFF1C1C1E)     // iOS dark card
val DarkPrimary = Color(0xFF0A84FF)     // iOS dark blue
val DarkTextPrimary = Color(0xFFFFFFFF)
val DarkTextSecondary = Color(0xFF8E8E93)
val DarkBorder = Color(0x33FFFFFF)
val DarkRed = Color(0xFFFF453A)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    error = LightRed,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color.White,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorder,
    error = DarkRed,
    onError = Color.White
)

fun getAppFontFamily(appFont: Int): FontFamily {
    return when (appFont) {
        1 -> FontFamily.Serif
        2 -> FontFamily.SansSerif
        3 -> {
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    FontFamily(Typeface.create("sans-serif-rounded", Typeface.NORMAL))
                } else {
                    FontFamily(Typeface.create("casual", Typeface.NORMAL))
                }
            } catch (e: Exception) {
                FontFamily.SansSerif
            }
        }
        4 -> FontFamily.Monospace
        else -> FontFamily.Default
    }
}

@Composable
fun LiturgiaHorarumTheme(
    appTheme: Int = 0,
    appFont: Int = 0,
    content: @Composable () -> Unit
) {
    val darkTheme = when (appTheme) {
        1 -> false // Dzienny
        2 -> true  // Nocny
        else -> isSystemInDarkTheme() // Zgodnie z systemem
    }

    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    // The system bars follow the app theme, not the system's mode: the window's background shows behind them (before
    // Android 15 they have a colour of their own), so it must fit the colour of their icons.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val background = colorScheme.background.toArgb()
            window.setBackgroundDrawable(ColorDrawable(background))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                window.statusBarColor = background
                // Android 7 has only white icons in the navigation bar.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = background
                }
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val fontFamily = getAppFontFamily(appFont)

    val typography = Typography(
        displayLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 57.sp),
        displayMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 45.sp),
        displaySmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 36.sp),
        headlineLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 32.sp),
        headlineMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
        headlineSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp),
        titleMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
        titleSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp),
        bodyLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 17.sp),
        bodyMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp),
        bodySmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp),
        labelLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp),
        labelMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp),
        labelSmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp)
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content
    )
}
