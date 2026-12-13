package com.syspulse.monitor.ui.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.data.ProcessEntry
import com.syspulse.monitor.data.ProcessSortFilter
import com.syspulse.monitor.ui.components.ConfirmDangerousActionDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessesTab(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val whitelist by app.preferences.whitelistPackages.collectAsState(initial = emptySet())

    var query by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(ProcessSortFilter.HIGHEST_RAM) }
    var entries by remember { mutableStateOf<List<ProcessEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedProc by remember { mutableStateOf<ProcessEntry?>(null) }
    var snackbarMsg by remember { mutableStateOf<String?>(null) }
    var showSystemApps by remember { mutableStateOf(false) }
    var criticalAction by remember { mutableStateOf<String?>(null) }

    val iconCache = remember { mutableMapOf<String, ImageBitmap>() }

    suspend fun reload() {
        isLoading = true
        entries = withContext(Dispatchers.IO) { app.processRepo.fetchProcesses(mode) }
        isLoading = false
    }

    LaunchedEffect(mode) { reload() }

    val displayed = remember(entries, query, activeFilter) {
        val searchFiltered = entries.filter {
            query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
        }
        when (activeFilter) {
            ProcessSortFilter.HIGHEST_RAM -> searchFiltered.sortedByDescending { it.rssMb }
            ProcessSortFilter.HIGHEST_CPU -> searchFiltered.sortedByDescending { it.cpuPercent }
            ProcessSortFilter.USER_APPS -> searchFiltered.filter { !it.isSystem }.sortedByDescending { it.rssMb }
            ProcessSortFilter.SYSTEM_APPS -> searchFiltered.filter { it.isSystem }.sortedByDescending { it.rssMb }
        }
    }
    val userEntries = displayed.filter { !it.isSystem }
    val systemEntries = displayed.filter { it.isSystem }

    fun onCardClick(proc: ProcessEntry) {
        selectedProc = proc
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search app or package...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier.weight(1f), singleLine = true
            )
            IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProcessSortFilter.entries.forEach { chip ->
                FilterChip(selected = activeFilter == chip, onClick = { activeFilter = chip }, label = { Text(chip.label) })
            }
        }

        if (activeFilter == ProcessSortFilter.HIGHEST_CPU && mode == ExecutionMode.NATIVE_LIMITED) {
            AssistChip(
                onClick = {},
                label = { Text("Live CPU needs Shizuku — showing 0% in Native mode", style = MaterialTheme.typography.labelSmall) }
            )
        }

        snackbarMsg?.let { msg ->
            AssistChip(
                onClick = { snackbarMsg = null }, label = { Text(msg) },
                trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
            )
        }

        if (isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            when (activeFilter) {
                ProcessSortFilter.SYSTEM_APPS -> {
                    items(systemEntries, key = { "sys_${it.packageName}" }) { proc ->
                        ProcessCard(proc, whitelist, iconCache, context, onClick = { onCardClick(proc) })
                    }
                }
                ProcessSortFilter.USER_APPS -> {
                    items(userEntries, key = { "usr_${it.packageName}" }) { proc ->
                        ProcessCard(proc, whitelist, iconCache, context, onClick = { onCardClick(proc) })
                    }
                }
                else -> {
                    if (userEntries.isNotEmpty()) {
                        item { Text("Your apps (${userEntries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                        items(userEntries, key = { "usr_${it.packageName}" }) { proc ->
                            ProcessCard(proc, whitelist, iconCache, context, onClick = { onCardClick(proc) })
                        }
                    }
                    if (systemEntries.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("System apps (${systemEntries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Switch(checked = showSystemApps, onCheckedChange = { showSystemApps = it })
                                }
                                if (showSystemApps) {
                                    Text(
                                        "Hidden by default: system processes can be critical to phone functions.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                        if (showSystemApps) {
                            items(systemEntries, key = { "sys_${it.packageName}" }) { proc ->
                                ProcessCard(proc, whitelist, iconCache, context, onClick = { onCardClick(proc) })
                            }
                        }
                    }
                }
            }
        }
    }

    selectedProc?.let { proc ->
        val isWhitelisted = whitelist.contains(proc.packageName)
        ModalBottomSheet(onDismissRequest = { selectedProc = null }) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(proc.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${proc.packageName} • PID ${proc.pid}", fontFamily = FontFamily.Monospace)
                proc.culpritReason?.let { Text("Culprit Note: $it", color = Color(0xFFD84315), fontWeight = FontWeight.Medium) }

                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    if (proc.isSystem) {
                        criticalAction = "force"
                    } else {
                        scope.launch {
                            snackbarMsg = app.processRepo.forceStop(proc.packageName, proc.label, mode)
                            selectedProc = null; reload()
                        }
                    }
                }) { Text("Force Stop") }

                FilledTonalButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    if (proc.isSystem) {
                        criticalAction = "freeze"
                    } else {
                        scope.launch {
                            val (ok, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                            if (ok) app.preferences.addManuallyFrozen(proc.packageName)
                            snackbarMsg = msg; selectedProc = null; reload()
                        }
                    }
                }) {
                    Text(if (mode == ExecutionMode.SHIZUKU_FULL) "Deep Freeze (Shizuku pm disable-user)" else "Deep Freeze (Requires Shizuku)")
                }

                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    scope.launch {
                        val added = app.preferences.toggleWhitelist(proc.packageName)
                        snackbarMsg = if (added) "Added ${proc.label} to Whitelist" else "Removed ${proc.label} from Whitelist"
                        selectedProc = null
                    }
                }) { Text(if (isWhitelisted) "Remove from Whitelist" else "Add to Whitelist") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    criticalAction?.let { action ->
        val proc = selectedProc
        if (proc != null) {
            val isCritical = app.processRepo.isCriticalSystemPackage(proc.packageName)
            ConfirmDangerousActionDialog(
                title = if (isCritical) "Critical system app" else "System app warning",
                message = "${proc.label} (${proc.packageName}) is a system component. " +
                    (if (isCritical) "It may be critical to Android and breaking it can affect core functions. " else "") +
                    (if (action == "force") "Force stopping it may interrupt background services." else "Freezing it may prevent it from running.") +
                    " Are you sure?",
                onConfirm = {
                    scope.launch {
                        snackbarMsg = if (action == "force") {
                            app.processRepo.forceStop(proc.packageName, proc.label, mode)
                        } else {
                            val (ok, msg) = app.processRepo.deepFreeze(proc.packageName, proc.label, mode)
                            if (ok) app.preferences.addManuallyFrozen(proc.packageName)
                            msg
                        }
                        selectedProc = null
                        criticalAction = null
                        reload()
                    }
                },
                onDismiss = { criticalAction = null }
            )
        }
    }
}

