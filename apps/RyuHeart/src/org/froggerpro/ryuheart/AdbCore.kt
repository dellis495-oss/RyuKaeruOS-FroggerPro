// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// ADB parsing, validation and command building. No Android or Compose imports, so it is unit tested.
package org.froggerpro.ryuheart

object AdbCore {
    const val DEFAULT_PORT = 5555

    /** Android's default lifetime of an authorisation that is not renewed: seven days. */
    const val DEFAULT_TIMEOUT_MS = 604_800_000L

    enum class Link(val label: String, val hint: String) {
        READY("Ready", ""),
        UNAUTHORIZED("Not authorised", "Unlock the target and accept the debugging prompt on its screen."),
        AUTHORIZING("Authorising", "Waiting for the target to accept this key."),
        OFFLINE("Offline", "The target stopped answering. Reconnect it, or turn its debugging off and on."),
        RECOVERY("Recovery", "The target is in recovery. Shell works only if recovery allows it."),
        SIDELOAD("Sideload", "The target is waiting for a package. Use Sideload ZIP."),
        FASTBOOT("Bootloader", "The target is in fastboot. ADB commands do not work here."),
        NO_PERMISSION("No USB access", "Linux cannot open this USB device. Root is needed for USB targets."),
        UNKNOWN("Unknown", ""),
    }

    data class Device(
        val serial: String,
        val link: Link,
        val model: String = "",
        val product: String = "",
        val usbPath: String = "",
    ) {
        val isNetwork get() = usbPath.isEmpty() && (serial.contains("._adb-tls-connect.") || parseAddress(serial) != null)
        val title get() = model.replace('_', ' ').ifBlank { product.replace('_', ' ') }.ifBlank { serial }
    }

    data class Address(val host: String, val port: Int) {
        override fun toString() = if (':' in host) "[$host]:$port" else "$host:$port"
    }

