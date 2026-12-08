package com.syspulse.monitor.ui.tabs

import android.os.PowerManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.Timeframe
import com.syspulse.monitor.core.UnitFormatter
import com.syspulse.monitor.ui.components.ChartPoint
import com.syspulse.monitor.ui.components.InteractiveLineChart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun DashboardTab(app: SysPulseApp) {
    val scope = rememberCoroutineScope()
    val samples by app.telemetryEngine.windowedSamples.collectAsState()
    val timeframe by app.telemetryEngine.selectedTimeframe.collectAsState()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val useFahrenheit by app.preferences.useFahrenheit.collectAsState(initial = false)
    val useMbps by app.preferences.useMbps.collectAsState(initial = false)
    val latest = samples.lastOrNull()

    var showCpuDialog by remember { mutableStateOf(false) }
    var showRamDialog by remember { mutableStateOf(false) }
    var showThermalDialog by remember { mutableStateOf(false) }
    var boostMessage by remember { mutableStateOf<String?>(null) }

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
                            Text("CPU Load (Tap for per-core)", fontWeight = FontWeight.SemiBold)
                            Text("${latest?.cpuTotalPercent?.roundToInt() ?: 0}%", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        InteractiveLineChart(points = samples.map { ChartPoint(it.timestampMs, it.cpuTotalPercent) })
                    }
                }
            }

            item {
                val ramPct = latest?.let { if (it.ramTotalMb > 0) (it.ramUsedMb * 100f / it.ramTotalMb) else 0f } ?: 0f
                ElevatedCard(modifier = Modifier.fillMaxWidth().clickable { showRamDialog = true }) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Memory (Tap for App/Cache/zRAM)", fontWeight = FontWeight.SemiBold)
                            Text("${latest?.ramUsedMb ?: 0} / ${latest?.ramTotalMb ?: 0} MB (${ramPct.roundToInt()}%)", fontFamily = FontFamily.Monospace)
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { (ramPct / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp))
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
                            Text("Thermal Throttling (Tap for sensors)", fontWeight = FontWeight.SemiBold)
                            Text("$statusLabel • HR ${"%.2f".format(latest?.thermalHeadroom ?: 0f)}", fontFamily = FontFamily.Monospace)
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
                    ElevatedCard(modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Storage", fontWeight = FontWeight.SemiBold)
                            val used = latest?.storageUsedGb ?: 0f
                            val total = (latest?.storageTotalGb ?: 1f).coerceAtLeast(1f)
                            Text("${"%.1f".format(used)} / ${"%.1f".format(total)} GB", fontFamily = FontFamily.Monospace)
                            LinearProgressIndicator(progress = { (used / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    ElevatedCard(modifier = Modifier.weight(1f)) {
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
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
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
                    latest?.perCore?.forEach { core ->
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Core ${core.coreIndex}", fontFamily = FontFamily.Monospace)
                                Text("${core.curMhz}/${core.maxMhz} MHz (${core.usagePercent.roundToInt()}%)", fontFamily = FontFamily.Monospace)
                            }
                            LinearProgressIndicator(progress = { (core.usagePercent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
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
