package com.syspulse.monitor.core

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File

class SelfFootprintMonitor(context: Context) {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val clockTicksPerSec = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(100L)
    private val numCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private var lastWallMs = 0L
    private var lastProcTicks = 0L

    fun sample(): SelfFootprint {
        val pid = Process.myPid()
        val memInfo = runCatching {
            activityManager.getProcessMemoryInfo(intArrayOf(pid)).firstOrNull()
        }.getOrNull()
        val ramMb = (memInfo?.totalPss ?: 0) / 1024f

        val nowMs = SystemClock.elapsedRealtime()
        val procTicks = readSelfCpuTicks()
        val cpuPct = if (lastWallMs > 0L && procTicks >= lastProcTicks) {
            val wallDeltaSec = ((nowMs - lastWallMs).coerceAtLeast(1L)) / 1000f
            val cpuSec = (procTicks - lastProcTicks).toFloat() / clockTicksPerSec.toFloat()
            ((cpuSec / (wallDeltaSec * numCores)) * 100f).coerceIn(0f, 100f)
        } else 0f

        lastWallMs = nowMs
        lastProcTicks = procTicks
        return SelfFootprint(ramMb = ramMb, cpuPercent = cpuPct)
    }

    private fun readSelfCpuTicks(): Long = runCatching {
        val raw = File("/proc/self/stat").readText()
        val fields = raw.substringAfterLast(") ").split(' ')
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: 0L
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: 0L
        utime + stime
    }.getOrDefault(0L)
}