    /** Reads `adb devices -l`. Daemon start-up chatter and the header line are skipped. */
    fun parseDevices(output: String): List<Device> = output.lines().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("*") || line.startsWith("List of devices") || line.startsWith("adb:")) {
            return@mapNotNull null
        }
        val serial = line.substringBefore('\t').substringBefore(' ')
        val rest = line.removePrefix(serial).trim()
        if (rest.isEmpty() || !validTarget(serial)) return@mapNotNull null
        val state = rest.substringBefore(' ')
        val link = when (state) {
            "device" -> Link.READY
            "unauthorized" -> Link.UNAUTHORIZED
            "authorizing", "connecting" -> Link.AUTHORIZING
            "offline" -> Link.OFFLINE
            "recovery", "rescue" -> Link.RECOVERY
            "sideload" -> Link.SIDELOAD
            "bootloader", "fastboot", "fastbootd" -> Link.FASTBOOT
            "no" -> if (rest.startsWith("no permissions")) Link.NO_PERMISSION else return@mapNotNull null
            "host" -> Link.UNKNOWN
            else -> return@mapNotNull null
        }
        fun field(name: String) = Regex("(?:^|\\s)$name:(\\S+)").find(rest)?.groupValues?.get(1).orEmpty()
        Device(serial, link, field("model"), field("product"), field("usb"))
    }.distinctBy { it.serial }

    private val HOST = Regex("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,252}[A-Za-z0-9])?")
    private val IPV6 = Regex("[0-9A-Fa-f:.]{2,45}(?:%[A-Za-z0-9_.-]{1,16})?")

    /** `host`, `host:port` or `[ipv6]:port`. A missing port becomes [defaultPort], or is refused when null. */
    fun parseAddress(text: String, defaultPort: Int? = null): Address? {
        val value = text.trim()
        val host: String
        val port: String?
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end < 0) return null
            host = value.substring(1, end)
            val rest = value.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return null
            port = rest.removePrefix(":").ifEmpty { null }
            if (':' !in host || !IPV6.matches(host)) return null
        } else {
            if (value.count { it == ':' } > 1) return null
            host = value.substringBefore(':')
            port = if (':' in value) value.substringAfter(':') else null
            if (!HOST.matches(host)) return null
            // All digits and dots means an IPv4 address was intended, so it has to be a valid one.
            if (host.all { it.isDigit() || it == '.' }) {
                val parts = host.split('.')
                if (parts.size != 4 || parts.any { (it.toIntOrNull() ?: 256) > 255 }) return null
            }
        }
        val number = if (port == null) defaultPort else port.takeIf { p -> p.all(Char::isDigit) }?.toIntOrNull()
        return number?.takeIf { it in 1..65535 }?.let { Address(host, it) }
    }

    /** The six digits Android shows for wireless pairing; spaces and dashes are ignored. */
    fun pairingCode(text: String): String? =
        text.filterNot { it == ' ' || it == '-' }.takeIf { it.length == 6 && it.all { c -> c in '0'..'9' } }

    private val TARGET = Regex("[A-Za-z0-9][A-Za-z0-9._:%()\\[\\] -]{0,159}|\\[[A-Za-z0-9:.%_-]{2,64}]:[0-9]{1,5}")

    /** A serial or address that is safe to pass to `adb -s`. */
    fun validTarget(serial: String): Boolean = TARGET.matches(serial)

    fun port(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1024..65535 }

    /** `adb`, aimed at [serial] when one is selected. */
    fun base(serial: String): String {
        val target = serial.trim()
        if (target.isEmpty()) return "adb"
        require(validTarget(target)) { "Invalid ADB target" }
        return "adb -s ${q(target)}"
    }

    /**
     * A shell command on the target. It is quoted twice: adb joins its arguments and hands them to the
     * target's shell, so [command] would otherwise be split and expanded there.
     */
    fun shell(serial: String, command: String): String = "${base(serial)} shell ${q(command)}"

    /** `input text` types into the focused field. It takes ASCII only, and `%s` stands for a space. */
    fun canType(text: String): Boolean = text.isNotEmpty() && text.length <= 500 && text.all { it in ' '..'~' }

    fun typeText(serial: String, text: String): String {
        require(canType(text)) { "Only plain ASCII text can be typed over ADB" }
        return shell(serial, "input text ${q(text.replace(" ", "%s"))}")
    }

    /** Where this phone's adbd accepts plain (pre-TLS) network connections. */
    data class Listener(val port: Int, val loopbackOnly: Boolean)

    /** adbd uses `service.adb.listen_addrs` when it is set and falls back to `service.adb.tcp.port`. */
    fun listener(listenAddrs: String, tcpPort: String): Listener? {
        val specs = listenAddrs.split(',').map { it.trim() }.filter { it.startsWith("tcp:") }
        if (specs.isNotEmpty()) {
            val ports = specs.mapNotNull { it.substringAfterLast(':').toIntOrNull() }
            val local = specs.all { spec ->
                val host = spec.removePrefix("tcp:").substringBeforeLast(':', "")
                host == "localhost" || host == "127.0.0.1" || host == "[::1]"
            }
            return ports.firstOrNull { it in 1..65535 }?.let { Listener(it, local) }
        }
        return tcpPort.trim().toIntOrNull()?.takeIf { it in 1..65535 }?.let { Listener(it, false) }
    }

    /**
     * Root script that opens (or with null closes) the plain network listener. adbd reads these
     * properties only when it starts, so it is restarted if it is running, and left alone if not.
     */
    fun listenerScript(listener: Listener?): String {
        val props = when {
            listener == null -> "setprop service.adb.listen_addrs ''; setprop service.adb.tcp.port -1"
            listener.loopbackOnly ->
                "setprop service.adb.tcp.port -1; setprop service.adb.listen_addrs tcp:localhost:${listener.port}"
            else -> "setprop service.adb.listen_addrs ''; setprop service.adb.tcp.port ${listener.port}"
        }
        return "$props; if [ \"\$(getprop init.svc.adbd)\" = running ]; then stop adbd; start adbd; fi"
    }

    /** A computer allowed to debug this phone. */
    data class AuthorizedKey(val fingerprint: String, val name: String, val connected: Boolean)

    const val KEYS_OK = "KAERU_ADB_KEYS_OK"

    /** Reads the lines printed by [AdbKeysMain]: marker, then `connected TAB fingerprint TAB name`. */
    fun parseKeys(output: String): List<AuthorizedKey>? {
        val lines = output.lines().map { it.trimEnd('\r') }
        val start = lines.indexOf(KEYS_OK)
        if (start < 0) return null
        return lines.drop(start + 1).mapNotNull { line ->
            val f = line.split('\t', limit = 3)
            if (f.size < 3 || !validFingerprint(f[1])) null
            else AuthorizedKey(f[1], f[2].ifBlank { "Unnamed computer" }, f[0] == "1")
        }.sortedWith(compareByDescending<AuthorizedKey> { it.connected }.thenBy { it.name.lowercase() })
    }

    fun validFingerprint(text: String): Boolean = Regex("[A-Za-z0-9:+/=._-]{8,160}").matches(text)

    val TIMEOUTS = listOf(
        3_600_000L to "1 hour",
        86_400_000L to "1 day",
        DEFAULT_TIMEOUT_MS to "7 days",
        0L to "Never",
    )

    fun timeoutLabel(ms: Long): String = TIMEOUTS.firstOrNull { it.first == ms }?.second ?: when {
        ms < 3_600_000L -> "${ms / 60_000L} min"
        ms < 86_400_000L -> "${ms / 3_600_000L} h"
        else -> "${ms / 86_400_000L} days"
    }

    /** What adb said, without the daemon start-up lines. */
    fun clean(output: String): String = output.lines()
        .filterNot { it.startsWith("* daemon") || it.startsWith("Android Debug Bridge") }
        .joinToString("\n").trim()

    /** `adb connect` and `adb pair` exit 0 on several failures, so success is read from the text. */
    fun connected(output: String): Boolean =
        output.lines().any { it.startsWith("connected to") || it.startsWith("already connected to") }

    fun paired(output: String): Boolean = output.lines().any { it.contains("Successfully paired to") }

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
