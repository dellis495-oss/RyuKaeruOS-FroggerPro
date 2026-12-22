// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Hardware UART / USB-Serial console engine for Flipper Zero, CP210x, CH340/CH341, PL2303, and FTDI
// with configurable framing (8N1/8E1/8O1/7E1), Hex RX/TX, and protocol quick-command profiles.
package org.froggerpro.dolphy

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

data class UartAdapterInfo(
    val label: String,
    val chip: String,
    val device: UsbDevice,
)

enum class UartFraming(
    val label: String,
    val dataBits: Int,
    val cdcParity: Int, // 0=None, 1=Odd, 2=Even
    val stopBits: Int,  // 1 stop bit -> CDC code 0
) {
    N81("8N1", 8, 0, 1),
    E81("8E1", 8, 2, 1),
    O81("8O1", 8, 1, 1),
    E71("7E1", 7, 2, 1),
}

enum class UartCommandProfile(val label: String, val commands: List<String>) {
    AT_MODEM("AT Modem", listOf("AT", "ATI", "AT+GMR", "AT+CSQ", "AT+COPS?", "AT+CREG?")),
    ESP32("ESP32 / Boot", listOf("help", "version", "chip_info", "free", "heap", "restart")),
    UBOOT("U-Boot", listOf("help", "printenv", "bdinfo", "version", "mmc list", "reset")),
    LINUX("Linux Shell", listOf("uname -a", "id", "ip -br addr", "df -h", "dmesg | tail -n 20")),
    BUS_PIRATE("Bus Pirate", listOf("?", "i", "m", "W", "v", "#")),
}

object UartEngine {
    private val lock = Any()
    private var conn: UsbDeviceConnection? = null
    private var ctrlIface: UsbInterface? = null
    private var dataIface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var activeVendorId: Int = 0
    private var activeLabel: String = ""
    @Volatile var activeDeviceId: Int? = null
        private set
    @Volatile var activeBaud = 115200
        private set
    @Volatile var activeFraming = UartFraming.N81
        private set

    fun isConnected(): Boolean = synchronized(lock) { conn != null && epIn != null && epOut != null }
    fun connectedLabel(): String = synchronized(lock) { activeLabel }

    fun kernelTtyNodes(): List<String> =
        File("/dev").listFiles()
            ?.filter { it.name.startsWith("ttyUSB") || it.name.startsWith("ttyACM") }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            ?: emptyList()

