@file:OptIn(ExperimentalMaterial3Api::class)

package com.syspulse.monitor.ui.tabs

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.PermissionsHubInspector
import com.syspulse.monitor.data.ProcessEntry
import com.syspulse.monitor.ui.components.ConfirmDangerousActionDialog
import kotlinx.coroutines.launch

enum class CleanupSection(val title: String) {
    RAM_FREEZE("RAM & Freeze"),
    STORAGE("Storage & Cache"),
    GAME_BOOST("Game Boost")
}

@Composable
fun CleanupGameTab(
    app: SysPulseApp,
    initialSection: CleanupSection? = null,
    onInitialSectionConsumed: () -> Unit = {}
) {
    var section by remember { mutableStateOf(initialSection ?: CleanupSection.RAM_FREEZE) }
    LaunchedEffect(initialSection) {
        if (initialSection != null) {
            section = initialSection
            onInitialSectionConsumed()
        }
    }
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
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val whitelist by app.preferences.whitelistPackages.collectAsState(initial = emptySet())

    var procs by remember { mutableStateOf<List<ProcessEntry>>(emptyList()) }
    var frozenApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val selectedPkgs = remember { mutableStateMapOf<String, Boolean>() }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var showSystemApps by remember { mutableStateOf(false) }
    var showFrozenSheet by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<Pair<ProcessEntry, String>?>(null) }
    var accessibilityOn by remember {
        mutableStateOf(PermissionsHubInspector.isAccessibilityEnabled(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityOn = PermissionsHubInspector.isAccessibilityEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun reload() {
        val loaded = app.processRepo.fetchProcesses(mode).filter { it.packageName != context.packageName }
        procs = loaded
        frozenApps = app.processRepo.getFrozenUserPackages()
        // Keep only selections whose package still exists. Nothing selected by default.
        val present = loaded.map { it.packageName }.toSet()
        selectedPkgs.keys.toList().forEach { pkg -> if (pkg !in present) selectedPkgs.remove(pkg) }
    }

    LaunchedEffect(mode) { reload() }

    val userProcs = procs.filter { !it.isSystem }
    val systemProcs = procs.filter { it.isSystem }
    val hasSelection = procs.any { selectedPkgs[it.packageName] == true }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = {
                            val next = !userProcs.all { selectedPkgs[it.packageName] == true }
                            userProcs.forEach { selectedPkgs[it.packageName] = next }
                        }) {
                            Text(if (userProcs.all { selectedPkgs[it.packageName] == true }) "Deselect Your Apps" else "Select Your Apps")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(enabled = hasSelection, onClick = {
                                scope.launch {
                                    val chosen = procs.map { it.packageName }.filter { selectedPkgs[it] == true }
                                    val skipped = chosen.count { whitelist.contains(it) }
                                    val base = app.cleanupGameRepo.cleanPackages(chosen, mode, respectWhitelist = false).summary
                                    statusMsg = base + if (skipped > 0) " • $skipped whitelisted were explicitly included" else ""
                                    reload()
                                }
                            }) { Text("Clean Selected") }
                            Button(onClick = {
                                scope.launch { statusMsg = app.cleanupGameRepo.quickBoost(mode).summary; reload() }
                            }) { Text("Quick Clean All") }
                        }
                    }
                    if (mode == ExecutionMode.NATIVE_LIMITED) {
                        Text(
                            "Deep Freeze requires Shizuku Full Mode. Use Force stop as the native fallback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        if (!accessibilityOn) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Accessibility is off — Force stop falls back to App Info.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }) { Text("Enable") }
                            }
                        }
                    }
                    statusMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            }
        }

        if (frozenApps.isNotEmpty()) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.AcUnit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                Text("Frozen apps (${frozenApps.size}) — pinned", fontWeight = FontWeight.SemiBold)
                                Text(
                                    frozenApps.take(3).joinToString(", ") { it.second },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(onClick = { showFrozenSheet = true }) {
                            Icon(Icons.Default.List, contentDescription = "Manage frozen apps")
                        }
                    }
                }
            }
        }

        item { Text("Your apps (${userProcs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        items(userProcs, key = { "user_${it.packageName}" }) { proc ->
            CleanupProcessRow(
                app = app,
                proc = proc,
                selected = selectedPkgs[proc.packageName] == true,
                whitelisted = whitelist.contains(proc.packageName),
                mode = mode,
                onToggle = { checked -> selectedPkgs[proc.packageName] = checked },
                onConfirm = { action -> pendingAction = proc to action },
                onFreeze = {
                    scope.launch {
                        val (ok, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                        if (ok) app.preferences.addManuallyFrozen(proc.packageName)
                        statusMsg = msg; reload()
                    }
                },
                onForceStop = {
                    scope.launch {
                        statusMsg = app.processRepo.forceStop(proc.packageName, proc.label, mode)
                        reload()
                    }
                }
            )
        }

        if (systemProcs.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("System apps (${systemProcs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Switch(checked = showSystemApps, onCheckedChange = { showSystemApps = it })
                    }
                    if (showSystemApps) {
                        Text(
                            "Warning: these packages are part of the OS. Stopping or freezing critical ones can break calling, notifications or the launcher. Confirmation is required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (showSystemApps) {
                items(systemProcs, key = { "system_${it.packageName}" }) { proc ->
                    CleanupProcessRow(
                        app = app,
                        proc = proc,
                        selected = selectedPkgs[proc.packageName] == true,
                        whitelisted = whitelist.contains(proc.packageName),
                        mode = mode,
                        onToggle = { checked -> selectedPkgs[proc.packageName] = checked },
                        onConfirm = { action -> pendingAction = proc to action },
                        onFreeze = {
                            scope.launch {
                                val (_, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                                statusMsg = msg; reload()
                            }
                        },
                        onForceStop = {
                            scope.launch {
                                statusMsg = app.processRepo.forceStop(proc.packageName, proc.label, mode)
                                reload()
                            }
                        }
                    )
                }
            }
        }
    }

    pendingAction?.let { (proc, action) ->
        val isCritical = app.processRepo.isCriticalSystemPackage(proc.packageName)
        ConfirmDangerousActionDialog(
            title = if (isCritical) "Critical system app" else "System app warning",
            message = when {
                isCritical ->
                    "${proc.label} (${proc.packageName}) is critical to Android. Force stopping or freezing it can break calling, notifications or the launcher. Continue only if you know what you are doing."
                action == "select" ->
                    "${proc.label} is a system app. Selecting it for cleaning or freezing may interrupt OS functions. Are you sure?"
                action == "force" ->
                    "Force stopping ${proc.label} can interrupt background system functions. Are you sure?"
                else ->
                    "Freezing ${proc.label} can prevent this system component from running. Are you sure?"
            },
            confirmLabel = if (action == "select") "I understand, select" else "Continue",
            onConfirm = {
                when (action) {
                    "select" -> selectedPkgs[proc.packageName] = true
                    "freeze" -> scope.launch {
                        val (ok, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                        if (ok) app.preferences.addManuallyFrozen(proc.packageName)
                        statusMsg = msg; reload()
                    }
                    "force" -> scope.launch {
                        statusMsg = app.processRepo.forceStop(proc.packageName, proc.label, mode)
                        reload()
                    }
                }
                pendingAction = null
            },
            onDismiss = { pendingAction = null }
        )
    }

    if (showFrozenSheet) {
        ModalBottomSheet(onDismissRequest = { showFrozenSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Frozen Apps (${frozenApps.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (frozenApps.isEmpty()) Text("No frozen user apps.")
                frozenApps.forEach { (pkg, label) ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pkg, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, maxLines = 1)
                        }
                        TextButton(
                            enabled = mode == ExecutionMode.SHIZUKU_FULL,
                            onClick = {
                                scope.launch {
                                    val (ok, msg) = app.processRepo.unfreeze(pkg, label, mode)
                                    if (ok) app.preferences.removeManuallyFrozen(pkg)
                                    statusMsg = msg; reload()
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

@Composable
private fun CleanupProcessRow(
    app: SysPulseApp,
    proc: ProcessEntry,
    selected: Boolean,
    whitelisted: Boolean,
    mode: ExecutionMode,
    onToggle: (Boolean) -> Unit,
    onConfirm: (String) -> Unit,
    onFreeze: () -> Unit,
    onForceStop: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { checked ->
                    if (checked && proc.isSystem) onConfirm("select") else onToggle(checked)
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(proc.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (whitelisted) Icon(Icons.Default.Shield, contentDescription = "Whitelisted", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                Text(
                    "${if (proc.rssMb > 0f) String.format(java.util.Locale.US, "%.1f", proc.rssMb) + " MB" else "—"} • ${proc.packageName}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (mode == ExecutionMode.SHIZUKU_FULL) {
                IconButton(onClick = { if (proc.isSystem) onConfirm("freeze") else onFreeze() }) {
                    Icon(Icons.Default.AcUnit, contentDescription = "Freeze ${proc.label}")
                }
            } else {
                TextButton(onClick = { if (proc.isSystem) onConfirm("force") else onForceStop() }) {
                    Text("Force stop")
                }
            }
        }
    }
}
