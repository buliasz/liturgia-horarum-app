// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.components

import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * Call it first in a [androidx.compose.ui.window.Dialog] which looks like a whole screen. Its window starts below the
 * status bar, so the dimming of what is behind it would show only there, as a grey bar with white icons.
 */
@Composable
fun FullScreenDialogWindow() {
    val view = LocalView.current
    val lightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightTheme
            isAppearanceLightNavigationBars = lightTheme
        }
    }
}

/**
 * For the content of such a dialog: no larger than the area between the system bars, where the system puts the window.
 * Compose measures the content for `screenHeightDp`, which since Android 15 (target SDK 35) includes the bars, so the
 * end of the page would be cut off by the height of both bars. The window itself gets no insets to pad with.
 */
@Composable
fun Modifier.fitFullScreenDialogWindow(): Modifier {
    // Before Android 15 the measured size is already without the bars.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return this
    val context = LocalView.current.context
    val configuration = LocalConfiguration.current
    val area = remember(context, configuration) {
        val metrics = context.getSystemService(WindowManager::class.java).currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        metrics.bounds.apply { inset(bars.left, bars.top, bars.right, bars.bottom) }
    }
    return with(LocalDensity.current) { sizeIn(maxWidth = area.width().toDp(), maxHeight = area.height().toDp()) }
}
