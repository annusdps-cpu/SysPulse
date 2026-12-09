package com.syspulse.monitor.core

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.syspulse.monitor.service.TaskGuardAccessibilityService

enum class HubPermissionId {
    SHIZUKU, ACCESSIBILITY, USAGE_ACCESS, DISPLAY_OVER_APPS, ALL_FILES_ACCESS, LOCAL_NETWORK, NOTIFICATIONS
}

data class HubPermissionState(
    val id: HubPermissionId,
    val title: String,
    val subtitle: String,
    val isGranted: Boolean
)

object PermissionsHubInspector {
    fun inspectAll(context: Context, shizukuStatus: ShizukuStatus): List<HubPermissionState> = listOf(
        HubPermissionState(
            HubPermissionId.SHIZUKU,
            "Shizuku Authorization",
            "Full shell via Shizuku.newProcess (${shizukuStatus.label()})",
            shizukuStatus == ShizukuStatus.READY
        ),
        HubPermissionState(
            HubPermissionId.ACCESSIBILITY,
            "Accessibility Service",
            "Native Force Stop & Clear Cache automation",
            isAccessibilityEnabled(context)
        ),
        HubPermissionState(
            HubPermissionId.USAGE_ACCESS,
            "Usage Access",
            "App battery, cache & NetworkStatsManager history",
            hasUsageStats(context)
        ),
        HubPermissionState(
            HubPermissionId.DISPLAY_OVER_APPS,
            "Display Over Apps",
            "Draggable Floating Mini-HUD overlay",
            Settings.canDrawOverlays(context)
        ),
        HubPermissionState(
            HubPermissionId.ALL_FILES_ACCESS,
            "All Files Access",
            "Junk, APK, duplicate & stale media scanner",
            hasAllFilesAccess(context)
        ),
        HubPermissionState(
            HubPermissionId.LOCAL_NETWORK,
            "Local Network",
            if (Build.VERSION.SDK_INT >= 37) "Android 17 LAN inspection" else "Granted (Android < 17)",
            hasLocalNetwork(context)
        ),
        HubPermissionState(
            HubPermissionId.NOTIFICATIONS,
            "Notifications",
            "Foreground Floating Mini-HUD & boost alerts",
            hasNotifications(context)
        )
    )

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, TaskGuardAccessibilityService::class.java).flattenToString()
        val enabled = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val listed = enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        return listed || TaskGuardAccessibilityService.isEnabled()
    }

    fun hasUsageStats(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasAllFilesAccess(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun hasLocalNetwork(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 37) {
        ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED
    } else true

    fun hasNotifications(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        return nm.areNotificationsEnabled() && runtimeGranted
    }

    fun dataSourceDescription(id: HubPermissionId): String = when (id) {
        HubPermissionId.SHIZUKU -> "Source: Shizuku binder (pingBinder + checkSelfPermission). Shell commands execute through Shizuku.newProcess as the shell user."
        HubPermissionId.ACCESSIBILITY -> "Source: Settings.Secure ENABLED_ACCESSIBILITY_SERVICES. Used only to automate buttons on the system App Info screen."
        HubPermissionId.USAGE_ACCESS -> "Source: AppOpsManager OPSTR_GET_USAGE_STATS. Grants access to UsageStatsManager and StorageStatsManager cache data."
        HubPermissionId.DISPLAY_OVER_APPS -> "Source: Settings.canDrawOverlays(). Required to add the floating Mini-HUD window."
        HubPermissionId.ALL_FILES_ACCESS -> "Source: Environment.isExternalStorageManager(). Required for junk, APK and duplicate media scanning."
        HubPermissionId.LOCAL_NETWORK -> "Source: runtime ACCESS_LOCAL_NETWORK permission (Android 17+). Used for LAN interface inspection."
        HubPermissionId.NOTIFICATIONS -> "Source: NotificationManager.areNotificationsEnabled() plus POST_NOTIFICATIONS runtime grant. Used by the foreground HUD notification."
    }
}

private fun ShizukuStatus.label(): String = when (this) {
    ShizukuStatus.NOT_INSTALLED -> "not installed"
    ShizukuStatus.NOT_RUNNING -> "not running"
    ShizukuStatus.PERMISSION_REQUIRED -> "permission required"
    ShizukuStatus.READY -> "ready"
}
