// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Bluetooth LE diagnostics: GATT scanner, custom lab beacon advertiser, and offline BLE chat.
package org.froggerpro.dolphy

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import java.nio.charset.StandardCharsets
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
)

data class GattCharEntry(
    val uuid: String,
    val properties: String,
    val valueHex: String = "",
)

data class BleChatMessage(
    val id: Long,
    val sender: String,
    val text: String,
    val outgoing: Boolean,
    val timestampMs: Long,
)

object BleEngine {
    // Dedicated service UUID for KaeruDolphy local offline BLE chat.
    val CHAT_SERVICE_UUID: ParcelUuid =
        ParcelUuid.fromString("0000FD01-0000-1000-8000-00805F9B34FB")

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

    fun companyName(id: Int): String = COMPANY_IDS[id] ?: "0x%04X".format(id)

    fun toHex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }

    fun parseHex(input: String): ByteArray? {
        val clean = input.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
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
                    val list = gatt.services.map { svc ->
                        GattServiceEntry(
                            uuid = svc.uuid.toString(),
                            characteristics = svc.characteristics.map { ch ->
                                GattCharEntry(
                                    uuid = ch.uuid.toString(),
                                    properties = formatProps(ch.properties),
                                )
                            },
                        )
                    }
                    onResult(list, null)
                    runCatching { gatt.disconnect(); gatt.close() }
                }
            })
        } catch (t: Throwable) {
            onResult(emptyList(), "GATT connect error: ${t.message}")
            null
        }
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
        onStatus: (Boolean, String) -> Unit,
    ): AdvertiseCallback? {
        val adapter = getAdapter(context)
        val adv = adapter?.bluetoothLeAdvertiser
        if (adapter == null || !adapter.isEnabled || adv == null) {
            onStatus(false, "BLE advertising is unsupported or Bluetooth is off.")
            return null
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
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
