// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Tactical band presets, bookmarks, rtl_tcp framing, and rtl_power/hackrf_sweep CSV parsers.
package org.froggerpro.sdr.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class BandCategory(val label: String) {
    ISM("ISM"),
    SUB_GHZ("Sub-GHz"),
    AVIATION("Aviation"),
    EMERGENCY("Emergency"),
    BROADCAST("Broadcast"),
}

data class BandPreset(
    val id: String,
    val name: String,
    val centerHz: Long,
    val sampleRateHz: Int,
    val spanHz: Long,
    val modulation: String,
    val description: String,
    val category: BandCategory = BandCategory.SUB_GHZ,
)

data class ScannerProfile(
    val id: String,
    val name: String,
    val category: BandCategory,
    val presetIds: List<String>,
    val dwellMs: Long,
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
        BandPreset("ism433", "ISM 433.92", 433_920_000L, 2_048_000, 2_048_000L, "ASK/FSK", "Keyfobs, sensors, weather stations", BandCategory.ISM),
        BandPreset("ism868", "ISM 868", 868_300_000L, 2_048_000, 2_048_000L, "FSK/LoRa", "EU LoRa, smart meters, alarms", BandCategory.ISM),
        BandPreset("ism915", "ISM 915", 915_000_000L, 2_400_000, 2_400_000L, "FSK/LoRa", "US LoRa, Meshtastic, utility telemetry", BandCategory.ISM),
        BandPreset("sub315", "Sub-GHz 315", 315_000_000L, 2_048_000, 2_048_000L, "ASK/OOK", "North American remotes, TPMS, garage openers", BandCategory.SUB_GHZ),
        BandPreset("pmr446", "PMR446", 446_100_000L, 1_024_000, 200_000L, "NFM", "License-free EU UHF handheld radios (446.0-446.2 MHz)", BandCategory.SUB_GHZ),
        BandPreset("fm", "FM Broadcast", 98_100_000L, 2_048_000, 2_048_000L, "WFM", "Local FM broadcast reference band", BandCategory.BROADCAST),
        BandPreset("airband", "Airband", 127_500_000L, 2_400_000, 19_000_000L, "AM", "VHF aviation voice 118-137 MHz", BandCategory.AVIATION),
        BandPreset("acars", "ACARS 131.55", 131_550_000L, 1_024_000, 500_000L, "AM-MSK", "Aircraft digital datalink messages", BandCategory.AVIATION),
        BandPreset("adsb", "ADS-B 1090", 1_090_000_000L, 2_000_000, 2_000_000L, "PPM", "Aircraft Mode-S transponders", BandCategory.AVIATION),
        BandPreset("emg1215", "Emergency 121.5", 121_500_000L, 1_024_000, 250_000L, "AM", "International aviation distress & ELT guard", BandCategory.EMERGENCY),
        BandPreset("marine16", "Marine VHF 16", 156_800_000L, 1_024_000, 250_000L, "NFM", "International maritime distress & calling 156.8 MHz", BandCategory.EMERGENCY),
        BandPreset("noaa_wx", "NOAA Weather", 162_475_000L, 1_024_000, 200_000L, "NFM", "US NOAA Weather Radio alert channels", BandCategory.EMERGENCY),
        BandPreset("frs_gmrs", "FRS/GMRS 462", 462_625_000L, 1_024_000, 500_000L, "NFM", "US FRS/GMRS emergency & family radio", BandCategory.EMERGENCY),
        BandPreset("noaa", "NOAA APT", 137_500_000L, 1_024_000, 1_024_000L, "FM-APT", "Weather satellite downlink 137.1-137.9 MHz", BandCategory.AVIATION),
    )

    val SCANNER_PROFILES: List<ScannerProfile> = listOf(
        ScannerProfile(
            id = "profile_ism",
            name = "ISM Sweep",
            category = BandCategory.ISM,
            presetIds = listOf("ism433", "ism868", "ism915"),
            dwellMs = 2_500L,
            description = "Cycle 433.92, 868.3, and 915 MHz ISM/LoRa bands",
        ),
        ScannerProfile(
            id = "profile_subghz",
            name = "Sub-GHz Recon",
            category = BandCategory.SUB_GHZ,
            presetIds = listOf("sub315", "ism433", "pmr446", "ism868", "ism915"),
            dwellMs = 2_500L,
            description = "Wide sub-GHz sweep: 315, 433, 446, 868, and 915 MHz",
        ),
        ScannerProfile(
            id = "profile_aviation",
            name = "Aviation Watch",
            category = BandCategory.AVIATION,
            presetIds = listOf("airband", "acars", "noaa", "adsb"),
            dwellMs = 3_000L,
            description = "Monitor Airband voice, ACARS, NOAA APT, and ADS-B 1090",
        ),
        ScannerProfile(
            id = "profile_emergency",
            name = "Emergency Guard",
            category = BandCategory.EMERGENCY,
            presetIds = listOf("emg1215", "marine16", "noaa_wx", "frs_gmrs"),
            dwellMs = 2_500L,
            description = "Guard 121.5 ELT, Marine Ch 16, NOAA WX, and FRS/GMRS",
        ),
    )

    fun presetsForProfile(profile: ScannerProfile): List<BandPreset> {
        val byId = ALL.associateBy { it.id }
        return profile.presetIds.mapNotNull { byId[it] }
    }

    fun presetsByCategory(category: BandCategory): List<BandPreset> =
        ALL.filter { it.category == category }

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
