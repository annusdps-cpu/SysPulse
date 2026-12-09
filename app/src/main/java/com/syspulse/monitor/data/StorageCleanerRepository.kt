package com.syspulse.monitor.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.ShizukuShellExecutor
import com.syspulse.monitor.service.TaskGuardAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class AppCacheItem(val packageName: String, val label: String, val cacheBytes: Long)

enum class StorageJunkCategory(val label: String) {
    EMPTY_FOLDER("Empty Folders"),
    ORPHANED_APK("Orphaned APKs"),
    DUPLICATE_DOWNLOAD("Duplicate Downloads"),
    STALE_MESSENGER_MEDIA("Stale Messenger Media (>30d)")
}

data class StorageJunkItem(val path: String, val name: String, val sizeBytes: Long, val category: StorageJunkCategory)

class StorageCleanerRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor
) {
    private val pm = context.packageManager

    fun hasUsageStatsPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasAllFilesPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun openAllFilesPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    suspend fun scanAppCaches(): List<AppCacheItem> = withContext(Dispatchers.IO) {
        if (!hasUsageStatsPermission()) return@withContext emptyList()
        val statsMgr = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val user = Process.myUserHandle()
        val uuid = StorageManager.UUID_DEFAULT
        pm.getInstalledApplications(0).mapNotNull { app ->
            if (app.packageName == context.packageName) return@mapNotNull null
            runCatching {
                val stats = statsMgr.queryStatsForPackage(uuid, app.packageName, user)
                if (stats.cacheBytes > 256 * 1024L) {
                    AppCacheItem(app.packageName, app.loadLabel(pm).toString(), stats.cacheBytes)
                } else null
            }.getOrNull()
        }.sortedByDescending { it.cacheBytes }
    }

    suspend fun clearSelectedAppCaches(packages: List<String>, mode: ExecutionMode): String = withContext(Dispatchers.IO) {
        if (packages.isEmpty()) return@withContext "No apps selected."
        if (!hasUsageStatsPermission()) return@withContext "Usage Access was revoked. Re-grant it to manage app caches."
        if (mode == ExecutionMode.SHIZUKU_FULL) {
            shizuku.exec("pm trim-caches 999999999999")
            packages.forEach { pkg -> shizuku.exec("rm -rf /sdcard/Android/data/$pkg/cache/* 2>/dev/null") }
            return@withContext "Trimmed caches for ${packages.size} apps via Shizuku."
        }
        val first = packages.first()
        if (TaskGuardAccessibilityService.isEnabled()) {
            TaskGuardAccessibilityService.queueAction(TaskGuardAccessibilityService.PendingAction.CLEAR_CACHE)
        }
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", first, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        if (TaskGuardAccessibilityService.isEnabled()) "Accessibility cache cleaner opened for $first"
        else "Opened App Info for $first (enable Accessibility or Shizuku)"
    }

    suspend fun scanExternalStorageJunk(staleDays: Int = 30): List<StorageJunkItem> = withContext(Dispatchers.IO) {
        if (!hasAllFilesPermission()) return@withContext emptyList()
        val root = Environment.getExternalStorageDirectory()
        if (!root.exists()) return@withContext emptyList()
        val results = mutableListOf<StorageJunkItem>()
        val staleCutoffMs = System.currentTimeMillis() - (staleDays * 86_400_000L)

        root.listFiles()?.filter { it.isDirectory && it.name != "Android" }?.forEach { dir ->
            dir.walkBottomUp().forEach { f ->
                if (f.isDirectory && f != root && (f.listFiles()?.isEmpty() == true)) {
                    results += StorageJunkItem(f.absolutePath, f.name, 0L, StorageJunkCategory.EMPTY_FOLDER)
                }
            }
        }

        listOf(File(root, "Download"), File(root, "Downloads"), root).filter { it.exists() }.forEach { dir ->
            dir.walkTopDown().maxDepth(3).filter { it.isFile && it.extension.equals("apk", true) }.forEach { apk ->
                results += StorageJunkItem(apk.absolutePath, apk.name, apk.length(), StorageJunkCategory.ORPHANED_APK)
            }
        }

        val dlDir = File(root, "Download")
        if (dlDir.exists()) {
            dlDir.walkTopDown().maxDepth(3).filter { it.isFile && it.length() > 1024L }
                .groupBy { it.length() }.filter { it.value.size > 1 }.values.forEach { sameSize ->
                    sameSize.groupBy { sha256(it) }.values.filter { it.size > 1 }.forEach { dupGroup ->
                        dupGroup.sortedBy { it.lastModified() }.drop(1).forEach { dup ->
                            results += StorageJunkItem(dup.absolutePath, dup.name, dup.length(), StorageJunkCategory.DUPLICATE_DOWNLOAD)
                        }
                    }
                }
        }

        listOf(
            File(root, "WhatsApp/Media"),
            File(root, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(root, "Telegram"),
            File(root, "Pictures/Telegram"),
            File(root, "Movies/Telegram")
        ).filter { it.exists() }.forEach { mDir ->
            mDir.walkTopDown().maxDepth(4)
                .filter { it.isFile && it.lastModified() < staleCutoffMs && !it.name.startsWith(".") }
                .take(150).forEach { media ->
                    results += StorageJunkItem(media.absolutePath, "${mDir.name}/${media.name}", media.length(), StorageJunkCategory.STALE_MESSENGER_MEDIA)
                }
        }
        results.distinctBy { it.path }
    }

    suspend fun deleteJunkItems(items: List<StorageJunkItem>): Pair<Int, Long> = withContext(Dispatchers.IO) {
        if (!hasAllFilesPermission()) return@withContext 0 to 0L
        var deletedCount = 0
        var freedBytes = 0L
        items.forEach { item ->
            val file = File(item.path)
            val size = if (file.isFile) file.length() else 0L
            if (file.exists() && file.delete()) { deletedCount++; freedBytes += size }
        }
        deletedCount to freedBytes
    }

    private fun sha256(file: File): String = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var read: Int
            while (input.read(buf).also { read = it } != -1) md.update(buf, 0, read)
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault(file.absolutePath)
}
