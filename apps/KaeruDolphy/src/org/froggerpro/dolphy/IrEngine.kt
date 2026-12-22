// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Infrared remote control engine: Flipper .ir parser & exporter, encoders for NEC/NECext,
// Samsung32, Sony SIRC, Philips RC5/RC6, JVC, Kaseikyo/Panasonic, and LG32, timing analyzer,
// built-in universal remote presets, and USB IR host detection.
package org.froggerpro.dolphy

import android.content.Context
import android.hardware.ConsumerIrManager
import android.hardware.usb.UsbManager
import kotlin.math.abs
import kotlin.math.roundToInt

data class IrSignal(
    val name: String,
    val brand: String,
    val category: String,
    val protocol: String,
    val frequencyHz: Int,
    val patternUs: IntArray,
)

enum class IrProtocolSpec(
    val id: String,
    val label: String,
    val defaultFreqHz: Int,
    val addrHint: String,
    val cmdHint: String,
) {
    NEC("NEC", "NEC (32-bit)", 38000, "04", "08"),
    NEC_EXT("NECext", "NECext (16-bit addr)", 38000, "5583", "90"),
    SAMSUNG32("Samsung32", "Samsung32", 38000, "07", "02"),
    SIRC("SIRC", "Sony SIRC-12", 40000, "01", "15"),
    RC5("RC5", "Philips RC5", 36000, "00", "0C"),
    RC6("RC6", "Philips RC6", 36000, "00", "0C"),
    JVC("JVC", "JVC (16-bit)", 38000, "03", "17"),
    KASEIKYO("Kaseikyo", "Panasonic / Kaseikyo", 37000, "0080", "3D"),
    LG32("LG32", "LG32 / LG28", 38000, "04", "0800"),
}

