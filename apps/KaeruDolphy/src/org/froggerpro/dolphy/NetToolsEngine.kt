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
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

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
    val st: String = "",
)

enum class LanPortProfile(val label: String, val ports: List<Int>) {
    QUICK_7("Quick 7", listOf(22, 80, 443, 554, 631, 8080, 8554)),
    WEB("Web", listOf(80, 443, 3000, 5000, 8000, 8080, 8443, 8888)),
    INFRA("Infra/SSH/SMB", listOf(22, 23, 53, 139, 445, 631, 3389, 5900)),
    IOT_CAMERAS("IoT/Cameras", listOf(80, 443, 554, 1883, 5000, 8000, 8080, 8554, 8883, 37777)),
}

enum class SsdpTarget(val label: String, val searchTarget: String) {
    ALL("ssdp:all", "ssdp:all"),
    ROOT_DEVICE("upnp:rootdevice", "upnp:rootdevice"),
    MEDIA_RENDERER("MediaRenderer", "urn:schemas-upnp-org:device:MediaRenderer:1"),
    MEDIA_SERVER("MediaServer", "urn:schemas-upnp-org:device:MediaServer:1"),
    DIAL("DIAL", "urn:dial-multiscreen-org:service:dial:1"),
}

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
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty() || port !in 1..65535 || cleanIp.any { it.isWhitespace() || it == '/' || it == '\r' || it == '\n' }) {
            return ""
        }
        val authority = if (':' in cleanIp && !cleanIp.startsWith('[')) "[$cleanIp]" else cleanIp
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(cleanIp, port), 500)
                s.soTimeout = 500
                val req = "OPTIONS rtsp://$authority:$port/ RTSP/1.0\r\nCSeq: 1\r\n\r\n"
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

                val code = lanHttpPost(printer.host, printer.port, printer.path, "application/ipp", out.toByteArray())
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

    // SSDP M-SEARCH discovery on the LAN for a selectable Search Target (ST).
    suspend fun discoverDlnaRenderers(
        searchTarget: String = SsdpTarget.MEDIA_RENDERER.searchTarget,
    ): List<DlnaRenderer> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DlnaRenderer>()
        val cleanSt = searchTarget.trim().replace("\r", "").replace("\n", "")
            .ifEmpty { SsdpTarget.MEDIA_RENDERER.searchTarget }
        val msg = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: $cleanSt\r\n\r\n"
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
                        var srv = "UPnP / SSDP Device"
                        var st = ""
                        for (line in resp.lines()) {
                            if (line.startsWith("LOCATION:", ignoreCase = true)) loc = line.substringAfter(':').trim()
                            if (line.startsWith("SERVER:", ignoreCase = true)) srv = line.substringAfter(':').trim()
                            if (line.startsWith("ST:", ignoreCase = true)) st = line.substringAfter(':').trim()
                        }
                        if (loc.isNotBlank()) {
                            found[loc] = DlnaRenderer(loc, srv, pkt.address.hostAddress ?: "", st)
                        }
                    } catch (_: Throwable) {
                        break
                    }
                }
            }
        }
        found.values.toList()
    }

    // Bound both active clients and connection lifetime. Excess clients are closed immediately.
    private const val MAX_HTTP_HEADERS_BYTES = 8192
    private const val MAX_HTTP_PAGE_BYTES = 256 * 1024
    private val httpLock = Any()
    private var httpSession: HttpSession? = null
    private val httpPool = ThreadPoolExecutor(4, 4, 0L, TimeUnit.SECONDS, SynchronousQueue())
    private val httpDeadlines = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private class HttpSession(@Volatile var page: ByteArray) {
        // Listener and clients are guarded by httpLock.
        var listener: ServerSocket? = null
        val clients = mutableSetOf<Socket>()
    }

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

    fun isHttpServerRunning(): Boolean = synchronized(httpLock) {
        httpSession?.listener != null
    }

    fun httpServerUrl(): String = synchronized(httpLock) {
        val listener = httpSession?.listener ?: return@synchronized ""
        "http://" + listener.inetAddress.hostAddress + ":" + listener.localPort + "/"
    }

    fun defaultHtml(title: String, body: String): String {
        val safeTitle = escapeHtml(title)
        val safeBody = escapeHtml(body)
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>" +
            "<title>$safeTitle</title><style>body{background:#050507;color:#F0F3F1;font-family:sans-serif;padding:24px}" +
            "h1{color:#16B870}pre{background:#16161C;padding:12px;border-radius:8px}</style></head>" +
            "<body><h1>$safeTitle</h1><p>$safeBody</p></body></html>"
    }

    fun startHttpServer(htmlContent: String, onStatus: (String) -> Unit) {
        val page = htmlContent.toByteArray(StandardCharsets.UTF_8)
        if (page.size > MAX_HTTP_PAGE_BYTES) {
            mainHandler.post { onStatus("The local page must be 256 KiB or smaller.") }
            return
        }
        val session = synchronized(httpLock) {
            httpSession?.let {
                it.page = page
                val url = httpServerUrl()
                if (url.isNotEmpty()) mainHandler.post { onStatus("Updated page on $url") }
                return
            }
            HttpSession(page).also { httpSession = it }
        }
        Thread({
            val listener = bindHttpListener()
            if (listener == null) {
                closeHttpSession(session)
                mainHandler.post { onStatus("Could not start the local HTTP server.") }
                return@Thread
            }
            synchronized(httpLock) {
                if (httpSession !== session) {
                    listener.close()
                    return@Thread
                }
                session.listener = listener
            }
            val url = "http://" + listener.inetAddress.hostAddress + ":" + listener.localPort + "/"
            mainHandler.post {
                if (synchronized(httpLock) { httpSession === session }) onStatus("Serving on $url")
            }
            try {
                while (!listener.isClosed) serveHttpClient(session, listener.accept())
            } catch (_: IOException) {
                // Closing the listener interrupts accept().
            } finally {
                closeHttpSession(session)
            }
        }, "KaeruDolphy HTTP listener").start()
    }

    private fun bindHttpListener(): ServerSocket? {
        val address = try {
            InetAddress.getByName(localIpv4())
        } catch (_: IOException) {
            return null
        }
        for (port in 8080..8110) {
            var candidate: ServerSocket? = null
            try {
                candidate = ServerSocket()
                candidate.bind(InetSocketAddress(address, port), 8)
                return candidate
            } catch (_: IOException) {
                runCatching { candidate?.close() }
            }
        }
        return null
    }

    private fun serveHttpClient(session: HttpSession, client: Socket) {
        synchronized(httpLock) {
            if (httpSession !== session) {
                runCatching { client.close() }
                return
            }
            session.clients.add(client)
        }
        try {
            httpPool.execute {
                val deadline = httpDeadlines.schedule({ runCatching { client.close() } }, 5, TimeUnit.SECONDS)
                try {
                    client.use { socket ->
                        socket.soTimeout = 3000
                        val method = readHttpMethod(socket) ?: return@use
                        val page = session.page
                        val header = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: " + page.size + "\r\n" +
                            "Cache-Control: no-store\r\n" +
                            "X-Content-Type-Options: nosniff\r\n" +
                            "Connection: close\r\n\r\n"
                        val output = socket.getOutputStream()
                        output.write(header.toByteArray(StandardCharsets.US_ASCII))
                        if (method == "GET") output.write(page)
                        output.flush()
                    }
                } catch (_: IOException) {
                    // A peer may disconnect or reach its deadline.
                } finally {
                    deadline.cancel(false)
                    synchronized(httpLock) { session.clients.remove(client) }
                }
            }
        } catch (_: RejectedExecutionException) {
            synchronized(httpLock) { session.clients.remove(client) }
            runCatching { client.close() }
        }
    }

    private fun readHttpMethod(socket: Socket): String? {
        val source = socket.getInputStream().buffered()
        val headers = ByteArrayOutputStream()
        var tail = 0
        repeat(MAX_HTTP_HEADERS_BYTES) {
            val byte = source.read()
            if (byte == -1) return null
            headers.write(byte)
            tail = (tail shl 8) or byte
            if (tail == 0x0d0a0d0a || (tail and 0xffff) == 0x0a0a) {
                val requestLine = headers.toString("US-ASCII").substringBefore('\n').trimEnd('\r')
                val parts = requestLine.split(' ', limit = 3)
                if (parts.size != 3 || !parts[1].startsWith('/')) return null
                if (parts[2] != "HTTP/1.1" && parts[2] != "HTTP/1.0") return null
                return parts[0].takeIf { it == "GET" || it == "HEAD" }
            }
        }
        return null
    }

    private fun closeHttpSession(expected: HttpSession? = null) {
        synchronized(httpLock) {
            val session = httpSession ?: return
            if (expected != null && session !== expected) return
            httpSession = null
            runCatching { session.listener?.close() }
            session.clients.forEach { runCatching { it.close() } }
            session.clients.clear()
        }
    }

    fun stopHttpServer() = closeHttpSession()
    /** True for loopback, link-local and private (RFC 1918 / ULA) addresses. */
    fun isLanAddress(a: java.net.InetAddress): Boolean =
        a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress ||
            (a is java.net.Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC)

    /**
     * Plain-HTTP POST over a raw socket, refused unless [host] resolves to a LAN address.
     * The app's network security config forbids cleartext in Android's HTTP stack, so
     * this is the only path that can send unencrypted HTTP, and it never leaves the LAN.
     * Returns the response status code.
     */
    fun lanHttpPost(host: String, port: Int, path: String, contentType: String, body: ByteArray): Int {
        val addr = java.net.InetAddress.getByName(host)
        require(isLanAddress(addr)) { "refusing plain HTTP to non-LAN host $host" }
        require(port in 1..65535) { "bad port $port" }
        val safePath = path.ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        require(safePath.none { it == '\r' || it == '\n' || it == ' ' }) { "bad path" }
        java.net.Socket().use { sock ->
            sock.connect(java.net.InetSocketAddress(addr, port), 4000)
            sock.soTimeout = 4000
            val hostHdr = if (addr is java.net.Inet6Address) "[${addr.hostAddress}]:$port" else "${addr.hostAddress}:$port"
            val head = "POST $safePath HTTP/1.1\r\nHost: $hostHdr\r\nContent-Type: $contentType\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            val os = sock.getOutputStream()
            os.write(head.toByteArray(StandardCharsets.US_ASCII))
            os.write(body)
            os.flush()
            val status = java.io.BufferedReader(java.io.InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine() ?: throw java.io.IOException("no HTTP response")
            return status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("bad status line")
        }
    }
}
