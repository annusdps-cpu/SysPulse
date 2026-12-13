package com.syspulse.monitor.core

import java.util.Locale

object UnitFormatter {
    fun formatTemp(celsius: Float, useFahrenheit: Boolean): String {
        val value = if (useFahrenheit) (celsius * 9f / 5f) + 32f else celsius
        val unit = if (useFahrenheit) "°F" else "°C"
        return String.format(Locale.US, "%.1f", value) + unit
    }

    /**
     * [kibPerSec] is kilobytes per second (KiB/s), as reported by TrafficStats.
     * Mbps = KiB × 1024 bytes × 8 bits / 1,000,000.
     */
    fun formatNetSpeed(kibPerSec: Float, useMbps: Boolean): String {
        return if (useMbps) {
            val mbps = kibPerSec * 1024f * 8f / 1_000_000f
            String.format(Locale.US, "%.2f Mbps", mbps)
        } else {
            String.format(Locale.US, "%.0f KB/s", kibPerSec)
        }
    }
}
