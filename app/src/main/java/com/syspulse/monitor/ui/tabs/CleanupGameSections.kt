package com.syspulse.monitor.ui.tabs

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.data.*
import com.syspulse.monitor.ui.GameBoostLauncherActivity
import com.syspulse.monitor.widget.GameBoostWidgetReceiver
import kotlinx.coroutines.launch

@Composable
internal fun SmartStorageSection(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)

    var hasUsageAccess by remember { mutableStateOf(app.storageCleanerRepo.hasUsageStatsPermission()) }
    var hasAllFiles by remember { mutableStateOf(app.storageCleanerRepo.hasAllFilesPermission()) }
    var appCaches by remember { mutableStateOf<List<AppCacheItem>>(emptyList()) }
    val selectedCaches = remember { mutableStateMapOf<String, Boolean>() }
    var junkItems by remember { mutableStateOf<List<StorageJunkItem>>(emptyList()) }
    val selectedJunk = remember { mutableStateMapOf<String, Boolean>() }
    var isScanning by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    suspend fun scanAll() {
        isScanning = true
        hasUsageAccess = app.storageCleanerRepo.hasUsageStatsPermission()
        hasAllFiles = app.storageCleanerRepo.hasAllFilesPermission()
        if (hasUsageAccess) {
            appCaches = app.storageCleanerRepo.scanAppCaches()
        } else {
            appCaches = emptyList()
        }
        if (hasAllFiles) {
            junkItems = app.storageCleanerRepo.scanExternalStorageJunk()
        } else {
            junkItems = emptyList()
        }
        isScanning = false
    }

    LaunchedEffect(Unit) { scanAll() }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) scope.launch { scanAll() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Smart Storage & Cache Cleaner", fontWeight = FontWeight.Bold)
                        IconButton(onClick = { scope.launch { scanAll() } }) { Icon(Icons.Default.Refresh, contentDescription = "Rescan") }
                    }
                    if (!hasUsageAccess) {
                        OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                            Text("Grant Usage Access (App Caches)")
                        }
                    }
                    if (!hasAllFiles) {
                        OutlinedButton(onClick = { app.storageCleanerRepo.openAllFilesPermissionSettings() }) {
                            Text("Grant All Files Access (Junk/APK/Duplicates)")
                        }
                    }
                    if (isScanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    statusMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val totalMb = appCaches.sumOf { it.cacheBytes } / (1024f * 1024f)
                Text(
                    "App Caches (${appCaches.size} • ${String.format(java.util.Locale.US, "%.1f", totalMb)} MB)",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    val next = !appCaches.all { selectedCaches[it.packageName] == true }
                    appCaches.forEach { selectedCaches[it.packageName] = next }
                }) { Text(if (appCaches.all { selectedCaches[it.packageName] == true }) "Clear all" else "Select all") }
                Button(enabled = appCaches.any { selectedCaches[it.packageName] == true }, onClick = {
                    scope.launch {
                        val chosen = appCaches.filter { selectedCaches[it.packageName] == true }.map { it.packageName }
                        statusMsg = app.storageCleanerRepo.clearSelectedAppCaches(chosen, mode)
                        scanAll()
                    }
                }) { Text("Clear Selected") }
            }
        }

        items(appCaches.take(30), key = { "cache_${it.packageName}" }) { item ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selectedCaches[item.packageName] == true, onCheckedChange = { selectedCaches[item.packageName] = it })
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${"%.1f".format(item.cacheBytes / (1024f * 1024f))} MB", fontFamily = FontFamily.Monospace)
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val totalJunkMb = junkItems.sumOf { it.sizeBytes } / (1024f * 1024f)
                Text(
                    "Storage Junk (${junkItems.size} • ${String.format(java.util.Locale.US, "%.1f", totalJunkMb)} MB)",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    val next = !junkItems.all { selectedJunk[it.path] == true }
                    junkItems.forEach { selectedJunk[it.path] = next }
                }) { Text(if (junkItems.all { selectedJunk[it.path] == true }) "Clear all" else "Select all") }
                FilledTonalButton(enabled = junkItems.any { selectedJunk[it.path] == true }, onClick = {
                    scope.launch {
                        val chosen = junkItems.filter { selectedJunk[it.path] == true }
                        val (cnt, freed) = app.storageCleanerRepo.deleteJunkItems(chosen)
                        statusMsg = "Deleted $cnt items (${"%.1f".format(freed / (1024f * 1024f))} MB freed)"
                        scanAll()
                    }
                }) { Text("Delete Selected") }
            }
        }

        StorageJunkCategory.entries.forEach { cat ->
            val catItems = junkItems.filter { it.category == cat }
            if (catItems.isNotEmpty()) {
                item { Text("${cat.label} (${catItems.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                items(catItems.take(25), key = { "junk_${it.path}" }) { junk ->
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selectedJunk[junk.path] == true, onCheckedChange = { selectedJunk[junk.path] = it })
                            Column(modifier = Modifier.weight(1f)) {
                                Text(junk.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(junk.path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(if (junk.sizeBytes == 0L) "Empty" else "${"%.2f".format(junk.sizeBytes / (1024f * 1024f))} MB", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GameBoostSection(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val targetGame by app.preferences.gameTargetPackage.collectAsState(initial = "")
    val heavyPreset by app.preferences.gameHeavyPreset.collectAsState(initial = emptySet())
    val frozenByBoost by app.preferences.frozenByBoost.collectAsState(initial = emptySet())
    val autoHud by app.preferences.gameAutoHud.collectAsState(initial = true)
    val freezePreset by app.preferences.gameFreezePreset.collectAsState(initial = false)
    val installedApps = remember { app.cleanupGameRepo.listInstalledUserApps() }
    var showTargetPicker by remember { mutableStateOf(false) }
    var boostStatus by remember { mutableStateOf<String?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Game / Focus Boost Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val targetLabel = installedApps.firstOrNull { it.first == targetGame }?.second ?: targetGame.ifBlank { "Select target game / app" }
                    OutlinedButton(onClick = { showTargetPicker = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null); Spacer(Modifier.width(8.dp))
                        Text("Target: $targetLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-open Mini-HUD on Launch")
                        Switch(checked = autoHud, onCheckedChange = { scope.launch { app.preferences.setGameAutoHud(it) } })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Deep Freeze Preset Apps (Shizuku)")
                        Switch(checked = freezePreset, onCheckedChange = { scope.launch { app.preferences.setGameFreezePreset(it) } })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(modifier = Modifier.weight(1f), onClick = { context.startActivity(Intent(context, GameBoostLauncherActivity::class.java)) }) {
                            Text("Boost & Launch")
                        }
                        FilledTonalButton(modifier = Modifier.weight(1f), onClick = { scope.launch { boostStatus = app.cleanupGameRepo.restoreBoostFrozenApps(mode) } }) {
                            Text("Restore (${frozenByBoost.size})")
                        }
                    }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        val awm = AppWidgetManager.getInstance(context)
                        val provider = ComponentName(context, GameBoostWidgetReceiver::class.java)
                        boostStatus = if (awm.isRequestPinAppWidgetSupported) {
                            awm.requestPinAppWidget(provider, null, null); "Pin request sent for 2×1 Glance Widget"
                        } else "Add SysPulse 2×1 widget from your home screen picker."
                    }) { Text("Pin 2×1 Glance Home Widget") }
                    boostStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }

        item { Text("Preset Heavy Apps (${heavyPreset.size} selected)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }

        items(installedApps, key = { "preset_${it.first}" }) { (pkg, label) ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = heavyPreset.contains(pkg), onCheckedChange = { scope.launch { app.preferences.toggleHeavyPresetPackage(pkg) } })
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pkg, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1)
                    }
                }
            }
        }
    }

    if (showTargetPicker) {
        AlertDialog(
            onDismissRequest = { showTargetPicker = false },
            title = { Text("Select Target Game / App") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(installedApps, key = { "pick_${it.first}" }) { (pkg, label) ->
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            scope.launch { app.preferences.setGameTargetPackage(pkg); showTargetPicker = false }
                        }) { Text("$label ($pkg)", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth()) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTargetPicker = false }) { Text("Cancel") } }
        )
    }
}
