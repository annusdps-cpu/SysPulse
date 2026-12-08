package com.syspulse.monitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.syspulse.monitor.core.AppThemeStyle
import com.syspulse.monitor.ui.MainShellScreen
import com.syspulse.monitor.ui.OnboardingScreen
import com.syspulse.monitor.ui.theme.SysPulseTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as SysPulseApp
        setContent {
            val themeStyle by app.preferences.themeStyle.collectAsState(initial = AppThemeStyle.MATERIAL_YOU)
            val onboarded by app.preferences.onboardingCompleted.collectAsState(initial = true)
            SysPulseTheme(themeStyle = themeStyle) {
                if (!onboarded) OnboardingScreen(app = app)
                else MainShellScreen(app = app)
            }
        }
    }
}
