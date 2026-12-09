package com.syspulse.monitor.data

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.PermissionsHubInspector
import com.syspulse.monitor.core.ShizukuShellExecutor
import com.syspulse.monitor.service.TaskGuardAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class ProcessSortFilter(val label: String) {
    HIGHEST_RAM("Highest RAM"),
    HIGHEST_CPU("Highest CPU"),
    USER_APPS("User Apps"),
    SYSTEM_APPS("System Apps")
}

data class ProcessEntry(
    val pid: Int,
    val packageName: String,
    val label: String,
    val user: String,
    val rssMb: Float,
    val cpuPercent: Float,
    val state: String,
    val isSystem: Boolean,
    val isFrozen: Boolean,
    val isAutoRestartCulprit: Boolean,
    val culpritReason: String? = null
)

class ProcessRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor
) {
    private val pm = context.packageManager
    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val killedHistoryMs = ConcurrentHashMap<String, Long>()
    private val labelCache = ConcurrentHashMap<String, String>()

    companion object {
        private val CRITICAL_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.dialer",
            "com.android.incallui",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.google.android.dialer",
            "com.android.providers.telephony",
            "com.android.providers.contacts",
            "com.android.permissioncontroller",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.android.shell"
        )
    }

    fun isCriticalSystemPackage(pkg: String): Boolean =
        pkg == context.packageName ||
            pkg in CRITICAL_SYSTEM_PACKAGES ||
            pkg.startsWith("com.android.systemui") ||
            pkg.startsWith("com.android.settings") ||
            pkg.startsWith("com.android.server.") ||
            pkg.startsWith("com.android.phone")

    private fun labelFor(pkg: String, info: ApplicationInfo): String =
        labelCache.getOrPut(pkg) {
            runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
        }

    private fun noteKilled(pkg: String) {
        val now = System.currentTimeMillis()
        killedHistoryMs[pkg] = now
        if (killedHistoryMs.size > 300) {
            val cutoff = now - 30 * 60_000L
            killedHistoryMs.entries.removeIf { it.value < cutoff }
            if (killedHistoryMs.size > 300) killedHistoryMs.clear()
        }
    }

    suspend fun fetchProcesses(mode: ExecutionMode): List<ProcessEntry> = withContext(Dispatchers.IO) {
        val raw = if (mode == ExecutionMode.SHIZUKU_FULL) fetchViaShizuku() else fetchViaNative()
        raw.groupBy { it.packageName }.map { (_, group) ->
            val primary = group.maxByOrNull { it.rssMb } ?: group.first()
            primary.copy(
                rssMb = group.sumOf { it.rssMb.toDouble() }.toFloat(),
                cpuPercent = group.sumOf { it.cpuPercent.toDouble() }.toFloat().coerceAtMost(100f),
                isAutoRestartCulprit = group.any { it.isAutoRestartCulprit },
                culpritReason = group.firstNotNullOfOrNull { it.culpritReason }
            )
        }
    }

    private suspend fun fetchViaShizuku(): List<ProcessEntry> {
        val psOut = shizuku.exec("ps -A -o PID,USER,RSS,S,%CPU,NAME").stdout
        if (psOut.isBlank()) return fetchViaNative()

        val servicesOut = shizuku.exec("dumpsys activity services | grep -E 'ServiceRecord|startRequested=true'").stdout
        val activeServicePkgs = Regex("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/")
            .findAll(servicesOut).map { it.groupValues[1] }.toSet()

        val now = System.currentTimeMillis()
        return psOut.lineSequence().drop(1).mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 6)
            if (parts.size < 6) return@mapNotNull null
            val pid = parts[0].toIntOrNull() ?: return@mapNotNull null
            val procName = parts[5].substringBefore(":")
            if (procName == context.packageName) return@mapNotNull null
            val appInfo = runCatching { pm.getApplicationInfo(procName, 0) }.getOrNull() ?: return@mapNotNull null

            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val hasBoot = pm.checkPermission(android.Manifest.permission.RECEIVE_BOOT_COMPLETED, procName) == PackageManager.PERMISSION_GRANTED
            val respawned = killedHistoryMs[procName]?.let { (now - it) < 300_000L } == true
            val keepsBgService = activeServicePkgs.contains(procName) && !isSystem
            val reason = when {
                respawned -> "Respawned after Force Stop"
                hasBoot && keepsBgService -> "Auto-Start + Persistent Service"
                keepsBgService -> "Persistent Background Service"
                else -> null
            }

            ProcessEntry(
                pid = pid,
                packageName = procName,
                label = labelFor(procName, appInfo),
                user = parts[1],
                rssMb = (parts[2].toFloatOrNull() ?: 0f) / 1024f,
                cpuPercent = parts[4].toFloatOrNull() ?: 0f,
                state = parts[3],
                isSystem = isSystem,
                isFrozen = !appInfo.enabled,
                isAutoRestartCulprit = reason != null,
                culpritReason = reason
            )
        }.toList()
    }

    private fun fetchViaNative(): List<ProcessEntry> {
        val usageMgr = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val recent = usageMgr.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3_600_000L, now).associateBy { it.packageName }

        return pm.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { app ->
            if (app.packageName == context.packageName) return@mapNotNull null
            val stats = recent[app.packageName]
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (stats == null && isSystem) return@mapNotNull null

            val hasBoot = pm.checkPermission(android.Manifest.permission.RECEIVE_BOOT_COMPLETED, app.packageName) == PackageManager.PERMISSION_GRANTED
            val respawned = killedHistoryMs[app.packageName]?.let { (now - it) < 300_000L } == true
            val isRecentBg = stats != null && (now - stats.lastTimeUsed) < 900_000L
            val reason = when {
                respawned -> "Respawned after kill"
                hasBoot && isRecentBg && !isSystem -> "Boot Auto-Start App"
                else -> null
            }

            ProcessEntry(
                pid = app.uid,
                packageName = app.packageName,
                label = labelFor(app.packageName, app),
                user = if (isSystem) "system" else "user",
                rssMb = if (isRecentBg) 48f else 0f,
                cpuPercent = 0f,
                state = if (isRecentBg) "ACTIVE" else "BG",
                isSystem = isSystem,
                isFrozen = !app.enabled,
                isAutoRestartCulprit = reason != null,
                culpritReason = reason
            )
        }
    }

    suspend fun forceStop(packageName: String, label: String, mode: ExecutionMode): String {
        noteKilled(packageName)
        return if (mode == ExecutionMode.SHIZUKU_FULL) {
            val res = shizuku.exec("am force-stop $packageName")
            if (res.isSuccess) "Force-stopped $label" else "Failed: ${res.stderr}"
        } else {
            am.killBackgroundProcesses(packageName)
            if (PermissionsHubInspector.isAccessibilityEnabled(context)) {
                // Queue before opening App Info so the service has the action by the time
                // the Settings window is rendered.
                TaskGuardAccessibilityService.queueAction(TaskGuardAccessibilityService.PendingAction.FORCE_STOP)
                openAppSettings(packageName)
                "Accessibility Force Stop queued for $label (confirmation may be required)"
            } else {
                openAppSettings(packageName)
                "Killed background proc; opened App Info for $label — enable Accessibility to auto-force-stop"
            }
        }
    }

    suspend fun deepFreeze(packageName: String, label: String, mode: ExecutionMode): Pair<Boolean, String> {
        if (mode != ExecutionMode.SHIZUKU_FULL) return false to "Shizuku Full Mode required to freeze apps"
        shizuku.exec("am force-stop $packageName")
        val res = shizuku.exec("pm disable-user --user 0 $packageName")
        return if (res.isSuccess || res.stdout.contains("disabled", true)) true to "Deep Froze $label"
        else false to "Freeze failed: ${res.stderr.ifBlank { res.stdout }}"
    }

    suspend fun unfreeze(packageName: String, label: String, mode: ExecutionMode): Pair<Boolean, String> {
        if (mode != ExecutionMode.SHIZUKU_FULL) return false to "Shizuku Full Mode required to unfreeze apps"
        val res = shizuku.exec("pm enable $packageName")
        return if (res.isSuccess || res.stdout.contains("enabled", true)) true to "Restored $label"
        else false to "Restore failed: ${res.stderr.ifBlank { res.stdout }}"
    }

    fun getFrozenUserPackages(): List<Pair<String, String>> =
        pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.GET_META_DATA)
            .filter { !it.enabled && (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
            .map { it.packageName to labelFor(it.packageName, it) }
            .sortedBy { it.second.lowercase() }

    fun openAppSettings(packageName: String) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
