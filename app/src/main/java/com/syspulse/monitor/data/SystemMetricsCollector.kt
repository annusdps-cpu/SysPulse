package com.syspulse.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.*
import com.syspulse.monitor.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class SystemMetricsCollector(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor
) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var prevCpuStat: Map<Int, Pair<Long, Long>> = emptyMap()
    private var prevRxBytes = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
    private var prevTxBytes = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
    private var prevNetTimeMs = SystemClock.elapsedRealtime()

    suspend fun collect(mode: ExecutionMode): TelemetrySample = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val (cpuTotal, perCore) = collectCpu(mode)
        val ram = collectRam(mode)
        val thermalStatus = powerManager.currentThermalStatus
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { powerManager.getThermalHeadroom(10).coerceAtLeast(0f) }.getOrDefault(0f)
        } else 0f
        val sensors = collectThermalSensors(mode)
        val (downKbps, upKbps) = collectNetSpeed()
        val (storageUsed, storageTotal) = collectStorage()

        TelemetrySample(
            timestampMs = now,
            cpuTotalPercent = cpuTotal,
            perCore = perCore,
            ramUsedMb = ram.usedMb,
            ramTotalMb = ram.totalMb,
            ramAppMb = ram.appMb,
            ramCacheMb = ram.cacheMb,
            zramUsedMb = ram.zramUsedMb,
            zramTotalMb = ram.zramTotalMb,
            thermalStatus = thermalStatus,
            thermalHeadroom = headroom,
            thermalSensors = sensors,
            netDownKbps = downKbps,
            netUpKbps = upKbps,
            storageUsedGb = storageUsed,
            storageTotalGb = storageTotal
        )
    }

    private suspend fun collectCpu(mode: ExecutionMode): Pair<Float, List<CoreFreq>> {
        val statText = if (mode == ExecutionMode.SHIZUKU_FULL) {
            shizuku.exec("cat /proc/stat").stdout
        } else runCatching { File("/proc/stat").readText() }.getOrDefault("")

        val currentStat = mutableMapOf<Int, Pair<Long, Long>>()
        statText.lineSequence().filter { it.startsWith("cpu") }.forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            val tag = parts.firstOrNull() ?: return@forEach
            val idx = if (tag == "cpu") -1 else tag.removePrefix("cpu").toIntOrNull() ?: return@forEach
            val nums = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (nums.size >= 4) {
                currentStat[idx] = nums.sum() to (nums[3] + nums.getOrElse(4) { 0L })
            }
        }

        fun calcPct(idx: Int): Float {
            val prev = prevCpuStat[idx] ?: return 0f
            val cur = currentStat[idx] ?: return 0f
            val dTotal = (cur.first - prev.first).coerceAtLeast(1L)
            val dIdle = (cur.second - prev.second).coerceAtLeast(0L)
            return (((dTotal - dIdle).toFloat() / dTotal.toFloat()) * 100f).coerceIn(0f, 100f)
        }

        val freqOutput = if (mode == ExecutionMode.SHIZUKU_FULL) {
            shizuku.exec("for c in /sys/devices/system/cpu/cpu[0-9]*; do echo \"\$(basename \$c):\$(cat \$c/cpufreq/scaling_cur_freq 2>/dev/null || echo 0):\$(cat \$c/cpufreq/cpuinfo_max_freq 2>/dev/null || echo 0)\"; done").stdout
        } else ""

        val freqMap = mutableMapOf<Int, Pair<Int, Int>>()
        freqOutput.lineSequence().forEach { line ->
            val p = line.split(':')
            if (p.size == 3) {
                val idx = p[0].removePrefix("cpu").toIntOrNull() ?: return@forEach
                freqMap[idx] = ((p[1].toIntOrNull() ?: 0) / 1000) to ((p[2].toIntOrNull() ?: 0) / 1000)
            }
        }

        val clusterByCore = runCatching {
            CoreTopologyDetector.detect().clusters
                .flatMap { cluster -> cluster.coreIndices.map { it to cluster.id } }
                .toMap()
        }.getOrDefault(emptyMap())

        val cores = (0 until coreCount).map { idx ->
            val (curMhz, maxMhz) = freqMap[idx] ?: run {
                val cur = runCatching { File("/sys/devices/system/cpu/cpu$idx/cpufreq/scaling_cur_freq").readText().trim().toInt() / 1000 }.getOrDefault(0)
                val max = runCatching { File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000 }.getOrDefault(2400)
                cur to max
            }
            val pct = calcPct(idx).let {
                if (it == 0f && statText.isBlank() && maxMhz > 0) ((curMhz.toFloat() / maxMhz) * 65f).coerceIn(0f, 100f) else it
            }
            CoreFreq(idx, curMhz, maxMhz.coerceAtLeast(curMhz), pct, clusterByCore[idx] ?: "")
        }

        val totalPct = if (currentStat.containsKey(-1)) calcPct(-1)
        else cores.map { it.usagePercent }.average().toFloat().takeIf { !it.isNaN() } ?: 0f

        prevCpuStat = currentStat
        return totalPct to cores
    }

    private data class RamSnap(val totalMb: Long, val usedMb: Long, val appMb: Long, val cacheMb: Long, val zramUsedMb: Long, val zramTotalMb: Long)

    private suspend fun collectRam(mode: ExecutionMode): RamSnap {
        val mi = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val totalMb = mi.totalMem / (1024 * 1024)
        val usedMb = (totalMb - (mi.availMem / (1024 * 1024))).coerceAtLeast(0L)
        val memInfoText = if (mode == ExecutionMode.SHIZUKU_FULL) shizuku.exec("cat /proc/meminfo").stdout
        else runCatching { File("/proc/meminfo").readText() }.getOrDefault("")

        val kv = mutableMapOf<String, Long>()
        memInfoText.lineSequence().forEach { line ->
            Regex("^(\\w+):\\s+(\\d+)\\s+kB").find(line.trim())?.let {
                kv[it.groupValues[1]] = (it.groupValues[2].toLongOrNull() ?: 0L) / 1024L
            }
        }
        val cachedMb = (kv["Cached"] ?: (usedMb * 0.25f).toLong()) + (kv["Buffers"] ?: 0L)
        val swapTotal = kv["SwapTotal"] ?: 0L
        val zramUsed = (swapTotal - (kv["SwapFree"] ?: 0L)).coerceAtLeast(0L)
        return RamSnap(totalMb, usedMb, (usedMb - cachedMb).coerceAtLeast(0L), cachedMb, zramUsed, swapTotal)
    }

    private suspend fun collectThermalSensors(mode: ExecutionMode): List<ThermalSensorTemp> {
        val list = mutableListOf<ThermalSensorTemp>()
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val battTemp = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        if (battTemp > 0f) list += ThermalSensorTemp("Battery", "BATTERY", battTemp)

        if (mode == ExecutionMode.SHIZUKU_FULL) {
            shizuku.exec("for z in /sys/class/thermal/thermal_zone*; do echo \"\$(cat \$z/type 2>/dev/null):\$(cat \$z/temp 2>/dev/null)\"; done | head -n 16")
                .stdout.lineSequence().forEach { line ->
                    val p = line.split(':')
                    if (p.size == 2) {
                        val raw = p[1].trim().toFloatOrNull() ?: return@forEach
                        val c = if (raw > 1000f) raw / 1000f else if (raw > 150f) raw / 10f else raw
                        if (p[0].isNotBlank() && c in 5f..125f) {
                            val cat = when {
                                p[0].contains("cpu", true) || p[0].contains("soc", true) -> "CPU/SoC"
                                p[0].contains("gpu", true) -> "GPU"
                                p[0].contains("skin", true) -> "SKIN"
                                else -> "SENSOR"
                            }
                            list += ThermalSensorTemp(p[0].trim(), cat, c)
                        }
                    }
                }
        } else {
            val hpm = context.getSystemService(Context.HARDWARE_PROPERTIES_SERVICE) as? HardwarePropertiesManager
            runCatching {
                hpm?.getDeviceTemperatures(HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU, HardwarePropertiesManager.TEMPERATURE_CURRENT)
                    ?.forEachIndexed { i, t -> if (t != HardwarePropertiesManager.UNDEFINED_TEMPERATURE) list += ThermalSensorTemp("CPU $i", "CPU", t) }
            }
        }
        return list.distinctBy { it.name }.take(12)
    }

    private fun collectNetSpeed(): Pair<Float, Float> {
        val now = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val tx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val dtSec = ((now - prevNetTimeMs).coerceAtLeast(100L)) / 1000f
        val down = ((rx - prevRxBytes).coerceAtLeast(0L) / 1024f) / dtSec
        val up = ((tx - prevTxBytes).coerceAtLeast(0L) / 1024f) / dtSec
        prevRxBytes = rx; prevTxBytes = tx; prevNetTimeMs = now
        return down to up
    }

    private fun collectStorage(): Pair<Float, Float> {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes / (1024f * 1024f * 1024f)
        val avail = stat.availableBytes / (1024f * 1024f * 1024f)
        return (total - avail).coerceAtLeast(0f) to total
    }
}
