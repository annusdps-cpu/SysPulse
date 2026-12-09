package com.syspulse.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.syspulse.monitor.core.AppPreferences
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.ShizukuShellExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class BoostResult(
    val reclaimedMb: Long,
    val killedProcesses: Int,
    val frozenCount: Int,
    val summary: String
)

class CleanupGameRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor,
    private val preferences: AppPreferences,
    private val processRepo: ProcessRepository
) {
    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val pm = context.packageManager

    suspend fun cleanPackages(
        packages: List<String>,
        mode: ExecutionMode,
        respectWhitelist: Boolean = true
    ): BoostResult = withContext(Dispatchers.IO) {
        val whitelist = if (respectWhitelist) preferences.whitelistPackages.first() else emptySet()
        val targets = packages.filter { it != context.packageName && !whitelist.contains(it) }
        val beforeMi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        var stopped = 0

        targets.forEach { pkg ->
            if (mode == ExecutionMode.SHIZUKU_FULL) {
                if (shizuku.exec("am force-stop $pkg").isSuccess) stopped++
            } else {
                am.killBackgroundProcesses(pkg)
                stopped++
            }
        }
        if (mode == ExecutionMode.SHIZUKU_FULL) shizuku.exec("pm trim-caches 999999999999")

        val afterMi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val reclaimedMb = ((afterMi.availMem - beforeMi.availMem) / (1024L * 1024L)).coerceAtLeast(0L)
        BoostResult(
            reclaimedMb = reclaimedMb,
            killedProcesses = stopped,
            frozenCount = 0,
            summary = "Cleaned $stopped apps (skipped ${packages.size - targets.size} whitelisted) • +$reclaimedMb MB free"
        )
    }

    suspend fun quickBoost(mode: ExecutionMode): BoostResult = withContext(Dispatchers.IO) {
        val runningUserPkgs = processRepo.fetchProcesses(mode).filter { !it.isSystem }.map { it.packageName }
        cleanPackages(runningUserPkgs, mode, respectWhitelist = true)
    }

    suspend fun runGameBoost(mode: ExecutionMode, launchTargetGame: Boolean = false): BoostResult = withContext(Dispatchers.IO) {
        val preset = preferences.gameHeavyPreset.first()
        val whitelist = preferences.whitelistPackages.first()
        val targetGame = preferences.gameTargetPackage.first()
        val freezePreset = preferences.gameFreezePreset.first()

        val targets = preset.filter { it != targetGame && it != context.packageName && !whitelist.contains(it) }
        val beforeMi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        var stopped = 0
        val newlyFrozen = mutableSetOf<String>()

        targets.forEach { pkg ->
            if (mode == ExecutionMode.SHIZUKU_FULL) {
                if (freezePreset) {
                    val res = shizuku.exec("pm disable-user --user 0 $pkg")
                    if (res.isSuccess || res.stdout.contains("disabled", true)) newlyFrozen.add(pkg)
                }
                if (shizuku.exec("am force-stop $pkg").isSuccess) stopped++
            } else {
                am.killBackgroundProcesses(pkg)
                stopped++
            }
        }

        if (newlyFrozen.isNotEmpty()) {
            preferences.setFrozenByBoost(preferences.frozenByBoost.first() + newlyFrozen)
        }
        if (mode == ExecutionMode.SHIZUKU_FULL && targetGame.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            shizuku.exec("cmd game mode performance $targetGame")
        }
        if (launchTargetGame && targetGame.isNotBlank()) {
            pm.getLaunchIntentForPackage(targetGame)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                ?.let { context.startActivity(it) }
        }

        val afterMi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val reclaimedMb = ((afterMi.availMem - beforeMi.availMem) / (1024L * 1024L)).coerceAtLeast(0L)
        BoostResult(reclaimedMb, stopped, newlyFrozen.size, "Game Boost: stopped $stopped apps, froze ${newlyFrozen.size} • +$reclaimedMb MB")
    }

    suspend fun restoreBoostFrozenApps(mode: ExecutionMode): String = withContext(Dispatchers.IO) {
        val frozen = preferences.frozenByBoost.first()
        if (frozen.isEmpty()) return@withContext "No apps currently frozen by Game Boost."
        if (mode != ExecutionMode.SHIZUKU_FULL) return@withContext "Shizuku Full Mode required to unfreeze (${frozen.size} apps)"
        var restored = 0
        val stillFrozen = mutableSetOf<String>()
        frozen.forEach { pkg ->
            val res = shizuku.exec("pm enable $pkg")
            if (res.isSuccess || res.stdout.contains("enabled", true)) restored++
            else stillFrozen += pkg
        }
        // Only packages that were actually restored are removed from tracking.
        preferences.setFrozenByBoost(stillFrozen)
        val failedNote = if (stillFrozen.isEmpty()) "" else " • ${stillFrozen.size} failed (kept tracked)"
        "Restored $restored of ${frozen.size} apps from Game Boost freeze$failedNote."
    }

    fun listInstalledUserApps(): List<Pair<String, String>> =
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }
            .map { it.packageName to labelCached(it) }
            .sortedBy { it.second.lowercase() }

    /** Best-effort game detection: Android game category + package-name hints. */
    fun listGameCandidates(): List<Pair<String, String>> =
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { app ->
                app.packageName != context.packageName &&
                    ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        app.category == ApplicationInfo.CATEGORY_GAME) ||
                        app.packageName.contains("game", true) ||
                        app.packageName.contains(".games.", true))
            }
            .map { it.packageName to labelCached(it) }
            .sortedBy { it.second.lowercase() }

    private val labelCache = ConcurrentHashMap<String, String>()

    private fun labelCached(app: ApplicationInfo): String =
        labelCache.getOrPut(app.packageName) {
            runCatching { app.loadLabel(pm).toString() }.getOrDefault(app.packageName)
        }
}
