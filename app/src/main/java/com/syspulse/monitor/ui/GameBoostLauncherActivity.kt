package com.syspulse.monitor.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.AppThemeStyle
import com.syspulse.monitor.service.FloatingHudService
import com.syspulse.monitor.ui.theme.SysPulseTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

class GameBoostLauncherActivity : ComponentActivity() {
    companion object {
        private const val KEY_BOOST_STARTED = "boost_started"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A rotation must not trigger a second one-shot boost.
        if (savedInstanceState?.getBoolean(KEY_BOOST_STARTED) == true) {
            finish()
            return
        }
        val app = application as SysPulseApp

        setContent {
            val themeStyle by app.preferences.themeStyle.collectAsState(initial = AppThemeStyle.MATERIAL_YOU)
            SysPulseTheme(themeStyle = themeStyle) {
                var status by remember { mutableStateOf("Cleaning RAM & heavy background apps...") }

                LaunchedEffect(Unit) {
                    val mode = app.preferences.executionMode.first()
                    val autoHud = app.preferences.gameAutoHud.first()
                    val targetGame = app.preferences.gameTargetPackage.first()

                    status = app.cleanupGameRepo.runGameBoost(mode, launchTargetGame = false).summary

                    if (autoHud && Settings.canDrawOverlays(this@GameBoostLauncherActivity)) {
                        runCatching {
                            startForegroundService(Intent(this@GameBoostLauncherActivity, FloatingHudService::class.java))
                        }
                    }

                    delay(550L)
                    if (targetGame.isNotBlank()) {
                        packageManager.getLaunchIntentForPackage(targetGame)
                            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            ?.let { startActivity(it) }
                    }
                    finish()
                }

                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ElevatedCard(modifier = Modifier.padding(24.dp)) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text("SysPulse Game Boost", style = MaterialTheme.typography.titleMedium)
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_BOOST_STARTED, true)
    }
}
