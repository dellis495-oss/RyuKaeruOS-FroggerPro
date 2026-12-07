// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native LAN discovery, RTSP camera probe, IPP network printing, SSDP/DLNA discovery,
// and local HTTP file/page server (ports 8080-8110).
package org.froggerpro.dolphy

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

data class LanHost(
    val ip: String,
    val mac: String,
    val openPorts: List<Int>,
    val rtspBanner: String = "",
)

data class IppPrinter(
    val name: String,
    val host: String,
    val port: Int,
    val path: String = "/ipp/print",
) {
    val uri: String get() = "ipp://$host:$port$path"
}

data class DlnaRenderer(
    val location: String,
    val server: String,
    val host: String,
)

object NetToolsEngine {

    fun localIpv4(): String {
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return "127.0.0.1"
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            if (iface.isLoopback || !iface.isUp) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val a = addrs.nextElement()
                if (a is Inet4Address && !a.isLoopbackAddress) {
                    return a.hostAddress ?: continue
                }
            }
        }
        return "127.0.0.1"
    }

    fun readArpTable(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        runCatching {
            val arp = File("/proc/net/arp")
            if (arp.canRead()) {
                arp.readLines().drop(1).forEach { line ->
                    val p = line.trim().split(Regex("\\s+"))
                    if (p.size >= 4 && p[3] != "00:00:00:00:00:00") {
                        map[p[0]] = p[3]
                    }
                }
            }
        }
        if (map.isNotEmpty()) return map
        // Android 10+ denies /proc/net/arp to apps; fall back to `ip neigh show`.
        runCatching {
            val proc = ProcessBuilder("/system/bin/ip", "neigh", "show").redirectErrorStream(true).start()
            proc.outputStream.close()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            if (proc.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && proc.exitValue() == 0) {
                for (line in out.lines()) {
                    val p = line.trim().split(Regex("\\s+"))
                    val ll = p.indexOf("lladdr")
                    if (ll > 0 && ll + 1 < p.size && p.last() != "FAILED" && p.last() != "INCOMPLETE") {
                        map[p[0]] = p[ll + 1]
                    }
                }
            } else {
                proc.destroyForcibly()
            }
        }
        return map
    }

    suspend fun scanLan(
        ports: List<Int> = listOf(22, 80, 443, 554, 631, 8080, 8554),
        onProgress: (String) -> Unit,
    ): List<LanHost> = withContext(Dispatchers.IO) {
        val selfIp = localIpv4()
        val prefix = selfIp.substringBeforeLast('.', "")
        if (prefix.isEmpty() || selfIp == "127.0.0.1") {
            onProgress("No active LAN IPv4 interface.")
            return@withContext emptyList()
        }
        onProgress("Scanning $prefix.1-254 (local IP $selfIp)...")
        val arp = readArpTable()
        val results = mutableListOf<LanHost>()
        coroutineScope {
            val chunks = (1..254).chunked(32)
            for (chunk in chunks) {
                val found = chunk.map { last ->
                    async {
                        val ip = "$prefix.$last"
                        val open = mutableListOf<Int>()
                        for (port in ports) {
                            if (tcpConnect(ip, port, 160)) open += port
                        }
                        val mac = arp[ip] ?: ""
                        if (open.isNotEmpty() || mac.isNotEmpty()) {
                            val rtsp = if (554 in open) probeRtsp(ip, 554) else if (8554 in open) probeRtsp(ip, 8554) else ""
                            LanHost(ip, mac, open, rtsp)
                        } else null
                    }
                }.awaitAll().filterNotNull()
                results += found
            }
        }
        val sorted = results.sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
        onProgress("Scan complete: ${sorted.size} host(s) found on $prefix.0/24.")
        sorted
    }

    private fun tcpConnect(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun probeRtsp(ip: String, port: Int): String {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), 500)
                s.soTimeout = 500
                val req = "OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\n\r\n"
                s.getOutputStream().write(req.toByteArray(StandardCharsets.US_ASCII))
                val line = s.getInputStream().bufferedReader().readLine() ?: ""
                if (line.startsWith("RTSP/")) line else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    // Discover IPP network printers via Android NsdManager (_ipp._tcp.).
    fun discoverIppPrinters(
        context: Context,
        onFound: (IppPrinter) -> Unit,
        onStatus: (String) -> Unit,
    ): NsdManager.DiscoveryListener? {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: run {
            onStatus("NSD service unavailable.")
            return null
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                onStatus("Discovering _ipp._tcp printers...")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = info.host?.hostAddress ?: return
                        val rp = info.attributes["rp"]?.let { String(it, StandardCharsets.UTF_8) } ?: "ipp/print"
                        val path = if (rp.startsWith("/")) rp else "/$rp"
                        onFound(IppPrinter(info.serviceName, host, info.port, path))
                    }
                })
            }

            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onStatus("IPP discovery failed ($errorCode).")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        return try {
            nsd.discoverServices("_ipp._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            listener
        } catch (t: Throwable) {
            onStatus("IPP discovery error: ${t.message}")
            null
        }
    }

    fun stopNsd(context: Context, listener: NsdManager.DiscoveryListener?) {
        if (listener == null) return
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        runCatching { nsd.stopServiceDiscovery(listener) }
    }

    // Send a standard IPP 1.1 Print-Job (text/plain) to an IPP printer.
    suspend fun sendIppTextJob(printer: IppPrinter, text: String, jobName: String = "KaeruDolphy Test"): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            try {
                val out = ByteArrayOutputStream()
                val dos = DataOutputStream(out)
                dos.writeShort(0x0101) // IPP 1.1
                dos.writeShort(0x0002) // Print-Job
                dos.writeInt(1)        // request-id
                dos.writeByte(0x01)    // operation-attributes-tag
                writeIppAttr(dos, 0x47, "attributes-charset", "utf-8")
                writeIppAttr(dos, 0x48, "attributes-natural-language", "en")
                writeIppAttr(dos, 0x45, "printer-uri", printer.uri)
                writeIppAttr(dos, 0x42, "requesting-user-name", "kaeru")
                writeIppAttr(dos, 0x42, "job-name", jobName)
                writeIppAttr(dos, 0x49, "document-format", "text/plain")
                dos.writeByte(0x03)    // end-of-attributes-tag
                dos.write(text.toByteArray(StandardCharsets.UTF_8))
                dos.flush()

                val conn = URL("http://${printer.host}:${printer.port}${printer.path}").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 4000
                conn.readTimeout = 4000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/ipp")
                conn.outputStream.use { it.write(out.toByteArray()) }
                val code = conn.responseCode
                conn.disconnect()
                (code in 200..299) to "IPP HTTP $code (${printer.uri})"
            } catch (t: Throwable) {
                false to "IPP print error: ${t.message}"
            }
        }

    private fun writeIppAttr(dos: DataOutputStream, tag: Int, name: String, value: String) {
        val n = name.toByteArray(StandardCharsets.UTF_8)
        val v = value.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(tag)
        dos.writeShort(n.size)
        dos.write(n)
        dos.writeShort(v.size)
        dos.write(v)
    }

    // SSDP M-SEARCH discovery for DLNA MediaRenderers on the LAN.
    suspend fun discoverDlnaRenderers(): List<DlnaRenderer> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DlnaRenderer>()
        val msg = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)
        runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = 1800
                val group = InetAddress.getByName("239.255.255.250")
                sock.send(DatagramPacket(msg, msg.size, group, 1900))
                val buf = ByteArray(2048)
                val end = System.currentTimeMillis() + 2000
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val resp = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                        var loc = ""
                        var srv = "DLNA Renderer"
                        for (line in resp.lines()) {
                            if (line.startsWith("LOCATION:", ignoreCase = true)) loc = line.substringAfter(':').trim()
                            if (line.startsWith("SERVER:", ignoreCase = true)) srv = line.substringAfter(':').trim()
                        }
                        if (loc.isNotBlank()) {
                            found[loc] = DlnaRenderer(loc, srv, pkt.address.hostAddress ?: "")
                        }
                    } catch (_: Throwable) {
                        break
                    }
                }
            }
        }
        found.values.toList()
    }

    // Lightweight local HTTP server (ports 8080-8110) for serving HTML/text/media pages over LAN.
    private val serverRunning = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var servedHtml: String = defaultHtml("KaeruDolphy Local Page", "Local HTTP server is running.")
    @Volatile
    private var activePort: Int = 0

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val httpPool = java.util.concurrent.Executors.newFixedThreadPool(4)

    private fun escapeHtml(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }

    fun isHttpServerRunning(): Boolean = serverRunning.get()
    fun httpServerUrl(): String = if (serverRunning.get() && activePort > 0) "http://${localIpv4()}:$activePort/" else ""

    fun defaultHtml(title: String, body: String): String {
        val safeTitle = escapeHtml(title)
        val safeBody = escapeHtml(body)
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>" +
            "<title>$safeTitle</title><style>body{background:#070B0F;color:#EAEFF4;font-family:sans-serif;padding:24px}" +
            "h1{color:#3DDC84}pre{background:#0F151D;padding:12px;border-radius:8px}</style></head>" +
            "<body><h1>$safeTitle</h1><p>$safeBody</p></body></html>"
    }

    fun startHttpServer(htmlContent: String, onStatus: (String) -> Unit) {
        servedHtml = htmlContent
        if (serverRunning.get()) {
            mainHandler.post { onStatus("Updated page on ${httpServerUrl()}") }
            return
        }
        Thread {
            var bound: ServerSocket? = null
            for (port in 8080..8110) {
                try {
                    bound = ServerSocket(port)
                    activePort = port
                    break
                } catch (_: Throwable) {
                }
            }
            if (bound == null) {
                mainHandler.post { onStatus("Could not bind ports 8080-8110.") }
                return@Thread
            }
            serverSocket = bound
            serverRunning.set(true)
            val url = httpServerUrl()
            mainHandler.post { onStatus("Serving on $url") }
            while (serverRunning.get()) {
                try {
                    val client = bound.accept()
                    httpPool.execute {
                        runCatching {
                            client.use { s ->
                                s.soTimeout = 3000
                                s.getInputStream().bufferedReader().readLine()
                                val bytes = servedHtml.toByteArray(StandardCharsets.UTF_8)
                                val hdr = "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: text/html; charset=utf-8\r\n" +
                                    "Content-Length: ${bytes.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                                s.getOutputStream().write(hdr.toByteArray(StandardCharsets.US_ASCII))
                                s.getOutputStream().write(bytes)
                                s.getOutputStream().flush()
                            }
                        }
                    }
                } catch (_: Throwable) {
                    if (!serverRunning.get()) break
                }
            }
        }.start()
    }

    fun stopHttpServer() {
        serverRunning.set(false)
        activePort = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}
