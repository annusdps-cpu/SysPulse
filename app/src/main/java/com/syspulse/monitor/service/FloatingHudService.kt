package com.syspulse.monitor.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.AppThemeStyle
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.UnitFormatter
import com.syspulse.monitor.data.BatteryTelemetry
import com.syspulse.monitor.ui.theme.SysPulseTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class FloatingHudService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private var composeView: ComposeView? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val app = application as SysPulseApp
        app.telemetryEngine.setFloatingHudActive(true)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 36; y = 140 }

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@FloatingHudService)
            setViewTreeSavedStateRegistryOwner(this@FloatingHudService)
            setContent {
                val scope = rememberCoroutineScope()
                val samples by app.telemetryEngine.allSamples.collectAsState()
                val mode by app.preferences.executionMode.collectAsState(initial = ExecutionMode.NATIVE_LIMITED)
                val useFahrenheit by app.preferences.useFahrenheit.collectAsState(initial = false)
                val useMbps by app.preferences.useMbps.collectAsState(initial = false)
                val themeStyle by app.preferences.themeStyle.collectAsState(initial = AppThemeStyle.MATERIAL_YOU)

                var batt by remember { mutableStateOf<BatteryTelemetry?>(null) }
                var cleanFeedback by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(samples.size) { batt = app.batteryRepo.inspect(ExecutionMode.NATIVE_LIMITED) }

                val latest = samples.lastOrNull()
                val freeRamMb = latest?.let { (it.ramTotalMb - it.ramUsedMb).coerceAtLeast(0L) } ?: 0L
                val cpuPct = latest?.cpuTotalPercent?.roundToInt() ?: 0
                val netStr = UnitFormatter.formatNetSpeed(latest?.netDownKbps ?: 0f, useMbps)
                val tempStr = UnitFormatter.formatTemp(batt?.tempCelsius ?: 0f, useFahrenheit)
                val wattsStr = "${"%.1f".format(batt?.watts ?: 0f)}W"

                SysPulseTheme(themeStyle = themeStyle) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 8.dp,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f),
                        modifier = Modifier.pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                params.x += drag.x.roundToInt()
                                params.y += drag.y.roundToInt()
                                windowManager.updateViewLayout(this@apply, params)
                            }
                        }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column {
                                    Text("CPU $cpuPct% • Free ${freeRamMb}M", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    Text("↓$netStr • $tempStr / $wattsStr", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        scope.launch {
                                            val res = app.cleanupGameRepo.quickBoost(mode)
                                            app.telemetryEngine.collectOnceNow()
                                            cleanFeedback = "+${res.reclaimedMb} MB"
                                            delay(2000L)
                                            cleanFeedback = null
                                        }
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) { Icon(Icons.Default.CleaningServices, contentDescription = "Clean", modifier = Modifier.size(15.dp)) }

                                IconButton(onClick = { stopSelf() }, modifier = Modifier.size(22.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(14.dp))
                                }
                            }
                            cleanFeedback?.let { msg ->
                                Text("Cleaned $msg", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        composeView = view
        windowManager.addView(view, params)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    private fun startForegroundNotification() {
        val channelId = "syspulse_hud"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(channelId, "Floating Mini-HUD", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("SysPulse Mini-HUD Active")
            .setContentText("Live CPU, Free RAM, Net & Temp/Watts active")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(42, notification)
        }
    }

    override fun onDestroy() {
        (application as SysPulseApp).telemetryEngine.setFloatingHudActive(false)
        composeView?.let { runCatching { windowManager.removeView(it) } }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
