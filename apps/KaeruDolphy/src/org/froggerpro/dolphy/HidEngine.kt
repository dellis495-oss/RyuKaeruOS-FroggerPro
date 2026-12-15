// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Bluetooth HID Device (Keyboard + Mouse + Consumer Media) and USB Gadget (/dev/hidg0)
// keyboard/macro remote with multi-layout keymaps, speed profiles, and extended DuckyScript.
package org.froggerpro.dolphy

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.Executors
import kotlin.random.Random

enum class HidKeyboardLayout(val label: String) {
    US_QWERTY("US-QWERTY"),
    UK_QWERTY("UK-QWERTY"),
    DE_QWERTZ("DE-QWERTZ"),
    FR_AZERTY("FR-AZERTY"),
    ES_QWERTY("ES-QWERTY"),
}

enum class HidSpeedProfile(
    val label: String,
    val holdMs: Long,
    val interKeyMs: Long,
    val defaultDelayMs: Long,
    val jitterMs: Long = 0L,
) {
    FAST("Fast 10ms", holdMs = 10L, interKeyMs = 8L, defaultDelayMs = 20L),
    NORMAL("Normal 25ms", holdMs = 25L, interKeyMs = 18L, defaultDelayMs = 40L),
    HUMAN("Human-like 55ms", holdMs = 55L, interKeyMs = 45L, defaultDelayMs = 80L, jitterMs = 25L),
    SLOW_BIOS("Slow / BIOS 110ms", holdMs = 110L, interKeyMs = 90L, defaultDelayMs = 150L),
}

enum class HidMediaKey(val label: String, val consumerUsage: Int, val usbFallbackKeycode: Int) {
    PLAY_PAUSE("Play / Pause", 0x00CD, 0x00),
    MUTE("Mute", 0x00E2, 0x7F),
    VOL_UP("Vol +", 0x00E9, 0x80),
    VOL_DOWN("Vol -", 0x00EA, 0x81),
}

sealed class DuckyParsedOp {
    object CommentOrEmpty : DuckyParsedOp()
    data class DefaultDelay(val ms: Long) : DuckyParsedOp()
    data class Delay(val ms: Long) : DuckyParsedOp()
    data class Pause(val ms: Long) : DuckyParsedOp()
    data class TypeString(val text: String, val enter: Boolean) : DuckyParsedOp()
    data class Repeat(val count: Int) : DuckyParsedOp()
    data class KeyCombo(val modifier: Int, val keycode: Int, val raw: String) : DuckyParsedOp()
    data class HoldKey(val modifier: Int, val keycode: Int, val raw: String) : DuckyParsedOp()
    object ReleaseAll : DuckyParsedOp()
    data class Media(val key: HidMediaKey) : DuckyParsedOp()
}

object HidEngine {
    const val REPORT_ID_KEYBOARD = 1
    const val REPORT_ID_MOUSE = 2
    const val REPORT_ID_CONSUMER = 3

    private const val MOD_CTRL = 0x01
    private const val MOD_SHIFT = 0x02
    private const val MOD_ALT = 0x04
    private const val MOD_GUI = 0x08
    private const val MOD_ALTGR = 0x40

    // Standard composite USB HID descriptor:
    // Report ID 1 = 8-byte Keyboard (usage 0x00..0x81 incl. ISO 0x64 & volume keys)
    // Report ID 2 = 4-byte Relative Mouse
    // Report ID 3 = 2-byte Consumer Control (Media Play/Mute/Vol+/-)
    private val HID_DESCRIPTOR = byteArrayOf(
        // Keyboard (Report ID 1)
        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01,
        0x85.toByte(), REPORT_ID_KEYBOARD.toByte(),
        0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(),
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x26, 0x81.toByte(), 0x00,
        0x05, 0x07, 0x19, 0x00, 0x29, 0x81.toByte(), 0x81.toByte(), 0x00,
        0xC0.toByte(),
        // Mouse (Report ID 2)
        0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01,
        0x85.toByte(), REPORT_ID_MOUSE.toByte(),
        0x09, 0x01, 0xA1.toByte(), 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
        0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x01,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
        0x15, 0x81.toByte(), 0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06,
        0xC0.toByte(), 0xC0.toByte(),
        // Consumer Control (Report ID 3)
        0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01,
        0x85.toByte(), REPORT_ID_CONSUMER.toByte(),
        0x19, 0x00, 0x2A, 0x3C, 0x02,
        0x15, 0x00, 0x26, 0x3C, 0x02,
        0x95.toByte(), 0x01, 0x75, 0x10, 0x81.toByte(), 0x00,
        0xC0.toByte(),
    )

