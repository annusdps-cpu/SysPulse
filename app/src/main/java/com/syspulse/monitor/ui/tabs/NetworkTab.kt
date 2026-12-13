package com.syspulse.monitor.ui.tabs

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.syspulse.monitor.core.HistoryWindow
import com.syspulse.monitor.core.Timeframe
import com.syspulse.monitor.core.UnitFormatter
import com.syspulse.monitor.data.AppDataUsageEntry
import com.syspulse.monitor.data.NetHistoryBucket
import com.syspulse.monitor.data.NetworkSnapshot
import com.syspulse.monitor.ui.components.ChartPoint
import com.syspulse.monitor.ui.components.InteractiveLineChart
import kotlinx.coroutines.launch

@Composable
fun NetworkTab(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val useMbps by app.preferences.useMbps.collectAsState(initial = false)

    val liveSamples by app.telemetryEngine.windowedSamples.collectAsState()
    val liveTimeframe by app.telemetryEngine.selectedTimeframe.collectAsState()
    val latest = liveSamples.lastOrNull()
    val rateUnit = if (useMbps) " Mbps" else " KB/s"
    fun Float.displayRate(): Float = if (useMbps) this * 1024f * 8f / 1_000_000f else this

    var historyWindow by remember { mutableStateOf(HistoryWindow.D1) }
    var historyBuckets by remember { mutableStateOf<List<NetHistoryBucket>>(emptyList()) }
    var appUsage by remember { mutableStateOf<List<AppDataUsageEntry>>(emptyList()) }
    var hasUsageAccess by remember { mutableStateOf(app.storageCleanerRepo.hasUsageStatsPermission()) }
    var snapshot by remember { mutableStateOf<NetworkSnapshot?>(null) }
    var pingMs by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(mode) { snapshot = app.networkRepo.inspect(mode) }
    LaunchedEffect(historyWindow) {
        hasUsageAccess = app.storageCleanerRepo.hasUsageStatsPermission()
        if (hasUsageAccess) {
            val (buckets, apps) = app.networkRepo.queryNetworkHistory(historyWindow)
            historyBuckets = buckets
            appUsage = apps
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsageAccess = app.storageCleanerRepo.hasUsageStatsPermission()
                if (hasUsageAccess) {
                    scope.launch {
                        val (buckets, apps) = app.networkRepo.queryNetworkHistory(historyWindow)
                        historyBuckets = buckets
                        appUsage = apps
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)
    ) {
        item {
            snapshot?.let { net ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Interface: ${net.transport} (${net.interfaceName})" + if (net.isVpn) " • VPN" else "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("LAN IP: ${net.localIp} • Gateway: ${net.gatewayIp}", fontFamily = FontFamily.Monospace)
                        Text("Private DNS: ${net.privateDnsStatus}", fontFamily = FontFamily.Monospace)
                        Text("DNS: ${net.dnsServers.joinToString().ifBlank { "N/A" }}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text("Link Cap: ↓${net.downLinkKbps} Kbps • ↑${net.upLinkKbps} Kbps • Metered: ${net.isMetered}")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { scope.launch { snapshot = app.networkRepo.inspect(mode) } }) { Text("Refresh") }
                            FilledTonalButton(onClick = { scope.launch { pingMs = app.networkRepo.pingTcpMs() } }) { Text("Ping 1.1.1.1") }
                        }
                        pingMs?.let { Text(if (it >= 0) "TCP 443 Latency: $it ms" else "Ping failed", fontFamily = FontFamily.Monospace) }
                    }
                }
            }
        }

        item {
            val maxRate = liveSamples.maxOfOrNull { maxOf(it.netDownKbps, it.netUpKbps) }?.coerceAtLeast(100f) ?: 100f
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Live Throughput", fontWeight = FontWeight.Bold)
                        Text(
                            "↓${UnitFormatter.formatNetSpeed(latest?.netDownKbps ?: 0f, useMbps)}  ↑${UnitFormatter.formatNetSpeed(latest?.netUpKbps ?: 0f, useMbps)}",
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Timeframe.entries.forEach { tf ->
                            FilterChip(selected = liveTimeframe == tf, onClick = { app.telemetryEngine.setTimeframe(tf) }, label = { Text(tf.label) })
                        }
                    }
                    Text("Download ($rateUnit)", style = MaterialTheme.typography.labelSmall)
                    InteractiveLineChart(
                        points = liveSamples.map { ChartPoint(it.timestampMs, it.netDownKbps.displayRate()) },
                        minValue = 0f, maxValue = maxRate.displayRate(), unit = rateUnit
                    )
                    Text("Upload ($rateUnit)", style = MaterialTheme.typography.labelSmall)
                    InteractiveLineChart(
                        points = liveSamples.map { ChartPoint(it.timestampMs, it.netUpKbps.displayRate()) },
                        minValue = 0f, maxValue = maxRate.displayRate(), unit = rateUnit,
                        lineColor = Color(0xFF00897B)
                    )
                }
            }
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Data Usage History (NetworkStatsManager)", fontWeight = FontWeight.Bold)
                    if (!hasUsageAccess) {
                        OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                            Text("Grant Usage Access for Network History")
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HistoryWindow.entries.forEach { w ->
                                FilterChip(selected = historyWindow == w, onClick = { historyWindow = w }, label = { Text(w.label) })
                            }
                        }
                        val maxMb = historyBuckets.maxOfOrNull { it.totalMb }?.coerceAtLeast(1f) ?: 1f
                        InteractiveLineChart(points = historyBuckets.map { ChartPoint(it.timestampMs, it.totalMb) }, minValue = 0f, maxValue = maxMb, unit = " MB", lineColor = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }

        if (appUsage.isNotEmpty()) {
            item { Text("Per-App Usage (${historyWindow.label})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(appUsage.take(20), key = { "${it.uid}_${it.packageName}" }) { item ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${"%.1f".format(item.sharePercent)}%", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        }
                        Text("Wi-Fi: ${formatBytes(item.wifiBytes)} • Mobile: ${formatBytes(item.mobileBytes)}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { (item.sharePercent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Outbound Connections (ss -tunap)", fontWeight = FontWeight.Bold)
                    val conns = snapshot?.activeSockets.orEmpty()
                    if (conns.isEmpty()) {
                        Text(if (mode == ExecutionMode.SHIZUKU_FULL) "No active outbound sockets found." else "Requires Shizuku Full Mode for system-wide outbound sockets.", style = MaterialTheme.typography.bodySmall)
                    }
                    conns.forEach { c ->
                        Text("${c.protocol.uppercase()} ${c.state} → ${c.remoteEndpoint} (${c.processInfo})", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024f * 1024f)
    return if (mb >= 1024f) "${"%.2f".format(mb / 1024f)} GB" else "${"%.1f".format(mb)} MB"
}
