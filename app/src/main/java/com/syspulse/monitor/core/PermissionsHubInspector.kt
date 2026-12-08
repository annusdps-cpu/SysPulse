package com.syspulse.monitor.core

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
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
        HubPermissionState(HubPermissionId.SHIZUKU, "Shizuku Authorization", "Full shell via Shizuku.newProcess ($shizukuStatus)", shizukuStatus == ShizukuStatus.READY),
        HubPermissionState(HubPermissionId.ACCESSIBILITY, "Accessibility Service", "Native Force Stop & Clear Cache automation", TaskGuardAccessibilityService.isEnabled()),
        HubPermissionState(HubPermissionId.USAGE_ACCESS, "Usage Access", "App battery, cache & NetworkStatsManager history", hasUsageStats(context)),
        HubPermissionState(HubPermissionId.DISPLAY_OVER_APPS, "Display Over Apps", "Draggable Floating Mini-HUD overlay", Settings.canDrawOverlays(context)),
        HubPermissionState(HubPermissionId.ALL_FILES_ACCESS, "All Files Access", "Junk, APK, duplicate & stale media scanner", hasAllFilesAccess(context)),
        HubPermissionState(HubPermissionId.LOCAL_NETWORK, "Local Network", if (Build.VERSION.SDK_INT >= 37) "Android 17 LAN inspection" else "Granted (Android < 17)", hasLocalNetwork(context)),
        HubPermissionState(HubPermissionId.NOTIFICATIONS, "Notifications", "Foreground Floating Mini-HUD & boost alerts", hasNotifications(context))
    )

    private fun hasUsageStats(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun hasAllFilesAccess(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasLocalNetwork(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 37) {
        ContextCompat.checkSelfPermission(context, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED
    } else true

    private fun hasNotifications(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        return nm.areNotificationsEnabled() && runtimeGranted
    }
}
