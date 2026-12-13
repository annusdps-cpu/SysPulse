package com.syspulse.monitor.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.MainTab
import com.syspulse.monitor.core.ShizukuStatus
import com.syspulse.monitor.service.FloatingHudService
import com.syspulse.monitor.ui.tabs.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShellScreen(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLargeScreen = LocalConfiguration.current.screenWidthDp >= 600

    var currentTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var showSettings by remember { mutableStateOf(false) }
    var cleanupInitialSection by remember { mutableStateOf<CleanupSection?>(null) }

    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val shizukuStatus by app.shizukuExecutor.status.collectAsState()
    val selfFootprint by app.telemetryEngine.selfFootprint.collectAsState()
    val hudActive by app.telemetryEngine.isFloatingHudActive.collectAsState()
    val telemetryDegraded by app.telemetryEngine.isDegraded.collectAsState()

    val tabIcons = mapOf(
        MainTab.DASHBOARD to Icons.Default.Dashboard,
        MainTab.PROCESSES to Icons.Default.Memory,
        MainTab.CLEANUP_GAME to Icons.Default.SportsEsports,
        MainTab.BATTERY to Icons.Default.BatteryChargingFull,
        MainTab.NETWORK to Icons.Default.NetworkCheck,
        MainTab.DEVICE_INFO to Icons.Default.PermDeviceInformation
    )

    if (showSettings) {
        BackHandler(enabled = true) { showSettings = false }
        SettingsScreen(app = app, onBack = { showSettings = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SysPulse", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            val isShizuku = mode == ExecutionMode.SHIZUKU_FULL
                            val shizukuReady = shizukuStatus == ShizukuStatus.READY
                            val badgeText = if (!isShizuku) {
                                "NATIVE"
                            } else if (shizukuReady) {
                                "SHIZUKU READY"
                            } else {
                                "SHIZUKU ${shizukuStatus.name.replace('_', ' ')}"
                            }
                            val badgeColor = if (isShizuku && shizukuReady) Color(0xFF1B5E20)
                            else if (isShizuku) Color(0xFFB71C1C) else Color(0xFFE65100)
                            Box(
                                modifier = Modifier
                                    .background(badgeColor, RoundedCornerShape(12.dp))
                                    .clickable {
                                        scope.launch {
                                            if (isShizuku) {
                                                app.preferences.setExecutionMode(ExecutionMode.NATIVE_LIMITED)
                                            } else {
                                                val status = app.shizukuExecutor.refreshStatus()
                                                if (status == ShizukuStatus.READY) {
                                                    app.preferences.setExecutionMode(ExecutionMode.SHIZUKU_FULL)
                                                } else {
                                                    app.shizukuExecutor.requestPermission()
                                                    Toast.makeText(context, "Shizuku: ${status.name.replace('_', ' ')}", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(badgeText, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Text(
                            "Self PID • ${"%.1f".format(selfFootprint.ramMb)} MB • ${"%.1f".format(selfFootprint.cpuPercent)}% CPU",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (telemetryDegraded) {
                            Text(
                                "Telemetry degraded — collection is failing",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        if (!Settings.canDrawOverlays(context)) {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                            Toast.makeText(context, "Grant Display Over Apps to use the Mini-HUD", Toast.LENGTH_SHORT).show()
                        } else {
                            val svc = Intent(context, FloatingHudService::class.java)
                            if (hudActive) {
                                context.stopService(svc)
                            } else {
                                runCatching { context.startForegroundService(svc) }.onFailure {
                                    Toast.makeText(context, "Could not start Mini-HUD: ${it.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }) {
                        Icon(
                            Icons.Default.PictureInPictureAlt,
                            contentDescription = "Floating Mini-HUD",
                            tint = if (hudActive) MaterialTheme.colorScheme.primary else LocalContentColor.current
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        bottomBar = {
            if (!isLargeScreen) {
                NavigationBar {
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tabIcons.getValue(tab), contentDescription = tab.title) },
                            label = { Text(tab.title.substringBefore(" "), maxLines = 1, fontSize = 10.sp) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Row(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isLargeScreen) {
                NavigationRail {
                    MainTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tabIcons.getValue(tab), contentDescription = tab.title) },
                            label = { Text(tab.title, fontSize = 10.sp) }
                        )
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (currentTab) {
                    MainTab.DASHBOARD -> DashboardTab(
                        app = app,
                        onNavigate = { tab -> currentTab = tab },
                        onNavigateStorage = {
                            cleanupInitialSection = CleanupSection.STORAGE
                            currentTab = MainTab.CLEANUP_GAME
                        }
                    )
                    MainTab.PROCESSES -> ProcessesTab(app)
                    MainTab.CLEANUP_GAME -> CleanupGameTab(
                        app = app,
                        initialSection = cleanupInitialSection,
                        onInitialSectionConsumed = { cleanupInitialSection = null }
                    )
                    MainTab.BATTERY -> BatteryTab(app)
                    MainTab.NETWORK -> NetworkTab(app)
                    MainTab.DEVICE_INFO -> DeviceInfoTab(app)
                }
            }
        }
    }
}
