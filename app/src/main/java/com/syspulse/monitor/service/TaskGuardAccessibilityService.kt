package com.syspulse.monitor.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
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
        private const val TIMEOUT_MS = 25_000L
        @Volatile private var instance: TaskGuardAccessibilityService? = null
        private val pending = AtomicReference(PendingAction.NONE)
        private val queuedAt = AtomicLong(0L)
        private val confirmingForceStop = AtomicBoolean(false)

        fun isEnabled(): Boolean = instance != null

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
            instance?.schedulePendingAttempt()
        }

        private fun clearPending() {
            confirmingForceStop.set(false)
            pending.set(PendingAction.NONE)
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        schedulePendingAttempt()
    }

    private fun schedulePendingAttempt() {
        handler.postDelayed({ processPending() }, 600L)
        handler.postDelayed({ processPending() }, 1_500L)
    }

    override fun onDestroy() {
        instance = null
        clearPending()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        processPending()
    }

    private fun processPending() {
        val action = pending.get()
        if (action == PendingAction.NONE) return

        if (SystemClock.elapsedRealtime() - queuedAt.get() > TIMEOUT_MS) {
            clearPending()
            return
        }
        val root = rootInActiveWindow ?: return
        if (root.packageName != "com.android.settings") return

        when (action) {
            PendingAction.FORCE_STOP -> {
                val target = if (confirmingForceStop.get()) {
                    firstClickable(root, listOf("OK", "Force stop", "Confirm"), listOf("android:id/button1", "com.android.settings:id/button1"))
                } else {
                    firstClickable(root, listOf("Force stop", "FORCE STOP"), listOf("com.android.settings:id/force_stop_button"))
                }
                if (target != null && target.isEnabled) {
                    target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (confirmingForceStop.get()) {
                        clearPending()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    } else {
                        confirmingForceStop.set(true)
                        queuedAt.set(SystemClock.elapsedRealtime())
                        schedulePendingAttempt()
                    }
                }
            }
            PendingAction.CLEAR_CACHE -> {
                val clear = firstClickable(root, listOf("Clear cache"), listOf("com.android.settings:id/clear_cache_button"))
                if (clear != null && clear.isEnabled) {
                    clear.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    clearPending()
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    return
                }
                firstClickable(root, listOf("Storage & cache", "Storage"), emptyList())
                    ?.takeIf { it.isEnabled }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            PendingAction.NONE -> Unit
        }
    }

    private fun firstClickable(
        root: AccessibilityNodeInfo,
        texts: List<String>,
        viewIds: List<String>
    ): AccessibilityNodeInfo? {
        for (text in texts) {
            for (node in root.findAccessibilityNodeInfosByText(text)) {
                clickableAncestor(node)?.let { return it }
            }
        }
        for (id in viewIds) {
            for (node in root.findAccessibilityNodeInfosByViewId(id)) {
                clickableAncestor(node)?.let { return it }
            }
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        while (cur != null) {
            if (cur.isClickable && cur.isEnabled) return cur
            cur = cur.parent
        }
        return null
    }

    override fun onInterrupt() {
        clearPending()
    }
}
