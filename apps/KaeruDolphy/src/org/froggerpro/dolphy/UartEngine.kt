// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Hardware UART / USB-Serial console engine for Flipper Zero, CP210x, CH340/CH341, PL2303, and FTDI.
package org.froggerpro.dolphy

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.File
import java.nio.charset.StandardCharsets

data class UartAdapterInfo(
    val label: String,
    val chip: String,
    val device: UsbDevice,
)

object UartEngine {
    private val lock = Any()
    private var conn: UsbDeviceConnection? = null
    private var ctrlIface: UsbInterface? = null
    private var dataIface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var activeVendorId: Int = 0
    private var activeLabel: String = ""

    fun isConnected(): Boolean = synchronized(lock) { conn != null && epIn != null && epOut != null }
    fun connectedLabel(): String = synchronized(lock) { activeLabel }

    fun kernelTtyNodes(): List<String> =
        File("/dev").listFiles()
            ?.filter { it.name.startsWith("ttyUSB") || it.name.startsWith("ttyACM") }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            ?: emptyList()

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

    fun connectUsb(context: Context, device: UsbDevice, baudRate: Int): Pair<Boolean, String> = synchronized(lock) {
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

        configureLine(connection, device.vendorId, foundCtrl?.id ?: foundData.id, baudRate)

        conn = connection
        ctrlIface = foundCtrl
        dataIface = foundData
        epIn = inEp
        epOut = outEp
        activeVendorId = device.vendorId
        val chip = identifySerialChip(device) ?: "USB-UART"
        activeLabel = "$chip @ $baudRate baud"
        true to "UART connected ($activeLabel)."
    }

    private fun configureLine(connection: UsbDeviceConnection, vid: Int, ifaceIdx: Int, baud: Int) {
        when (vid) {
            0x10C4 -> {
                // CP210x: IFC_ENABLE (0x00=1) + SET_BAUDRATE (0x1E)
                connection.controlTransfer(0x41, 0x00, 0x0001, ifaceIdx, null, 0, 500)
                val b = byteArrayOf(
                    (baud and 0xFF).toByte(),
                    ((baud ushr 8) and 0xFF).toByte(),
                    ((baud ushr 16) and 0xFF).toByte(),
                    ((baud ushr 24) and 0xFF).toByte(),
                )
                connection.controlTransfer(0x41, 0x1E, 0, ifaceIdx, b, 4, 500)
            }
            0x0403 -> {
                // FTDI SIO_RESET + SET_BAUDRATE
                connection.controlTransfer(0x40, 0x00, 0x0000, ifaceIdx + 1, null, 0, 500)
                val divisor = (3_000_000 / baud.coerceAtLeast(300)).coerceIn(1, 0xFFFF)
                connection.controlTransfer(0x40, 0x03, divisor, ifaceIdx + 1, null, 0, 500)
                connection.controlTransfer(0x40, 0x01, 0x0303, ifaceIdx + 1, null, 0, 500)
            }
            0x1A86 -> {
                // CH340/CH341: SERIAL_INIT (0xA1) + baud rate prescaler/divisor (0x9A) + 8N1 LCR + DTR/RTS (0xA4)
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
                connection.controlTransfer(0x40, 0x9A, 0x2518, 0x00C3, null, 0, 500) // 8N1
                connection.controlTransfer(0x40, 0xA4, 0x0000, 0x0000, null, 0, 500) // assert DTR+RTS (active low)
            }
            0x067B -> {
                // PL2303 (pre-HXN): the Linux pl2303 driver's startup sequence, vendor read 0xC0 /
                // write 0x40 with request 0x01 (value, index), then standard CDC SET_LINE_CODING
                // (8N1) + DTR/RTS. The reads are part of the chip's unlock handshake.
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
                    0x00, 0x00, 0x08,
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
                    0x00, 0x00, 0x08,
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
        activeLabel = ""
    }

    fun writeLine(text: String): Boolean = synchronized(lock) {
        val c = conn ?: return false
        val out = epOut ?: return false
        val bytes = "$text\r\n".toByteArray(StandardCharsets.UTF_8)
        var off = 0
        while (off < bytes.size) {
            val chunk = minOf(bytes.size - off, out.maxPacketSize.coerceAtLeast(64))
            val sent = c.bulkTransfer(out, bytes.copyOfRange(off, off + chunk), chunk, 800)
            if (sent <= 0) return false
            off += sent
        }
        true
    }

    fun readChunk(timeoutMs: Int = 180): String = synchronized(lock) {
        val c = conn ?: return ""
        val inp = epIn ?: return ""
        val buf = ByteArray(1024)
        val n = c.bulkTransfer(inp, buf, buf.size, timeoutMs)
        if (n <= 0) return ""
        val raw = if (activeVendorId == 0x0403) {
            // FTDI prepends 2 modem-status bytes to each USB bulk IN packet (typically 64 bytes).
            val pktSize = inp.maxPacketSize.coerceAtLeast(64)
            val sb = StringBuilder()
            var off = 0
            while (off < n) {
                val end = minOf(off + pktSize, n)
                if (end - off > 2) {
                    sb.append(String(buf, off + 2, end - off - 2, StandardCharsets.UTF_8))
                }
                off = end
            }
            sb.toString()
        } else {
            String(buf, 0, n, StandardCharsets.UTF_8)
        }
        raw.replace("\r\n", "\n").replace("\r", "")
    }
}
