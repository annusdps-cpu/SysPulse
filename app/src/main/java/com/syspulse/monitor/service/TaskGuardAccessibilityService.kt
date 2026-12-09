package com.syspulse.monitor.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class TaskGuardAccessibilityService : AccessibilityService() {

    enum class PendingAction { NONE, FORCE_STOP, CLEAR_CACHE }

    companion object {
        private const val TIMEOUT_MS = 20_000L
        @Volatile private var instance: TaskGuardAccessibilityService? = null
        private val pending = AtomicReference(PendingAction.NONE)
        private val queuedAt = AtomicLong(0L)
        private val confirmingForceStop = AtomicBoolean(false)

        fun isEnabled(): Boolean = instance != null

        /** Checks the real system setting, not just our in-process instance. */
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, TaskGuardAccessibilityService::class.java).flattenToString()
            val enabled = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) } || isEnabled()
        }

        fun queueAction(action: PendingAction) {
            queuedAt.set(SystemClock.elapsedRealtime())
            confirmingForceStop.set(false)
            pending.set(action)
        }

        private fun clearPending() {
            confirmingForceStop.set(false)
            pending.set(PendingAction.NONE)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        clearPending()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val action = pending.get()
        if (action == PendingAction.NONE) return

        // Expire stale actions so we never click on unrelated screens later.
        if (SystemClock.elapsedRealtime() - queuedAt.get() > TIMEOUT_MS) {
            clearPending()
            return
        }
        val root = rootInActiveWindow ?: return
        // The queued actions only ever target App Info screens.
        if (root.packageName != "com.android.settings") return

        when (action) {
            PendingAction.FORCE_STOP -> {
                if (confirmingForceStop.get()) {
                    val ok = findClickableByText(root, listOf("OK", "Force stop"))
                    if (ok != null && ok.isEnabled) {
                        ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        clearPending()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                } else {
                    val forceStopBtn = findClickableByText(root, listOf("Force stop"))
                    if (forceStopBtn != null && forceStopBtn.isEnabled) {
                        forceStopBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        confirmingForceStop.set(true)
                    }
                }
            }
            PendingAction.CLEAR_CACHE -> {
                val clearCacheBtn = findClickableByText(root, listOf("Clear cache"))
                if (clearCacheBtn != null && clearCacheBtn.isEnabled) {
                    clearCacheBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    clearPending()
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    return
                }
                findClickableByText(root, listOf("Storage & cache", "Storage"))
                    ?.takeIf { it.isEnabled }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            PendingAction.NONE -> Unit
        }
    }

    private fun findClickableByText(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        for (label in labels) {
            for (node in root.findAccessibilityNodeInfosByText(label)) {
                var cur: AccessibilityNodeInfo? = node
                while (cur != null) {
                    if (cur.isClickable && cur.isEnabled) return cur
                    cur = cur.parent
                }
            }
        }
        return null
    }

    override fun onInterrupt() {
        clearPending()
    }
}
