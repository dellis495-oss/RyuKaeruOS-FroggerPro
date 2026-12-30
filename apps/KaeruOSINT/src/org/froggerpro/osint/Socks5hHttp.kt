// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// True RFC 1928 SOCKS5h (ATYP=0x03 domain name) HTTP/1.1 client over Tor (127.0.0.1:9050).
// Never calls local DNS (InetAddress.getByName) so hostnames never leak outside Tor.
package org.froggerpro.osint

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal data class SimpleHttpResponse(
    val code: Int,
    val message: String,
    val headers: List<Pair<String, String>>,
    val body: String,
    val cipherSuite: String? = null,
    val serverCerts: List<X509Certificate> = emptyList(),
) {
    fun header(name: String): String? =
        headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

internal object Socks5hHttp {
    private const val SOCKS_VERSION = 0x05
    private const val AUTH_NONE = 0x00
    private const val CMD_CONNECT = 0x01
    private const val ATYP_IPV4 = 0x01
    private const val ATYP_DOMAIN = 0x03
    private const val ATYP_IPV6 = 0x04

    fun request(
        urlStr: String,
        method: String = "GET",
        extraHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10000,
        maxBodyBytes: Int = 256 * 1024,
        followRedirects: Boolean = false,
        proxyHost: String = OsintEngine.TOR_HOST,
        proxyPort: Int = OsintEngine.TOR_SOCKS_PORT,
    ): SimpleHttpResponse {
        var current = urlStr
        var headersToSend = extraHeaders
        var hops = 0
        while (true) {
            val resp = singleRequest(current, method, headersToSend, timeoutMs, maxBodyBytes, proxyHost, proxyPort)
            val loc = resp.header("Location")
            if (followRedirects && resp.code in 300..399 && !loc.isNullOrBlank() && hops < 6) {
                val curUrl = URL(current)
                val nextUrl = URL(curUrl, loc)
                val proto = nextUrl.protocol.lowercase(Locale.US)
                if (proto != "http" && proto != "https") throw SecurityException("Blocked redirect scheme: $proto")
                val sameOrigin = curUrl.protocol.equals(nextUrl.protocol, ignoreCase = true) &&
                    curUrl.host.equals(nextUrl.host, ignoreCase = true) &&
                    (if (curUrl.port != -1) curUrl.port else curUrl.defaultPort) ==
                    (if (nextUrl.port != -1) nextUrl.port else nextUrl.defaultPort)
                if (!sameOrigin && headersToSend.isNotEmpty()) {
                    headersToSend = headersToSend.filterKeys {
                        !it.equals("Authorization", ignoreCase = true) &&
                            !it.equals("Cookie", ignoreCase = true)
                    }
                }
                current = nextUrl.toString()
                hops++
                continue
            }
            return resp
        }
    }

    private fun singleRequest(
        urlStr: String,
        method: String,
        extraHeaders: Map<String, String>,
        timeoutMs: Int,
        maxBodyBytes: Int,
        proxyHost: String,
        proxyPort: Int,
    ): SimpleHttpResponse {
        val url = URL(urlStr)
        val https = url.protocol.equals("https", ignoreCase = true)
        // Internationalized names go to Tor (and into SNI and Host) as ASCII punycode.
        val host = url.host.removePrefix("[").removeSuffix("]").let { h ->
            if (h.any { it.code > 0x7F }) java.net.IDN.toASCII(h, java.net.IDN.ALLOW_UNASSIGNED) else h
        }
        val port = if (url.port != -1) url.port else if (https) 443 else 80
        val path = buildString {
            append(url.path.ifEmpty { "/" })
            if (!url.query.isNullOrEmpty()) append('?').append(url.query)
        }

        val raw = Socket()
        var active: Socket = raw
        try {
            raw.connect(InetSocketAddress(proxyHost, proxyPort), timeoutMs)
            raw.soTimeout = timeoutMs
            socks5hHandshake(raw, host, port)

            var cipher: String? = null
            var certs: List<X509Certificate> = emptyList()
            if (https) {
                val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = sslFactory.createSocket(raw, host, port, true) as SSLSocket
                active = ssl
                ssl.soTimeout = timeoutMs
                runCatching {
                    val params = ssl.sslParameters
                    if (':' !in host && host.any { it.isLetter() }) {
                        params.serverNames = listOf(SNIHostName(host))
                    }
                    params.endpointIdentificationAlgorithm = "HTTPS"
                    ssl.sslParameters = params
                }
                ssl.startHandshake()
                val session = ssl.session
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)) {
                    throw IOException("TLS hostname verification failed for $host")
                }
                cipher = session.cipherSuite
                certs = session.peerCertificates.filterIsInstance<X509Certificate>()
            }

            val hostAuthority = if (':' in host) "[$host]" else host
            val hostHeader = if ((https && port == 443) || (!https && port == 80)) hostAuthority else "$hostAuthority:$port"
            fun noCrlf(s: String, what: String) {
                if (s.any { it == '\r' || it == '\n' }) throw IOException("Rejected CRLF in HTTP $what")
            }
            noCrlf(method, "method")
            noCrlf(path, "path")
            noCrlf(hostHeader, "Host")
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("User-Agent: ${OsintEngine.UA}\r\n")
                append("Accept-Language: en-US,en;q=0.5\r\n")
                append("Accept-Encoding: identity\r\n")
                append("Connection: close\r\n")
                for ((k, v) in extraHeaders) {
                    noCrlf(k, "header name")
                    noCrlf(v, "header value")
                    append("$k: $v\r\n")
                }
                append("\r\n")
            }
            val out = active.getOutputStream()
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val ins = BufferedInputStream(active.getInputStream())
            val statusLine = readLineCrlf(ins) ?: throw EOFException("Empty HTTP response from $host")
            val parts = statusLine.split(' ', limit = 3)
            val code = parts.getOrNull(1)?.toIntOrNull() ?: throw IOException("Malformed HTTP status: $statusLine")
            val message = parts.getOrNull(2).orEmpty()

            val headers = mutableListOf<Pair<String, String>>()
            while (true) {
                val line = readLineCrlf(ins) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers += line.substring(0, colon).trim() to line.substring(colon + 1).trim()
                }
            }

            val body = if (method.equals("HEAD", ignoreCase = true) || code == 204 || code == 304) {
                ""
            } else {
                val te = headers.firstOrNull { it.first.equals("Transfer-Encoding", ignoreCase = true) }?.second.orEmpty()
                if (te.contains("chunked", ignoreCase = true)) {
                    readChunked(ins, maxBodyBytes)
                } else {
                    val cl = headers.firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }?.second?.toIntOrNull()
                    val limit = if (cl != null && cl >= 0) minOf(cl, maxBodyBytes) else maxBodyBytes
                    readLimited(ins, limit)
                }
            }

            return SimpleHttpResponse(code, message, headers.sortedBy { it.first.lowercase(Locale.US) }, body, cipher, certs)
        } finally {
            runCatching { active.close() }
            if (active !== raw) runCatching { raw.close() }
        }
    }

    private fun socks5hHandshake(sock: Socket, host: String, port: Int) {
        val out = sock.getOutputStream()
        val ins = sock.getInputStream()
        // Greeting: VER=5, NMETHODS=1, NO AUTH
        out.write(byteArrayOf(SOCKS_VERSION.toByte(), 0x01, AUTH_NONE.toByte()))
        out.flush()
        val greetResp = readExact(ins, 2)
        if (greetResp[0].toInt() != SOCKS_VERSION || greetResp[1].toInt() != AUTH_NONE) {
            throw IOException("SOCKS5 greeting rejected (${greetResp[0]}, ${greetResp[1]})")
        }

        if (host.any { it.code > 0x7F }) throw IOException("Hostname is not ASCII: $host")
        val hostBytes = host.toByteArray(StandardCharsets.US_ASCII)
        if (hostBytes.size > 255) throw IOException("Hostname too long for SOCKS5h")
        val req = ByteArray(4 + 1 + hostBytes.size + 2)
        req[0] = SOCKS_VERSION.toByte()
        req[1] = CMD_CONNECT.toByte()
        req[2] = 0x00
        req[3] = ATYP_DOMAIN.toByte()
        req[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
        req[5 + hostBytes.size] = ((port ushr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (port and 0xFF).toByte()
        out.write(req)
        out.flush()

        val hdr = readExact(ins, 4)
        if (hdr[0].toInt() != SOCKS_VERSION || hdr[1].toInt() != 0x00) {
            throw IOException("SOCKS5h connect failed (reply=0x%02x)".format(hdr[1]))
        }
        when (hdr[3].toInt() and 0xFF) {
            ATYP_IPV4 -> readExact(ins, 4 + 2)
            ATYP_IPV6 -> readExact(ins, 16 + 2)
            ATYP_DOMAIN -> {
                val len = readExact(ins, 1)[0].toInt() and 0xFF
                readExact(ins, len + 2)
            }
            else -> throw IOException("Unknown SOCKS5 ATYP ${hdr[3]}")
        }
    }

    private fun readExact(ins: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = ins.read(b, off, n - off)
            if (r < 0) throw EOFException("Unexpected EOF during SOCKS5 handshake")
            off += r
        }
        return b
    }

    private fun readLineCrlf(ins: InputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (out.size() < 16384) {
            val b = ins.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(StandardCharsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, StandardCharsets.ISO_8859_1)
            }
            out.write(b)
            prev = b
        }
        return out.toString(StandardCharsets.ISO_8859_1.name())
    }

    private fun readLimited(ins: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < maxBytes) {
            val n = ins.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun readChunked(ins: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < maxBytes) {
            val sizeLine = readLineCrlf(ins) ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            var rem = chunkSize
            while (rem > 0) {
                val n = ins.read(buf, 0, minOf(buf.size, rem))
                if (n <= 0) break
                val take = minOf(n, maxBytes - out.size())
                if (take > 0) out.write(buf, 0, take)
                rem -= n
            }
            readLineCrlf(ins) // trailing CRLF after chunk
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }
}
