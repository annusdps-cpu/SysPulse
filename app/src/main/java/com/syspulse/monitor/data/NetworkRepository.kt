package com.syspulse.monitor.data

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.syspulse.monitor.core.ExecutionMode
import com.syspulse.monitor.core.HistoryWindow
import com.syspulse.monitor.core.ShizukuShellExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class NetworkSnapshot(
    val transport: String,
    val interfaceName: String,
    val localIp: String,
    val gatewayIp: String,
    val privateDnsStatus: String,
    val dnsServers: List<String>,
    val downLinkKbps: Int,
    val upLinkKbps: Int,
    val isMetered: Boolean,
    val isVpn: Boolean,
    val activeSockets: List<OutboundConnection>
)

data class OutboundConnection(
    val protocol: String,
    val state: String,
    val localEndpoint: String,
    val remoteEndpoint: String,
    val processInfo: String
)

data class NetHistoryBucket(val timestampMs: Long, val totalMb: Float)

data class AppDataUsageEntry(
    val uid: Int,
    val packageName: String,
    val label: String,
    val wifiBytes: Long,
    val mobileBytes: Long,
    val totalBytes: Long,
    val sharePercent: Float
)

class NetworkRepository(
    private val context: Context,
    private val shizuku: ShizukuShellExecutor
) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    private val pm = context.packageManager

    suspend fun inspect(mode: ExecutionMode): NetworkSnapshot = withContext(Dispatchers.IO) {
        val net = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(net)
        val links = cm.getLinkProperties(net)

        val transport = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }

        val lanIp = links?.linkAddresses?.firstOrNull { !it.address.isLoopbackAddress && it.address is java.net.Inet4Address }
            ?.address?.hostAddress ?: links?.linkAddresses?.firstOrNull { !it.address.isLoopbackAddress }?.address?.hostAddress ?: "N/A"
        val gateway = links?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null }?.gateway?.hostAddress ?: "N/A"
        val privateDns = when {
            links == null -> "N/A"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && links.isPrivateDnsActive ->
                links.privateDnsServerName?.let { "Strict ($it)" } ?: "Automatic (DoT)"
            else -> "Off"
        }
        val dns = links?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
        val sockets = if (mode == ExecutionMode.SHIZUKU_FULL) parseSsOutput(shizuku.exec("ss -tunap | head -n 35").stdout) else emptyList()

        NetworkSnapshot(
            transport = transport,
            interfaceName = links?.interfaceName ?: "N/A",
            localIp = lanIp,
            gatewayIp = gateway,
            privateDnsStatus = privateDns,
            dnsServers = dns,
            downLinkKbps = caps?.linkDownstreamBandwidthKbps ?: 0,
            upLinkKbps = caps?.linkUpstreamBandwidthKbps ?: 0,
            isMetered = cm.isActiveNetworkMetered,
            isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            activeSockets = sockets
        )
    }

    private fun parseSsOutput(raw: String): List<OutboundConnection> = raw.lineSequence().drop(1).mapNotNull { line ->
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 6) return@mapNotNull null
        OutboundConnection(p[0], p[1], p[4], p[5], p.drop(6).joinToString(" ").ifBlank { "-" })
    }.filter { it.remoteEndpoint != "*:*" && !it.remoteEndpoint.startsWith("0.0.0.0") }.toList()

    suspend fun queryNetworkHistory(window: HistoryWindow): Pair<List<NetHistoryBucket>, List<AppDataUsageEntry>> = withContext(Dispatchers.IO) {
        val end = System.currentTimeMillis()
        val start = end - window.durationMs
        val stepMs = (window.durationMs / 12).coerceAtLeast(60_000L)

        val buckets = (0 until 12).map { idx ->
            val bStart = start + idx * stepMs
            val bEnd = (bStart + stepMs).coerceAtMost(end)
            val total = queryDeviceTotalBytes(ConnectivityManager.TYPE_WIFI, bStart, bEnd) +
                queryDeviceTotalBytes(ConnectivityManager.TYPE_MOBILE, bStart, bEnd)
            NetHistoryBucket(bEnd, total / (1024f * 1024f))
        }

        val wifiMap = querySummaryByUid(ConnectivityManager.TYPE_WIFI, start, end)
        val mobMap = querySummaryByUid(ConnectivityManager.TYPE_MOBILE, start, end)
        val uids = (wifiMap.keys + mobMap.keys).distinct()
        val grandTotal = uids.sumOf { (wifiMap[it] ?: 0L) + (mobMap[it] ?: 0L) }.coerceAtLeast(1L)

        val perApp = uids.mapNotNull { uid ->
            val w = wifiMap[uid] ?: 0L; val m = mobMap[uid] ?: 0L; val t = w + m
            if (t <= 0L) return@mapNotNull null
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid.$uid"
            val label = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }
                .getOrDefault(if (uid == 1000) "Android System" else pkg)
            AppDataUsageEntry(uid, pkg, label, w, m, t, (t.toFloat() / grandTotal.toFloat()) * 100f)
        }.sortedByDescending { it.totalBytes }.take(40)

        buckets to perApp
    }

    @Suppress("DEPRECATION")
    private fun queryDeviceTotalBytes(type: Int, start: Long, end: Long): Long = runCatching {
        nsm.querySummaryForDevice(type, null, start, end)?.let { it.rxBytes + it.txBytes } ?: 0L
    }.getOrDefault(0L)

    @Suppress("DEPRECATION")
    private fun querySummaryByUid(type: Int, start: Long, end: Long): Map<Int, Long> = runCatching {
        val map = mutableMapOf<Int, Long>()
        val stats: NetworkStats = nsm.querySummary(type, null, start, end)
        val b = NetworkStats.Bucket()
        while (stats.hasNextBucket()) {
            stats.getNextBucket(b)
            map[b.uid] = (map[b.uid] ?: 0L) + b.rxBytes + b.txBytes
        }
        stats.close()
        map
    }.getOrDefault(emptyMap())

    suspend fun pingTcpMs(host: String = "1.1.1.1", port: Int = 443): Long = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        runCatching {
            Socket().use { it.connect(InetSocketAddress(host, port), 2000) }
            (System.nanoTime() - start) / 1_000_000L
        }.getOrDefault(-1L)
    }
}
