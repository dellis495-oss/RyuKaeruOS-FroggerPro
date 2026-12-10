// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Bluetooth HID Device (Keyboard + Mouse) and USB Gadget (/dev/hidg0) keyboard/macro remote.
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

object HidEngine {
    const val REPORT_ID_KEYBOARD = 1
    const val REPORT_ID_MOUSE = 2

    // Standard composite USB HID descriptor: Report ID 1 = 8-byte Keyboard, Report ID 2 = 4-byte Relative Mouse.
    private val HID_DESCRIPTOR = byteArrayOf(
        // Keyboard (Report ID 1)
        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01,
        0x85.toByte(), REPORT_ID_KEYBOARD.toByte(),
        0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(),
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
        0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00,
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
    // One root process for the whole session instead of `su -c printf` per key event (two su
    // spawns per keystroke made typing crawl). `dd bs=8` hands each 8-byte report to the kernel
    // as its own write: f_hid truncates a longer write to report_length, so two reports that
    // reached it together would lose the second (typically the key-up, leaving a key stuck).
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
            // Drain anything su prints so it can never block on a full pipe.
            Thread {
                runCatching { p.inputStream.use { inp -> val b = ByteArray(256); while (inp.read(b) >= 0) Unit } }
            }.apply { isDaemon = true; start() }
            // Root denied or /dev/hidg0 unopenable makes su/dd exit at once; catch that before
            // reporting the first keystroke as sent.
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
                // Writer died (cable pulled, gadget switched away): restart it once.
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

    suspend fun tapKey(modifier: Int, keycode: Int, useUsbGadget: Boolean, holdMs: Long = 22) {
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
        delay(18)
    }

    suspend fun typeText(text: String, useUsbGadget: Boolean) {
        for (ch in text) {
            val (mod, code) = charToHid(ch) ?: continue
            tapKey(mod, code, useUsbGadget)
        }
    }

    // Execute standard keyboard automation macros (REM, DELAY, DEFAULT_DELAY, STRING, STRINGLN, key combos, REPEAT).
    suspend fun runMacroScript(
        script: String,
        useUsbGadget: Boolean,
        onLine: (String) -> Unit,
    ) {
        var defaultDelay = 40L
        var lastLine = ""
        val lines = script.lines()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("REM ", ignoreCase = true) || line.equals("REM", ignoreCase = true)) {
                continue
            }
            val upper = line.uppercase()
            when {
                upper.startsWith("DEFAULT_DELAY ") || upper.startsWith("DEFAULTDELAY ") -> {
                    defaultDelay = line.substringAfter(' ').trim().toLongOrNull()?.coerceIn(0, 5000) ?: 40L
                }
                upper.startsWith("DELAY ") -> {
                    val ms = line.substringAfter(' ').trim().toLongOrNull()?.coerceIn(1, 30000) ?: 100L
                    onLine("Delay ${ms}ms")
                    delay(ms)
                }
                upper.startsWith("STRINGLN ") -> {
                    val text = line.substring(9)
                    onLine("Type + Enter: $text")
                    typeText(text, useUsbGadget)
                    tapKey(0, 0x28, useUsbGadget)
                    lastLine = line
                }
                upper.startsWith("STRING ") -> {
                    val text = line.substring(7)
                    onLine("Type: $text")
                    typeText(text, useUsbGadget)
                    lastLine = line
                }
                upper.startsWith("REPEAT ") -> {
                    val count = line.substringAfter(' ').trim().toIntOrNull()?.coerceIn(1, 50) ?: 1
                    if (lastLine.isNotEmpty()) {
                        val lastUpper = lastLine.uppercase()
                        repeat(count) {
                            when {
                                lastUpper.startsWith("STRINGLN ") -> {
                                    typeText(lastLine.substring(9), useUsbGadget)
                                    tapKey(0, 0x28, useUsbGadget)
                                }
                                lastUpper.startsWith("STRING ") -> typeText(lastLine.substring(7), useUsbGadget)
                                else -> executeComboLine(lastLine, useUsbGadget, onLine)
                            }
                            if (defaultDelay > 0) delay(defaultDelay)
                        }
                    }
                }
                else -> {
                    executeComboLine(line, useUsbGadget, onLine)
                    lastLine = line
                }
            }
            if (defaultDelay > 0) delay(defaultDelay)
        }
        onLine("Macro complete.")
    }

    private suspend fun executeComboLine(line: String, useUsbGadget: Boolean, onLine: (String) -> Unit) {
        val tokens = line.split(Regex("\\s+"))
        var mod = 0
        var key = 0
        for (tok in tokens) {
            when (tok.uppercase()) {
                "CTRL", "CONTROL" -> mod = mod or 0x01
                "SHIFT" -> mod = mod or 0x02
                "ALT" -> mod = mod or 0x04
                "GUI", "WINDOWS", "SUPER", "META" -> mod = mod or 0x08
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
                    charToHid(tok[0])?.let { (_, k) -> key = k }
                }
            }
        }
        onLine("Key: $line")
        tapKey(mod, key, useUsbGadget)
    }

    private fun charToHid(ch: Char): Pair<Int, Int>? = when (ch) {
        in 'a'..'z' -> 0x00 to (0x04 + (ch - 'a'))
        in 'A'..'Z' -> 0x02 to (0x04 + (ch - 'A'))
        in '1'..'9' -> 0x00 to (0x1E + (ch - '1'))
        '0' -> 0x00 to 0x27
        '\n' -> 0x00 to 0x28
        '\t' -> 0x00 to 0x2B
        ' ' -> 0x00 to 0x2C
        '-' -> 0x00 to 0x2D
        '_' -> 0x02 to 0x2D
        '=' -> 0x00 to 0x2E
        '+' -> 0x02 to 0x2E
        '[' -> 0x00 to 0x2F
        '{' -> 0x02 to 0x2F
        ']' -> 0x00 to 0x30
        '}' -> 0x02 to 0x30
        '\\' -> 0x00 to 0x31
        '|' -> 0x02 to 0x31
        ';' -> 0x00 to 0x33
        ':' -> 0x02 to 0x33
        '\'' -> 0x00 to 0x34
        '"' -> 0x02 to 0x34
        '`' -> 0x00 to 0x35
        '~' -> 0x02 to 0x35
        ',' -> 0x00 to 0x36
        '<' -> 0x02 to 0x36
        '.' -> 0x00 to 0x37
        '>' -> 0x02 to 0x37
        '/' -> 0x00 to 0x38
        '?' -> 0x02 to 0x38
        '!' -> 0x02 to 0x1E
        '@' -> 0x02 to 0x1F
        '#' -> 0x02 to 0x20
        '$' -> 0x02 to 0x21
        '%' -> 0x02 to 0x22
        '^' -> 0x02 to 0x23
        '&' -> 0x02 to 0x24
        '*' -> 0x02 to 0x25
        '(' -> 0x02 to 0x26
        ')' -> 0x02 to 0x27
        else -> null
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
    )
}