@Composable
private fun ProcessCard(
    proc: ProcessEntry,
    whitelist: Set<String>,
    iconCache: MutableMap<String, ImageBitmap>,
    context: android.content.Context,
    onClick: () -> Unit
) {
    val isWhitelisted = whitelist.contains(proc.packageName)
    val icon = remember(proc.packageName) {
        iconCache[proc.packageName] ?: runCatching {
            context.packageManager.getApplicationIcon(proc.packageName).toBitmap(96, 96).asImageBitmap()
        }.getOrNull()?.also { iconCache[proc.packageName] = it }
    }
    ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon != null) Image(bitmap = icon, contentDescription = proc.label, modifier = Modifier.size(40.dp))
            else Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(40.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(proc.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (isWhitelisted) Icon(Icons.Default.Shield, contentDescription = "Whitelisted", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                Text(proc.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (proc.isAutoRestartCulprit) {
                    Badge(containerColor = Color(0xFFD84315), contentColor = Color.White) {
                        Text("Auto-Restart Culprit: ${proc.culpritReason ?: "Respawn"}")
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (proc.rssMb > 0f) String.format(Locale.US, "%.1f", proc.rssMb) + " MB" else "—",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text("${String.format(Locale.US, "%.1f", proc.cpuPercent)}% CPU", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
