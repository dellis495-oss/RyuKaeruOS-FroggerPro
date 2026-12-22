// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native qFlipper-style Flipper Zero companion engine for KaeruDolphy:
//   - USB-C OTG CDC-ACM (VID 0x0483, PID 0x5740) direct CLI, device/power/storage info,
//     SD card file browser (/ext), clock sync, reboot/DFU, and Flipper IR blaster bridge.
//   - BLE GATT companion discovery & telemetry (Flipper Serial Service 8fe5b3d5-...,
//     Battery Service 0x180F, Device Information Service 0x180A).
package org.froggerpro.dolphy

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.ParcelUuid
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class FlipperOverview(
    val name: String = "Flipper Zero",
    val hardwareModel: String = "—",
    val firmwareOrigin: String = "—",
    val firmwareVersion: String = "—",
    val firmwareBranch: String = "—",
    val firmwareBuildDate: String = "—",
    val batteryPercent: String = "—",
    val batteryState: String = "—",
    val batteryVoltageMv: String = "—",
    val batteryTempC: String = "—",
    val sdTotalKb: Long = 0L,
    val sdFreeKb: Long = 0L,
)

data class FlipperEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long = 0L,
)

data class FlipperBleDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val hasSerialUuid: Boolean,
)

data class FlipperBleTelemetry(
    val connected: Boolean = false,
    val deviceName: String = "",
    val address: String = "",
    val batteryPercent: Int? = null,
    val firmwareRev: String = "—",
    val hardwareRev: String = "—",
    val manufacturer: String = "—",
    val serialServiceReady: Boolean = false,
    val status: String = "Disconnected",
)

object FlipperEngine {
    const val FLIPPER_VID = 0x0483
    const val FLIPPER_PID = 0x5740
    const val ACTION_USB_PERMISSION = "org.froggerpro.dolphy.FLIPPER_USB_PERMISSION"

    // Standard Flipper Zero BLE GATT UUIDs
    val UUID_FLIPPER_SERIAL_SERVICE: UUID = UUID.fromString("8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000")
    val UUID_FLIPPER_SERIAL_RX: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e62fe0000")
    val UUID_FLIPPER_SERIAL_TX: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e61fe0000")
    val UUID_BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val UUID_BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    val UUID_DEVINFO_SERVICE: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    val UUID_FIRMWARE_REV: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    val UUID_HARDWARE_REV: UUID = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")
    val UUID_MANUFACTURER: UUID = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")

    private val usbLock = Any()
    private var usbDevice: UsbDevice? = null
    private var usbConn: UsbDeviceConnection? = null
    private var ctrlIface: UsbInterface? = null
    private var dataIface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null

    private var activeGatt: BluetoothGatt? = null

    private val ansiRegex = Regex("\u001B\\[[0-9;]*[a-zA-Z]")

    fun isUsbConnected(): Boolean = synchronized(usbLock) { usbConn != null && epIn != null && epOut != null }

    fun connectedUsbLabel(): String = synchronized(usbLock) {
        val d = usbDevice ?: return ""
        val name = d.productName?.takeIf { it.isNotBlank() } ?: "Flipper Zero"
        "$name (USB 0x%04X:0x%04X)".format(d.vendorId, d.productId)
    }

    fun findUsbFlippers(context: Context): List<UsbDevice> {
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return mgr.deviceList.values.filter { d ->
            (d.vendorId == FLIPPER_VID && d.productId == FLIPPER_PID) ||
                (d.productName?.contains("Flipper", ignoreCase = true) == true)
        }
    }

    fun hasUsbPermission(context: Context, device: UsbDevice): Boolean {
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        return mgr.hasPermission(device)
    }

    fun requestUsbPermission(context: Context, device: UsbDevice) {
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val pi = PendingIntent.getBroadcast(context, 0, intent, flags)
        mgr.requestPermission(device, pi)
    }

