package com.syspulse.monitor.core

enum class ExecutionMode {
    SHIZUKU_FULL,
    NATIVE_LIMITED
}

enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY
}

enum class Timeframe(val label: String, val seconds: Int) {
    S15("15s", 15),
    S30("30s", 30),
    M1("1m", 60),
    M5("5m", 300)
}

enum class MainTab(val title: String) {
    DASHBOARD("Dashboard"),
    PROCESSES("Processes"),
    CLEANUP_GAME("Cleanup & Game"),
    BATTERY("Battery"),
    NETWORK("Network"),
    DEVICE_INFO("Device Info")
}

data class SelfFootprint(
    val ramMb: Float = 0f,
    val cpuPercent: Float = 0f
)

data class CoreFreq(
    val coreIndex: Int,
    val curMhz: Int,
    val maxMhz: Int,
    val usagePercent: Float,
    val clusterId: String = ""
)

/** A group of cores that share a frequency policy (a "cluster"). */
data class CoreCluster(
    val id: String,
    val defaultLabel: String,
    val maxMhz: Int,
    val coreIndices: List<Int>,
    val realName: String? = null
)

data class CoreTopology(
    val clusters: List<CoreCluster>,
    val source: String
)

data class ThermalSensorTemp(
    val name: String,
    val type: String,
    val celsius: Float
)

data class TelemetrySample(
    val timestampMs: Long,
    val cpuTotalPercent: Float,
    val perCore: List<CoreFreq>,
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val ramAppMb: Long,
    val ramCacheMb: Long,
    val zramUsedMb: Long,
    val zramTotalMb: Long,
    val thermalStatus: Int,
    val thermalHeadroom: Float,
    val thermalSensors: List<ThermalSensorTemp>,
    val netDownKbps: Float,
    val netUpKbps: Float,
    val storageUsedGb: Float,
    val storageTotalGb: Float
)
