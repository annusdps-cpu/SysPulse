package com.syspulse.monitor.data

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.HistoryWindow
import com.syspulse.monitor.core.ShizukuShellExecutor
import com.syspulse.monitor.data.db.BatteryHistoryDao
import com.syspulse.monitor.data.db.BatterySampleEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class BatteryTelemetry(
    val levelPercent: Int,
    val statusLabel: String,
    val pluggedLabel: String,
    val isCharging: Boolean,
    val currentMa: Int,
    val voltageMv: Int,
    val watts: Float,
    val tempCelsius: Float,
    val healthLabel: String,
    val cycleCount: Int?,
    val stateOfHealthPct: Int?,
    val dozeActive: Boolean,
    val powerSaveMode: Boolean,
    val topWakelocks: List<String>
)

data class DrainRates(val screenOnPctPerHr: Float, val screenOffPctPerHr: Float, val avgDischargeWatts: Float)

data class AppBatteryUsageEntry(
    val packageName: String,
    val label: String,
    val usagePercent: Float,
    val estimatedMahOrMinutes: String,
    val isEstimatedFallback: Boolean
)

class BatteryRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor,
    private val dao: BatteryHistoryDao
) {
    private val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val pkgMgr = context.packageManager

    fun observeHistory(window: HistoryWindow): Flow<List<BatterySampleEntity>> =
        dao.observeSince(System.currentTimeMillis() - window.durationMs)

    suspend fun recordSample(): BatteryTelemetry = withContext(Dispatchers.IO) {
        val telemetry = inspect(ExecutionMode.NATIVE_LIMITED)
        dao.insert(
            BatterySampleEntity(
                timestampMs = System.currentTimeMillis(),
                levelPercent = telemetry.levelPercent,
                currentMa = telemetry.currentMa,
                voltageMv = telemetry.voltageMv,
                watts = telemetry.watts,
                tempCelsius = telemetry.tempCelsius,
                isCharging = telemetry.isCharging,
                isScreenOn = pm.isInteractive
            )
        )
        dao.pruneOlderThan(System.currentTimeMillis() - 8L * 86_400_000L)
        telemetry
    }

    suspend fun inspect(mode: ExecutionMode): BatteryTelemetry = withContext(Dispatchers.IO) {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val rawStatus = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = rawStatus == BatteryManager.BATTERY_STATUS_CHARGING || rawStatus == BatteryManager.BATTERY_STATUS_FULL

        val status = when (rawStatus) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not Charging"
            else -> "Unknown"
        }
        val plugged = when (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Adapter"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "On Battery"
        }

        // BATTERY_PROPERTY_CURRENT_NOW is always microamperes (may be signed).
        val rawUa = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }
            .getOrDefault(Int.MIN_VALUE)
        val currentMa = if (rawUa == Int.MIN_VALUE) 0 else (rawUa / 1000f).roundToInt()
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val watts = (abs(currentMa) * voltageMv) / 1_000_000f
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            else -> "Normal"
        }

        val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else null
        // Property 6 is STATUS, not health. STATE_OF_HEALTH is property 10 (Android 15+).
        val soh = if (Build.VERSION.SDK_INT >= 35) {
            runCatching { bm.getIntProperty(10) }.getOrNull()?.takeIf { it in 1..100 }
        } else null

        val wakelocks = if (mode == ExecutionMode.SHIZUKU_FULL) {
            val active = shizuku.exec("dumpsys power | grep -A 15 'Wake Locks:' | tail -n +2").stdout
                .lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("mWakeLocks") }
            val partial = shizuku.exec("dumpsys batterystats | grep -i 'Wake lock ' | head -n 10").stdout
                .lines().map { it.trim() }.filter { it.isNotBlank() }
            (active + partial).distinct().take(15)
        } else emptyList()

        BatteryTelemetry(pct, status, plugged, isCharging, currentMa, voltageMv, watts, tempC, health, cycles, soh, pm.isDeviceIdleMode, pm.isPowerSaveMode, wakelocks)
    }

    fun calculateDrainRates(samples: List<BatterySampleEntity>): DrainRates {
        if (samples.size < 2) return DrainRates(0f, 0f, 0f)
        var onDrop = 0f; var onMs = 0L; var offDrop = 0f; var offMs = 0L
        val wattsList = mutableListOf<Float>()
        for (i in 1 until samples.size) {
            val prev = samples[i - 1]; val cur = samples[i]
            val dt = (cur.timestampMs - prev.timestampMs).coerceIn(1L, 30 * 60_000L)
            if (!prev.isCharging && !cur.isCharging) {
                wattsList += cur.watts
                val drop = (prev.levelPercent - cur.levelPercent).coerceAtLeast(0).toFloat()
                if (cur.isScreenOn) { onDrop += drop; onMs += dt } else { offDrop += drop; offMs += dt }
            }
        }
        return DrainRates(
            if (onMs > 60_000L) onDrop / (onMs / 3_600_000f) else 0f,
            if (offMs > 60_000L) offDrop / (offMs / 3_600_000f) else 0f,
            wattsList.average().toFloat().takeIf { !it.isNaN() } ?: 0f
        )
    }

    suspend fun getPerAppBatteryUsage(window: HistoryWindow, mode: ExecutionMode): List<AppBatteryUsageEntry> = withContext(Dispatchers.IO) {
        if (mode == ExecutionMode.SHIZUKU_FULL) {
            val out = shizuku.exec("dumpsys batterystats --charged | grep -A 60 'Estimated power use'").stdout
            val uidMah = mutableMapOf<Int, Float>()
            Regex("Uid\\s+(u0a\\d+|\\d+):\\s+([0-9.]+)").findAll(out).forEach { m ->
                val tok = m.groupValues[1]; val mah = m.groupValues[2].toFloatOrNull() ?: return@forEach
                val uid = if (tok.startsWith("u0a")) 10_000 + (tok.removePrefix("u0a").toIntOrNull() ?: 0) else tok.toIntOrNull() ?: return@forEach
                uidMah[uid] = (uidMah[uid] ?: 0f) + mah
            }
            val totalMah = uidMah.values.sum().coerceAtLeast(0.1f)
            if (uidMah.isNotEmpty()) {
                return@withContext uidMah.entries.sortedByDescending { it.value }.mapNotNull { (uid, mah) ->
                    val pkg = pkgMgr.getPackagesForUid(uid)?.firstOrNull() ?: return@mapNotNull null
                    val label = runCatching { pkgMgr.getApplicationInfo(pkg, 0).loadLabel(pkgMgr).toString() }.getOrDefault(pkg)
                    AppBatteryUsageEntry(pkg, label, (mah / totalMah) * 100f, String.format(Locale.US, "%.1f mAh", mah), false)
                }.take(30)
            }
        }

        val usageMgr = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val agg = usageMgr.queryAndAggregateUsageStats(end - window.durationMs, end)
        val totalFg = agg.values.sumOf { it.totalTimeInForeground }.coerceAtLeast(1L)
        agg.values.filter { it.totalTimeInForeground > 10_000L }.sortedByDescending { it.totalTimeInForeground }.take(30).map { st ->
            val label = runCatching { pkgMgr.getApplicationInfo(st.packageName, 0).loadLabel(pkgMgr).toString() }.getOrDefault(st.packageName)
            AppBatteryUsageEntry(st.packageName, label, (st.totalTimeInForeground.toFloat() / totalFg) * 100f, "${st.totalTimeInForeground / 60_000L}m active (est.)", true)
        }
    }

    suspend fun exportCsv(window: HistoryWindow, mode: ExecutionMode): String {
        val samples = dao.getSince(System.currentTimeMillis() - window.durationMs)
        val apps = getPerAppBatteryUsage(window, mode)
        return buildString {
            appendLine("timestamp_ms,level_pct,current_ma,voltage_mv,watts,temp_c,charging,screen_on")
            samples.forEach { appendLine("${it.timestampMs},${it.levelPercent},${it.currentMa},${it.voltageMv},${it.watts},${it.tempCelsius},${it.isCharging},${it.isScreenOn}") }
            appendLine("\npackage,label,usage_pct,metric")
            apps.forEach { appendLine("${it.packageName},\"${it.label.replace("\"", "'")}\",${String.format(Locale.US, "%.2f", it.usagePercent)},${it.estimatedMahOrMinutes}") }
        }
    }

    suspend fun exportJson(window: HistoryWindow, mode: ExecutionMode): String {
        val samples = dao.getSince(System.currentTimeMillis() - window.durationMs)
        val apps = getPerAppBatteryUsage(window, mode)
        return JSONObject().apply {
            put("window", window.label)
            put("samples", JSONArray().apply {
                samples.forEach { s ->
                    put(JSONObject().apply {
                        put("timestampMs", s.timestampMs); put("levelPercent", s.levelPercent); put("currentMa", s.currentMa)
                        put("voltageMv", s.voltageMv); put("watts", s.watts); put("tempCelsius", s.tempCelsius)
                        put("isCharging", s.isCharging); put("isScreenOn", s.isScreenOn)
                    })
                }
            })
            put("perAppUsage", JSONArray().apply {
                apps.forEach { a ->
                    put(JSONObject().apply {
                        put("packageName", a.packageName); put("label", a.label)
                        put("usagePercent", a.usagePercent); put("metric", a.estimatedMahOrMinutes)
                    })
                }
            })
        }.toString(2)
    }

    suspend fun forceDozeIdle(mode: ExecutionMode): String {
        if (mode != ExecutionMode.SHIZUKU_FULL) return "Deep Doze trigger requires Shizuku Full Mode"
        val res = shizuku.exec("dumpsys deviceidle force-idle")
        return if (res.isSuccess) "Entered Deep Doze idle" else res.stderr
    }
}