    fun connectUsb(context: Context, device: UsbDevice): Pair<Boolean, String> = synchronized(usbLock) {
        disconnectUsbLocked()
        val mgr = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return false to "USB Host service unavailable."
        if (!mgr.hasPermission(device)) {
            return false to "USB permission not granted yet."
        }
        val conn = mgr.openDevice(device)
            ?: return false to "Failed to open Flipper USB device."

        var foundCtrl: UsbInterface? = null
        var foundData: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            when (iface.interfaceClass) {
                UsbConstants.USB_CLASS_COMM -> if (foundCtrl == null) foundCtrl = iface
                UsbConstants.USB_CLASS_CDC_DATA -> {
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
                    }
                }
            }
        }

        if (foundData == null || inEp == null || outEp == null) {
            conn.close()
            return false to "Flipper CDC-ACM serial endpoints not found on USB device."
        }

        foundCtrl?.let { conn.claimInterface(it, true) }
        if (!conn.claimInterface(foundData, true)) {
            foundCtrl?.let { conn.releaseInterface(it) }
            conn.close()
            return false to "Could not claim Flipper USB data interface."
        }

        // CDC-ACM SET_LINE_CODING (115200 8N1) + SET_CONTROL_LINE_STATE (DTR=1, RTS=1)
        val ctrlIdx = foundCtrl?.id ?: 0
        val lineCoding = byteArrayOf(
            0x00, 0xC2.toByte(), 0x01, 0x00, // 115200 baud LE
            0x00, // 1 stop bit
            0x00, // no parity
            0x08, // 8 data bits
        )
        conn.controlTransfer(0x21, 0x20, 0, ctrlIdx, lineCoding, lineCoding.size, 500)
        conn.controlTransfer(0x21, 0x22, 0x03, ctrlIdx, null, 0, 500)

        usbDevice = device
        usbConn = conn
        ctrlIface = foundCtrl
        dataIface = foundData
        epIn = inEp
        epOut = outEp

        // Wake CLI prompt & drain banner
        drainUsbLocked(250)
        writeUsbLocked("\r\n")
        drainUsbLocked(350)

        true to "Connected to ${device.productName ?: "Flipper Zero"} over USB-C OTG."
    }

    fun disconnectUsb() = synchronized(usbLock) { disconnectUsbLocked() }

    private fun disconnectUsbLocked() {
        val c = usbConn
        if (c != null) {
            runCatching { dataIface?.let { c.releaseInterface(it) } }
            runCatching { ctrlIface?.let { c.releaseInterface(it) } }
            runCatching { c.close() }
        }
        usbConn = null
        usbDevice = null
        ctrlIface = null
        dataIface = null
        epIn = null
        epOut = null
    }

    private fun writeUsbLocked(text: String): Boolean {
        val c = usbConn ?: return false
        val out = epOut ?: return false
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        var offset = 0
        while (offset < bytes.size) {
            val chunk = minOf(bytes.size - offset, out.maxPacketSize.coerceAtLeast(64))
            val slice = bytes.copyOfRange(offset, offset + chunk)
            val sent = c.bulkTransfer(out, slice, slice.size, 1000)
            if (sent <= 0) return false
            offset += sent
        }
        return true
    }

    private fun drainUsbLocked(timeoutMs: Int) {
        val c = usbConn ?: return
        val inp = epIn ?: return
        val buf = ByteArray(1024)
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val n = c.bulkTransfer(inp, buf, buf.size, 80)
            if (n <= 0) break
        }
    }

    /**
     * Sends one CLI command and collects its output until the prompt returns or [timeoutMs].
     * [interrupt]: for commands that run until Ctrl+C (`subghz rx`, `ir rx`): when the window
     * ends, send ETX so the Flipper leaves the capture and later commands reach the shell.
     */
    fun runCli(command: String, timeoutMs: Long = 2500L, interrupt: Boolean = false): Pair<Boolean, String> = synchronized(usbLock) {
        val c = usbConn ?: return false to "Flipper Zero not connected over USB."
        val inp = epIn ?: return false to "USB IN endpoint missing."
        if (epOut == null) return false to "USB OUT endpoint missing."

        val cleanCmd = command.trim()
        // One line, one command: a CR/LF or other control character (e.g. in a file name read back
        // from the SD card) would make the Flipper CLI run a second command.
        if (cleanCmd.any { it.code < 0x20 || it.code == 0x7F }) {
            return false to "Refused: command contains a line break or control character."
        }
        drainUsbLocked(60)
        if (!writeUsbLocked("$cleanCmd\r\n")) {
            disconnectUsbLocked()
            return false to "USB write failed (Flipper disconnected)."
        }

        val sb = StringBuilder()
        val buf = ByteArray(1024)
        val deadline = System.currentTimeMillis() + timeoutMs
        var idleSince = System.currentTimeMillis()

        while (System.currentTimeMillis() < deadline) {
            val n = c.bulkTransfer(inp, buf, buf.size, 120)
            if (n > 0) {
                sb.append(String(buf, 0, n, StandardCharsets.UTF_8))
                idleSince = System.currentTimeMillis()
                val tail = sb.takeLast(12).toString()
                if (tail.endsWith(">: ") || tail.endsWith("\n>: ")) break
            } else if (!interrupt && sb.isNotEmpty() && System.currentTimeMillis() - idleSince > 350L) {
                break
            }
        }
        if (interrupt) {
            writeUsbLocked("\u0003")
            // Keep what the capture printed while it was stopping.
            val stopBy = System.currentTimeMillis() + 600L
            while (System.currentTimeMillis() < stopBy) {
                val n = c.bulkTransfer(inp, buf, buf.size, 120)
                if (n > 0) sb.append(String(buf, 0, n, StandardCharsets.UTF_8))
                if (sb.endsWith(">: ")) break
            }
        }

        val cleaned = sb.toString()
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(ansiRegex, "")
            .lines()
            .dropWhile { it.trim().isEmpty() || it.trim() == cleanCmd || it.trim() == ">: $cleanCmd" }
            .dropLastWhile { it.trim().isEmpty() || it.trim() == ">:" }
            .joinToString("\n")
            .trim()

        true to cleaned
    }

    fun fetchOverview(): Pair<Boolean, FlipperOverview> {
        val (okDev, devRaw) = runCli("device_info", 2500L)
        if (!okDev) return false to FlipperOverview()
        val devMap = parseKeyValues(devRaw)

        val (_, pwrRaw) = runCli("power info", 2000L)
        val pwrMap = parseKeyValues(pwrRaw)

        val (_, sdRaw) = runCli("storage info /ext", 2000L)
        val sdMap = parseKeyValues(sdRaw)

        val totalKb = sdMap["total"]?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
        val freeKb = sdMap["free"]?.filter { it.isDigit() }?.toLongOrNull() ?: 0L

        return true to FlipperOverview(
            name = devMap["hardware_name"] ?: "Flipper Zero",
            hardwareModel = devMap["hardware_model"] ?: devMap["hardware_target"] ?: "—",
            firmwareOrigin = devMap["firmware_origin_fork"] ?: "Official",
            firmwareVersion = devMap["firmware_version"] ?: devMap["firmware_commit"] ?: "—",
            firmwareBranch = devMap["firmware_branch"] ?: "—",
            firmwareBuildDate = devMap["firmware_build_date"] ?: "—",
            batteryPercent = pwrMap["charge_level"]?.let { "$it%" } ?: "—",
            batteryState = pwrMap["charge_state"] ?: "—",
            batteryVoltageMv = pwrMap["battery_voltage"] ?: "—",
            batteryTempC = pwrMap["battery_temp"] ?: "—",
            sdTotalKb = totalKb,
            sdFreeKb = freeKb,
        )
    }

    private fun isSafeCliPath(path: String): Boolean =
        path.startsWith("/") && path.none { it == '"' || it == '\\' || it.code < 0x20 || it.code == 0x7F }

    fun listStorage(path: String): Pair<Boolean, List<FlipperEntry>> {
        val safePath = path.trim().ifEmpty { "/ext" }
        if (!isSafeCliPath(safePath)) return false to emptyList()
        val (ok, raw) = runCli("storage list \"$safePath\"", 3000L)
        if (!ok) return false to emptyList()
        val entries = mutableListOf<FlipperEntry>()
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.startsWith("[D] ")) {
                val name = t.removePrefix("[D] ").trim()
                if (name.isNotEmpty()) {
                    entries += FlipperEntry(name, "${safePath.trimEnd('/')}/$name", isDir = true)
                }
            } else if (t.startsWith("[F] ")) {
                val rest = t.removePrefix("[F] ").trim()
                // Format: "<name> <size>b"
                val lastSpace = rest.lastIndexOf(' ')
                if (lastSpace > 0 && rest.endsWith("b")) {
                    val name = rest.substring(0, lastSpace).trim()
                    val size = rest.substring(lastSpace + 1).removeSuffix("b").toLongOrNull() ?: 0L
                    entries += FlipperEntry(name, "${safePath.trimEnd('/')}/$name", isDir = false, sizeBytes = size)
                } else if (rest.isNotEmpty()) {
                    entries += FlipperEntry(rest, "${safePath.trimEnd('/')}/$rest", isDir = false)
                }
            }
        }
        return true to entries.sortedWith(compareBy<FlipperEntry> { !it.isDir }.thenBy { it.name.lowercase() })
    }

    fun readStorageFile(path: String): Pair<Boolean, String> {
        val safePath = path.trim()
        if (!isSafeCliPath(safePath)) return false to "Invalid Flipper storage path."
        val (ok, raw) = runCli("storage read \"$safePath\"", 4000L)
        if (!ok) return false to raw
        val lines = raw.lines()
        val body = if (lines.firstOrNull()?.startsWith("Size:") == true) {
            lines.drop(1).joinToString("\n")
        } else {
            raw
        }
        return true to body
    }

    fun syncClock(): Pair<Boolean, String> {
        val cal = Calendar.getInstance()
        val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(cal.time)
        return runCli("date $ts $dow", 2000L)
    }

    fun transmitIr(signal: IrSignal): Pair<Boolean, String> {
        if (!isUsbConnected()) return false to "Flipper Zero not connected over USB."
        if (signal.patternUs.isEmpty()) return false to "IR signal has empty timings."
        // Firmware syntax (applications/main/infrared/infrared_cli.c): "RAW F:<hz> DC:<0-100>",
        // uppercase, integer duty cycle, single spaces, at most 512 positive timings.
        if (signal.patternUs.size > 512) return false to "IR signal has ${signal.patternUs.size} timings; the Flipper CLI accepts at most 512."
        if (signal.patternUs.any { it <= 0 }) return false to "IR signal has a zero or negative timing."
        if (signal.frequencyHz !in 10_000..56_000) return false to "IR carrier ${signal.frequencyHz} Hz is outside the Flipper's 10-56 kHz range."
        val samples = signal.patternUs.joinToString(" ")
        val cmd = "ir tx RAW F:${signal.frequencyHz} DC:33 $samples"
        val (ok, out) = runCli(cmd, 3000L)
        return if (ok && !out.contains("error", ignoreCase = true) && !out.contains("usage", ignoreCase = true)) {
            true to "Sent ${signal.brand} ${signal.name} via Flipper Zero IR (${signal.frequencyHz} Hz)."
        } else {
            false to "Flipper IR tx failed: ${out.ifBlank { "no response" }}"
        }
    }

    private fun parseKeyValues(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in raw.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).trim().lowercase().replace(' ', '_')
            val v = line.substring(idx + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
        }
        return map
    }

    // ---- BLE GATT Companion ----

    @SuppressLint("MissingPermission")
    fun startBleFlipperScan(
        context: Context,
        onFound: (FlipperBleDevice) -> Unit,
        onError: (String) -> Unit,
    ): ScanCallback? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = mgr?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            onError("Bluetooth LE scanner unavailable. Enable Bluetooth first.")
            return null
        }
        val serialParcel = ParcelUuid(UUID_FLIPPER_SERIAL_SERVICE)
        // Flipper firmware advertises a 16-bit UUID per body colour (black/white/transparent),
        // not the full serial UUID; match those so a renamed Flipper is still found.
        val advParcels = setOf(
            ParcelUuid.fromString("00003081-0000-1000-8000-00805f9b34fb"),
            ParcelUuid.fromString("00003082-0000-1000-8000-00805f9b34fb"),
            ParcelUuid.fromString("00003083-0000-1000-8000-00805f9b34fb"),
        )
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val name = result.scanRecord?.deviceName ?: dev.name ?: ""
                val uuids = result.scanRecord?.serviceUuids.orEmpty()
                val hasSerial = uuids.any { it == serialParcel }
                val flipperAdv = uuids.any { it in advParcels }
                if (hasSerial || flipperAdv || name.contains("Flipper", ignoreCase = true)) {
                    onFound(
                        FlipperBleDevice(
                            name = name.ifBlank { "Flipper Zero" },
                            address = dev.address,
                            rssi = result.rssi,
                            hasSerialUuid = hasSerial,
                        ),
                    )
                }
            }

            override fun onScanFailed(errorCode: Int) {
                onError("BLE scan failed (code $errorCode).")
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        return try {
            scanner.startScan(null, settings, cb)
            cb
        } catch (t: Throwable) {
            onError("BLE scan error: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun stopBleFlipperScan(context: Context, cb: ScanCallback?) {
        if (cb == null) return
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        runCatching { mgr?.adapter?.bluetoothLeScanner?.stopScan(cb) }
    }

    @SuppressLint("MissingPermission")
    fun connectBle(
        context: Context,
        address: String,
        deviceName: String,
        onUpdate: (FlipperBleTelemetry) -> Unit,
    ) {
        disconnectBle()
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val dev = mgr?.adapter?.getRemoteDevice(address)
        if (dev == null) {
            onUpdate(FlipperBleTelemetry(status = "Bluetooth adapter unavailable."))
            return
        }

        var state = FlipperBleTelemetry(
            connected = false,
            deviceName = deviceName,
            address = address,
            status = "Connecting to $deviceName ($address)...",
        )
        onUpdate(state)

        val readQueue = ArrayDeque<BluetoothGattCharacteristic>()

        fun readNext(gatt: BluetoothGatt) {
            val next = readQueue.removeFirstOrNull() ?: return
            runCatching { gatt.readCharacteristic(next) }
        }

        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    state = state.copy(connected = true, status = "Connected via BLE — discovering GATT services...")
                    onUpdate(state)
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    state = state.copy(connected = false, serialServiceReady = false, status = "BLE disconnected.")
                    onUpdate(state)
                    runCatching { gatt.close() }
                    if (activeGatt === gatt) activeGatt = null
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    state = state.copy(status = "GATT service discovery failed ($status).")
                    onUpdate(state)
                    return
                }
                val serialSvc = gatt.getService(UUID_FLIPPER_SERIAL_SERVICE)
                val serialReady = serialSvc?.getCharacteristic(UUID_FLIPPER_SERIAL_RX) != null &&
                    serialSvc.getCharacteristic(UUID_FLIPPER_SERIAL_TX) != null

                readQueue.clear()
                gatt.getService(UUID_BATTERY_SERVICE)?.getCharacteristic(UUID_BATTERY_LEVEL)?.let { readQueue.addLast(it) }
                gatt.getService(UUID_DEVINFO_SERVICE)?.getCharacteristic(UUID_FIRMWARE_REV)?.let { readQueue.addLast(it) }
                gatt.getService(UUID_DEVINFO_SERVICE)?.getCharacteristic(UUID_HARDWARE_REV)?.let { readQueue.addLast(it) }
                gatt.getService(UUID_DEVINFO_SERVICE)?.getCharacteristic(UUID_MANUFACTURER)?.let { readQueue.addLast(it) }

                state = state.copy(
                    serialServiceReady = serialReady,
                    status = if (serialReady) {
                        "BLE connected — Flipper Serial RPC service ready."
                    } else {
                        "BLE connected (pair Flipper in Bluetooth settings for full Serial access)."
                    },
                )
                onUpdate(state)
                readNext(gatt)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    handleRead(characteristic.uuid, characteristic.value ?: ByteArray(0))
                }
                readNext(gatt)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    handleRead(characteristic.uuid, value)
                }
                readNext(gatt)
            }

            private fun handleRead(uuid: UUID, value: ByteArray) {
                state = when (uuid) {
                    UUID_BATTERY_LEVEL -> state.copy(batteryPercent = value.firstOrNull()?.toInt()?.and(0xFF))
                    UUID_FIRMWARE_REV -> state.copy(firmwareRev = String(value, StandardCharsets.UTF_8).trim())
                    UUID_HARDWARE_REV -> state.copy(hardwareRev = String(value, StandardCharsets.UTF_8).trim())
                    UUID_MANUFACTURER -> state.copy(manufacturer = String(value, StandardCharsets.UTF_8).trim())
                    else -> state
                }
                onUpdate(state)
            }
        }

        activeGatt = dev.connectGatt(context, false, cb, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    fun disconnectBle() {
        val g = activeGatt
        activeGatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }
}
