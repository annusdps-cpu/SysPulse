package com.syspulse.monitor.core

import android.os.SystemClock
import java.io.File

/**
 * Best-effort CPU cluster detector.
 *
 * Resolution order:
 * 1. cpufreq policy directories (`related_cpus` / `affected_cpus`) — authoritative membership.
 * 2. `cpu_capacity` when readable — authoritative performance ranking.
 * 3. `cpuinfo_max_freq` grouping — inferred fallback on older/vendor kernels.
 *
 * Real core names come from `/proc/cpuinfo` "CPU part" (MIDR) values when the vendor
 * exposes them. Everything is read defensively: unreadable nodes never throw.
 */
object CoreTopologyDetector {
    private const val CACHE_TTL_MS = 60_000L

    @Volatile private var cached: CoreTopology? = null
    @Volatile private var cachedAtMs = 0L

    private data class Policy(
        val related: List<Int>,
        val maxMhz: Int,
        val capacity: Int,
        val name: String
    )

    fun detect(): CoreTopology {
        val now = SystemClock.elapsedRealtime()
        cached?.let { if (now - cachedAtMs < CACHE_TTL_MS) return it }
        val result = runCatching { detectUncached() }.getOrElse {
            CoreTopology(emptyList(), "unavailable")
        }
        cached = result
        cachedAtMs = now
        return result
    }

    fun invalidate() {
        cached = null
        cachedAtMs = 0L
    }

    private fun detectUncached(): CoreTopology {
        val policyDirs = runCatching {
            File("/sys/devices/system/cpu/cpufreq").listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("policy") }
                ?.sortedBy { it.name.removePrefix("policy").toIntOrNull() ?: 0 }
        }.getOrNull().orEmpty()

        val cpuInfoText = runCatching { File("/proc/cpuinfo").readText() }.getOrNull()

        val policies = policyDirs.mapNotNull { dir ->
            val related = readIntList(File(dir, "related_cpus"))
                .ifEmpty { readIntList(File(dir, "affected_cpus")) }
                .distinct()
                .sorted()
            if (related.isEmpty()) return@mapNotNull null
            val maxMhz = readKhzAsMhz(File(dir, "cpuinfo_max_freq"))
                .takeIf { it > 0 }
                ?: related.maxOfOrNull { cpuMaxMhz(it) }
                ?: 0
            val capacity = related.maxOfOrNull { readInt(File("/sys/devices/system/cpu/cpu$it/cpu_capacity")) } ?: 0
            Policy(related, maxMhz, capacity, dir.name)
        }

        if (policies.isEmpty()) return detectFromMaxFreq(cpuInfoText)

        val merged = policies.distinctBy { it.related }
        val ranked = if (merged.all { it.capacity > 0 }) {
            merged.sortedByDescending { it.capacity }
        } else {
            merged.sortedByDescending { it.maxMhz }
        }
        val source = if (ranked.all { it.capacity > 0 }) {
            "sysfs related_cpus + cpu_capacity"
        } else {
            "sysfs related_cpus + cpuinfo_max_freq (inferred)"
        }
        val clusters = ranked.mapIndexed { index, policy ->
            CoreCluster(
                id = policy.name,
                defaultLabel = labelFor(index, ranked.size),
                maxMhz = policy.maxMhz,
                coreIndices = policy.related,
                realName = realNameFor(policy.related, cpuInfoText)
            )
        }
        return CoreTopology(clusters, source)
    }

    private fun detectFromMaxFreq(cpuInfoText: String?): CoreTopology {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val groups = (0 until coreCount)
            .groupBy { cpuMaxMhz(it) }
            .toList()
            .sortedByDescending { it.first }
        if (groups.isEmpty()) return CoreTopology(emptyList(), "unavailable")
        val clusters = groups.mapIndexed { index, (maxMhz, cores) ->
            CoreCluster(
                id = "cluster$index",
                defaultLabel = labelFor(index, groups.size),
                maxMhz = maxMhz,
                coreIndices = cores,
                realName = realNameFor(cores, cpuInfoText)
            )
        }
        return CoreTopology(clusters, "cpuinfo_max_freq grouping (inferred)")
    }

    private fun labelFor(index: Int, count: Int): String = when {
        count <= 1 -> "CPU"
        count == 2 -> if (index == 0) "Performance" else "Efficiency"
        index == 0 -> "Performance"
        index == count - 1 -> "Efficiency"
        else -> "Balanced"
    }

    private fun realNameFor(cores: List<Int>, cpuInfoText: String?): String? {
        if (cpuInfoText.isNullOrBlank()) return null
        val names = cores.map { cpuPart(cpuInfoText, it)?.let(::partName) ?: return null }
        val distinct = names.distinct()
        return distinct.joinToString(" + ").takeIf { it.isNotBlank() }
    }

    private fun cpuPart(cpuInfoText: String, cpu: Int): Int? {
        val block = cpuInfoText.split(Regex("\\n\\s*\\n"))
            .firstOrNull { Regex("processor\\s*:\\s*$cpu\\b").containsMatchIn(it) }
            ?: return null
        val match = Regex("CPU part\\s*:\\s*(0x[0-9a-fA-F]+)").find(block) ?: return null
        return match.groupValues[1].removePrefix("0x").toIntOrNull(16)
    }

    private fun partName(part: Int): String? = when (part) {
        0xD03 -> "Cortex-A53"
        0xD04 -> "Cortex-A35"
        0xD05 -> "Cortex-A55"
        0xD07 -> "Cortex-A57"
        0xD08 -> "Cortex-A72"
        0xD09 -> "Cortex-A73"
        0xD0A -> "Cortex-A75"
        0xD0B -> "Cortex-A76"
        0xD0D -> "Cortex-A77"
        0xD41 -> "Cortex-A78"
        0xD44 -> "Cortex-X1"
        0xD46 -> "Cortex-A510"
        0xD47 -> "Cortex-A710"
        0xD48 -> "Cortex-X2"
        0xD4D -> "Cortex-X3"
        0xD4E -> "Cortex-X4"
        0xD80 -> "Cortex-A520"
        0xD81 -> "Cortex-A720"
        0xD82 -> "Cortex-X925"
        else -> null
    }

    private fun cpuMaxMhz(cpu: Int): Int {
        val fromCpuNode = readKhzAsMhz(File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq"))
        if (fromCpuNode > 0) return fromCpuNode
        return readInt(File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_max_freq")) / 1000
    }

    private fun readKhzAsMhz(file: File): Int = readInt(file).takeIf { it > 0 }?.div(1000) ?: 0

    private fun readInt(file: File): Int = runCatching { file.readText().trim().toInt() }.getOrDefault(0)

    private fun readIntList(file: File): List<Int> = runCatching {
        file.readText().trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
    }.getOrDefault(emptyList())
}
