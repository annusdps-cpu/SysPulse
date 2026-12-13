package com.syspulse.monitor.ui.tabs

import android.os.PowerManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.CoreTopology
import com.syspulse.monitor.core.CoreTopologyDetector
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.MainTab
import com.syspulse.monitor.core.Timeframe
import com.syspulse.monitor.core.UnitFormatter
import com.syspulse.monitor.ui.components.ChartPoint
import com.syspulse.monitor.ui.components.InteractiveLineChart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DashboardTab(
    app: SysPulseApp,
    onNavigate: (MainTab) -> Unit = {},
    onNavigateStorage: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val samples by app.telemetryEngine.windowedSamples.collectAsState()
    val timeframe by app.telemetryEngine.selectedTimeframe.collectAsState()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val useFahrenheit by app.preferences.useFahrenheit.collectAsState(initial = false)
    val useMbps by app.preferences.useMbps.collectAsState(initial = false)
    val clusterLabels by app.preferences.clusterLabels.collectAsState(initial = emptyMap())
    val topology by produceState<CoreTopology?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { CoreTopologyDetector.detect() }
    }
    val latest = samples.lastOrNull()

    var showCpuDialog by remember { mutableStateOf(false) }
    var showRamDialog by remember { mutableStateOf(false) }
    var showThermalDialog by remember { mutableStateOf(false) }
    var boostMessage by remember { mutableStateOf<String?>(null) }

    fun clusterLabel(id: String, fallback: String, realName: String?): String {
        val custom = clusterLabels[id]
        val inferred = custom == null && realName == null && id.isNotBlank()
        return buildString {
            if (inferred) append("~")
            append(custom ?: realName ?: fallback)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Timeframe.entries.forEach { tf ->
                        FilterChip(selected = timeframe == tf, onClick = { app.telemetryEngine.setTimeframe(tf) }, label = { Text(tf.label) })
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { showCpuDialog = true }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("CPU Load", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${latest?.cpuTotalPercent?.roundToInt() ?: 0}%",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        InteractiveLineChart(points = samples.map { ChartPoint(it.timestampMs, it.cpuTotalPercent) })

                        val clusters = topology?.clusters.orEmpty()
                        if (clusters.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                clusters.forEach { cluster ->
                                    AssistChip(
                                        onClick = { showCpuDialog = true },
                                        label = {
                                            val mhz = if (cluster.maxMhz > 0) " ${cluster.maxMhz}MHz" else ""
                                            Text(clusterLabel(cluster.id, cluster.defaultLabel, cluster.realName) + mhz)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                val ramPct = latest?.let { if (it.ramTotalMb > 0) (it.ramUsedMb * 100f / it.ramTotalMb) else 0f } ?: 0f
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { showRamDialog = true }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Memory", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${latest?.ramUsedMb ?: 0} / ${latest?.ramTotalMb ?: 0} MB (${ramPct.roundToInt()}%)",
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { (ramPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        InteractiveLineChart(
                            points = samples.map {
                                ChartPoint(it.timestampMs, if (it.ramTotalMb > 0) (it.ramUsedMb * 100f / it.ramTotalMb) else 0f)
                            },
                            lineColor = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            item {
                val statusLabel = thermalStatusLabel(latest?.thermalStatus ?: 0)
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { showThermalDialog = true }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Thermal Throttling", fontWeight = FontWeight.SemiBold)
                            Text(
                                "$statusLabel • HR ${String.format(Locale.US, "%.2f", latest?.thermalHeadroom ?: 0f)}",
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        InteractiveLineChart(
                            points = samples.map { ChartPoint(it.timestampMs, it.thermalStatus.toFloat()) },
                            minValue = 0f, maxValue = 6f, unit = " lvl", lineColor = Color(0xFFEF6C00)
                        )
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ElevatedCard(modifier = Modifier.weight(1f).clickable { onNavigateStorage() }) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Storage", fontWeight = FontWeight.SemiBold)
                            val used = latest?.storageUsedGb ?: 0f
                            val total = (latest?.storageTotalGb ?: 1f).coerceAtLeast(1f)
                            Text(
                                "${String.format(Locale.US, "%.1f", used)} / ${String.format(Locale.US, "%.1f", total)} GB",
                                fontFamily = FontFamily.Monospace
                            )
                            LinearProgressIndicator(progress = { (used / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    ElevatedCard(modifier = Modifier.weight(1f).clickable { onNavigate(MainTab.NETWORK) }) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Live Net Speed", fontWeight = FontWeight.SemiBold)
                            Text("↓ ${UnitFormatter.formatNetSpeed(latest?.netDownKbps ?: 0f, useMbps)}", fontFamily = FontFamily.Monospace)
                            Text("↑ ${UnitFormatter.formatNetSpeed(latest?.netUpKbps ?: 0f, useMbps)}", fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }

            item {
                val maxNet = samples.maxOfOrNull { maxOf(it.netDownKbps, it.netUpKbps) }?.coerceAtLeast(100f) ?: 100f
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { onNavigate(MainTab.NETWORK) }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Network Throughput History", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        InteractiveLineChart(
                            points = samples.map { ChartPoint(it.timestampMs, it.netDownKbps) },
                            minValue = 0f, maxValue = maxNet, unit = " KB/s", lineColor = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = {
                scope.launch {
                    val res = app.cleanupGameRepo.quickBoost(mode)
                    app.telemetryEngine.collectOnceNow()
                    boostMessage = res.summary
                }
            },
            icon = { Icon(Icons.Default.RocketLaunch, contentDescription = null) },
            text = { Text("Quick Boost") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }

    if (showCpuDialog) {
        AlertDialog(
            onDismissRequest = { showCpuDialog = false },
            title = { Text("Per-Core CPU & Frequency") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val cores = latest?.perCore.orEmpty()
                    val clusters = topology?.clusters.orEmpty()
                    val grouped = clusters.mapNotNull { cluster ->
                        val group = cores.filter { it.clusterId == cluster.id }
                        if (group.isEmpty()) null else cluster to group
                    }
                    val knownIds = clusters.map { it.id }.toSet()
                    val ungrouped = cores.filter { it.clusterId !in knownIds || it.clusterId.isBlank() }
                    grouped.forEach { (cluster, group) ->
                        Text(
                            clusterLabel(cluster.id, cluster.defaultLabel, cluster.realName) +
                                " • ${group.size} cores",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelMedium
                        )
                        group.forEach { core -> CoreRow(core.coreIndex, core.curMhz, core.maxMhz, core.usagePercent) }
                        Spacer(Modifier.height(4.dp))
                    }
                    if (ungrouped.isNotEmpty()) {
                        Text("Other Cores", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                        ungrouped.forEach { core -> CoreRow(core.coreIndex, core.curMhz, core.maxMhz, core.usagePercent) }
                    }
                    if (cores.isEmpty()) Text("No per-core data yet.")
                }
            },
            confirmButton = { TextButton(onClick = { showCpuDialog = false }) { Text("Close") } }
        )
    }

    if (showRamDialog) {
        AlertDialog(
            onDismissRequest = { showRamDialog = false },
            title = { Text("RAM Breakdown") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("App Memory: ${latest?.ramAppMb ?: 0} MB", fontFamily = FontFamily.Monospace)
                    Text("Page Cache & Buffers: ${latest?.ramCacheMb ?: 0} MB", fontFamily = FontFamily.Monospace)
                    Text("zRAM Swap: ${latest?.zramUsedMb ?: 0} / ${latest?.zramTotalMb ?: 0} MB", fontFamily = FontFamily.Monospace)
                    Text("Total Physical: ${latest?.ramTotalMb ?: 0} MB", fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = { TextButton(onClick = { showRamDialog = false }) { Text("Close") } }
        )
    }

    if (showThermalDialog) {
        AlertDialog(
            onDismissRequest = { showThermalDialog = false },
            title = { Text("Thermal Sensor Temperatures") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val sensors = latest?.thermalSensors.orEmpty()
                    if (sensors.isEmpty()) Text("No granular sensor nodes exposed in current mode.")
                    sensors.forEach { s ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${s.name} (${s.type})", style = MaterialTheme.typography.bodySmall)
                            Text(UnitFormatter.formatTemp(s.celsius, useFahrenheit), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThermalDialog = false }) { Text("Close") } }
        )
    }

    boostMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { boostMessage = null },
            title = { Text("Quick Boost Complete") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { boostMessage = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun CoreRow(index: Int, curMhz: Int, maxMhz: Int, usage: Float) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Core $index", fontFamily = FontFamily.Monospace)
            Text(
                "$curMhz/$maxMhz MHz (${usage.roundToInt()}%)",
                fontFamily = FontFamily.Monospace
            )
        }
        LinearProgressIndicator(progress = { (usage / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    }
}

private fun thermalStatusLabel(status: Int): String = when (status) {
    PowerManager.THERMAL_STATUS_NONE -> "NONE"
    PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
    PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
    PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
    PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
    PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
    PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
    else -> "UNKNOWN"
}
