package com.syspulse.monitor

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.syspulse.monitor.core.AppThemeStyle
import com.syspulse.monitor.core.PermissionsHubInspector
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
            // null = DataStore not read yet: show nothing instead of flashing the wrong screen.
            val onboarded by app.preferences.onboardingCompleted.collectAsState(initial = null)
            val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

            LaunchedEffect(onboarded) {
                if (onboarded == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !PermissionsHubInspector.hasNotifications(this@MainActivity)
                ) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            SysPulseTheme(themeStyle = themeStyle) {
                when (onboarded) {
                    null -> Surface(modifier = Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) }
                    false -> OnboardingScreen(app = app)
                    true -> MainShellScreen(app = app)
                }
            }
        }
    }
}
