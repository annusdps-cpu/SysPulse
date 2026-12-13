package com.syspulse.monitor.ui.tabs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.*
import com.syspulse.monitor.data.AppBatteryUsageEntry
import com.syspulse.monitor.data.BatteryTelemetry
import com.syspulse.monitor.ui.components.ChartPoint
import com.syspulse.monitor.ui.components.InteractiveLineChart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun BatteryTab(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val useFahrenheit by app.preferences.useFahrenheit.collectAsState(initial = false)

    var selectedWindow by remember { mutableStateOf(HistoryWindow.H6) }
    var liveInfo by remember { mutableStateOf<BatteryTelemetry?>(null) }
    var perAppUsage by remember { mutableStateOf<List<AppBatteryUsageEntry>>(emptyList()) }
    var actionMsg by remember { mutableStateOf<String?>(null) }

    val historySamples by remember(selectedWindow) { app.batteryRepo.observeHistory(selectedWindow) }.collectAsState(initial = emptyList())
    val drainRates = remember(historySamples) { app.batteryRepo.calculateDrainRates(historySamples) }

    // TelemetryEngine already records periodic Room samples; avoid duplicate rows here.
    LaunchedEffect(mode) {
        while (true) { liveInfo = app.batteryRepo.inspect(mode); delay(1500L) }
    }
    LaunchedEffect(selectedWindow, mode) { perAppUsage = app.batteryRepo.getPerAppBatteryUsage(selectedWindow, mode) }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)) {
        item {
            liveInfo?.let { b ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${b.levelPercent}% • ${b.statusLabel}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            AssistChip(onClick = {}, label = { Text(b.pluggedLabel) })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MetricTile("Power", "${"%.2f".format(b.watts)} W")
                            MetricTile("Current", "${b.currentMa} mA")
                            MetricTile("Voltage", "${b.voltageMv} mV")
                            MetricTile("Temp", UnitFormatter.formatTemp(b.tempCelsius, useFahrenheit))
                        }
                        Text("Health: ${b.healthLabel} • Doze: ${b.dozeActive} • Saver: ${b.powerSaveMode}" + (b.cycleCount?.let { " • Cycles: $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                scope.launch { ExportHelper.shareFile(context, "battery_${selectedWindow.label}.csv", "text/csv", app.batteryRepo.exportCsv(selectedWindow, mode)) }
                            }) { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("CSV") }
                            OutlinedButton(onClick = {
                                scope.launch { ExportHelper.shareFile(context, "battery_${selectedWindow.label}.json", "application/json", app.batteryRepo.exportJson(selectedWindow, mode)) }
                            }) { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("JSON") }
                        }
                        actionMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Battery History (Room SQLite)", fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HistoryWindow.entries.forEach { w -> FilterChip(selected = selectedWindow == w, onClick = { selectedWindow = w }, label = { Text(w.label) }) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Screen-On: ${"%.1f".format(drainRates.screenOnPctPerHr)} %/hr", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                        Text("Screen-Off: ${"%.1f".format(drainRates.screenOffPctPerHr)} %/hr", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                    }
                    if (historySamples.size < 2) Text("Collecting Room samples (${historySamples.size} stored)...", style = MaterialTheme.typography.bodySmall)
                    else InteractiveLineChart(points = historySamples.map { ChartPoint(it.timestampMs, it.levelPercent.toFloat()) }, lineColor = Color(0xFF2E7D32))
                }
            }
        }

        item { Text("Per-App Battery Usage (${selectedWindow.label})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(perAppUsage.take(15), key = { it.packageName }) { appEntry ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(appEntry.label, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${"%.1f".format(appEntry.usagePercent)}% (${appEntry.estimatedMahOrMinutes})", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                    }
                    LinearProgressIndicator(progress = { (appEntry.usagePercent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Kernel / Power Wake-Locks", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { scope.launch { actionMsg = app.batteryRepo.forceDozeIdle(mode) } }) { Text("Force Doze") }
                    }
                    val locks = liveInfo?.topWakelocks.orEmpty()
                    if (locks.isEmpty()) Text(if (mode == ExecutionMode.SHIZUKU_FULL) "No active wake locks." else "Switch to Shizuku Full Mode to inspect wake locks.", style = MaterialTheme.typography.bodySmall)
                    locks.forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}
