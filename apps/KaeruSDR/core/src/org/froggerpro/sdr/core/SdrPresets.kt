// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Tactical band presets, bookmarks, rtl_tcp framing, and rtl_power/hackrf_sweep CSV parsers.
package org.froggerpro.sdr.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class BandPreset(
    val id: String,
    val name: String,
    val centerHz: Long,
    val sampleRateHz: Int,
    val spanHz: Long,
    val modulation: String,
    val description: String,
)

data class SpectrumFrame(
    val centerHz: Double,
    val lowHz: Double,
    val highHz: Double,
    val binHz: Double,
    val binsDb: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectrumFrame) return false
        return centerHz == other.centerHz && lowHz == other.lowHz && highHz == other.highHz &&
            binHz == other.binHz && binsDb.contentEquals(other.binsDb)
    }

    override fun hashCode(): Int {
        var r = centerHz.hashCode()
        r = 31 * r + lowHz.hashCode()
        r = 31 * r + highHz.hashCode()
        r = 31 * r + binHz.hashCode()
        r = 31 * r + binsDb.contentHashCode()
        return r
    }
}

data class Bookmark(
    val label: String,
    val freqHz: Long,
    val modulation: String = "NFM",
    val note: String = "",
)

data class RtlTcpHeader(
    val magic: String,
    val tunerType: Int,
    val gainCount: Int,
)

object SdrPresets {
    val ALL: List<BandPreset> = listOf(
        BandPreset("ism433", "ISM 433.92", 433_920_000L, 2_048_000, 2_048_000L, "ASK/FSK", "Keyfobs, sensors, weather stations"),
        BandPreset("ism868", "ISM 868", 868_300_000L, 2_048_000, 2_048_000L, "FSK/LoRa", "EU LoRa, smart meters, alarms"),
        BandPreset("ism915", "ISM 915", 915_000_000L, 2_400_000, 2_400_000L, "FSK/LoRa", "US LoRa, Meshtastic, utility telemetry"),
        BandPreset("fm", "FM Broadcast", 98_100_000L, 2_048_000, 2_048_000L, "WFM", "Local FM broadcast reference band"),
        BandPreset("airband", "Airband", 127_500_000L, 2_400_000, 19_000_000L, "AM", "VHF aviation voice 118-137 MHz"),
        BandPreset("noaa", "NOAA APT", 137_500_000L, 1_024_000, 1_024_000L, "FM-APT", "Weather satellite downlink 137.1-137.9 MHz"),
        BandPreset("adsb", "ADS-B 1090", 1_090_000_000L, 2_000_000, 2_000_000L, "PPM", "Aircraft Mode-S transponders"),
    )

    /** A bookmark as a band: the preset it was saved from, or a standard width around it. */
    fun forBookmark(b: Bookmark): BandPreset = ALL.firstOrNull { it.centerHz == b.freqHz }
        ?: BandPreset("bookmark-${b.freqHz}", b.label, b.freqHz, 2_048_000, 2_048_000L, b.modulation, b.note)

    fun formatFreqMhz(freqHz: Double): String = String.format("%.3f MHz", freqHz / 1_000_000.0)

    fun buildRtlTcpCmd(cmdByte: Int, param: Int): ByteArray =
        ByteBuffer.allocate(5).order(ByteOrder.BIG_ENDIAN).put(cmdByte.toByte()).putInt(param).array()

    fun parseRtlTcpHeader(data: ByteArray): RtlTcpHeader {
        require(data.size >= 12) { "rtl_tcp header too short" }
        val magic = String(data, 0, 4, Charsets.US_ASCII)
        require(magic == "RTL0") { "Unexpected rtl_tcp magic: $magic" }
        val buf = ByteBuffer.wrap(data, 4, 8).order(ByteOrder.BIG_ENDIAN)
        return RtlTcpHeader(magic, buf.int, buf.int)
    }

    fun parseRtlPowerCsv(text: String): List<SpectrumFrame> {
        val frames = ArrayList<SpectrumFrame>()
        for (line in text.lineSequence()) {
            val parts = line.split(',')
            if (parts.size < 7) continue
            val low = parts[2].trim().toDoubleOrNull() ?: continue
            val high = parts[3].trim().toDoubleOrNull() ?: continue
            val step = parts[4].trim().toDoubleOrNull() ?: continue
            val bins = parts.drop(6).mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
            if (bins.isNotEmpty()) {
                frames.add(SpectrumFrame((low + high) / 2.0, low, high, step, bins))
            }
        }
        return frames
    }

    fun parseHackRfSweepCsv(text: String): List<SpectrumFrame> = parseRtlPowerCsv(text)
}

/** Bookmarks as one line each: frequency, modulation and label, separated by tabs. */
object BookmarkText {
    fun write(list: List<Bookmark>): String =
        list.joinToString("\n") { "${it.freqHz}\t${clean(it.modulation)}\t${clean(it.label)}" }

    fun read(text: String): List<Bookmark> = text.lines().mapNotNull { line ->
        val parts = line.split('\t')
        val freq = parts[0].toLongOrNull()
        if (parts.size == 3 && freq != null) Bookmark(parts[2], freq, parts[1]) else null
    }

    private fun clean(text: String) = text.replace(Regex("[\\t\\r\\n]"), " ")
}
