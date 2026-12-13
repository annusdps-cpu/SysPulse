package com.syspulse.monitor.core

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

class ShizukuShellExecutor(private val context: Context) {
    companion object {
        private const val REQUEST_CODE = 1042
        private val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api", "rikka.shizuku")
    }

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val newProcessMethod: Method? by lazy {
        runCatching {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
        }.getOrNull()
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener { refreshStatus() }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == REQUEST_CODE) refreshStatus()
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
        }
        refreshStatus()
    }

    fun release() {
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionListener)
        }
    }

    fun refreshStatus(): ShizukuStatus {
        val next = runCatching {
            val installed = isShizukuInstalled()
            val alive = Shizuku.pingBinder()
            when {
                !installed && !alive -> ShizukuStatus.NOT_INSTALLED
                !alive -> ShizukuStatus.NOT_RUNNING
                Shizuku.isPreV11() -> ShizukuStatus.NOT_RUNNING
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuStatus.PERMISSION_REQUIRED
                else -> ShizukuStatus.READY
            }
        }.getOrDefault(ShizukuStatus.NOT_RUNNING)
        _status.value = next
        return next
    }

    fun requestPermission() {
        runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                Shizuku.requestPermission(REQUEST_CODE)
            }
        }
        refreshStatus()
    }

    private fun isShizukuInstalled(): Boolean = SHIZUKU_PACKAGES.any { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    suspend fun exec(cmd: String, timeoutMs: Long = 5000L): ShellResult = withContext(Dispatchers.IO) {
        val effectiveTimeout = timeoutMs.coerceAtLeast(250L)
        if (runCatching { refreshStatus() }.getOrDefault(ShizukuStatus.NOT_RUNNING) != ShizukuStatus.READY) {
            return@withContext ShellResult(-1, "", "Shizuku not ready (${_status.value})")
        }
        withTimeoutOrNull(effectiveTimeout + 1000L) {
            var process: ShizukuRemoteProcess? = null
            try {
                val method = newProcessMethod
                    ?: return@withTimeoutOrNull ShellResult(-1, "", "Shizuku.newProcess unavailable")
                val created = method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as? ShizukuRemoteProcess
                    ?: return@withTimeoutOrNull ShellResult(-1, "", "Shizuku.newProcess returned null")
                process = created

                coroutineScope {
                    val stdoutDeferred = async(Dispatchers.IO) {
                        runCatching { created.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
                    }
                    val stderrDeferred = async(Dispatchers.IO) {
                        runCatching { created.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
                    }
                    val finished = runCatching {
                        created.waitFor(effectiveTimeout, TimeUnit.MILLISECONDS)
                    }.getOrDefault(false)
                    if (!finished) runCatching { created.destroyForcibly() }
                    val code = runCatching { if (finished) created.exitValue() else -1 }.getOrDefault(-1)
                    val stdout = stdoutDeferred.await()
                    val stderr = stderrDeferred.await()
                    ShellResult(code, stdout.trim(), stderr.trim())
                }
            } catch (t: Throwable) {
                ShellResult(-1, "", t.message ?: "Shizuku execution failure")
            } finally {
                runCatching { process?.destroy() }
            }
        } ?: ShellResult(-2, "", "Command timed out after ${effectiveTimeout}ms")
    }
}