data class IrTimingAnalysis(
    val frequencyHz: Int,
    val edgeCount: Int,
    val markCount: Int,
    val spaceCount: Int,
    val totalDurationMs: Double,
    val minPulseUs: Int,
    val maxPulseUs: Int,
    val markRatioPct: Int,
    val protocolHint: String,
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

    // Helper to coalesce Manchester half-bits into alternating [mark, space, ...] timings.
    private class PulseBuilder {
        private val list = mutableListOf<Int>()
        private var lastIsMark: Boolean? = null

        fun add(isMark: Boolean, durationUs: Int) {
            if (durationUs <= 0) return
            if (lastIsMark == null) {
                if (!isMark) return // Always begin IR frame on a carrier mark
                list += durationUs
                lastIsMark = true
            } else if (lastIsMark == isMark) {
                list[list.lastIndex] = list.last() + durationUs
            } else {
                list += durationUs
                lastIsMark = isMark
            }
        }

        fun finishWithGap(gapUs: Int): IntArray {
            if (list.isEmpty()) return IntArray(0)
            if (lastIsMark == true) {
                list += gapUs
            } else {
                list[list.lastIndex] = list.last() + gapUs
            }
            return list.toIntArray()
        }
    }

    // Encode Philips RC5 / RC5X frame (36 kHz, 14-bit Manchester, 889us half-bit).
    fun encodeRc5(address: Int, command: Int, toggle: Boolean = false): IntArray {
        val unit = 889
        val pb = PulseBuilder()
        val s1 = 1
        val s2 = if ((command and 0x40) != 0) 0 else 1 // RC5X inverted 7th command bit
        val tog = if (toggle) 1 else 0
        val bits = mutableListOf(s1, s2, tog)
        for (i in 4 downTo 0) bits += (address ushr i) and 1
        for (i in 5 downTo 0) bits += (command ushr i) and 1

        for (bit in bits) {
            if (bit == 1) {
                pb.add(false, unit)
                pb.add(true, unit)
            } else {
                pb.add(true, unit)
                pb.add(false, unit)
            }
        }
        return pb.finishWithGap(89000)
    }

    // Encode Philips RC6 Mode 0 frame (36 kHz, 2666/889 leader, 444us half-bit Manchester + double-width trailer).
    fun encodeRc6(address: Int, command: Int, toggle: Boolean = false): IntArray {
        val unit = 444
        val pb = PulseBuilder()
        pb.add(true, 2666)
        pb.add(false, 889)

        fun emitRc6Bit(bit: Int, widthUs: Int) {
            if (bit == 1) {
                pb.add(true, widthUs)
                pb.add(false, widthUs)
            } else {
                pb.add(false, widthUs)
                pb.add(true, widthUs)
            }
        }

        emitRc6Bit(1, unit) // Start bit
        emitRc6Bit(0, unit) // Mode bit 2
        emitRc6Bit(0, unit) // Mode bit 1
        emitRc6Bit(0, unit) // Mode bit 0
        emitRc6Bit(if (toggle) 1 else 0, unit * 2) // Double-wide trailer/toggle bit

        for (i in 7 downTo 0) emitRc6Bit((address ushr i) and 1, unit)
        for (i in 7 downTo 0) emitRc6Bit((command ushr i) and 1, unit)
        return pb.finishWithGap(80000)
    }

    // Encode JVC 16-bit frame (38 kHz, 8400/4200 leader, 8-bit addr + 8-bit cmd LSB-first).
    fun encodeJvc(address: Int, command: Int): IntArray {
        val pulses = mutableListOf(8400, 4200)
        val bytes = intArrayOf(address and 0xFF, command and 0xFF)
        for (b in bytes) {
            for (bit in 0..7) {
                pulses += 526
                pulses += if (((b ushr bit) and 1) != 0) 1578 else 526
            }
        }
        pulses += 526
        pulses += 25000
        return pulses.toIntArray()
    }

    // Encode Panasonic / Kaseikyo 48-bit frame (37 kHz, 3456/1728 leader, 6 bytes LSB-first).
    fun encodeKaseikyo(address: Int, command: Int, vendorId: Int = 0x2002): IntArray {
        val pulses = mutableListOf(3456, 1728)
        val b0 = vendorId and 0xFF
        val b1 = (vendorId ushr 8) and 0xFF
        val vx = b0 xor b1
        val vendorParity = (vx xor (vx ushr 4)) and 0x0F
        val devLo = address and 0x0F
        val devHi = (address ushr 4) and 0xFF
        val b2 = vendorParity or (devLo shl 4)
        val b3 = devHi
        val b4 = command and 0xFF
        val b5 = (b2 xor b3 xor b4) and 0xFF
        val bytes = intArrayOf(b0, b1, b2, b3, b4, b5)
        for (b in bytes) {
            for (bit in 0..7) {
                pulses += 432
                pulses += if (((b ushr bit) and 1) != 0) 1296 else 432
            }
        }
        pulses += 432
        pulses += 45000
        return pulses.toIntArray()
    }

    // Encode LG32 / LG28 frame (38 kHz, 9000/4500 leader, 8-bit addr + 16-bit cmd + 4-bit checksum MSB-first).
    fun encodeLg32(address: Int, command: Int): IntArray {
        val pulses = mutableListOf(9000, 4500)
        val addr8 = address and 0xFF
        val cmd16 = command and 0xFFFF
        val csum = ((cmd16 ushr 12) + (cmd16 ushr 8) + (cmd16 ushr 4) + cmd16) and 0x0F
        val frame28 = (addr8 shl 20) or (cmd16 shl 4) or csum
        for (bit in 27 downTo 0) {
            pulses += 560
            pulses += if (((frame28 ushr bit) and 1) != 0) 1690 else 560
        }
        pulses += 560
        pulses += 40000
        return pulses.toIntArray()
    }

    fun buildSignal(
        name: String,
        brand: String,
        protocol: IrProtocolSpec,
        address: Int,
        command: Int,
        category: String = "Custom",
    ): IrSignal {
        val pattern = when (protocol) {
            IrProtocolSpec.NEC -> encodeNec(address, command, extended = false)
            IrProtocolSpec.NEC_EXT -> encodeNec(address, command, extended = true)
            IrProtocolSpec.SAMSUNG32 -> encodeSamsung32(address, command)
            IrProtocolSpec.SIRC -> encodeSirc12(address, command)
            IrProtocolSpec.RC5 -> encodeRc5(address, command)
            IrProtocolSpec.RC6 -> encodeRc6(address, command)
            IrProtocolSpec.JVC -> encodeJvc(address, command)
            IrProtocolSpec.KASEIKYO -> encodeKaseikyo(address, command)
            IrProtocolSpec.LG32 -> encodeLg32(address, command)
        }
        return IrSignal(
            name = name.ifBlank { "Custom_${protocol.id}" },
            brand = brand.ifBlank { "Custom" },
            category = category,
            protocol = protocol.id,
            frequencyHz = protocol.defaultFreqHz,
            patternUs = pattern,
        )
    }

    fun exportToFlipperIr(
        signal: IrSignal,
        protocolSpec: IrProtocolSpec? = null,
        address: Int = 0,
        command: Int = 0,
    ): String = buildString {
        appendLine("Filetype: IR signals file")
        appendLine("Version: 1")
        appendLine("# Generated by KaeruDolphy")
        appendLine("name: ${signal.name.replace('\n', ' ')}")
        if (protocolSpec != null && protocolSpec != IrProtocolSpec.LG32 && protocolSpec != IrProtocolSpec.JVC) {
            appendLine("type: parsed")
            appendLine("protocol: ${protocolSpec.id}")
            appendLine("address: %02X %02X 00 00".format(address and 0xFF, (address ushr 8) and 0xFF))
            appendLine("command: %02X %02X 00 00".format(command and 0xFF, (command ushr 8) and 0xFF))
        } else {
            appendLine("type: raw")
            appendLine("frequency: ${signal.frequencyHz}")
            appendLine("duty_cycle: 0.330000")
            appendLine("data: ${signal.patternUs.joinToString(" ")}")
        }
    }

    fun analyzeTimings(signal: IrSignal): IrTimingAnalysis {
        val pat = signal.patternUs
        if (pat.isEmpty()) {
            return IrTimingAnalysis(signal.frequencyHz, 0, 0, 0, 0.0, 0, 0, 0, "Empty signal")
        }
        var marks = 0
        var spaces = 0
        var markSum = 0L
        var totalUs = 0L
        var minP = Int.MAX_VALUE
        var maxP = 0
        for (i in pat.indices) {
            val v = pat[i]
            totalUs += v
            if (v < minP) minP = v
            if (v > maxP) maxP = v
            if (i % 2 == 0) {
                marks++
                markSum += v
            } else {
                spaces++
            }
        }
        val activeUs = if (pat.size >= 2 && pat.last() > 15000) totalUs - pat.last() else totalUs
        val markRatio = if (activeUs > 0L) ((markSum * 100.0) / activeUs).roundToInt().coerceIn(0, 100) else 0
        val hint = inferProtocolHint(signal.frequencyHz, pat)
        return IrTimingAnalysis(
            frequencyHz = signal.frequencyHz,
            edgeCount = pat.size,
            markCount = marks,
            spaceCount = spaces,
            totalDurationMs = totalUs / 1000.0,
            minPulseUs = if (minP == Int.MAX_VALUE) 0 else minP,
            maxPulseUs = maxP,
            markRatioPct = markRatio,
            protocolHint = hint,
        )
    }

    private fun inferProtocolHint(freqHz: Int, pat: IntArray): String {
        if (pat.size < 2) return "Unknown / short burst"
        val m0 = pat[0]
        val s0 = pat[1]
        fun near(v: Int, target: Int, tol: Int) = abs(v - target) <= tol
        return when {
            near(m0, 9000, 700) && near(s0, 4500, 500) -> when {
                pat.size in 56..64 -> "LG28 / LG32 (9.0/4.5 ms leader)"
                else -> "NEC / NECext (9.0/4.5 ms leader)"
            }
            near(m0, 4500, 500) && near(s0, 4500, 500) -> "Samsung32 (4.5/4.5 ms leader)"
            near(m0, 2400, 300) && near(s0, 600, 200) -> "Sony SIRC (2.4/0.6 ms @ ${freqHz / 1000} kHz)"
            near(m0, 8400, 600) && near(s0, 4200, 400) -> "JVC (8.4/4.2 ms leader)"
            near(m0, 3456, 400) && near(s0, 1728, 300) -> "Kaseikyo / Panasonic (3.5/1.7 ms leader)"
            near(m0, 2666, 350) && near(s0, 889, 200) -> "Philips RC6 (2.7/0.9 ms Manchester)"
            (near(m0, 889, 200) || near(m0, 1778, 250)) && freqHz in 35000..37500 -> "Philips RC5 (889 us Manchester)"
            else -> "Custom / RAW (${m0}/${s0} us leader)"
        }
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
                    "RC5", "RC5X" -> IrSignal(name, fallbackBrand, "Custom", protocol, 36000, encodeRc5(address, command))
                    "RC6" -> IrSignal(name, fallbackBrand, "Custom", "RC6", 36000, encodeRc6(address, command))
                    "JVC" -> IrSignal(name, fallbackBrand, "Custom", "JVC", 38000, encodeJvc(address, command))
                    "KASEIKYO", "PANASONIC" -> IrSignal(name, fallbackBrand, "Custom", "Kaseikyo", 37000, encodeKaseikyo(address, command))
                    "LG", "LG32" -> IrSignal(name, fallbackBrand, "Custom", "LG32", 38000, encodeLg32(address, command))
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
        IrSignal("Ch +", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x12)),
        IrSignal("Ch -", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x10)),
        IrSignal("Source", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x01)),
        IrSignal("Menu", "Samsung TV", "TV", "Samsung32", 38000, encodeSamsung32(0x07, 0x1A)),

        IrSignal("Power", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x08)),
        IrSignal("Mute", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x09)),
        IrSignal("Vol +", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x02)),
        IrSignal("Vol -", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x03)),
        IrSignal("Ch +", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x00)),
        IrSignal("Ch -", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x01)),
        IrSignal("Input", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x0B)),
        IrSignal("Menu", "LG TV", "TV", "NEC", 38000, encodeNec(0x04, 0x43)),

        IrSignal("Power", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x15)),
        IrSignal("Mute", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x14)),
        IrSignal("Vol +", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x12)),
        IrSignal("Vol -", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x13)),
        IrSignal("Ch +", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x10)),
        IrSignal("Ch -", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x11)),
        IrSignal("Input", "Sony TV", "TV", "SIRC", 40000, encodeSirc12(0x01, 0x25)),

        IrSignal("Power", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x0C)),
        IrSignal("Mute", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x0D)),
        IrSignal("Vol +", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x10)),
        IrSignal("Vol -", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x11)),
        IrSignal("Ch +", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x20)),
        IrSignal("Ch -", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x21)),
        IrSignal("Source", "Philips TV", "TV", "RC5", 36000, encodeRc5(0x00, 0x38)),

        IrSignal("Power", "Panasonic TV", "TV", "Kaseikyo", 37000, encodeKaseikyo(0x0080, 0x3D)),
        IrSignal("Mute", "Panasonic TV", "TV", "Kaseikyo", 37000, encodeKaseikyo(0x0080, 0x32)),
        IrSignal("Vol +", "Panasonic TV", "TV", "Kaseikyo", 37000, encodeKaseikyo(0x0080, 0x20)),
        IrSignal("Vol -", "Panasonic TV", "TV", "Kaseikyo", 37000, encodeKaseikyo(0x0080, 0x21)),
        IrSignal("Input", "Panasonic TV", "TV", "Kaseikyo", 37000, encodeKaseikyo(0x0080, 0x05)),

        IrSignal("Power", "JVC Audio / TV", "Audio", "JVC", 38000, encodeJvc(0x03, 0x17)),
        IrSignal("Mute", "JVC Audio / TV", "Audio", "JVC", 38000, encodeJvc(0x03, 0x1C)),
        IrSignal("Vol +", "JVC Audio / TV", "Audio", "JVC", 38000, encodeJvc(0x03, 0x1E)),
        IrSignal("Vol -", "JVC Audio / TV", "Audio", "JVC", 38000, encodeJvc(0x03, 0x1F)),

        IrSignal("Power", "Epson / Generic Projector", "Projector", "NECext", 38000, encodeNec(0x5583, 0x90, true)),
        IrSignal("Mute / Blank", "Epson / Generic Projector", "Projector", "NECext", 38000, encodeNec(0x5583, 0x92, true)),
        IrSignal("Power", "Generic NEC Display", "Display", "NEC", 38000, encodeNec(0x00, 0x0D)),
    )
}
