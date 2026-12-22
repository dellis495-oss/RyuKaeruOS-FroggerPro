// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Bluetooth LE diagnostics: interactive GATT explorer (Read/Write/Notify + UUID lookup),
// multi-preset lab beacon advertiser (Custom/iBeacon/Eddystone-URL/Eddystone-UID/AltBeacon),
// and offline BLE chat.
package org.froggerpro.dolphy

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

data class BleDeviceInfo(
    val address: String,
    val name: String,
    val rssi: Int,
    val txPower: Int,
    val connectable: Boolean,
    val manufacturerName: String,
    val manufacturerHex: String,
    val serviceUuids: List<String>,
    val lastSeenMs: Long,
)

data class GattServiceEntry(
    val uuid: String,
    val characteristics: List<GattCharEntry>,
    val name: String = "",
)

data class GattCharEntry(
    val uuid: String,
    val properties: String,
    val valueHex: String = "",
    val serviceUuid: String = "",
    val name: String = "",
    val canRead: Boolean = false,
    val canWrite: Boolean = false,
    val canWriteNoResponse: Boolean = false,
    val canNotify: Boolean = false,
    val valueAscii: String = "",
)

data class GattSessionEvent(
    val id: Long,
    val direction: String, // READ | WRITE | NOTIFY | STATUS
    val uuid: String,
    val label: String,
    val hex: String,
    val ascii: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class BleChatMessage(
    val id: Long,
    val sender: String,
    val text: String,
    val outgoing: Boolean,
    val timestampMs: Long,
)

enum class BleBeaconPreset(val label: String) {
    CUSTOM_MFG("Custom Mfg"),
    IBEACON("iBeacon"),
    EDDYSTONE_URL("Eddystone-URL"),
    EDDYSTONE_UID("Eddystone-UID"),
    ALTBEACON("AltBeacon"),
}

enum class BleTxPower(val label: String, val androidLevel: Int) {
    ULTRA_LOW("Ultra Low", AdvertiseSettings.ADVERTISE_TX_POWER_ULTRA_LOW),
    LOW("Low", AdvertiseSettings.ADVERTISE_TX_POWER_LOW),
    MEDIUM("Medium", AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM),
    HIGH("High", AdvertiseSettings.ADVERTISE_TX_POWER_HIGH),
}

enum class BleAdvMode(val label: String, val androidMode: Int) {
    LOW_POWER("Low Power", AdvertiseSettings.ADVERTISE_MODE_LOW_POWER),
    BALANCED("Balanced", AdvertiseSettings.ADVERTISE_MODE_BALANCED),
    LOW_LATENCY("Low Latency", AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY),
}

object BleEngine {
    // Dedicated service UUID for KaeruDolphy local offline BLE chat.
    val CHAT_SERVICE_UUID: ParcelUuid =
        ParcelUuid.fromString("0000FD01-0000-1000-8000-00805F9B34FB")

    val EDDYSTONE_SERVICE_UUID: ParcelUuid =
        ParcelUuid.fromString("0000FEAA-0000-1000-8000-00805F9B34FB")

    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private val eventIdSeq = java.util.concurrent.atomic.AtomicLong(0L)

    private val COMPANY_IDS = mapOf(
        0x004C to "Apple",
        0x0006 to "Microsoft",
        0x0075 to "Samsung",
        0x00E0 to "Google",
        0x038F to "Xiaomi",
        0x012D to "Sony",
        0x0059 to "Nordic Semiconductor",
        0x02E5 to "Espressif",
        0x0157 to "Anhui Huami",
        0x0087 to "Garmin",
        0x000F to "Broadcom",
        0x000A to "Qualcomm",
        0x067C to "Tile",
        0x0A12 to "Nothing Technology",
        0xFFFF to "Lab / Custom",
    )

    private val GATT_16BIT_NAMES = mapOf(
        // Standard Services
        "1800" to "Generic Access",
        "1801" to "Generic Attribute",
        "1802" to "Immediate Alert",
        "1803" to "Link Loss",
        "1804" to "Tx Power",
        "1805" to "Current Time",
        "1809" to "Health Thermometer",
        "180A" to "Device Information",
        "180D" to "Heart Rate",
        "180F" to "Battery Service",
        "1810" to "Blood Pressure",
        "1812" to "Human Interface Device (HID)",
        "1813" to "Scan Parameters",
        "1814" to "Running Speed & Cadence",
        "1816" to "Cycling Speed & Cadence",
        "181A" to "Environmental Sensing",
        "181C" to "User Data",
        "181D" to "Weight Scale",
        "FEAA" to "Eddystone Beacon",
        "FEAF" to "Fast Pair",
        "FD01" to "KaeruDolphy Chat",
        "3081" to "Flipper Zero (Black)",
        "3082" to "Flipper Zero (White)",
        "3083" to "Flipper Zero (Transparent)",
        // Standard Characteristics
        "2A00" to "Device Name",
        "2A01" to "Appearance",
        "2A04" to "Peripheral Preferred Conn Params",
        "2A05" to "Service Changed",
        "2A06" to "Alert Level",
        "2A07" to "Tx Power Level",
        "2A19" to "Battery Level",
        "2A1C" to "Temperature Measurement",
        "2A23" to "System ID",
        "2A24" to "Model Number",
        "2A25" to "Serial Number",
        "2A26" to "Firmware Revision",
        "2A27" to "Hardware Revision",
        "2A28" to "Software Revision",
        "2A29" to "Manufacturer Name",
        "2A2B" to "Current Time",
        "2A37" to "Heart Rate Measurement",
        "2A38" to "Body Sensor Location",
        "2A4A" to "HID Information",
        "2A4B" to "HID Report Map",
        "2A4C" to "HID Control Point",
        "2A4D" to "HID Report",
        "2A4E" to "HID Protocol Mode",
        "2A50" to "PnP ID",
        "2A6E" to "Temperature",
        "2A6F" to "Humidity",
    )

    private val GATT_128BIT_NAMES = mapOf(
        "6e400001-b5a3-f393-e0a9-e50e24dcca9e" to "Nordic UART Service (NUS)",
        "6e400002-b5a3-f393-e0a9-e50e24dcca9e" to "Nordic UART RX (Write)",
        "6e400003-b5a3-f393-e0a9-e50e24dcca9e" to "Nordic UART TX (Notify)",
        "8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000" to "Flipper Serial Service",
        "19ed82ae-ed21-4c9d-4145-228e62fe0000" to "Flipper Serial RX",
        "19ed82ae-ed21-4c9d-4145-228e61fe0000" to "Flipper Serial TX",
    )

    fun lookupGattUuidName(uuidStr: String): String? {
        val norm = uuidStr.trim().lowercase(Locale.US)
        GATT_128BIT_NAMES[norm]?.let { return it }
        if (norm.length == 4) {
            return GATT_16BIT_NAMES[norm.uppercase(Locale.US)]
        }
        // Standard Bluetooth Base UUID: 0000XXXX-0000-1000-8000-00805f9b34fb
        if (norm.length == 36 && norm.startsWith("0000") && norm.endsWith("-0000-1000-8000-00805f9b34fb")) {
            val shortHex = norm.substring(4, 8).uppercase(Locale.US)
            return GATT_16BIT_NAMES[shortHex]
        }
        return null
    }

    fun shortUuidLabel(uuidStr: String): String {
        val norm = uuidStr.trim().lowercase(Locale.US)
        return if (norm.length == 36 && norm.startsWith("0000") && norm.endsWith("-0000-1000-8000-00805f9b34fb")) {
            "0x${norm.substring(4, 8).uppercase(Locale.US)}"
        } else {
            uuidStr
        }
    }

    fun companyName(id: Int): String = COMPANY_IDS[id] ?: "0x%04X".format(id)

    fun toHex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }

    fun toAscii(bytes: ByteArray): String = buildString(bytes.size) {
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            append(if (c in 0x20..0x7E) c.toChar() else '.')
        }
    }

    fun parseHex(input: String): ByteArray? {
        val clean = input.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    // ---- Standard Beacon Frame Encoders (Pure & Unit-Testable) ----

    /** Apple iBeacon 23-byte manufacturer payload (Company ID 0x004C). */
    fun encodeIBeaconPayload(uuidStr: String, major: Int, minor: Int, txPowerDbm: Int = -59): ByteArray? {
        val uuid = runCatching { UUID.fromString(uuidStr.trim()) }.getOrNull() ?: return null
        val buf = ByteBuffer.allocate(23)
        buf.put(0x02) // iBeacon type
        buf.put(0x15) // Length = 21 bytes
        buf.putLong(uuid.mostSignificantBits)
        buf.putLong(uuid.leastSignificantBits)
        buf.putShort((major and 0xFFFF).toShort())
        buf.putShort((minor and 0xFFFF).toShort())
        buf.put(txPowerDbm.coerceIn(-128, 127).toByte())
        return buf.array()
    }

    private val EDDYSTONE_SCHEMES = listOf(
        "http://www." to 0x00,
        "https://www." to 0x01,
        "http://" to 0x02,
        "https://" to 0x03,
    )

    private val EDDYSTONE_EXPANSIONS = listOf(
        ".com/" to 0x00,
        ".org/" to 0x01,
        ".edu/" to 0x02,
        ".net/" to 0x03,
        ".info/" to 0x04,
        ".biz/" to 0x05,
        ".gov/" to 0x06,
        ".com" to 0x07,
        ".org" to 0x08,
        ".edu" to 0x09,
        ".net" to 0x0A,
        ".info" to 0x0B,
        ".biz" to 0x0C,
        ".gov" to 0x0D,
    )

    /** Eddystone-URL Service Data payload (Service UUID 0xFEAA, max 17 encoded URL bytes). */
    fun encodeEddystoneUrlPayload(url: String, txPowerDbm: Int = -20): ByteArray? {
        val trimmed = url.trim()
        val scheme = EDDYSTONE_SCHEMES.firstOrNull { trimmed.startsWith(it.first, ignoreCase = true) } ?: return null
        var rest = trimmed.substring(scheme.first.length)
        if (rest.isEmpty()) return null

        val encoded = ByteArrayOutputStream()
        var i = 0
        while (i < rest.length) {
            val match = EDDYSTONE_EXPANSIONS.firstOrNull { rest.startsWith(it.first, startIndex = i, ignoreCase = true) }
            if (match != null) {
                encoded.write(match.second)
                i += match.first.length
            } else {
                val ch = rest[i].code
                if (ch !in 0x21..0x7E) return null
                encoded.write(ch)
                i++
            }
        }
        val urlBytes = encoded.toByteArray()
        if (urlBytes.size > 17) return null

        val out = ByteArrayOutputStream()
        out.write(0x10) // Eddystone-URL frame type
        out.write(txPowerDbm.coerceIn(-100, 20) and 0xFF)
        out.write(scheme.second)
        out.write(urlBytes)
        return out.toByteArray()
    }

    /** Eddystone-UID 20-byte Service Data payload (Service UUID 0xFEAA). */
    fun encodeEddystoneUidPayload(namespaceHex: String, instanceHex: String, txPowerDbm: Int = -20): ByteArray? {
        val ns = parseHex(namespaceHex) ?: return null
        val inst = parseHex(instanceHex) ?: return null
        if (ns.size != 10 || inst.size != 6) return null
        val out = ByteArray(20)
        out[0] = 0x00 // Eddystone-UID frame type
        out[1] = txPowerDbm.coerceIn(-100, 20).toByte()
        System.arraycopy(ns, 0, out, 2, 10)
        System.arraycopy(inst, 0, out, 12, 6)
        out[18] = 0x00
        out[19] = 0x00
        return out
    }

    /** AltBeacon 24-byte Manufacturer Data payload (Beacon Code 0xBEAC + 20-byte ID + RefRSSI + MfgReserved). */
    fun encodeAltBeaconPayload(beaconIdHex: String, refRssiDbm: Int = -59, mfgReserved: Int = 0): ByteArray? {
        val idBytes = parseHex(beaconIdHex) ?: return null
        if (idBytes.size != 20) return null
        val out = ByteArray(24)
        out[0] = 0xBE.toByte()
        out[1] = 0xAC.toByte()
        System.arraycopy(idBytes, 0, out, 2, 20)
        out[22] = refRssiDbm.coerceIn(-128, 0).toByte()
        out[23] = (mfgReserved and 0xFF).toByte()
        return out
    }

    fun getAdapter(context: Context): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    @SuppressLint("MissingPermission")
    fun parseScanResult(result: ScanResult): BleDeviceInfo {
        val dev = result.device
        val rec = result.scanRecord
        val name = rec?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { dev?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Unnamed BLE"
        val mfg = rec?.manufacturerSpecificData
        var mfgName = "Unknown"
        var mfgHex = ""
        if (mfg != null && mfg.size() > 0) {
            val id = mfg.keyAt(0)
            val data = mfg.valueAt(0)
            mfgName = companyName(id)
            mfgHex = toHex(data)
        }
        val uuids = rec?.serviceUuids?.map { it.uuid.toString() } ?: emptyList()
        val tx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) result.txPower else ScanResult.TX_POWER_NOT_PRESENT
        val conn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) result.isConnectable else true
        return BleDeviceInfo(
            address = dev?.address ?: "00:00:00:00:00:00",
            name = name,
            rssi = result.rssi,
            txPower = tx,
            connectable = conn,
            manufacturerName = mfgName,
            manufacturerHex = mfgHex,
            serviceUuids = uuids,
            lastSeenMs = System.currentTimeMillis(),
        )
    }

    @SuppressLint("MissingPermission")
    fun startScan(context: Context, onDevice: (BleDeviceInfo) -> Unit, onError: (String) -> Unit): ScanCallback? {
        val adapter = getAdapter(context)
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            onError("Bluetooth adapter is disabled or unavailable.")
            return null
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onDevice(parseScanResult(result))
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onDevice(parseScanResult(it)) }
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
    fun stopScan(context: Context, cb: ScanCallback?) {
        if (cb == null) return
        runCatching { getAdapter(context)?.bluetoothLeScanner?.stopScan(cb) }
    }

    private fun buildServiceList(gatt: BluetoothGatt): List<GattServiceEntry> =
        gatt.services.map { svc ->
            val sUuid = svc.uuid.toString()
            GattServiceEntry(
                uuid = sUuid,
                name = lookupGattUuidName(sUuid) ?: "Custom Service",
                characteristics = svc.characteristics.map { ch ->
                    val cUuid = ch.uuid.toString()
                    val props = ch.properties
                    GattCharEntry(
                        uuid = cUuid,
                        properties = formatProps(props),
                        serviceUuid = sUuid,
                        name = lookupGattUuidName(cUuid) ?: "Characteristic",
                        canRead = (props and BluetoothGattCharacteristic.PROPERTY_READ) != 0,
                        canWrite = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0,
                        canWriteNoResponse = (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0,
                        canNotify = (props and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0,
                    )
                },
            )
        }

    @SuppressLint("MissingPermission")
    fun inspectGatt(
        context: Context,
        address: String,
        onResult: (List<GattServiceEntry>, String?) -> Unit,
    ): BluetoothGatt? {
        val adapter = getAdapter(context) ?: run {
            onResult(emptyList(), "Bluetooth unavailable.")
            return null
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: run {
            onResult(emptyList(), "Invalid Bluetooth address.")
            return null
        }
        return try {
            device.connectGatt(context, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        gatt.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            onResult(emptyList(), "GATT disconnected (status $status).")
                        }
                        runCatching { gatt.close() }
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        onResult(emptyList(), "Service discovery failed ($status).")
                        runCatching { gatt.close() }
                        return
                    }
                    onResult(buildServiceList(gatt), null)
                    runCatching { gatt.disconnect(); gatt.close() }
                }
            })
        } catch (t: Throwable) {
            onResult(emptyList(), "GATT connect error: ${t.message}")
            null
        }
    }

    /** Persistent interactive GATT session supporting Read, Write, and Notify/Indicate toggles. */
    @SuppressLint("MissingPermission")
    fun connectInteractiveGatt(
        context: Context,
        address: String,
        onServices: (List<GattServiceEntry>) -> Unit,
        onEvent: (GattSessionEvent) -> Unit,
        onStateChange: (connected: Boolean, message: String) -> Unit,
    ): BluetoothGatt? {
        val adapter = getAdapter(context) ?: run {
            onStateChange(false, "Bluetooth unavailable.")
            return null
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: run {
            onStateChange(false, "Invalid Bluetooth address.")
            return null
        }

        fun emitValue(direction: String, uuid: UUID, value: ByteArray) {
            val u = uuid.toString()
            onEvent(
                GattSessionEvent(
                    id = eventIdSeq.incrementAndGet(),
                    direction = direction,
                    uuid = u,
                    label = lookupGattUuidName(u) ?: shortUuidLabel(u),
                    hex = toHex(value),
                    ascii = toAscii(value),
                ),
            )
        }

        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onStateChange(true, "Connected to $address — discovering GATT services...")
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    onStateChange(false, "GATT disconnected from $address (status $status).")
                    runCatching { gatt.close() }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onStateChange(true, "GATT service discovery failed ($status).")
                    return
                }
                val svcs = buildServiceList(gatt)
                onServices(svcs)
                onStateChange(true, "Interactive GATT ready: ${svcs.size} service(s) on $address.")
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    @Suppress("DEPRECATION")
                    emitValue("READ", characteristic.uuid, characteristic.value ?: ByteArray(0))
                } else {
                    onStateChange(true, "Read failed (${shortUuidLabel(characteristic.uuid.toString())}): status $status")
                }
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    emitValue("READ", characteristic.uuid, value)
                } else {
                    onStateChange(true, "Read failed (${shortUuidLabel(characteristic.uuid.toString())}): status $status")
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                val u = characteristic.uuid.toString()
                val label = lookupGattUuidName(u) ?: shortUuidLabel(u)
                onStateChange(
                    true,
                    if (status == BluetoothGatt.GATT_SUCCESS) "Write ACK on $label." else "Write failed on $label (status $status).",
                )
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                @Suppress("DEPRECATION")
                emitValue("NOTIFY", characteristic.uuid, characteristic.value ?: ByteArray(0))
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                emitValue("NOTIFY", characteristic.uuid, value)
            }
        }

        return try {
            device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        } catch (t: Throwable) {
            onStateChange(false, "GATT connect error: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun readCharacteristic(gatt: BluetoothGatt?, serviceUuid: String, charUuid: String): Boolean {
        val g = gatt ?: return false
        val ch = runCatching {
            g.getService(UUID.fromString(serviceUuid))?.getCharacteristic(UUID.fromString(charUuid))
        }.getOrNull() ?: return false
        return runCatching { g.readCharacteristic(ch) }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun writeCharacteristic(
        gatt: BluetoothGatt?,
        serviceUuid: String,
        charUuid: String,
        data: ByteArray,
        writeNoResponse: Boolean = false,
    ): Boolean {
        val g = gatt ?: return false
        val ch = runCatching {
            g.getService(UUID.fromString(serviceUuid))?.getCharacteristic(UUID.fromString(charUuid))
        }.getOrNull() ?: return false
        val writeType = if (writeNoResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, data, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.value = data
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun toggleNotify(gatt: BluetoothGatt?, serviceUuid: String, charUuid: String, enable: Boolean): Boolean {
        val g = gatt ?: return false
        val ch = runCatching {
            g.getService(UUID.fromString(serviceUuid))?.getCharacteristic(UUID.fromString(charUuid))
        }.getOrNull() ?: return false
        val localOk = runCatching { g.setCharacteristicNotification(ch, enable) }.getOrDefault(false)
        val cccd = ch.getDescriptor(CCCD_UUID) ?: return localOk
        val isIndicate = (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 &&
            (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
        val descVal = when {
            !enable -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            isIndicate -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, descVal) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = descVal
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }.getOrDefault(localOk)
    }

    @SuppressLint("MissingPermission")
    fun disconnectGatt(gatt: BluetoothGatt?) {
        if (gatt == null) return
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }

    private fun formatProps(props: Int): String {
        val p = mutableListOf<String>()
        if (props and BluetoothGattCharacteristic.PROPERTY_READ != 0) p += "READ"
        if (props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) p += "WRITE"
        if (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) p += "WRITE_NR"
        if (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) p += "NOTIFY"
        if (props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) p += "INDICATE"
        return if (p.isEmpty()) "0x%X".format(props) else p.joinToString(", ")
    }

    @SuppressLint("MissingPermission")
    fun startCustomBeacon(
        context: Context,
        manufacturerId: Int,
        payload: ByteArray,
        includeName: Boolean,
        txPowerLevel: Int = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
        advertiseMode: Int = AdvertiseSettings.ADVERTISE_MODE_BALANCED,
        onStatus: (Boolean, String) -> Unit,
    ): AdvertiseCallback? {
        val adapter = getAdapter(context)
        val adv = adapter?.bluetoothLeAdvertiser
        if (adapter == null || !adapter.isEnabled || adv == null) {
            onStatus(false, "BLE advertising is unsupported or Bluetooth is off.")
            return null
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(advertiseMode)
            .setTxPowerLevel(txPowerLevel)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(includeName)
            .addManufacturerData(manufacturerId and 0xFFFF, payload)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                onStatus(true, "Beacon active (mfg 0x%04X, %d bytes).".format(manufacturerId and 0xFFFF, payload.size))
            }

            override fun onStartFailure(errorCode: Int) {
                onStatus(false, "Beacon failed (code $errorCode).")
            }
        }
        return try {
            adv.startAdvertising(settings, data, cb)
            cb
        } catch (t: Throwable) {
            onStatus(false, "Advertise error: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun startServiceDataBeacon(
        context: Context,
        serviceUuid: ParcelUuid,
        serviceData: ByteArray,
        includeName: Boolean = false,
        txPowerLevel: Int = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
        advertiseMode: Int = AdvertiseSettings.ADVERTISE_MODE_BALANCED,
        label: String = "Eddystone",
        onStatus: (Boolean, String) -> Unit,
    ): AdvertiseCallback? {
        val adapter = getAdapter(context)
        val adv = adapter?.bluetoothLeAdvertiser
        if (adapter == null || !adapter.isEnabled || adv == null) {
            onStatus(false, "BLE advertising is unsupported or Bluetooth is off.")
            return null
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(advertiseMode)
            .setTxPowerLevel(txPowerLevel)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(includeName)
            .addServiceUuid(serviceUuid)
            .addServiceData(serviceUuid, serviceData)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                onStatus(true, "$label beacon active (${serviceData.size} bytes).")
            }

            override fun onStartFailure(errorCode: Int) {
                onStatus(false, "$label beacon failed (code $errorCode).")
            }
        }
        return try {
            adv.startAdvertising(settings, data, cb)
            cb
        } catch (t: Throwable) {
            onStatus(false, "Advertise error: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun stopAdvertise(context: Context, cb: AdvertiseCallback?) {
        if (cb == null) return
        runCatching { getAdapter(context)?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
    }

    // Broadcast a short offline BLE chat message inside service data (max ~20 bytes UTF-8 per frame).
    @SuppressLint("MissingPermission")
    fun broadcastChatFrame(
        context: Context,
        sender: String,
        message: String,
        onDone: (Boolean, String) -> Unit,
    ): AdvertiseCallback? {
        val adapter = getAdapter(context)
        val adv = adapter?.bluetoothLeAdvertiser
        if (adapter == null || !adapter.isEnabled || adv == null) {
            onDone(false, "BLE advertising unavailable.")
            return null
        }
        val cleanSender = sender.take(6)
        val raw = "$cleanSender:$message".toByteArray(StandardCharsets.UTF_8)
        val payload = if (raw.size > 20) raw.copyOf(20) else raw
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(1800)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(CHAT_SERVICE_UUID, payload)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                onDone(true, "Sent")
            }

            override fun onStartFailure(errorCode: Int) {
                onDone(false, "Send failed ($errorCode)")
            }
        }
        return try {
            adv.startAdvertising(settings, data, cb)
            cb
        } catch (t: Throwable) {
            onDone(false, "Chat TX error: ${t.message}")
            null
        }
    }

    fun decodeChatFrame(result: ScanResult): Pair<String, String>? {
        val data = result.scanRecord?.getServiceData(CHAT_SERVICE_UUID) ?: return null
        if (data.isEmpty()) return null
        val text = String(data, StandardCharsets.UTF_8)
        val idx = text.indexOf(':')
        return if (idx > 0) {
            text.substring(0, idx) to text.substring(idx + 1)
        } else {
            (result.device?.address?.takeLast(5) ?: "Peer") to text
        }
    }

    @Suppress("unused")
    fun randomServiceUuid(): UUID = UUID.randomUUID()
}
