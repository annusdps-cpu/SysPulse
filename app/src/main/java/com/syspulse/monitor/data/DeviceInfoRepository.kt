package com.syspulse.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaDrm
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.opengl.GLES20
import android.os.*
import android.view.Display
import android.view.WindowManager
import com.syspulse.monitor.core.CoreTopologyDetector
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.ShizukuShellExecutor
import com.syspulse.monitor.core.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.microedition.khronos.egl.*

data class DeviceSpecSection(val id: String, val title: String, val rows: List<Pair<String, String>>)

class DeviceInfoRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor
) {
    suspend fun loadSpecs(mode: ExecutionMode, clusterLabels: Map<String, String> = emptyMap()): List<DeviceSpecSection> = withContext(Dispatchers.IO) {
        val accelerators = acceleratorUsage()
        listOf(
            buildSystemOs(mode),
            buildSocCpuGpu(accelerators),
            buildCoreLayout(clusterLabels),
            buildRamStorage(),
            buildDisplay(),
            buildBatteryHardware(),
            buildCamerasCodecsWidevine(),
            buildConnectivity()
        )
    }

    private suspend fun buildSystemOs(mode: ExecutionMode): DeviceSpecSection {
        val selinux = if (mode == ExecutionMode.SHIZUKU_FULL) shizuku.exec("getenforce").stdout.ifBlank { "Unknown" } else "Restricted (Native)"
        val kernel = if (mode == ExecutionMode.SHIZUKU_FULL) shizuku.exec("uname -r").stdout.ifBlank { System.getProperty("os.version") ?: "Linux" }
        else System.getProperty("os.version") ?: "Linux"
        return DeviceSpecSection("os", "System & OS", listOf(
            "Manufacturer / Model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Brand / Device" to "${Build.BRAND} / ${Build.DEVICE}",
            "Board / Hardware" to "${Build.BOARD} / ${Build.HARDWARE}",
            "Android Version" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Security Patch" to Build.VERSION.SECURITY_PATCH,
            "Kernel" to kernel,
            "SELinux" to selinux,
            "Build ID" to Build.DISPLAY,
            "Fingerprint" to Build.FINGERPRINT
        ))
    }

    private fun buildSocCpuGpu(accelerators: Map<String, String>): DeviceSpecSection {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE
        val cores = Runtime.getRuntime().availableProcessors()
        val maxFreqs = (0 until cores).mapNotNull {
            runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000 }.getOrNull()
        }.distinct().sortedDescending().joinToString(" / ") { "${it}MHz" }.ifBlank { "N/A" }
        val gov = runCatching { File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor").readText().trim() }.getOrDefault("Restricted")
        val (gpuVendor, gpuRenderer, gpuVer) = queryGpuInfo()
        val topology = runCatching { CoreTopologyDetector.detect() }.getOrNull()
        val clusterSummary = topology?.clusters?.joinToString(" / ") {
            "${it.defaultLabel} ${if (it.maxMhz > 0) "${it.maxMhz}MHz" else "?"}"
        }.orEmpty().ifBlank { maxFreqs }

        val rows = mutableListOf(
            "SoC" to soc,
            "CPU Cores" to "$cores Cores",
            "CPU Clusters" to clusterSummary,
            "Cluster Max MHz" to maxFreqs,
            "CPU Governor" to gov,
            "ABIs" to Build.SUPPORTED_ABIS.joinToString(", "),
            "GPU Vendor" to gpuVendor,
            "GPU Renderer" to gpuRenderer,
            "OpenGL ES" to gpuVer
        )
        // Only readable accelerator nodes are surfaced (NPU hidden when unavailable).
        accelerators.forEach { (label, value) -> rows += label to value }
        return DeviceSpecSection("soc", "SoC / CPU / GPU", rows)
    }

    private fun buildCoreLayout(clusterLabels: Map<String, String>): DeviceSpecSection {
        val topology = runCatching { CoreTopologyDetector.detect() }.getOrNull()
        val rows = mutableListOf<Pair<String, String>>()
        topology?.clusters?.forEach { cluster ->
            val custom = clusterLabels[cluster.id]
            val title = when {
                !custom.isNullOrBlank() -> "$custom (renamed)"
                cluster.realName != null -> "${cluster.realName} (${cluster.defaultLabel})"
                else -> "${cluster.defaultLabel} (inferred)"
            }
            val detail = buildString {
                if (cluster.maxMhz > 0) append("${cluster.maxMhz} MHz • ")
                append("cores ${cluster.coreIndices.joinToString(", ").ifBlank { "?" }}")
            }
            rows += title to detail
        }
        if (rows.isEmpty()) rows += "Topology" to "Unavailable on this kernel"
        rows += "Detection Source" to (topology?.source ?: "unavailable")
        rows += "Naming Note" to "Labels are inferred from cpufreq policies/capacity; rename them in Settings."
        return DeviceSpecSection("core_layout", "Core Layout", rows)
    }

    private fun queryGpuInfo(): Triple<String, String, String> = runCatching {
        val egl = EGLContext.getEGL() as EGL10
        val dpy = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
        egl.eglInitialize(dpy, IntArray(2))
        val cfgs = arrayOfNulls<EGLConfig>(1)
        egl.eglChooseConfig(dpy, intArrayOf(EGL10.EGL_RENDERABLE_TYPE, 4, EGL10.EGL_SURFACE_TYPE, EGL10.EGL_PBUFFER_BIT, EGL10.EGL_NONE), cfgs, 1, IntArray(1))
        val cfg = cfgs[0] ?: return Triple("N/A", "N/A", "N/A")
        val ctx = egl.eglCreateContext(dpy, cfg, EGL10.EGL_NO_CONTEXT, intArrayOf(0x3098, 2, EGL10.EGL_NONE))
        val surf = egl.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL10.EGL_WIDTH, 1, EGL10.EGL_HEIGHT, 1, EGL10.EGL_NONE))
        egl.eglMakeCurrent(dpy, surf, surf, ctx)
        val res = Triple(GLES20.glGetString(GLES20.GL_VENDOR) ?: "N/A", GLES20.glGetString(GLES20.GL_RENDERER) ?: "N/A", GLES20.glGetString(GLES20.GL_VERSION) ?: "N/A")
        egl.eglMakeCurrent(dpy, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
        egl.eglDestroySurface(dpy, surf); egl.eglDestroyContext(dpy, ctx); egl.eglTerminate(dpy)
        res
    }.getOrDefault(Triple("N/A", "N/A", "N/A"))

    /**
     * Best-effort GPU/NPU utilisation probe via vendor sysfs. Returns only values
     * that are readable and plausibly a percentage (0..100). NPU is omitted
     * entirely when the vendor does not expose a readable load node.
     */
    suspend fun acceleratorUsage(): Map<String, String> {
        if (runCatching { shizuku.refreshStatus() }.getOrDefault(ShizukuStatus.NOT_RUNNING) != ShizukuStatus.READY) {
            return emptyMap()
        }
        val script = """
            for p in /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/kgsl/kgsl-3d0/gpubusy /sys/class/devfreq/*gpu*/load /sys/class/devfreq/*mali*/load /sys/devfreq/*gpu*/load; do
              if [ -r "${'$'}p" ]; then echo "GPU|${'$'}p|${'$'}(cat "${'$'}p" 2>/dev/null | head -n 1)"; fi
            done
            for p in /sys/class/devfreq/*npu*/load /sys/class/devfreq/*npu*/device/load /sys/devices/platform/*npu*/load /sys/class/devfreq/*npu*/*_load; do
              if [ -r "${'$'}p" ]; then echo "NPU|${'$'}p|${'$'}(cat "${'$'}p" 2>/dev/null | head -n 1)"; fi
            done
        """.trimIndent()
        val result = runCatching { shizuku.exec(script, 4000L) }.getOrNull() ?: return emptyMap()
        if (!result.isSuccess) return emptyMap()

        var gpu: String? = null
        var npu: String? = null
        result.stdout.lineSequence().forEach { line ->
            val parts = line.split('|', limit = 3)
            if (parts.size != 3) return@forEach
            val kind = parts[0].trim()
            val path = parts[1].trim()
            val raw = parts[2].trim()
            val pct = parseAcceleratorPercent(raw, path) ?: return@forEach
            when (kind) {
                "GPU" -> if (gpu == null) gpu = pct
                "NPU" -> if (npu == null) npu = pct
            }
        }
        return buildMap {
            gpu?.let { put("GPU Utilisation", it) }
            npu?.let { put("NPU Utilisation", it) }
        }
    }

    private fun parseAcceleratorPercent(raw: String, path: String): String? {
        if (raw.isBlank()) return null
        // kgsl "gpubusy" reports "<busy> <total>" counters instead of a percentage.
        val tokens = raw.trim().split(Regex("\\s+"))
        if (tokens.size >= 2 && path.contains("gpubusy")) {
            val busy = tokens[0].toFloatOrNull() ?: return null
            val total = tokens[1].toFloatOrNull() ?: return null
            if (total <= 0f) return null
            val pct = (busy / total) * 100f
            if (pct !in 0f..100f) return null
            return String.format(Locale.US, "%.0f%%", pct)
        }
        val value = tokens.firstOrNull()?.toFloatOrNull() ?: return null
        if (value !in 0f..100f) return null
        return String.format(Locale.US, "%.0f%%", value)
    }

    private fun buildRamStorage(): DeviceSpecSection {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalGb = stat.totalBytes / (1024f * 1024f * 1024f)
        val freeGb = stat.availableBytes / (1024f * 1024f * 1024f)
        return DeviceSpecSection("ram_storage", "RAM & Storage", listOf(
            "Physical RAM" to "${mi.totalMem / (1024 * 1024)} MB (${String.format(Locale.US, "%.1f", mi.totalMem / (1024f * 1024f * 1024f))} GB)",
            "Available RAM" to "${mi.availMem / (1024 * 1024)} MB",
            "Low RAM / Mem Class" to "${am.isLowRamDevice} / ${am.memoryClass} MB",
            "Internal Total" to "${String.format(Locale.US, "%.1f", totalGb)} GB",
            "Internal Used / Free" to "${String.format(Locale.US, "%.1f", totalGb - freeGb)} GB / ${String.format(Locale.US, "%.1f", freeGb)} GB"
        ))
    }

    @Suppress("DEPRECATION")
    private fun buildDisplay(): DeviceSpecSection = runCatching {
        val dm = context.resources.displayMetrics
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        // context.display throws on non-visual contexts (Application) on Android 15+.
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                    ?.getDisplay(Display.DEFAULT_DISPLAY)
            }.getOrNull()
        } else {
            runCatching { windowManager?.defaultDisplay }.getOrNull()
        }
        val rates = runCatching {
            display?.supportedModes?.map { it.refreshRate.toInt() }?.distinct()?.sortedDescending()
                ?.joinToString(" / ") { "${it}Hz" }
        }.getOrNull().orEmpty().ifBlank { "60Hz" }
        val hdr = runCatching {
            display?.hdrCapabilities?.supportedHdrTypes?.joinToString(", ") {
                when (it) { 1 -> "Dolby Vision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "HDR-$it" }
            }
        }.getOrNull().orEmpty().ifBlank { if (display != null) "None" else "N/A" }
        val rate = runCatching { display?.refreshRate ?: 60f }.getOrDefault(60f)
        DeviceSpecSection("display", "Display", listOf(
            "Resolution" to "${dm.widthPixels} × ${dm.heightPixels} px",
            "Density" to "${dm.densityDpi} dpi (${dm.density}x)",
            "Refresh Rate" to "${String.format(Locale.US, "%.1f", rate)} Hz",
            "Supported Rates" to rates,
            "HDR" to hdr,
            "Wide Color Gamut" to "${runCatching { display?.isWideColorGamut }.getOrNull() ?: false}"
        ))
    }.getOrElse {
        val dm = context.resources.displayMetrics
        DeviceSpecSection("display", "Display", listOf(
            "Resolution" to "${dm.widthPixels} × ${dm.heightPixels} px",
            "Density" to "${dm.densityDpi} dpi (${dm.density}x)",
            "Refresh Rate" to "N/A",
            "Supported Rates" to "N/A",
            "HDR" to "N/A",
            "Wide Color Gamut" to "N/A"
        ))
    }

    private fun buildBatteryHardware(): DeviceSpecSection {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val counter = runCatching {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        }.getOrDefault(Int.MIN_VALUE)
        val counterMah = if (counter != Int.MIN_VALUE && counter > 0) counter / 1000 else -1
        val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }?.toString() ?: "N/A"
        } else "Android 14+"
        val soh = if (Build.VERSION.SDK_INT >= 35) {
            runCatching { bm.getIntProperty(10) }.getOrNull()?.takeIf { it in 1..100 }?.let { "$it%" } ?: "N/A"
        } else "Android 15+"
        return DeviceSpecSection("battery_hw", "Battery Hardware", listOf(
            "Technology" to (intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "Li-ion"),
            "Charge Counter" to if (counterMah > 0) "$counterMah mAh" else "N/A",
            "Voltage" to "${intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0} mV",
            "Cycle Count" to cycles, "State of Health" to soh
        ))
    }

    private fun buildCamerasCodecsWidevine(): DeviceSpecSection {
        val rows = mutableListOf<Pair<String, String>>()
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        runCatching {
            cm.cameraIdList.take(6).forEach { id ->
                val ch = cm.getCameraCharacteristics(id)
                val facing = when (ch.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_FRONT -> "Front"; CameraCharacteristics.LENS_FACING_BACK -> "Back"; else -> "Ext"
                }
                val res = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = res?.let { String.format(Locale.US, "%.1f MP", (it.width * it.height) / 1_000_000f) } ?: "N/A"
                val ap = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()?.let { "f/$it" } ?: ""
                rows += "Camera $id ($facing)" to "$mp $ap".trim()
            }
        }
        runCatching {
            MediaDrm(UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")).use { drm ->
                rows += "Widevine Security" to drm.getPropertyString("securityLevel")
                rows += "Widevine Version" to drm.getPropertyString("version")
            }
        }
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        val hwVideo = decoders.filter { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.isHardwareAccelerated else true }
            .flatMap { it.supportedTypes.toList() }.filter { it.startsWith("video/") }.distinct()
            .joinToString(", ") { it.removePrefix("video/") }
        rows += "HW Video Decoders" to hwVideo.ifBlank { "N/A" }
        rows += "Total Decoders" to "${decoders.size}"
        return DeviceSpecSection("media_drm", "Cameras / Codecs / Widevine", rows)
    }

    private fun buildConnectivity(): DeviceSpecSection {
        val pm = context.packageManager
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val wifiStd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            buildList {
                if (wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AC)) add("Wi-Fi 5")
                if (wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AX)) add("Wi-Fi 6")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11BE)) add("Wi-Fi 7")
            }.joinToString(", ").ifBlank { "802.11n" }
        } else "802.11ac/n"
        return DeviceSpecSection("connectivity", "Connectivity & Features", listOf(
            "Wi-Fi Standards" to wifiStd,
            "5GHz / 6GHz" to "${wm.is5GHzBandSupported} / ${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.is6GHzBandSupported else false}",
            "Bluetooth LE" to "${pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)}",
            "NFC" to "${pm.hasSystemFeature(PackageManager.FEATURE_NFC)}",
            "UWB" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${pm.hasSystemFeature("android.hardware.uwb")}" else "false"
        ))
    }
}
