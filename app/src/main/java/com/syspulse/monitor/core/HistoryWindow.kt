package com.syspulse.monitor.core

enum class HistoryWindow(val label: String, val durationMs: Long) {
    H6("6h", 6 * 3_600_000L),
    H12("12h", 12 * 3_600_000L),
    D1("1d", 24 * 3_600_000L),
    D3("3d", 3 * 24 * 3_600_000L),
    W1("1w", 7 * 24 * 3_600_000L)
}
