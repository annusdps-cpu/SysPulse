@file:OptIn(ExperimentalMaterial3Api::class)

package com.syspulse.monitor.ui.tabs

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.data.*
import com.syspulse.monitor.ui.GameBoostLauncherActivity
import com.syspulse.monitor.widget.GameBoostWidgetReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var cachesExpanded by remember { mutableStateOf(false) }
    var showJunkConfirm by remember { mutableStateOf(false) }
    val excludedJunk = remember { mutableStateMapOf<String, Boolean>() }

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
                IconButton(onClick = { cachesExpanded = !cachesExpanded }) {
                    Icon(
                        if (cachesExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (cachesExpanded) "Collapse app caches" else "Expand app caches"
                    )
                }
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

        if (cachesExpanded && appCaches.isEmpty()) {
            item { Text("No readable app caches. Grant Usage Access or there is nothing to clean.", style = MaterialTheme.typography.bodySmall) }
        }
        if (cachesExpanded) items(appCaches.take(30), key = { "cache_${it.packageName}" }) { item ->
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
                    excludedJunk.clear()
                    showJunkConfirm = true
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

    if (showJunkConfirm) {
        val selectedItems = junkItems.filter { selectedJunk[it.path] == true }
        AlertDialog(
            onDismissRequest = { showJunkConfirm = false },
            title = { Text("Delete selected junk?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Review and uncheck anything you want to keep (especially APKs you still need).")
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(selectedItems, key = { it.path }) { junk ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = excludedJunk[junk.path] != true,
                                    onCheckedChange = { include -> excludedJunk[junk.path] = !include }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(junk.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(junk.category.label, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val finalItems = selectedItems.filterNot { excludedJunk[it.path] == true }
                        val (cnt, freed) = app.storageCleanerRepo.deleteJunkItems(finalItems)
                        statusMsg = "Deleted $cnt items (${String.format(java.util.Locale.US, "%.1f", freed / (1024f * 1024f))} MB freed)"
                        showJunkConfirm = false
                        scanAll()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showJunkConfirm = false }) { Text("Cancel") } }
        )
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
    val manuallyFrozen by app.preferences.manuallyFrozenPackages.collectAsState(initial = emptySet())
    val library by app.preferences.gameLibraryPackages.collectAsState(initial = emptySet())
    val autoHud by app.preferences.gameAutoHud.collectAsState(initial = true)
    val freezePreset by app.preferences.gameFreezePreset.collectAsState(initial = false)

    var installedApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var detectedGames by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val iconCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    var showTargetPicker by remember { mutableStateOf(false) }
    var showAddGame by remember { mutableStateOf(false) }
    var showFrozenSheet by remember { mutableStateOf(false) }
    var pickerSearch by remember { mutableStateOf("") }
    var addSearch by remember { mutableStateOf("") }
    var boostStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val apps = withContext(Dispatchers.IO) { app.cleanupGameRepo.listInstalledUserApps() }
        installedApps = apps
        detectedGames = withContext(Dispatchers.IO) { app.cleanupGameRepo.listGameCandidates() }
        withContext(Dispatchers.IO) {
            apps.forEach { (pkg, _) ->
                if (!iconCache.containsKey(pkg)) {
                    runCatching {
                        context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap()
                    }.getOrNull()?.let { iconCache[pkg] = it }
                }
            }
        }
    }

    val labelForPkg: (String) -> String = { pkg ->
        installedApps.firstOrNull { it.first == pkg }?.second
            ?: detectedGames.firstOrNull { it.first == pkg }?.second ?: pkg
    }
    val games = remember(detectedGames, library, installedApps) {
        (detectedGames + library.map { it to labelForPkg(it) })
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
    val allFrozen = (frozenByBoost + manuallyFrozen).sortedBy { labelForPkg(it).lowercase() }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Game / Focus Boost Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { showTargetPicker = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Target: ${if (targetGame.isBlank()) "Select target game / app" else labelForPkg(targetGame)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        FilledTonalButton(modifier = Modifier.weight(1f), onClick = { showFrozenSheet = true }) {
                            Text("Restore (${allFrozen.size})")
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

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Your games (${games.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { showAddGame = true }) { Icon(Icons.Default.Add, contentDescription = "Add game") }
            }
            if (games.isEmpty()) {
                Text("No games detected. Tap + to add your games.", style = MaterialTheme.typography.bodySmall)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(games, key = { "game_${it.first}" }) { (pkg, label) ->
                        val selected = pkg == targetGame
                        Card(
                            modifier = Modifier.width(88.dp).clickable {
                                scope.launch { app.preferences.setGameTargetPackage(pkg) }
                            },
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val icon = iconCache[pkg]
                                if (icon != null) Image(bitmap = icon, contentDescription = label, modifier = Modifier.size(44.dp))
                                else Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(44.dp))
                                Text(label, maxLines = 2, fontSize = 11.sp, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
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

    if (showAddGame) {
        AlertDialog(
            onDismissRequest = { showAddGame = false },
            title = { Text("Add games") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = addSearch, onValueChange = { addSearch = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        val filtered = installedApps.filter { addSearch.isBlank() || it.second.contains(addSearch, true) || it.first.contains(addSearch, true) }
                        items(filtered, key = { "add_${it.first}" }) { (pkg, label) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { scope.launch { app.preferences.toggleGameLibraryPackage(pkg) } }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = library.contains(pkg), onCheckedChange = null)
                                Column(Modifier.weight(1f)) {
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(pkg, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddGame = false }) { Text("Done") } }
        )
    }

    if (showTargetPicker) {
        AlertDialog(
            onDismissRequest = { showTargetPicker = false },
            title = { Text("Select Target Game / App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = pickerSearch, onValueChange = { pickerSearch = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val filtered = installedApps.filter { pickerSearch.isBlank() || it.second.contains(pickerSearch, true) || it.first.contains(pickerSearch, true) }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 84.dp),
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        gridItems(filtered, key = { "pick_${it.first}" }) { (pkg, label) ->
                            Column(
                                modifier = Modifier
                                    .clickable {
                                        scope.launch { app.preferences.setGameTargetPackage(pkg) }
                                        showTargetPicker = false
                                    }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val icon = iconCache[pkg]
                                if (icon != null) Image(bitmap = icon, contentDescription = label, modifier = Modifier.size(48.dp))
                                else Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(48.dp))
                                Text(label, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTargetPicker = false }) { Text("Cancel") } }
        )
    }

    if (showFrozenSheet) {
        ModalBottomSheet(onDismissRequest = { showFrozenSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Frozen apps (${allFrozen.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = mode == ExecutionMode.SHIZUKU_FULL && allFrozen.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            var ok = 0
                            allFrozen.forEach { pkg ->
                                val result = app.processRepo.unfreeze(pkg, labelForPkg(pkg), mode)
                                if (result.first) ok++
                            }
                            app.preferences.setFrozenByBoost(emptySet())
                            app.preferences.setManuallyFrozenPackages(emptySet())
                            boostStatus = "Unfroze $ok of ${allFrozen.size} apps."
                            showFrozenSheet = false
                        }
                    }
                ) { Text("Unfreeze all") }
                allFrozen.forEach { pkg ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(labelForPkg(pkg), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(
                            enabled = mode == ExecutionMode.SHIZUKU_FULL,
                            onClick = {
                                scope.launch {
                                    val result = app.processRepo.unfreeze(pkg, labelForPkg(pkg), mode)
                                    if (result.first) {
                                        app.preferences.setFrozenByBoost(frozenByBoost - pkg)
                                        app.preferences.setManuallyFrozenPackages(manuallyFrozen - pkg)
                                    }
                                    boostStatus = result.second
                                }
                            }
                        ) { Text("Unfreeze") }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
