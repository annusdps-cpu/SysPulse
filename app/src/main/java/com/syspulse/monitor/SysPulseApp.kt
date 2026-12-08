package com.syspulse.monitor

import android.app.Application
import com.syspulse.monitor.core.*
import com.syspulse.monitor.data.*
import com.syspulse.monitor.data.db.SysPulseDatabase

class SysPulseApp : Application() {
    lateinit var preferences: AppPreferences
    lateinit var shizukuExecutor: ShizukuShellExecutor
    lateinit var selfFootprintMonitor: SelfFootprintMonitor
    lateinit var metricsCollector: SystemMetricsCollector
    lateinit var database: SysPulseDatabase
    lateinit var batteryRepo: BatteryRepository
    lateinit var telemetryEngine: TelemetryEngine
    lateinit var processRepo: ProcessRepository
    lateinit var storageCleanerRepo: StorageCleanerRepository
    lateinit var cleanupGameRepo: CleanupGameRepository
    lateinit var networkRepo: NetworkRepository
    lateinit var deviceInfoRepo: DeviceInfoRepository

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        shizukuExecutor = ShizukuShellExecutor(this)
        selfFootprintMonitor = SelfFootprintMonitor(this)
        metricsCollector = SystemMetricsCollector(this, shizukuExecutor)
        database = SysPulseDatabase.get(this)
        batteryRepo = BatteryRepository(this, shizukuExecutor, database.batteryHistoryDao())
        telemetryEngine = TelemetryEngine(preferences, metricsCollector, selfFootprintMonitor, batteryRepo)
        processRepo = ProcessRepository(this, shizukuExecutor)
        storageCleanerRepo = StorageCleanerRepository(this, shizukuExecutor)
        cleanupGameRepo = CleanupGameRepository(this, shizukuExecutor, preferences, processRepo)
        networkRepo = NetworkRepository(this, shizukuExecutor)
        deviceInfoRepo = DeviceInfoRepository(this, shizukuExecutor)
    }
}
