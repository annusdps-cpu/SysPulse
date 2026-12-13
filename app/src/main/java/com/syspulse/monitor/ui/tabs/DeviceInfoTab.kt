package com.syspulse.monitor.ui.tabs

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import com.syspulse.monitor.BuildConfig
import com.syspulse.monitor.SysPulseApp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.ExportHelper
import com.syspulse.monitor.data.DeviceSpecSection

@Composable
fun DeviceInfoTab(app: SysPulseApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
    val clusterLabels by app.preferences.clusterLabels.collectAsState(initial = emptyMap())

    var sections by remember { mutableStateOf<List<DeviceSpecSection>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    val expandedState = remember { mutableStateMapOf<String, Boolean>() }
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    var accelXyz by remember { mutableStateOf(Triple(0f, 0f, 0f)) }
    var gyroXyz by remember { mutableStateOf(Triple(0f, 0f, 0f)) }
    var magXyz by remember { mutableStateOf(Triple(0f, 0f, 0f)) }
    var liveSensorsExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(mode, clusterLabels) {
        sections = app.deviceInfoRepo.loadSpecs(mode, clusterLabels)
        sections.forEachIndexed { i, s -> if (!expandedState.containsKey(s.id)) expandedState[s.id] = (i == 0) }
    }

    DisposableEffect(liveSensorsExpanded) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val xyz = Triple(event.values[0], event.values[1], event.values[2])
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> accelXyz = xyz
                    Sensor.TYPE_GYROSCOPE -> gyroXyz = xyz
                    Sensor.TYPE_MAGNETIC_FIELD -> magXyz = xyz
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (liveSensorsExpanded) {
            listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD).forEach { t ->
                sm.getDefaultSensor(t)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            }
        }
        onDispose { sm.unregisterListener(listener) }
    }

    val filteredSections = remember(sections, searchQuery) {
        if (searchQuery.isBlank()) sections
        else sections.mapNotNull { sec ->
            val matched = sec.rows.filter { (k, v) -> k.contains(searchQuery, true) || v.contains(searchQuery, true) }
            if (matched.isNotEmpty() || sec.title.contains(searchQuery, true)) sec.copy(rows = matched.ifEmpty { sec.rows }) else null
        }
    }

    fun buildSpecText(): String = buildString {
        appendLine("SysPulse v${BuildConfig.VERSION_NAME} — device spec sheet")
        appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        appendLine("Captured: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine()
        sections.forEach { sec ->
            appendLine("=== ${sec.title} ===")
            sec.rows.forEach { (k, v) -> appendLine("$k: $v") }
            appendLine()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = searchQuery, onValueChange = { searchQuery = it },
            placeholder = { Text("Search specs (e.g. Widevine, 120Hz, CPU)...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )

        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                ExportHelper.copyToClipboard(context, "Device Spec Sheet", buildSpecText())
                copiedNotice = "Copied Spec Sheet to clipboard"
            }) { Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy Specs") }
            Button(modifier = Modifier.weight(1f), onClick = {
                scope.launch { ExportHelper.shareFile(context, "device_spec_sheet.txt", "text/plain", buildSpecText()) }
            }) { Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Export") }
        }

        copiedNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }

        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
            items(filteredSections, key = { it.id }) { section ->
                val isExpanded = if (searchQuery.isNotBlank()) true else (expandedState[section.id] == true)
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { expandedState[section.id] = !isExpanded }.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(section.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Icon(if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                        }
                        AnimatedVisibility(visible = isExpanded) {
                            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                HorizontalDivider()
                                section.rows.forEach { (k, v) ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(k, modifier = Modifier.weight(0.42f), style = MaterialTheme.typography.bodySmall)
                                        Text(v, modifier = Modifier.weight(0.58f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { liveSensorsExpanded = !liveSensorsExpanded }.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Live Sensors (X / Y / Z)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Icon(if (liveSensorsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                        }
                        AnimatedVisibility(visible = liveSensorsExpanded) {
                            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                HorizontalDivider()
                                SensorRow("Accelerometer (m/s²)", accelXyz)
                                SensorRow("Gyroscope (rad/s)", gyroXyz)
                                SensorRow("Magnetometer (µT)", magXyz)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SensorRow(name: String, xyz: Triple<Float, Float, Float>) {
    Column {
        Text(name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text("X: ${"%.2f".format(xyz.first)}   Y: ${"%.2f".format(xyz.second)}   Z: ${"%.2f".format(xyz.third)}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}
