package com.syspulse.monitor.ui.tabs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.data.ProcessEntry
import kotlinx.coroutines.launch

private enum class CleanupSection(val title: String) {
    RAM_FREEZE("RAM & Freeze"),
    STORAGE("Storage & Cache"),
    GAME_BOOST("Game Boost")
}

@Composable
fun CleanupGameTab(app: SysPulseApp) {
    var section by remember { mutableStateOf(CleanupSection.RAM_FREEZE) }
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            CleanupSection.entries.forEachIndexed { idx, item ->
                SegmentedButton(
                    selected = section == item,
                    onClick = { section = item },
                    shape = SegmentedButtonDefaults.itemShape(idx, CleanupSection.entries.size)
                ) { Text(item.title, maxLines = 1) }
            }
        }
        Spacer(Modifier.height(8.dp))
        when (section) {
            CleanupSection.RAM_FREEZE -> RamAndFreezeSection(app)
            CleanupSection.STORAGE -> SmartStorageSection(app)
            CleanupSection.GAME_BOOST -> GameBoostSection(app)
        }
    }
}

@Composable
private fun RamAndFreezeSection(app: SysPulseApp) {
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val whitelist by app.preferences.whitelistPackages.collectAsState(initial = emptySet())

    var procs by remember { mutableStateOf<List<ProcessEntry>>(emptyList()) }
    var frozenApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val selectedPkgs = remember { mutableStateMapOf<String, Boolean>() }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val loaded = app.processRepo.fetchProcesses(mode).filter { !it.isSystem }
        procs = loaded
        frozenApps = app.processRepo.getFrozenUserPackages()
        loaded.forEach { p -> if (!selectedPkgs.containsKey(p.packageName)) selectedPkgs[p.packageName] = !whitelist.contains(p.packageName) }
    }

    LaunchedEffect(mode) { reload() }
    val allChecked = procs.isNotEmpty() && procs.all { selectedPkgs[it.packageName] == true }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { val next = !allChecked; procs.forEach { selectedPkgs[it.packageName] = next } }) {
                            Text(if (allChecked) "Deselect All" else "Select All")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = {
                                scope.launch {
                                    val chosen = procs.map { it.packageName }.filter { selectedPkgs[it] == true }
                                    statusMsg = app.cleanupGameRepo.cleanPackages(chosen, mode, respectWhitelist = false).summary
                                    reload()
                                }
                            }) { Text("Clean Selected") }
                            Button(onClick = {
                                scope.launch { statusMsg = app.cleanupGameRepo.quickBoost(mode).summary; reload() }
                            }) { Text("Quick Clean All") }
                        }
                    }
                    if (mode == ExecutionMode.NATIVE_LIMITED) {
                        Text("Note: App Freeze (pm disable-user --user 0) requires Shizuku Full Mode.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    statusMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }

        items(procs, key = { it.packageName }) { proc ->
            val isWhitelisted = whitelist.contains(proc.packageName)
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selectedPkgs[proc.packageName] == true, onCheckedChange = { selectedPkgs[proc.packageName] = it })
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(proc.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (isWhitelisted) Icon(Icons.Default.Shield, contentDescription = "Whitelisted", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                        Text("${"%.1f".format(proc.rssMb)} MB • ${proc.packageName}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(enabled = mode == ExecutionMode.SHIZUKU_FULL, onClick = {
                        scope.launch {
                            val (_, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                            statusMsg = msg; reload()
                        }
                    }) { Icon(Icons.Default.AcUnit, contentDescription = "Freeze") }
                }
            }
        }

        if (frozenApps.isNotEmpty()) {
            item { Text("Frozen Apps (${frozenApps.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
            items(frozenApps, key = { "frozen_${it.first}" }) { (pkg, label) ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label, fontWeight = FontWeight.Medium)
                            Text(pkg, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                        TextButton(enabled = mode == ExecutionMode.SHIZUKU_FULL, onClick = {
                            scope.launch { val (_, msg) = app.processRepo.unfreeze(pkg, label, mode); statusMsg = msg; reload() }
                        }) { Text("Unfreeze") }
                    }
                }
            }
        }
    }
}
