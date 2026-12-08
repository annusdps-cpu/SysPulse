package com.syspulse.monitor.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicReference

class TaskGuardAccessibilityService : AccessibilityService() {

    enum class PendingAction { NONE, FORCE_STOP, CLEAR_CACHE }

    companion object {
        @Volatile private var instance: TaskGuardAccessibilityService? = null
        private val pending = AtomicReference(PendingAction.NONE)

        fun isEnabled(): Boolean = instance != null
        fun queueAction(action: PendingAction) = pending.set(action)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val action = pending.get()
        if (action == PendingAction.NONE) return
        val root = rootInActiveWindow ?: return

        when (action) {
            PendingAction.FORCE_STOP -> {
                val forceStopBtn = findClickableByText(root, listOf("Force stop", "Force Stop"))
                if (forceStopBtn != null && forceStopBtn.isEnabled) {
                    forceStopBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return
                }
                val okBtn = findClickableByText(root, listOf("OK", "Force stop"))
                if (okBtn != null && root.packageName == "com.android.settings") {
                    okBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    pending.set(PendingAction.NONE)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
            PendingAction.CLEAR_CACHE -> {
                val clearCacheBtn = findClickableByText(root, listOf("Clear cache"))
                if (clearCacheBtn != null && clearCacheBtn.isEnabled) {
                    clearCacheBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    pending.set(PendingAction.NONE)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    return
                }
                findClickableByText(root, listOf("Storage & cache", "Storage"))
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
                    if (cur.isClickable) return cur
                    cur = cur.parent
                }
            }
        }
        return null
    }

    override fun onInterrupt() = Unit
}
