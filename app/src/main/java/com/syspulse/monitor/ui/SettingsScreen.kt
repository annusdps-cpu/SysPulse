package com.syspulse.monitor.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: SysPulseApp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val pollMs by app.preferences.pollIntervalMs.collectAsState(initial = 1000L)
    val useFahrenheit by app.preferences.useFahrenheit.collectAsState(initial = false)
    val useMbps by app.preferences.useMbps.collectAsState(initial = false)
    val themeStyle by app.preferences.themeStyle.collectAsState(initial = AppThemeStyle.MATERIAL_YOU)
    val whitelist by app.preferences.whitelistPackages.collectAsState(initial = emptySet())
    val shizukuStatus by app.shizukuExecutor.status.collectAsState()

    var permissionStates by remember { mutableStateOf(PermissionsHubInspector.inspectAll(context, shizukuStatus)) }
    var whitelistSearch by remember { mutableStateOf("") }
    var showAddWhitelistDialog by remember { mutableStateOf(false) }
    val installedApps = remember { app.cleanupGameRepo.listInstalledUserApps() }

    DisposableEffect(lifecycleOwner, shizukuStatus) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val latest = app.shizukuExecutor.refreshStatus()
                permissionStates = PermissionsHubInspector.inspectAll(context, latest)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(shizukuStatus) {
        permissionStates = PermissionsHubInspector.inspectAll(context, shizukuStatus)
    }

    fun openPermissionTarget(id: HubPermissionId) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        when (id) {
            HubPermissionId.SHIZUKU -> {
                if (shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED) app.shizukuExecutor.requestPermission()
                else context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    ?.let { context.startActivity(it) } ?: app.shizukuExecutor.requestPermission()
            }
            HubPermissionId.ACCESSIBILITY -> context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            HubPermissionId.USAGE_ACCESS -> context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            HubPermissionId.DISPLAY_OVER_APPS -> context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri))
            HubPermissionId.ALL_FILES_ACCESS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri))
                } else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
            HubPermissionId.LOCAL_NETWORK, HubPermissionId.NOTIFICATIONS ->
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings & Permissions Hub", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)
        ) {
            item { Text("Permissions, Accessibility & Shizuku Hub", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }

            items(permissionStates, key = { it.id.name }) { perm ->
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { openPermissionTarget(perm.id) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(perm.title, fontWeight = FontWeight.SemiBold)
                            Text(perm.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box(
                            modifier = Modifier
                                .background(if (perm.isGranted) Color(0xFF1B5E20) else Color(0xFFB71C1C), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(if (perm.isGranted) "Granted" else "Disabled", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Engine & Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Shizuku Full Mode", fontWeight = FontWeight.SemiBold)
                                Text("Off = Native Limited Mode", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = mode == ExecutionMode.SHIZUKU_FULL,
                                onCheckedChange = { checked ->
                                    scope.launch {
                                        if (checked && shizukuStatus != ShizukuStatus.READY) app.shizukuExecutor.requestPermission()
                                        app.preferences.setExecutionMode(if (checked) ExecutionMode.SHIZUKU_FULL else ExecutionMode.NATIVE_LIMITED)
                                    }
                                }
                            )
                        }

                        Text("Polling Interval", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1000L to "1s", 2000L to "2s", 5000L to "5s").forEach { (ms, label) ->
                                FilterChip(selected = pollMs == ms, onClick = { scope.launch { app.preferences.setPollIntervalMs(ms) } }, label = { Text(label) })
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Temperature Unit (${if (useFahrenheit) "°F" else "°C"})", fontWeight = FontWeight.SemiBold)
                            Switch(checked = useFahrenheit, onCheckedChange = { scope.launch { app.preferences.setUseFahrenheit(it) } })
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Network Speed (${if (useMbps) "Mbps" else "KB/s"})", fontWeight = FontWeight.SemiBold)
                            Switch(checked = useMbps, onCheckedChange = { scope.launch { app.preferences.setUseMbps(it) } })
                        }

                        Text("Theme Appearance", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppThemeStyle.entries.forEach { style ->
                                FilterChip(selected = themeStyle == style, onClick = { scope.launch { app.preferences.setThemeStyle(style) } }, label = { Text(style.label) })
                            }
                        }
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Protected Whitelist (${whitelist.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Skipped by Quick Clean, Quick Tile & Mini-HUD", style = MaterialTheme.typography.bodySmall)
                            }
                            FilledTonalButton(onClick = { showAddWhitelistDialog = true }) { Text("Add") }
                        }
                        if (whitelist.isEmpty()) Text("No protected packages yet.", style = MaterialTheme.typography.bodySmall)
                        else whitelist.sorted().forEach { pkg ->
                            val label = installedApps.firstOrNull { it.first == pkg }?.second ?: pkg
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    Column {
                                        Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(pkg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                                IconButton(onClick = { scope.launch { app.preferences.toggleWhitelist(pkg) } }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddWhitelistDialog) {
        AlertDialog(
            onDismissRequest = { showAddWhitelistDialog = false },
            title = { Text("Protect App in Whitelist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = whitelistSearch, onValueChange = { whitelistSearch = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        val filtered = installedApps.filter { (p, l) -> whitelistSearch.isBlank() || l.contains(whitelistSearch, true) || p.contains(whitelistSearch, true) }
                        items(filtered, key = { it.first }) { (pkg, label) ->
                            Row(Modifier.fillMaxWidth().clickable { scope.launch { app.preferences.toggleWhitelist(pkg) } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = whitelist.contains(pkg), onCheckedChange = { scope.launch { app.preferences.toggleWhitelist(pkg) } })
                                Column(Modifier.weight(1f)) {
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(pkg, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddWhitelistDialog = false }) { Text("Done") } }
        )
    }
}
