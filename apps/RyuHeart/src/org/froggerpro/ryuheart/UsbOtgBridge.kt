// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Non-root Android USB OTG Host hardware inspector & live USB-Serial console.
// Uses android.hardware.usb.UsbManager directly (zero root required) to enumerate attached
// Wi-Fi adapters, SDR dongles, Flipper/Proxmark/UART serial devices, and USB-ADB targets,
// request USB permission, and communicate over bulk IN/OUT serial endpoints.
package org.froggerpro.ryuheart

import org.froggerpro.common.ConsoleChoices

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class UsbOtgInfo(
    val device: UsbDevice,
    val vidPid: String,
    val title: String,
    val category: String,
    val path: String,
    val hasPermission: Boolean,
    val serialCapable: Boolean,
    val isAdbTarget: Boolean,
)

object UsbOtgBridge {
    private const val ACTION_USB_PERM = "org.froggerpro.ryuheart.ACTION_USB_PERMISSION"
    private const val PERM_TIMEOUT_MS = 60_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activePermCancels = ConcurrentHashMap<Int, () -> Unit>()

    fun scan(ctx: Context): List<UsbOtgInfo> {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: return emptyList()
        return mgr.deviceList.values.map { dev ->
            val vid = dev.vendorId
            val pid = dev.productId
            val vp = "%04x:%04x".format(vid, pid)
            val isAdb = (0 until dev.interfaceCount).any { i ->
                val intf = dev.getInterface(i)
                intf.interfaceClass == 255 && intf.interfaceSubclass == 66 && intf.interfaceProtocol == 1
            }
            val hasCdcOrSerial = (0 until dev.interfaceCount).any { i ->
                val c = dev.getInterface(i).interfaceClass
                c == UsbConstants.USB_CLASS_COMM || c == UsbConstants.USB_CLASS_CDC_DATA ||
                    vid in setOf(0x0403, 0x10c4, 0x1a86, 0x067b, 0x0483, 0x9ac4, 0x2d2d)
            }
            val category = classify(vid, pid, isAdb, hasCdcOrSerial, dev)
            val prod = runCatching { dev.productName }.getOrNull().orEmpty().trim()
            val mfg = runCatching { dev.manufacturerName }.getOrNull().orEmpty().trim()
            val title = listOf(mfg, prod).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "USB Device $vp" }
            UsbOtgInfo(
                device = dev,
                vidPid = vp,
                title = title,
                category = category,
                path = dev.deviceName,
                hasPermission = mgr.hasPermission(dev),
                serialCapable = hasCdcOrSerial && !isAdb,
                isAdbTarget = isAdb,
            )
        }.sortedBy { it.vidPid }
    }

    private fun classify(vid: Int, pid: Int, isAdb: Boolean, isSerial: Boolean, dev: UsbDevice): String = when {
        vid == 0x0483 && pid == 0x5740 -> "Flipper / STM32 CDC"
        (vid == 0x9ac4 && pid == 0x4b8f) || (vid == 0x2d2d && pid == 0x504d) -> "Proxmark3 RFID"
        vid == 0x1d50 && pid == 0x6089 -> "HackRF SDR"
        vid == 0x1d50 && pid == 0x60a1 -> "Airspy SDR"
        vid == 0x2cf0 && pid == 0x5246 -> "BladeRF SDR"
        vid == 0x0bda && pid in setOf(0x2832, 0x2838) -> "RTL-SDR Dongle"
        vid in setOf(0x0bda, 0x0e8d, 0x148f, 0x0cf3, 0x2357) -> "Wi-Fi Adapter"
        isAdb -> "Android ADB Target"
        isSerial -> "USB Serial / UART"
        dev.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE -> "USB Storage"
        dev.deviceClass == UsbConstants.USB_CLASS_HID -> "USB HID"
        else -> "USB OTG Device"
    }

    /**
     * Request Android USB host permission for [device]. Returns a cancel/cleanup handle that
     * unregisters the temporary receiver; the receiver also self-cleans after [PERM_TIMEOUT_MS]
     * or if a newer request for the same device replaces it. [onDone] always runs on the main thread.
     */
    fun requestPermission(ctx: Context, device: UsbDevice, onDone: (Boolean) -> Unit): () -> Unit {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: run {
            mainHandler.post { onDone(false) }
            return {}
        }
        if (mgr.hasPermission(device)) {
            mainHandler.post { onDone(true) }
            return {}
        }
        val appCtx = ctx.applicationContext
        val devId = device.deviceId
        // Cancel any lingering receiver for this same device before registering a new one.
        activePermCancels.remove(devId)?.invoke()

        val finished = AtomicBoolean(false)
        lateinit var timeoutRunnable: Runnable
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val target = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (target != null && target.deviceId != devId) return
                if (!finished.compareAndSet(false, true)) return
                mainHandler.removeCallbacks(timeoutRunnable)
                activePermCancels.remove(devId)
                runCatching { appCtx.unregisterReceiver(this) }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                mainHandler.post { onDone(granted) }
            }
        }
        val cleanup: () -> Unit = {
            if (finished.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutRunnable)
                activePermCancels.remove(devId)
                runCatching { appCtx.unregisterReceiver(receiver) }
            }
        }
        timeoutRunnable = Runnable {
            if (finished.compareAndSet(false, true)) {
                activePermCancels.remove(devId)
                runCatching { appCtx.unregisterReceiver(receiver) }
                onDone(false)
            }
        }
        activePermCancels[devId] = cleanup

        val filter = IntentFilter(ACTION_USB_PERM)
        if (Build.VERSION.SDK_INT >= 33) {
            appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appCtx.registerReceiver(receiver, filter)
        }
        mainHandler.postDelayed(timeoutRunnable, PERM_TIMEOUT_MS)

        val flags = if (Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(appCtx, devId, Intent(ACTION_USB_PERM).setPackage(appCtx.packageName), flags)
        mgr.requestPermission(device, pi)
        return cleanup
    }

    /** Lightweight non-root USB-Serial session (CDC-ACM / FTDI / CH340 / CP210x bulk endpoints). */
    class SerialSession(
        private val conn: UsbDeviceConnection,
        private val intf: UsbInterface,
        private val epIn: UsbEndpoint,
        private val epOut: UsbEndpoint,
        val speedAcknowledged: Boolean,
    ) {
        fun writeLine(text: String, ending: String = "CRLF"): Int {
            val bytes = (text + ConsoleChoices.endings.getValue(ending)).toByteArray(Charsets.UTF_8)
            return conn.bulkTransfer(epOut, bytes, bytes.size, 1500).takeIf { it == bytes.size } ?: -1
        }

        suspend fun readLoop(onChunk: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
            val buf = ByteArray(1024)
            while (isActive) {
                val n = conn.bulkTransfer(epIn, buf, buf.size, 300)
                if (n > 0) {
                    onChunk(String(buf, 0, n, Charsets.UTF_8))
                }
            }
        }

        fun close() {
            runCatching { conn.releaseInterface(intf) }
            runCatching { conn.close() }
        }
    }

    fun openSerial(ctx: Context, device: UsbDevice, baud: Int = 115200): Result<SerialSession> {
        val mgr = ctx.getSystemService(UsbManager::class.java)
            ?: return Result.failure(IllegalStateException("UsbManager unavailable"))
        if (!mgr.hasPermission(device)) {
            return Result.failure(IllegalStateException("USB permission not granted yet"))
        }
        val conn = mgr.openDevice(device)
            ?: return Result.failure(IllegalStateException("Could not open USB device"))

        // Find the first interface with both BULK IN and BULK OUT endpoints (CDC-Data or vendor serial).
        var chosenIntf: UsbInterface? = null
        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_CDC_DATA &&
                intf.interfaceClass != UsbConstants.USB_CLASS_VENDOR_SPEC) continue
            if (intf.interfaceSubclass == 66 && intf.interfaceProtocol == 1) continue
            var bi: UsbEndpoint? = null
            var bo: UsbEndpoint? = null
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) bi = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) bo = ep
                }
            }
            if (bi != null && bo != null) {
                chosenIntf = intf
                epIn = bi
                epOut = bo
                break
            }
        }
        if (chosenIntf == null || epIn == null || epOut == null) {
            conn.close()
            return Result.failure(IllegalStateException("No bulk IN/OUT serial endpoints found on ${device.deviceName}"))
        }
        if (!conn.claimInterface(chosenIntf, true)) {
            conn.close()
            return Result.failure(IllegalStateException("Could not claim USB interface"))
        }
        // Send standard CDC-ACM SET_LINE_CODING (selected speed, 8N1) + DTR/RTS (ignored harmlessly by non-CDC chips).
        val coding = byteArrayOf(
            (baud and 0xff).toByte(),
            ((baud shr 8) and 0xff).toByte(),
            ((baud shr 16) and 0xff).toByte(),
            ((baud shr 24) and 0xff).toByte(),
            0, // 1 stop bit
            0, // no parity
            8, // 8 data bits
        )
        val control = (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM }
        val accepted = control != null && runCatching {
            conn.controlTransfer(0x21, 0x20, 0, control.id, coding, coding.size, 500) == coding.size
        }.getOrDefault(false)
        if (control != null) runCatching { conn.controlTransfer(0x21, 0x22, 0x03, control.id, null, 0, 500) }
        return Result.success(SerialSession(conn, chosenIntf, epIn, epOut, accepted))
    }
}
