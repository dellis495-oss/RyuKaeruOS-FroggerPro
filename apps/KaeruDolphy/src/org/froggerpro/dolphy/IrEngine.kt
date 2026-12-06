// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Infrared remote control engine: Flipper .ir parser (parsed NEC/Samsung32/Sony SIRC/RC5
// and raw pulse timings), built-in universal remote presets, and USB IR host detection.
package org.froggerpro.dolphy

import android.content.Context
import android.hardware.ConsumerIrManager
import android.hardware.usb.UsbManager

data class IrSignal(
    val name: String,
    val brand: String,
    val category: String,
    val protocol: String,
    val frequencyHz: Int,
    val patternUs: IntArray,
)

object IrEngine {

    fun hasBuiltInIr(context: Context): Boolean {
        val mgr = context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        return mgr?.hasIrEmitter() == true
    }

    fun connectedUsbDevices(context: Context): List<String> {
        val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return usb.deviceList.values.map { d ->
            val name = d.productName ?: d.deviceName
            "$name (VID:0x%04X PID:0x%04X)".format(d.vendorId, d.productId)
        }
    }

    fun transmit(context: Context, signal: IrSignal): Pair<Boolean, String> {
        val mgr = context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        if (mgr == null || !mgr.hasIrEmitter()) {
            if (FlipperEngine.isUsbConnected()) {
                return FlipperEngine.transmitIr(signal)
            }
            return false to "No built-in IR blaster detected. Connect Flipper Zero over USB-C OTG in the Flipper tab to transmit IR."
        }
        return try {
            mgr.transmit(signal.frequencyHz, signal.patternUs)
            true to "Sent ${signal.brand} ${signal.name} (${signal.protocol} @ ${signal.frequencyHz} Hz)."
        } catch (t: Throwable) {
            false to "IR transmit error: ${t.message}"
        }
    }

    // Encode standard 32-bit NEC frame (address LSB-first + ~address + command + ~command).
    fun encodeNec(address: Int, command: Int, extended: Boolean = false): IntArray {
        val pulses = mutableListOf(9000, 4500)
        val addrLo = address and 0xFF
        val addrHi = if (extended) (address ushr 8) and 0xFF else (addrLo.inv() and 0xFF)
        val cmdLo = command and 0xFF
        val cmdHi = cmdLo.inv() and 0xFF
        val bytes = intArrayOf(addrLo, addrHi, cmdLo, cmdHi)
        for (b in bytes) {
            for (bit in 0..7) {
                pulses += 562
                pulses += if (((b ushr bit) and 1) != 0) 1687 else 562
            }
        }
        pulses += 562
        pulses += 40000
        return pulses.toIntArray()
    }

    // Encode Samsung32 frame (4500/4500 leader, addr, addr, cmd, ~cmd).
    fun encodeSamsung32(address: Int, command: Int): IntArray {
        val pulses = mutableListOf(4500, 4500)
        val addr = address and 0xFF
        val cmd = command and 0xFF
        val bytes = intArrayOf(addr, addr, cmd, cmd.inv() and 0xFF)
        for (b in bytes) {
            for (bit in 0..7) {
                pulses += 560
                pulses += if (((b ushr bit) and 1) != 0) 1690 else 560
            }
        }
        pulses += 560
        pulses += 45000
        return pulses.toIntArray()
    }

    // Encode Sony SIRC 12-bit frame (40 kHz, 2400us start mark, 7-bit cmd + 5-bit addr LSB-first).
    fun encodeSirc12(address: Int, command: Int): IntArray {
        val pulses = mutableListOf<Int>()
        repeat(3) {
            pulses += 2400
            pulses += 600
            for (bit in 0..6) {
                pulses += if (((command ushr bit) and 1) != 0) 1200 else 600
                pulses += 600
            }
            for (bit in 0..4) {
                pulses += if (((address ushr bit) and 1) != 0) 1200 else 600
                pulses += 600
            }
            pulses += 25000
        }
        return pulses.toIntArray()
    }

    // Parse standard Flipper Zero .ir files (both `type: parsed` and `type: raw`).
    fun parseFlipperIr(content: String, fallbackBrand: String = "Imported"): List<IrSignal> {
        val results = mutableListOf<IrSignal>()
        var name = ""
        var type = ""
        var protocol = ""
        var address = 0
        var command = 0
        var frequency = 38000
        var rawData = IntArray(0)

        fun flush() {
            if (name.isBlank()) return
            val sig = when (type.lowercase()) {
                "raw" -> if (rawData.size >= 2) {
                    IrSignal(name, fallbackBrand, "Custom", "RAW", frequency, rawData)
                } else null
                "parsed" -> when (protocol.uppercase()) {
                    "NEC" -> IrSignal(name, fallbackBrand, "Custom", "NEC", 38000, encodeNec(address, command, false))
                    "NECEXT", "NEC42", "NEC42EXT" -> IrSignal(name, fallbackBrand, "Custom", protocol, 38000, encodeNec(address, command, true))
                    "SAMSUNG32" -> IrSignal(name, fallbackBrand, "Custom", "Samsung32", 38000, encodeSamsung32(address, command))
                    "SIRC", "SIRC15", "SIRC20" -> IrSignal(name, fallbackBrand, "Custom", protocol, 40000, encodeSirc12(address, command))
                    else -> null
                }
                else -> null
            }
            if (sig != null) results += sig
            name = ""
            type = ""
            protocol = ""
            address = 0
            command = 0
            frequency = 38000
            rawData = IntArray(0)
        }

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                if (line.startsWith("#") && name.isNotBlank()) flush()
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            when (key) {
                "name" -> {
                    if (name.isNotBlank()) flush()
                    name = value
                }
                "type" -> type = value
                "protocol" -> protocol = value
                "frequency" -> frequency = value.toIntOrNull() ?: 38000
                "address" -> address = parseFlipperHex(value)
                "command" -> command = parseFlipperHex(value)
                "data" -> {
                    rawData = value.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }.toIntArray()
                }
            }
        }
        flush()
        return results
    }

    private fun parseFlipperHex(s: String): Int {
        val parts = s.trim().split(Regex("\\s+"))
        var acc = 0
        for (i in parts.indices) {
            val b = parts[i].toIntOrNull(16) ?: continue
            acc = acc or ((b and 0xFF) shl (i * 8))
        }
        return acc
    }

    // Built-in universal remote collection (TVs, Projectors, Audio).
    fun builtInPresets(): List<IrSignal> = listOf(
        IrSignal("Power", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x02)),
        IrSignal("Mute", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x0F)),
        IrSignal("Vol +", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x07)),
        IrSignal("Vol -", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x0B)),
        IrSignal("Source", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x01)),

        IrSignal("Power", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x08)),
        IrSignal("Mute", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x09)),
        IrSignal("Vol +", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x02)),
        IrSignal("Vol -", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x03)),
        IrSignal("Input", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x0B)),

        IrSignal("Power", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x15)),
        IrSignal("Mute", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x14)),
        IrSignal("Vol +", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x12)),
        IrSignal("Vol -", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x13)),

        IrSignal("Power", "Epson / Generic Projector", "Projector", "NECext", 38000, encodeNec(0x5583, 0x90, true)),
        IrSignal("Mute / Blank", "Epson / Generic Projector", "Projector", "NECext", 38000, encodeNec(0x5583, 0x92, true)),
        IrSignal("Power", "Generic NEC Display", "Display", "NEC", 38000, encodeNec(0x00, 0x0D)),
    )
}