    private var hidProfile: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun postStatus(onStatus: (String) -> Unit, msg: String) {
        mainHandler.post { onStatus(msg) }
    }

    private fun hasBtConnect(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 31 ||
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun isBtConnected(): Boolean = hidProfile != null && connectedHost != null
    fun connectedHostName(): String = runCatching { connectedHost?.name ?: connectedHost?.address }.getOrNull() ?: "None"
    fun hasUsbHidGadget(): Boolean = File("/dev/hidg0").exists()

    @SuppressLint("MissingPermission")
    fun bondedDevices(context: Context): List<BluetoothDevice> {
        if (!hasBtConnect(context)) return emptyList()
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return runCatching { mgr?.adapter?.bondedDevices?.toList() }.getOrNull() ?: emptyList()
    }

    @SuppressLint("MissingPermission")
    fun registerBtHid(context: Context, onStatus: (String) -> Unit) {
        if (!hasBtConnect(context)) {
            postStatus(onStatus, "Bluetooth Connect permission required. Grant Bluetooth permissions first.")
            return
        }
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = mgr?.adapter
        if (adapter == null || !adapter.isEnabled) {
            postStatus(onStatus, "Bluetooth is disabled.")
            return
        }
        if (hidProfile != null) {
            postStatus(onStatus, "BT HID already registered. Select a paired host to connect.")
            return
        }
        runCatching {
            val bound = adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val hid = proxy as BluetoothHidDevice
                    hidProfile = hid
                    val sdp = BluetoothHidDeviceAppSdpSettings(
                        "KaeruDolphy HID",
                        "Ryū KaeruOS Wireless Keyboard & Mouse",
                        "Ryū KaeruOS",
                        BluetoothHidDevice.SUBCLASS1_COMBO,
                        HID_DESCRIPTOR,
                    )
                    runCatching {
                        val accepted = hid.registerApp(sdp, null, null, executor, object : BluetoothHidDevice.Callback() {
                            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                                postStatus(onStatus, if (registered) "BT HID profile registered. Select a paired host to connect." else "BT HID unregistered.")
                            }

                            override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
                                val label = runCatching { device.name ?: device.address }.getOrNull() ?: "host"
                                when (state) {
                                    BluetoothProfile.STATE_CONNECTED -> {
                                        connectedHost = device
                                        postStatus(onStatus, "Connected to $label.")
                                    }
                                    BluetoothProfile.STATE_DISCONNECTED -> {
                                        if (connectedHost?.address == device.address) connectedHost = null
                                        postStatus(onStatus, "Disconnected from $label.")
                                    }
                                }
                            }
                        })
                        if (!accepted) {
                            hidProfile = null // allow a retry
                            postStatus(onStatus, "BT HID registration refused — another app may already be acting as a Bluetooth keyboard. Close it (or toggle Bluetooth) and retry.")
                        }
                    }.onFailure { e ->
                        postStatus(onStatus, "BT HID registration failed: ${e.message}")
                    }
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile == BluetoothProfile.HID_DEVICE) {
                        hidProfile = null
                        connectedHost = null
                        postStatus(onStatus, "BT HID service disconnected.")
                    }
                }
            }, BluetoothProfile.HID_DEVICE)
            if (!bound) {
                postStatus(onStatus, "This build has the Bluetooth HID Device profile disabled (bluetooth.profile.hid.device.enabled).")
            }
        }.onFailure { e ->
            postStatus(onStatus, "BT HID unavailable: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun connectBtHost(device: BluetoothDevice): Boolean {
        return runCatching { hidProfile?.connect(device) == true }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun disconnectBtHost() {
        val host = connectedHost ?: return
        runCatching { hidProfile?.disconnect(host) }
        connectedHost = null
    }

    @SuppressLint("MissingPermission")
    fun sendMouseMove(dx: Int, dy: Int, buttons: Int = 0, wheel: Int = 0): Boolean {
        val hid = hidProfile ?: return false
        val host = connectedHost ?: return false
        val report = byteArrayOf(
            buttons.toByte(),
            dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(),
            wheel.coerceIn(-127, 127).toByte(),
        )
        return runCatching { hid.sendReport(host, REPORT_ID_MOUSE, report) }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun sendConsumerReport(usage: Int): Boolean {
        val hid = hidProfile ?: return false
        val host = connectedHost ?: return false
        val report = byteArrayOf((usage and 0xFF).toByte(), ((usage ushr 8) and 0xFF).toByte())
        return runCatching { hid.sendReport(host, REPORT_ID_CONSUMER, report) }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun sendKeyReport(modifier: Int, keycode: Int, useUsbGadget: Boolean): Boolean {
        val report = byteArrayOf(modifier.toByte(), 0, keycode.toByte(), 0, 0, 0, 0, 0)
        return if (useUsbGadget) {
            writeUsbHidg0(report)
        } else {
            val hid = hidProfile ?: return false
            val host = connectedHost ?: return false
            runCatching { hid.sendReport(host, REPORT_ID_KEYBOARD, report) }.getOrDefault(false)
        }
    }

    // ---- USB gadget keyboard (/dev/hidg0) ----
    private val gadgetLock = Any()
    private var gadgetProc: Process? = null

    private fun ensureGadgetWriter(): Process? {
        gadgetProc?.let { if (it.isAlive) return it }
        gadgetProc = null
        if (!hasUsbHidGadget()) return null
        return runCatching {
            val p = ProcessBuilder("su", "-c", "exec dd of=/dev/hidg0 bs=8 conv=notrunc 2>/dev/null")
                .redirectErrorStream(true)
                .start()
            Thread {
                runCatching { p.inputStream.use { inp -> val b = ByteArray(256); while (inp.read(b) >= 0) Unit } }
            }.apply { isDaemon = true; start() }
            if (p.waitFor(150, java.util.concurrent.TimeUnit.MILLISECONDS)) null else p
        }.getOrNull().also { gadgetProc = it }
    }

    private fun writeUsbHidg0(report: ByteArray): Boolean = synchronized(gadgetLock) {
        repeat(2) {
            val p = ensureGadgetWriter() ?: return false
            try {
                p.outputStream.write(report)
                p.outputStream.flush()
                return true
            } catch (_: java.io.IOException) {
                runCatching { p.destroyForcibly() }
                gadgetProc = null
            }
        }
        false
    }

    /** Release /dev/hidg0 (leaving the HID screen, switching gadget mode). Sends key-up first. */
    fun closeUsbGadget(): Unit = synchronized(gadgetLock) {
        val p = gadgetProc ?: return
        runCatching {
            p.outputStream.write(ByteArray(8))
            p.outputStream.flush()
            p.outputStream.close()
        }
        if (runCatching { !p.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(true)) {
            runCatching { p.destroyForcibly() }
        }
        gadgetProc = null
    }

    suspend fun tapKey(
        modifier: Int,
        keycode: Int,
        useUsbGadget: Boolean,
        holdMs: Long = 22,
        interKeyMs: Long = 18,
    ) {
        if (useUsbGadget) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                sendKeyReport(modifier, keycode, true)
            }
            delay(holdMs)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                sendKeyReport(0, 0, true)
            }
        } else {
            sendKeyReport(modifier, keycode, false)
            delay(holdMs)
            sendKeyReport(0, 0, false)
        }
        if (interKeyMs > 0) delay(interKeyMs)
    }

    suspend fun tapMediaKey(mediaKey: HidMediaKey, useUsbGadget: Boolean, holdMs: Long = 30) {
        if (useUsbGadget) {
            if (mediaKey.usbFallbackKeycode != 0) {
                tapKey(0, mediaKey.usbFallbackKeycode, true, holdMs = holdMs)
            }
        } else {
            sendConsumerReport(mediaKey.consumerUsage)
            delay(holdMs)
            sendConsumerReport(0)
            delay(20)
        }
    }

    suspend fun typeText(
        text: String,
        useUsbGadget: Boolean,
        layout: HidKeyboardLayout = HidKeyboardLayout.US_QWERTY,
        speed: HidSpeedProfile = HidSpeedProfile.NORMAL,
    ) {
        for (ch in text) {
            val (mod, code) = charToHid(ch, layout) ?: continue
            val jitter = if (speed.jitterMs > 0) Random.nextLong(0L, speed.jitterMs + 1L) else 0L
            tapKey(mod, code, useUsbGadget, holdMs = speed.holdMs, interKeyMs = speed.interKeyMs + jitter)
        }
    }

    fun parseComboTokens(tokens: List<String>, layout: HidKeyboardLayout = HidKeyboardLayout.US_QWERTY): Pair<Int, Int> {
        var mod = 0
        var key = 0
        for (tok in tokens) {
            when (tok.uppercase()) {
                "CTRL", "CONTROL" -> mod = mod or MOD_CTRL
                "SHIFT" -> mod = mod or MOD_SHIFT
                "ALT" -> mod = mod or MOD_ALT
                "ALTGR", "RALT" -> mod = mod or MOD_ALTGR
                "GUI", "WINDOWS", "SUPER", "META" -> mod = mod or MOD_GUI
                "ENTER", "RETURN" -> key = 0x28
                "ESC", "ESCAPE" -> key = 0x29
                "BACKSPACE" -> key = 0x2A
                "TAB" -> key = 0x2B
                "SPACE" -> key = 0x2C
                "CAPSLOCK" -> key = 0x39
                "PRINTSCREEN" -> key = 0x46
                "INSERT" -> key = 0x49
                "HOME" -> key = 0x4A
                "PAGEUP" -> key = 0x4B
                "DELETE", "DEL" -> key = 0x4C
                "END" -> key = 0x4D
                "PAGEDOWN" -> key = 0x4E
                "RIGHT", "RIGHTARROW" -> key = 0x4F
                "LEFT", "LEFTARROW" -> key = 0x50
                "DOWN", "DOWNARROW" -> key = 0x51
                "UP", "UPARROW" -> key = 0x52
                "F1" -> key = 0x3A
                "F2" -> key = 0x3B
                "F3" -> key = 0x3C
                "F4" -> key = 0x3D
                "F5" -> key = 0x3E
                "F6" -> key = 0x3F
                "F7" -> key = 0x40
                "F8" -> key = 0x41
                "F9" -> key = 0x42
                "F10" -> key = 0x43
                "F11" -> key = 0x44
                "F12" -> key = 0x45
                else -> if (tok.length == 1) {
                    charToHid(tok[0], layout)?.let { (m, k) ->
                        // Keep explicit modifiers if character is uppercase/shifted only when no modifier given
                        if (mod == 0) mod = mod or m
                        key = k
                    }
                }
            }
        }
        return mod to key
    }

    fun parseDuckyCommand(rawLine: String, layout: HidKeyboardLayout = HidKeyboardLayout.US_QWERTY): DuckyParsedOp {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("REM ", ignoreCase = true) || line.equals("REM", ignoreCase = true)) {
            return DuckyParsedOp.CommentOrEmpty
        }
        val upper = line.uppercase()
        return when {
            upper.startsWith("DEFAULT_DELAY ") || upper.startsWith("DEFAULTDELAY ") -> {
                val ms = line.substringAfter(' ').trim().toLongOrNull()?.coerceIn(0, 5000) ?: 40L
                DuckyParsedOp.DefaultDelay(ms)
            }
            upper.startsWith("DELAY ") -> {
                val ms = line.substringAfter(' ').trim().toLongOrNull()?.coerceIn(1, 30000) ?: 100L
                DuckyParsedOp.Delay(ms)
            }
            upper == "PAUSE" || upper.startsWith("PAUSE ") -> {
                val arg = line.substringAfter(' ', "").trim()
                val ms = if (arg.isEmpty()) 500L else (arg.toLongOrNull()?.coerceIn(1, 30000) ?: 500L)
                DuckyParsedOp.Pause(ms)
            }
            upper.startsWith("STRINGLN ") -> DuckyParsedOp.TypeString(line.substring(9), enter = true)
            upper.startsWith("STRING ") -> DuckyParsedOp.TypeString(line.substring(7), enter = false)
            upper.startsWith("REPEAT ") -> {
                val count = line.substringAfter(' ').trim().toIntOrNull()?.coerceIn(1, 50) ?: 1
                DuckyParsedOp.Repeat(count)
            }
            upper.startsWith("HOLD ") -> {
                val target = line.substring(5).trim()
                val (m, k) = parseComboTokens(target.split(Regex("\\s+")), layout)
                DuckyParsedOp.HoldKey(m, k, target)
            }
            upper == "RELEASE" || upper.startsWith("RELEASE ") -> DuckyParsedOp.ReleaseAll
            upper == "MEDIA_PLAY" -> DuckyParsedOp.Media(HidMediaKey.PLAY_PAUSE)
            upper == "MEDIA_MUTE" -> DuckyParsedOp.Media(HidMediaKey.MUTE)
            upper == "MEDIA_VOL_UP" -> DuckyParsedOp.Media(HidMediaKey.VOL_UP)
            upper == "MEDIA_VOL_DOWN" -> DuckyParsedOp.Media(HidMediaKey.VOL_DOWN)
            else -> {
                val (m, k) = parseComboTokens(line.split(Regex("\\s+")), layout)
                DuckyParsedOp.KeyCombo(m, k, line)
            }
        }
    }

    // Execute standard & extended DuckyScript automation macros.
    suspend fun runMacroScript(
        script: String,
        useUsbGadget: Boolean,
        layout: HidKeyboardLayout = HidKeyboardLayout.US_QWERTY,
        speed: HidSpeedProfile = HidSpeedProfile.NORMAL,
        onLine: (String) -> Unit,
    ) {
        var defaultDelay = speed.defaultDelayMs
        var lastExecOp: DuckyParsedOp? = null
        var heldActive = false

        suspend fun executeOp(op: DuckyParsedOp) {
            when (op) {
                is DuckyParsedOp.CommentOrEmpty -> Unit
                is DuckyParsedOp.DefaultDelay -> {
                    defaultDelay = op.ms
                }
                is DuckyParsedOp.Delay -> {
                    onLine("Delay ${op.ms}ms")
                    delay(op.ms)
                }
                is DuckyParsedOp.Pause -> {
                    onLine("Pause ${op.ms}ms")
                    delay(op.ms)
                }
                is DuckyParsedOp.TypeString -> {
                    onLine(if (op.enter) "Type + Enter [${layout.label}]: ${op.text}" else "Type [${layout.label}]: ${op.text}")
                    typeText(op.text, useUsbGadget, layout, speed)
                    if (op.enter) tapKey(0, 0x28, useUsbGadget, holdMs = speed.holdMs, interKeyMs = speed.interKeyMs)
                    lastExecOp = op
                }
                is DuckyParsedOp.HoldKey -> {
                    onLine("Hold: ${op.raw}")
                    if (useUsbGadget) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            sendKeyReport(op.modifier, op.keycode, true)
                        }
                    } else {
                        sendKeyReport(op.modifier, op.keycode, false)
                    }
                    heldActive = true
                    lastExecOp = op
                }
                is DuckyParsedOp.ReleaseAll -> {
                    onLine("Release keys")
                    if (useUsbGadget) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            sendKeyReport(0, 0, true)
                        }
                    } else {
                        sendKeyReport(0, 0, false)
                    }
                    heldActive = false
                    lastExecOp = op
                }
                is DuckyParsedOp.Media -> {
                    onLine("Media: ${op.key.label}")
                    tapMediaKey(op.key, useUsbGadget, holdMs = speed.holdMs.coerceAtLeast(25L))
                    lastExecOp = op
                }
                is DuckyParsedOp.KeyCombo -> {
                    onLine("Key: ${op.raw}")
                    tapKey(op.modifier, op.keycode, useUsbGadget, holdMs = speed.holdMs, interKeyMs = speed.interKeyMs)
                    lastExecOp = op
                }
                is DuckyParsedOp.Repeat -> {
                    val prev = lastExecOp ?: return
                    repeat(op.count) {
                        executeOp(prev)
                        if (defaultDelay > 0) delay(defaultDelay)
                    }
                }
            }
        }

        try {
            for (raw in script.lines()) {
                val op = parseDuckyCommand(raw, layout)
                if (op is DuckyParsedOp.CommentOrEmpty) continue
                executeOp(op)
                if (defaultDelay > 0) delay(defaultDelay)
            }
        } finally {
            // Ensure no key remains stuck held if script ends or cancels mid-HOLD.
            if (heldActive) {
                if (useUsbGadget) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        sendKeyReport(0, 0, true)
                    }
                } else {
                    sendKeyReport(0, 0, false)
                }
            }
        }
        onLine("Macro complete (${layout.label} · ${speed.label}).")
    }

    fun charToHid(ch: Char, layout: HidKeyboardLayout = HidKeyboardLayout.US_QWERTY): Pair<Int, Int>? = when (layout) {
        HidKeyboardLayout.US_QWERTY -> charToUsHid(ch)
        HidKeyboardLayout.UK_QWERTY -> charToUkHid(ch)
        HidKeyboardLayout.DE_QWERTZ -> charToDeHid(ch)
        HidKeyboardLayout.FR_AZERTY -> charToFrHid(ch)
        HidKeyboardLayout.ES_QWERTY -> charToEsHid(ch)
    }

    private fun charToUsHid(ch: Char): Pair<Int, Int>? = when (ch) {
        in 'a'..'z' -> 0x00 to (0x04 + (ch - 'a'))
        in 'A'..'Z' -> MOD_SHIFT to (0x04 + (ch - 'A'))
        in '1'..'9' -> 0x00 to (0x1E + (ch - '1'))
        '0' -> 0x00 to 0x27
        '\n' -> 0x00 to 0x28
        '\t' -> 0x00 to 0x2B
        ' ' -> 0x00 to 0x2C
        '-' -> 0x00 to 0x2D
        '_' -> MOD_SHIFT to 0x2D
        '=' -> 0x00 to 0x2E
        '+' -> MOD_SHIFT to 0x2E
        '[' -> 0x00 to 0x2F
        '{' -> MOD_SHIFT to 0x2F
        ']' -> 0x00 to 0x30
        '}' -> MOD_SHIFT to 0x30
        '\\' -> 0x00 to 0x31
        '|' -> MOD_SHIFT to 0x31
        ';' -> 0x00 to 0x33
        ':' -> MOD_SHIFT to 0x33
        '\'' -> 0x00 to 0x34
        '"' -> MOD_SHIFT to 0x34
        '`' -> 0x00 to 0x35
        '~' -> MOD_SHIFT to 0x35
        ',' -> 0x00 to 0x36
        '<' -> MOD_SHIFT to 0x36
        '.' -> 0x00 to 0x37
        '>' -> MOD_SHIFT to 0x37
        '/' -> 0x00 to 0x38
        '?' -> MOD_SHIFT to 0x38
        '!' -> MOD_SHIFT to 0x1E
        '@' -> MOD_SHIFT to 0x1F
        '#' -> MOD_SHIFT to 0x20
        '$' -> MOD_SHIFT to 0x21
        '%' -> MOD_SHIFT to 0x22
        '^' -> MOD_SHIFT to 0x23
        '&' -> MOD_SHIFT to 0x24
        '*' -> MOD_SHIFT to 0x25
        '(' -> MOD_SHIFT to 0x26
        ')' -> MOD_SHIFT to 0x27
        else -> null
    }

    private fun charToUkHid(ch: Char): Pair<Int, Int>? = when (ch) {
        '"' -> MOD_SHIFT to 0x1F // Shift+2
        '@' -> MOD_SHIFT to 0x34 // Shift+'
        '#' -> 0x00 to 0x32      // ISO # key
        '~' -> MOD_SHIFT to 0x32 // Shift+#
        '\\' -> 0x00 to 0x64     // ISO Non-US backslash
        '|' -> MOD_SHIFT to 0x64
        '£' -> MOD_SHIFT to 0x20 // Shift+3
        else -> charToUsHid(ch)
    }

    private fun charToDeHid(ch: Char): Pair<Int, Int>? = when (ch) {
        'y' -> 0x00 to 0x1D // US Z position
        'Y' -> MOD_SHIFT to 0x1D
        'z' -> 0x00 to 0x1C // US Y position
        'Z' -> MOD_SHIFT to 0x1C
        '"' -> MOD_SHIFT to 0x1F // Shift+2
        '&' -> MOD_SHIFT to 0x23 // Shift+6
        '/' -> MOD_SHIFT to 0x24 // Shift+7
        '(' -> MOD_SHIFT to 0x25 // Shift+8
        ')' -> MOD_SHIFT to 0x26 // Shift+9
        '=' -> MOD_SHIFT to 0x27 // Shift+0
        '?' -> MOD_SHIFT to 0x2D
        '+' -> 0x00 to 0x30
        '*' -> MOD_SHIFT to 0x30
        '#' -> 0x00 to 0x32
        '\'' -> MOD_SHIFT to 0x32
        ';' -> MOD_SHIFT to 0x36
        ':' -> MOD_SHIFT to 0x37
        '-' -> 0x00 to 0x38
        '_' -> MOD_SHIFT to 0x38
        '<' -> 0x00 to 0x64
        '>' -> MOD_SHIFT to 0x64
        '@' -> MOD_ALTGR to 0x14 // AltGr+Q
        '{' -> MOD_ALTGR to 0x24 // AltGr+7
        '[' -> MOD_ALTGR to 0x25 // AltGr+8
        ']' -> MOD_ALTGR to 0x26 // AltGr+9
        '}' -> MOD_ALTGR to 0x27 // AltGr+0
        '\\' -> MOD_ALTGR to 0x2D
        '~' -> MOD_ALTGR to 0x30
        '|' -> MOD_ALTGR to 0x64
        else -> charToUsHid(ch)
    }

    private fun charToFrHid(ch: Char): Pair<Int, Int>? = when (ch) {
        'a' -> 0x00 to 0x14 // US Q
        'A' -> MOD_SHIFT to 0x14
        'q' -> 0x00 to 0x04 // US A
        'Q' -> MOD_SHIFT to 0x04
        'z' -> 0x00 to 0x1A // US W
        'Z' -> MOD_SHIFT to 0x1A
        'w' -> 0x00 to 0x1D // US Z
        'W' -> MOD_SHIFT to 0x1D
        'm' -> 0x00 to 0x33 // US ;
        'M' -> MOD_SHIFT to 0x33
        in '1'..'9' -> MOD_SHIFT to (0x1E + (ch - '1'))
        '0' -> MOD_SHIFT to 0x27
        '&' -> 0x00 to 0x1E
        '"' -> 0x00 to 0x20
        '\'' -> 0x00 to 0x21
        '(' -> 0x00 to 0x22
        '-' -> 0x00 to 0x23
        '_' -> 0x00 to 0x25
        ')' -> 0x00 to 0x2D
        '=' -> 0x00 to 0x2E
        '+' -> MOD_SHIFT to 0x2E
        '$' -> 0x00 to 0x30
        '*' -> 0x00 to 0x32
        '%' -> MOD_SHIFT to 0x34
        ',' -> 0x00 to 0x10 // US M
        '?' -> MOD_SHIFT to 0x10
        ';' -> 0x00 to 0x36
        '.' -> MOD_SHIFT to 0x36
        ':' -> 0x00 to 0x37
        '/' -> MOD_SHIFT to 0x37
        '!' -> 0x00 to 0x38
        '<' -> 0x00 to 0x64
        '>' -> MOD_SHIFT to 0x64
        '~' -> MOD_ALTGR to 0x1F
        '#' -> MOD_ALTGR to 0x20
        '{' -> MOD_ALTGR to 0x21
        '[' -> MOD_ALTGR to 0x22
        '|' -> MOD_ALTGR to 0x23
        '\\' -> MOD_ALTGR to 0x25
        '@' -> MOD_ALTGR to 0x27
        ']' -> MOD_ALTGR to 0x2D
        '}' -> MOD_ALTGR to 0x2E
        else -> charToUsHid(ch)
    }

    private fun charToEsHid(ch: Char): Pair<Int, Int>? = when (ch) {
        '"' -> MOD_SHIFT to 0x1F
        '&' -> MOD_SHIFT to 0x23
        '/' -> MOD_SHIFT to 0x24
        '(' -> MOD_SHIFT to 0x25
        ')' -> MOD_SHIFT to 0x26
        '=' -> MOD_SHIFT to 0x27
        '\'' -> 0x00 to 0x2D
        '?' -> MOD_SHIFT to 0x2D
        '+' -> 0x00 to 0x30
        '*' -> MOD_SHIFT to 0x30
        ';' -> MOD_SHIFT to 0x36
        ':' -> MOD_SHIFT to 0x37
        '-' -> 0x00 to 0x38
        '_' -> MOD_SHIFT to 0x38
        '<' -> 0x00 to 0x64
        '>' -> MOD_SHIFT to 0x64
        '|' -> MOD_ALTGR to 0x1E
        '@' -> MOD_ALTGR to 0x1F
        '#' -> MOD_ALTGR to 0x20
        '~' -> MOD_ALTGR to 0x21
        '[' -> MOD_ALTGR to 0x2F
        ']' -> MOD_ALTGR to 0x30
        '{' -> MOD_ALTGR to 0x34
        '}' -> MOD_ALTGR to 0x32
        '\\' -> MOD_ALTGR to 0x35
        else -> charToUsHid(ch)
    }

    val SAMPLE_MACROS: List<Pair<String, String>> = listOf(
        "Linux System Info" to """
            REM Open terminal info check on a paired Linux workstation
            STRINGLN uname -a && ip -br addr
        """.trimIndent(),
        "Lock Workstation (Linux/Win)" to """
            REM Lock paired host screen
            GUI l
        """.trimIndent(),
        "Keyboard Self-Test" to """
            REM Verify HID typing works on active text field
            DELAY 300
            STRINGLN KaeruDolphy HID link verified.
        """.trimIndent(),
        "Screenshot + Mute" to """
            REM Capture host screenshot and toggle audio mute
            PRINTSCREEN
            PAUSE 400
            MEDIA_MUTE
        """.trimIndent(),
    )
}
