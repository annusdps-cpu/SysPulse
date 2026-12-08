package com.syspulse.monitor.core

object UnitFormatter {
    fun formatTemp(celsius: Float, useFahrenheit: Boolean): String {
        val value = if (useFahrenheit) (celsius * 9f / 5f) + 32f else celsius
        val unit = if (useFahrenheit) "°F" else "°C"
        return "${"%.1f".format(value)}$unit"
    }

    fun formatNetSpeed(kbps: Float, useMbps: Boolean): String {
        return if (useMbps) {
            val mbps = (kbps * 8f) / 1000f
            "${"%.2f".format(mbps)} Mbps"
        } else {
            "${"%.0f".format(kbps)} KB/s"
        }
    }
}
