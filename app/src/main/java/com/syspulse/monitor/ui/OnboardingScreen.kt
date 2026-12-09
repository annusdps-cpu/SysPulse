package com.syspulse.monitor.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.ShizukuStatus
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizukuStatus by app.shizukuExecutor.status.collectAsState()

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Welcome to SysPulse", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text("Choose how SysPulse reads kernel telemetry and manages processes across Android 10–17:")
            Spacer(Modifier.height(20.dp))

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Shizuku Full Mode (Recommended)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Runs shell via Shizuku.newProcess for live /proc/stat, per-core MHz, thermal sensors, force-stop, freeze & Game Mode.")
                    Text("Status: $shizukuStatus", style = MaterialTheme.typography.labelMedium)
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            ?.let { context.startActivity(it) }
                            ?: context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku")))
                    }) { Text("Install / open Shizuku & setup help") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { app.shizukuExecutor.requestPermission() }) { Text("Grant Shizuku") }
                        Button(
                            enabled = shizukuStatus == ShizukuStatus.READY,
                            onClick = {
                                scope.launch {
                                    app.preferences.setExecutionMode(ExecutionMode.SHIZUKU_FULL)
                                    app.preferences.setOnboarded(true)
                                }
                            }
                        ) { Text("Use Full Mode") }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Native Limited Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Zero ADB/root required. Uses Android SDK APIs + optional AccessibilityService fallback.")
                    Button(onClick = {
                        scope.launch {
                            app.preferences.setExecutionMode(ExecutionMode.NATIVE_LIMITED)
                            app.preferences.setOnboarded(true)
                        }
                    }) { Text("Continue in Native Mode") }
                }
            }
        }
    }
}
