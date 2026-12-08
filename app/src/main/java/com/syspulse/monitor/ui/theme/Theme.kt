package com.syspulse.monitor.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.syspulse.monitor.core.AppThemeStyle

@Composable
fun SysPulseTheme(
    themeStyle: AppThemeStyle = AppThemeStyle.MATERIAL_YOU,
    content: @Composable () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val baseScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark || themeStyle == AppThemeStyle.AMOLED_DARK) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        }
        dark || themeStyle == AppThemeStyle.AMOLED_DARK -> darkColorScheme()
        else -> lightColorScheme()
    }
    val finalScheme = if (themeStyle == AppThemeStyle.AMOLED_DARK) {
        baseScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF101010),
            surfaceContainerHigh = Color(0xFF161616),
            surfaceContainerHighest = Color(0xFF1C1C1C)
        )
    } else baseScheme
    MaterialTheme(colorScheme = finalScheme, content = content)
}