    /**
     * Parses a hex TX string into raw bytes. Accepts space/comma/colon-separated bytes
     * and optional `0x` prefixes (e.g. `AA 55 0D 0A` or `0xAA, 0x55`).
     */
    fun parseHexTx(input: String): ByteArray? {
        val stripped = input.replace(Regex("0[xX]"), " ")
        val tokens = stripped.trim().split(Regex("[\\s,:;-]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val out = ByteArrayOutputStream()
        for (tok in tokens) {
            if (!tok.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            if (tok.length <= 2) {
                out.write(tok.toInt(16) and 0xFF)
            } else if (tok.length % 2 == 0) {
                var i = 0
                while (i < tok.length) {
                    out.write(tok.substring(i, i + 2).toInt(16) and 0xFF)
                    i += 2
                }
            } else {
                return null
            }
        }
        return out.toByteArray()
    }

    /** Formats raw bytes into a compact 8-bytes-per-line hex + ASCII dump for the serial console. */
    fun formatHexDump(bytes: ByteArray, prefix: String = "RX"): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder()
        var off = 0
        while (off < bytes.size) {
            val end = minOf(off + 8, bytes.size)
            sb.append('[').append(prefix).append("] ")
            for (i in off until end) {
                sb.append("%02X ".format(bytes[i]))
            }
            for (i in (end - off) until 8) {
                sb.append("   ")
            }
            sb.append(" |")
            for (i in off until end) {
                val c = bytes[i].toInt() and 0xFF
                sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
            }
            sb.append("|\n")
            off = end
        }
        return sb.toString()
    }

    fun detectAdapters(context: Context): List<UartAdapterInfo> {
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return mgr.deviceList.values.mapNotNull { d ->
            val chip = identifySerialChip(d) ?: return@mapNotNull null
            val name = d.productName?.takeIf { it.isNotBlank() } ?: chip
            UartAdapterInfo("$name (0x%04X:0x%04X)".format(d.vendorId, d.productId), chip, d)
        }
    }

    private fun identifySerialChip(d: UsbDevice): String? = when (d.vendorId to d.productId) {
        0x0483 to 0x5740 -> "Flipper/STM32 CDC"
        0x10C4 to 0xEA60 -> "CP210x"
        0x1A86 to 0x7523, 0x1A86 to 0x5523 -> "CH340/CH341"
        0x067B to 0x2303 -> "PL2303"
        0x0403 to 0x6001, 0x0403 to 0x6015 -> "FTDI"
        else -> {
            val hasSerialIface = (0 until d.interfaceCount).any { idx ->
                val cls = d.getInterface(idx).interfaceClass
                cls == UsbConstants.USB_CLASS_COMM || cls == UsbConstants.USB_CLASS_CDC_DATA || cls == UsbConstants.USB_CLASS_VENDOR_SPEC
            }
            if (hasSerialIface) "USB-Serial" else null
        }
    }

    fun connectUsb(
        context: Context,
        device: UsbDevice,
        baudRate: Int,
        framing: UartFraming = UartFraming.N81,
    ): Pair<Boolean, String> = synchronized(lock) {
        disconnectLocked()
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return false to "USB Host service unavailable."
        if (!mgr.hasPermission(device)) {
            return false to "USB permission not granted yet."
        }
        val connection = mgr.openDevice(device)
            ?: return false to "Could not open USB serial device."

        var foundCtrl: UsbInterface? = null
        var foundData: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_COMM && foundCtrl == null) {
                foundCtrl = iface
            }
            var tmpIn: UsbEndpoint? = null
            var tmpOut: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) tmpIn = ep else tmpOut = ep
                }
            }
            if (tmpIn != null && tmpOut != null) {
                foundData = iface
                inEp = tmpIn
                outEp = tmpOut
                if (iface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA) break
            }
        }

        if (foundData == null || inEp == null || outEp == null) {
            connection.close()
            return false to "No bulk IN/OUT UART endpoints found."
        }

        foundCtrl?.takeIf { it != foundData }?.let { connection.claimInterface(it, true) }
        if (!connection.claimInterface(foundData, true)) {
            foundCtrl?.let { connection.releaseInterface(it) }
            connection.close()
            return false to "Could not claim USB UART interface."
        }

        configureLine(connection, device.vendorId, foundCtrl?.id ?: foundData.id, baudRate, framing)

        conn = connection
        ctrlIface = foundCtrl
        dataIface = foundData
        epIn = inEp
        epOut = outEp
        activeVendorId = device.vendorId
        activeDeviceId = device.deviceId
        activeBaud = baudRate
        activeFraming = framing
        val chip = identifySerialChip(device) ?: "USB-UART"
        activeLabel = "$chip @ $baudRate ${framing.label}"
        true to "UART connected ($activeLabel)."
    }

    private fun configureLine(
        connection: UsbDeviceConnection,
        vid: Int,
        ifaceIdx: Int,
        baud: Int,
        framing: UartFraming,
    ) {
        when (vid) {
            0x10C4 -> {
                // CP210x: IFC_ENABLE (0x00=1) + SET_BAUDRATE (0x1E) + SET_LINE_CTL (0x03)
                connection.controlTransfer(0x41, 0x00, 0x0001, ifaceIdx, null, 0, 500)
                val b = byteArrayOf(
                    (baud and 0xFF).toByte(),
                    ((baud ushr 8) and 0xFF).toByte(),
                    ((baud ushr 16) and 0xFF).toByte(),
                    ((baud ushr 24) and 0xFF).toByte(),
                )
                connection.controlTransfer(0x41, 0x1E, 0, ifaceIdx, b, 4, 500)
                // CP210x SET_LINE_CTL: bits 11..8 = dataBits, bits 7..4 = parity (0=N,1=O,2=E), bits 3..0 = stop (0=1)
                val lineCtl = ((framing.dataBits and 0x0F) shl 8) or ((framing.cdcParity and 0x0F) shl 4)
                connection.controlTransfer(0x41, 0x03, lineCtl, ifaceIdx, null, 0, 500)
            }
            0x0403 -> {
                // FTDI SIO_RESET + SET_BAUDRATE + SIO_SET_DATA (0x04) + DTR/RTS
                connection.controlTransfer(0x40, 0x00, 0x0000, ifaceIdx + 1, null, 0, 500)
                val divisor = (3_000_000 / baud.coerceAtLeast(300)).coerceIn(1, 0xFFFF)
                connection.controlTransfer(0x40, 0x03, divisor, ifaceIdx + 1, null, 0, 500)
                val ftdiParity = when (framing.cdcParity) {
                    1 -> 1 shl 8 // Odd
                    2 -> 2 shl 8 // Even
                    else -> 0
                }
                val ftdiData = (framing.dataBits and 0xFF) or ftdiParity
                connection.controlTransfer(0x40, 0x04, ftdiData, ifaceIdx + 1, null, 0, 500)
                connection.controlTransfer(0x40, 0x01, 0x0303, ifaceIdx + 1, null, 0, 500)
            }
            0x1A86 -> {
                // CH340/CH341: SERIAL_INIT (0xA1) + baud rate prescaler/divisor (0x9A) + LCR + DTR/RTS (0xA4)
                connection.controlTransfer(0x40, 0xA1, 0x0000, 0x0000, null, 0, 500)
                val (factor, divisor) = when (baud) {
                    9600 -> 0xB2 to 0x02
                    19200 -> 0xD9 to 0x02
                    38400 -> 0x64 to 0x03
                    57600 -> 0x98 to 0x03
                    115200 -> 0xCC to 0x03
                    230400 -> 0xE6 to 0x03
                    460800 -> 0xF3 to 0x03
                    921600 -> 0xF3 to 0x07
                    else -> 0xCC to 0x03
                }
                connection.controlTransfer(0x40, 0x9A, 0x1312, (factor shl 8) or divisor or 0x80, null, 0, 500)
                val ch340Lcr = when (framing) {
                    UartFraming.N81 -> 0x00C3
                    UartFraming.E81 -> 0x00DB
                    UartFraming.O81 -> 0x00CB
                    UartFraming.E71 -> 0x00DA
                }
                connection.controlTransfer(0x40, 0x9A, 0x2518, ch340Lcr, null, 0, 500)
                connection.controlTransfer(0x40, 0xA4, 0x0000, 0x0000, null, 0, 500)
            }
            0x067B -> {
                val rb = ByteArray(1)
                fun vr(value: Int) = connection.controlTransfer(0xC0, 0x01, value, 0, rb, 1, 500)
                fun vw(value: Int, index: Int) = connection.controlTransfer(0x40, 0x01, value, index, null, 0, 500)
                vr(0x8484); vw(0x0404, 0); vr(0x8484); vr(0x8383)
                vr(0x8484); vw(0x0404, 1); vr(0x8484); vr(0x8383)
                vw(0, 1)
                vw(1, 0)
                vw(2, 0x44)
                val lc = byteArrayOf(
                    (baud and 0xFF).toByte(),
                    ((baud ushr 8) and 0xFF).toByte(),
                    ((baud ushr 16) and 0xFF).toByte(),
                    ((baud ushr 24) and 0xFF).toByte(),
                    0x00,
                    framing.cdcParity.toByte(),
                    framing.dataBits.toByte(),
                )
                connection.controlTransfer(0x21, 0x20, 0, ifaceIdx, lc, lc.size, 500)
                connection.controlTransfer(0x21, 0x22, 0x03, ifaceIdx, null, 0, 500)
            }
            else -> {
                // Standard USB CDC-ACM SET_LINE_CODING + DTR/RTS
                val lc = byteArrayOf(
                    (baud and 0xFF).toByte(),
                    ((baud ushr 8) and 0xFF).toByte(),
                    ((baud ushr 16) and 0xFF).toByte(),
                    ((baud ushr 24) and 0xFF).toByte(),
                    0x00,
                    framing.cdcParity.toByte(),
                    framing.dataBits.toByte(),
                )
                connection.controlTransfer(0x21, 0x20, 0, ifaceIdx, lc, lc.size, 500)
                connection.controlTransfer(0x21, 0x22, 0x03, ifaceIdx, null, 0, 500)
            }
        }
    }

    fun disconnect() = synchronized(lock) { disconnectLocked() }

    private fun disconnectLocked() {
        val c = conn
        if (c != null) {
            runCatching { dataIface?.let { c.releaseInterface(it) } }
            runCatching { ctrlIface?.takeIf { it != dataIface }?.let { c.releaseInterface(it) } }
            runCatching { c.close() }
        }
        conn = null
        ctrlIface = null
        dataIface = null
        epIn = null
        epOut = null
        activeVendorId = 0
        activeDeviceId = null
        activeLabel = ""
    }

    fun writeBytes(bytes: ByteArray): Boolean = synchronized(lock) {
        val c = conn ?: return false
        val out = epOut ?: return false
        var off = 0
        while (off < bytes.size) {
            val chunk = minOf(bytes.size - off, out.maxPacketSize.coerceAtLeast(64))
            val sent = c.bulkTransfer(out, bytes.copyOfRange(off, off + chunk), chunk, 800)
            if (sent <= 0) return false
            off += sent
        }
        true
    }

    fun writeLine(text: String, ending: String = "CRLF"): Boolean {
        val bytes = (text + org.froggerpro.common.ConsoleChoices.endings.getValue(ending)).toByteArray(StandardCharsets.UTF_8)
        return writeBytes(bytes)
    }

    fun readRawBytes(timeoutMs: Int = 180): ByteArray = synchronized(lock) {
        val c = conn ?: return ByteArray(0)
        val inp = epIn ?: return ByteArray(0)
        val buf = ByteArray(1024)
        val n = c.bulkTransfer(inp, buf, buf.size, timeoutMs)
        if (n <= 0) return ByteArray(0)
        if (activeVendorId == 0x0403) {
            // FTDI prepends 2 modem-status bytes to each USB bulk IN packet (typically 64 bytes).
            val pktSize = inp.maxPacketSize.coerceAtLeast(64)
            val out = ByteArrayOutputStream()
            var off = 0
            while (off < n) {
                val end = minOf(off + pktSize, n)
                if (end - off > 2) {
                    out.write(buf, off + 2, end - off - 2)
                }
                off = end
            }
            out.toByteArray()
        } else {
            buf.copyOf(n)
        }
    }

    fun readChunk(timeoutMs: Int = 180): String {
        val bytes = readRawBytes(timeoutMs)
        if (bytes.isEmpty()) return ""
        return String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "")
    }
}
