package it.filmografo.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import it.filmografo.tv.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Connection test between the Shield and the NAS (server side: app/speedtest.py).
 *
 * 1. Latency and packet loss at rest: UDP packets echoed by the server, plus a few HTTP round trips.
 * 2. Download on one connection, like playback, while the UDP probe keeps going (latency/loss under load).
 * 3. Upload. 4. How fast the NAS disk reads a big film. 5. The server turns it all into a report.
 */
class SpeedTest(private val context: Context) {
    data class Progress(val step: Int, val label: String, val liveMbps: Double? = null)

    companion object {
        const val STEPS = 5
        const val DOWNLOAD_S = 8
        const val UPLOAD_S = 5.0
        const val BIN_MS = 250
        private const val PACKET = 1200
        private const val INTERVAL_MS = 20L
    }

    suspend fun run(onProgress: (Progress) -> Unit): SpeedReport = coroutineScope {
        val api = Graph.api
        val network = networkInfo()
        val start = api.speedStart(Build.MODEL ?: "Shield")
        val host = URI(Graph.prefs.serverUrl).host
        val key = start.key.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val udpPort = start.udpPort

        onProgress(Progress(1, "Misuro latenza e pacchetti persi…"))
        val udpIdle = udpPort?.let { runCatching { udpProbe(host, it, key, count = 150) }.getOrNull() }
        val pings = mutableListOf<Double>()
        var pingFailed = 0
        repeat(10) {
            val t = System.nanoTime()
            runCatching { api.speedPing() }
                .onSuccess { pings += (System.nanoTime() - t) / 1e6 }
                .onFailure { pingFailed++ }
        }

        onProgress(Progress(2, "Misuro la velocità di download…"))
        val stop = AtomicBoolean(false)
        val loaded = udpPort?.let { p -> async(Dispatchers.IO) { runCatching { udpProbe(host, p, key, 4000, stop) }.getOrNull() } }
        val bins = ArrayList<Long>()
        var t0 = 0L
        var lastReport = 0L
        try {
            api.speedDownload(start.id, DOWNLOAD_S) { n ->
                val now = System.nanoTime()
                if (t0 == 0L) t0 = now
                val i = ((now - t0) / (BIN_MS * 1_000_000L)).toInt()
                while (bins.size <= i) bins += 0L
                bins[i] = bins[i] + n
                if (now - lastReport > 300_000_000L && i >= 1) {
                    lastReport = now
                    val recent = bins.subList(maxOf(0, i - 4), i).sum()  // last full second (or less)
                    val span = minOf(i, 4) * BIN_MS / 1000.0
                    onProgress(Progress(2, "Misuro la velocità di download…", recent * 8 / span / 1e6))
                }
            }
        } finally {
            stop.set(true)
        }
        val udpLoaded = loaded?.await()

        onProgress(Progress(3, "Misuro la velocità di upload…"))
        val up = runCatching { api.speedUpload(start.id, UPLOAD_S) }.getOrNull()

        onProgress(Progress(4, "Misuro la lettura dal disco del NAS…"))
        runCatching { api.speedDisk(start.id) }

        onProgress(Progress(5, "Preparo il risultato…"))
        api.speedFinish(start.id, SpeedFinish(
            network = network, pingMs = pings, pingFailed = pingFailed, udpIdle = udpIdle, udpLoaded = udpLoaded,
            downloadBins = bins, binMs = BIN_MS, uploadBytes = up?.bytes ?: 0, uploadSeconds = up?.seconds ?: 0.0,
        ))
    }

    /**
     * Sends [count] numbered UDP packets every 20 ms (or until [stop]) and waits 1 s for the last echoes.
     * Each packet: the run's key (8 bytes), its sequence number, padding up to a typical video packet size.
     */
    private suspend fun udpProbe(host: String, port: Int, key: ByteArray, count: Int, stop: AtomicBoolean? = null): UdpRun =
        withContext(Dispatchers.IO) {
            DatagramSocket().use { sock ->
                sock.connect(InetAddress.getByName(host), port)
                sock.soTimeout = 100
                val sentAt = AtomicLongArray(count)
                var sent = 0
                val sender = launch {
                    val buf = ByteArray(PACKET)
                    key.copyInto(buf)
                    for (i in 0 until count) {
                        if (stop?.get() == true || !isActive) break
                        ByteBuffer.wrap(buf, key.size, 4).putInt(i)
                        sentAt.set(i, System.nanoTime())
                        runCatching { sock.send(DatagramPacket(buf, buf.size)) }
                        sent = i + 1
                        delay(INTERVAL_MS)
                    }
                }
                val got = BooleanArray(count)
                val rtts = ArrayList<Double>()
                var duplicates = 0
                var reordered = 0
                var maxSeq = -1
                var doneAt = 0L
                val rbuf = ByteArray(1500)
                val pkt = DatagramPacket(rbuf, rbuf.size)
                while (true) {
                    if (!sender.isActive) {
                        if (doneAt == 0L) doneAt = System.nanoTime()
                        if (System.nanoTime() - doneAt > 1_000_000_000L) break
                    }
                    try {
                        sock.receive(pkt)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    if (pkt.length < key.size + 4) continue
                    val seq = ByteBuffer.wrap(rbuf, key.size, 4).int
                    if (seq !in 0 until count) continue
                    if (got[seq]) { duplicates++; continue }
                    got[seq] = true
                    rtts += (System.nanoTime() - sentAt.get(seq)) / 1e6
                    if (seq < maxSeq) reordered++ else maxSeq = seq
                }
                UdpRun(sent = sent, received = got.count { it }, rttsMs = rtts, duplicates = duplicates, reordered = reordered)
            }
        }

    /** Cable or Wi-Fi; for Wi-Fi the signal, band and link speed (no network name: that needs location access). */
    @Suppress("DEPRECATION")
    private fun networkInfo(): NetworkInfo {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkInfo()
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return NetworkInfo()
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkInfo(type = "ethernet")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val info = runCatching {
                    context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
                }.getOrNull()
                if (info == null) NetworkInfo(type = "wifi")
                else NetworkInfo(
                    type = "wifi", rssi = info.rssi.takeIf { it in -120..0 },
                    linkMbps = info.linkSpeed.takeIf { it > 0 }, freqMhz = info.frequency.takeIf { it > 0 },
                    rxMbps = info.rxLinkSpeedMbps.takeIf { it > 0 }, txMbps = info.txLinkSpeedMbps.takeIf { it > 0 },
                )
            }
            else -> NetworkInfo(type = "other")
        }
    }
}
