// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure offline RF / Wi-Fi / BLE / Cellular / GNSS / LAN domain analyzers, profiles,
// beacon/frame decoders, and discovery packet parsers for KaeruRecon.
package org.froggerpro.recon

import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

object ReconAnalyzers {
    enum class Severity { LOW, MEDIUM, HIGH }

    private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

    /** minSdk 26-safe uppercase hex formatter. */
    fun bytesToHex(bytes: ByteArray, sep: String = " "): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(bytes.size * (2 + sep.length))
        for (i in bytes.indices) {
            if (i > 0 && sep.isNotEmpty()) sb.append(sep)
            val v = bytes[i].toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    // ----------------------------- Wi-Fi Profiles & Analyzers -----------------------------

    enum class WifiSortMode(val label: String) {
        RSSI("Signal"),
        RISK("Risk"),
        CHANNEL("Channel"),
        SSID("SSID"),
    }

    enum class WifiCadence(val label: String, val intervalMs: Long) {
        MANUAL("Manual", 0L),
        SEC_15("15s", 15_000L),
        SEC_30("30s", 30_000L),
        SEC_60("60s", 60_000L),
    }

    enum class WifiFilterPreset(val label: String) {
        ALL("All"),
        WEAK("Open/Weak"),
        ENTERPRISE("Enterprise"),
        HIDDEN("Hidden"),
        WIFI_6_7("Wi-Fi 6/6E/7"),
        DFS("DFS"),
    }

    enum class EvilTwinKind(val label: String) {
        MIXED_SECURITY("Security Downgrade / Mismatch"),
        VENDOR_CONFLICT("Conflicting OUI Vendors"),
        HIDDEN_OVERLAP("Hidden + Visible Overlap"),
    }

    data class EvilTwinAlert(
        val ssid: String,
        val kind: EvilTwinKind,
        val severity: Severity,
        val bssids: List<String>,
        val summary: String,
    )

    data class ChannelRec(
        val band: String,
        val label: String,
        val bestChannel: Int,
        val congestionScore: Int,
        val apCount: Int,
        val isDfs: Boolean = false,
    )

    data class WifiChannelAdvice(
        val best24: ChannelRec?,
        val best5NonDfs: ChannelRec?,
        val best5Dfs: ChannelRec?,
        val best6Psc: ChannelRec?,
        val dfsApCount: Int,
        val nonDfs5ApCount: Int,
        val sixGhzApCount: Int,
    )

    val FIVE_GHZ_NON_DFS_CHANNELS = listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
    val FIVE_GHZ_DFS_CHANNELS = listOf(52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144)
    val SIX_GHZ_PSC_CHANNELS = listOf(5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229)

    fun isDfsChannel(channel: Int, band: String): Boolean =
        band == "5 GHz" && channel in 52..144

    fun is6GhzPscChannel(channel: Int): Boolean = channel in SIX_GHZ_PSC_CHANNELS

    /** Maps Android ScanResult.WIFI_STANDARD_* integer codes (API 30+) without requiring newer stubs. */
    fun formatWifiStandard(standardCode: Int, band: String): String = when (standardCode) {
        1 -> "802.11a/b/g"
        4 -> "802.11n (Wi-Fi 4)"
        5 -> "802.11ac (Wi-Fi 5)"
        6 -> if (band == "6 GHz") "802.11ax (Wi-Fi 6E)" else "802.11ax (Wi-Fi 6)"
        7 -> "802.11ad"
        8 -> "802.11be (Wi-Fi 7)"
        else -> ""
    }

    /** Higher number = higher security risk (for sorting & downgrade checks). */
    fun securityRiskScore(ap: ReconEngine.WifiAp): Int {
        val s = ap.security.uppercase(Locale.US)
        val r = ap.riskFlag?.uppercase(Locale.US).orEmpty()
        return when {
            s == "WEP" -> 100
            s == "OPEN" && !r.contains("OWE-CAPABLE") -> 95
            s == "WPA" -> 85
            s == "OPEN" -> 70 // OWE transition open twin
            r.contains("TKIP") -> 65
            r.contains("WPS") -> 55
            s.contains("TRANSITION") -> 45
            s == "WPA2" -> 30
            s.contains("ENTERPRISE") && !s.contains("192") -> 20
            s == "OWE (ENHANCED OPEN)" -> 15
            s == "WPA3" -> 10
            s.contains("192") -> 5
            else -> 40
        }
    }

    private fun securityTier(ap: ReconEngine.WifiAp): String {
        val s = ap.security.uppercase(Locale.US)
        return when {
            s == "OPEN" && ap.riskFlag?.contains("OWE-capable", ignoreCase = true) == true -> "OWE_TRANSITION_OPEN"
            s == "OPEN" -> "OPEN"
            s == "WEP" -> "WEP"
            s == "WPA" -> "WPA1"
            s.contains("TRANSITION") -> "WPA2_WPA3_TRANSITION"
            s == "WPA2" -> "WPA2"
            s == "WPA3" -> "WPA3"
            s.contains("OWE") -> "OWE"
            s.contains("ENTERPRISE") -> "ENTERPRISE"
            else -> s
        }
    }

    private fun isRogueLikelyVendor(vendor: String): Boolean {
        val v = vendor.lowercase(Locale.US)
        return v.contains("hak5") || v.contains("pineapple") || v.contains("espressif") ||
            v.contains("raspberry pi") || v.contains("randomized") || v.contains("virtualbox") ||
            v.contains("vmware")
    }

    /**
     * Detects Evil-Twin / rogue AP indicators across a Wi-Fi survey:
     * 1. Same non-hidden SSID mixing incompatible security tiers (e.g. WPA3 + OPEN/WPA2).
     * 2. Same non-hidden SSID advertised by conflicting OUI vendors.
     * 3. Hidden SSID overlapping a visible SSID on the same channel with weaker security or
     *    sharing the same 5-octet BSSID base (multi-BSSID hidden shadow).
     */
    fun analyzeWifiEvilTwins(aps: List<ReconEngine.WifiAp>): List<EvilTwinAlert> {
        val alerts = mutableListOf<EvilTwinAlert>()
        val visible = aps.filter { !it.hidden && it.ssid.isNotBlank() && it.ssid != "<Hidden SSID>" }
        val hidden = aps.filter { it.hidden || it.ssid.isBlank() || it.ssid == "<Hidden SSID>" }

        val bySsid = visible.groupBy { it.ssid }
        for ((ssid, group) in bySsid) {
            if (group.size < 2) continue

            // 1. Mixed security tiers (ignore benign OWE transition pair: OWE_TRANSITION_OPEN + OWE)
            val tiers = group.map { securityTier(it) }.toSet()
            val benignOwePair = tiers == setOf("OWE_TRANSITION_OPEN", "OWE")
            if (tiers.size >= 2 && !benignOwePair) {
                val hasWeak = tiers.any { it == "OPEN" || it == "WEP" || it == "WPA1" }
                val hasStrong = tiers.any { it == "WPA2" || it == "WPA3" || it == "ENTERPRISE" || it == "WPA2_WPA3_TRANSITION" || it == "OWE" }
                val sev = if (hasWeak && hasStrong) Severity.HIGH else Severity.MEDIUM
                val secSummary = group.map { it.security }.distinct().joinToString(" + ")
                alerts += EvilTwinAlert(
                    ssid = ssid,
                    kind = EvilTwinKind.MIXED_SECURITY,
                    severity = sev,
                    bssids = group.map { it.bssid }.distinct(),
                    summary = "Mixed security on \"$ssid\": $secSummary across ${group.size} BSSIDs",
                )
            }

            // 2. Conflicting OUI vendors for the same SSID
            val vendors = group.map { it.vendor }.distinct()
            if (vendors.size >= 2) {
                val sev = if (vendors.any { isRogueLikelyVendor(it) }) Severity.HIGH else Severity.MEDIUM
                alerts += EvilTwinAlert(
                    ssid = ssid,
                    kind = EvilTwinKind.VENDOR_CONFLICT,
                    severity = sev,
                    bssids = group.map { it.bssid }.distinct(),
                    summary = "Conflicting vendors for \"$ssid\": ${vendors.joinToString(" vs ")}",
                )
            }
        }

        // 3. Hidden + Visible overlap (same 5-octet BSSID base OR same channel + weaker/conflicting AP)
        for (h in hidden) {
            val hPrefix = h.bssid.take(14) // AA:BB:CC:DD:EE
            val sameBase = visible.filter { v -> hPrefix.length == 14 && v.bssid.startsWith(hPrefix) }
            if (sameBase.isNotEmpty()) {
                val partner = sameBase.maxBy { it.rssi }
                val sev = if (securityRiskScore(h) > securityRiskScore(partner)) Severity.HIGH else Severity.LOW
                alerts += EvilTwinAlert(
                    ssid = partner.ssid,
                    kind = EvilTwinKind.HIDDEN_OVERLAP,
                    severity = sev,
                    bssids = listOf(h.bssid, partner.bssid).distinct(),
                    summary = "Hidden BSSID ${h.bssid} (${h.security}) shares MAC prefix with \"${partner.ssid}\" (${partner.security}) on Ch ${h.channel}",
                )
                continue
            }
            val coChannel = visible.filter { v ->
                v.band == h.band && v.channel == h.channel && abs(v.rssi - h.rssi) <= 12 &&
                    (securityRiskScore(h) > securityRiskScore(v) || h.vendor != v.vendor)
            }
            if (coChannel.isNotEmpty()) {
                val partner = coChannel.maxBy { it.rssi }
                val sev = if (h.security == "OPEN" || h.security == "WEP" || isRogueLikelyVendor(h.vendor)) Severity.HIGH else Severity.MEDIUM
                alerts += EvilTwinAlert(
                    ssid = partner.ssid,
                    kind = EvilTwinKind.HIDDEN_OVERLAP,
                    severity = sev,
                    bssids = listOf(h.bssid, partner.bssid).distinct(),
                    summary = "Hidden AP ${h.bssid} (${h.vendor}, ${h.security}) overlaps \"${partner.ssid}\" on ${h.band} Ch ${h.channel}",
                )
            }
        }

        return alerts.sortedWith(compareByDescending<EvilTwinAlert> { it.severity.ordinal }.thenBy { it.ssid })
    }

    fun filterAndSortWifi(
        aps: List<ReconEngine.WifiAp>,
        bandFilter: String,
        preset: WifiFilterPreset,
        query: String,
        sortMode: WifiSortMode,
        evilTwinBssids: Set<String> = emptySet(),
    ): List<ReconEngine.WifiAp> {
        val q = query.trim().lowercase(Locale.US)
        val filtered = aps.filter { ap ->
            val bandOk = bandFilter == "All" || ap.band == bandFilter
            val presetOk = when (preset) {
                WifiFilterPreset.ALL -> true
                WifiFilterPreset.WEAK -> ap.security == "OPEN" || ap.security == "WEP" || ap.security == "WPA" || ap.riskFlag != null
                WifiFilterPreset.ENTERPRISE -> ap.security.contains("Enterprise", ignoreCase = true) ||
                    ap.rawCapabilities.contains("EAP", ignoreCase = true)
                WifiFilterPreset.HIDDEN -> ap.hidden
                WifiFilterPreset.WIFI_6_7 -> ap.band == "6 GHz" ||
                    ap.standard.contains("11ax", ignoreCase = true) ||
                    ap.standard.contains("11be", ignoreCase = true) ||
                    ap.standard.contains("Wi-Fi 6", ignoreCase = true) ||
                    ap.standard.contains("Wi-Fi 7", ignoreCase = true)
                WifiFilterPreset.DFS -> ap.isDfs || isDfsChannel(ap.channel, ap.band)
            }
            val queryOk = q.isEmpty() ||
                ap.ssid.lowercase(Locale.US).contains(q) ||
                ap.bssid.lowercase(Locale.US).contains(q) ||
                ap.vendor.lowercase(Locale.US).contains(q) ||
                ap.security.lowercase(Locale.US).contains(q) ||
                ap.standard.lowercase(Locale.US).contains(q)
            bandOk && presetOk && queryOk
        }
        return when (sortMode) {
            WifiSortMode.RSSI -> filtered.sortedByDescending { it.rssi }
            WifiSortMode.RISK -> filtered.sortedWith(
                compareByDescending<ReconEngine.WifiAp> { if (it.bssid in evilTwinBssids) 1 else 0 }
                    .thenByDescending { securityRiskScore(it) }
                    .thenByDescending { it.rssi }
            )
            WifiSortMode.CHANNEL -> filtered.sortedWith(
                compareBy<ReconEngine.WifiAp> { bandOrder(it.band) }
                    .thenBy { it.channel }
                    .thenByDescending { it.rssi }
            )
            WifiSortMode.SSID -> filtered.sortedWith(
                compareBy<ReconEngine.WifiAp> { it.hidden }
                    .thenBy { it.ssid.lowercase(Locale.US) }
                    .thenByDescending { it.rssi }
            )
        }
    }

    private fun bandOrder(band: String): Int = when (band) {
        "2.4 GHz" -> 0
        "5 GHz" -> 1
        "6 GHz" -> 2
        else -> 3
    }

    /** Recommends least-congested channels across 2.4 GHz (1/6/11), 5 GHz (non-DFS & DFS), and 6 GHz PSC. */
    fun adviseWifiChannels(aps: List<ReconEngine.WifiAp>): WifiChannelAdvice {
        val aps24 = aps.filter { it.band == "2.4 GHz" && it.channel > 0 }
        val aps5 = aps.filter { it.band == "5 GHz" && it.channel > 0 }
        val aps6 = aps.filter { it.band == "6 GHz" && it.channel > 0 }

        val best24 = if (aps24.isEmpty()) null else {
            val scored = listOf(1, 6, 11).map { ch ->
                val score = aps24.sumOf { ap ->
                    val halfSpan = if (ap.widthMhz >= 40) 4 else 2
                    val dist = abs(ap.channel - ch)
                    val radius = halfSpan + 2
                    if (dist <= radius) ((radius + 1 - dist) * (ap.rssi + 100).coerceAtLeast(1)) else 0
                }
                val direct = aps24.count { abs(it.channel - ch) <= 2 }
                ChannelRec("2.4 GHz", "2.4 GHz", ch, score, direct)
            }
            scored.minBy { it.congestionScore }
        }

        fun scoreWideBand(candidates: List<Int>, bandAps: List<ReconEngine.WifiAp>, band: String, label: String, isDfs: Boolean): ChannelRec? {
            if (bandAps.isEmpty()) return null
            val scored = candidates.map { ch ->
                var score = 0
                var overlapping = 0
                for (ap in bandAps) {
                    // Each 5 MHz step = 1 channel number; 20 MHz = +/-2, 40 MHz = +/-4, 80 MHz = +/-8, 160 MHz = +/-16, 320 MHz = +/-32
                    val halfCh = (ap.widthMhz.coerceAtLeast(20) / 10).coerceAtLeast(2)
                    val dist = abs(ap.channel - ch)
                    if (dist <= halfCh) {
                        overlapping++
                        val weight = ((halfCh + 1 - dist) * (ap.rssi + 100).coerceAtLeast(1))
                        score += weight
                    }
                }
                ChannelRec(band, label, ch, score, overlapping, isDfs)
            }
            return scored.minWith(compareBy<ChannelRec> { it.congestionScore }.thenBy { it.apCount }.thenBy { it.bestChannel })
        }

        val best5NonDfs = scoreWideBand(FIVE_GHZ_NON_DFS_CHANNELS, aps5, "5 GHz", "5 GHz non-DFS", isDfs = false)
        val best5Dfs = scoreWideBand(FIVE_GHZ_DFS_CHANNELS, aps5, "5 GHz", "5 GHz DFS", isDfs = true)
        val best6Psc = scoreWideBand(SIX_GHZ_PSC_CHANNELS, aps6, "6 GHz", "6 GHz PSC", isDfs = false)

        return WifiChannelAdvice(
            best24 = best24,
            best5NonDfs = best5NonDfs,
            best5Dfs = best5Dfs,
            best6Psc = best6Psc,
            dfsApCount = aps5.count { it.isDfs || isDfsChannel(it.channel, it.band) },
            nonDfs5ApCount = aps5.count { !it.isDfs && !isDfsChannel(it.channel, it.band) },
            sixGhzApCount = aps6.size,
        )
    }

    // ----------------------------- BLE Profiles & Advertisement Decoders -----------------------------

    enum class BleScanProfile(val label: String, val detail: String) {
        BALANCED("Balanced", "Balanced duty cycle"),
        LOW_LATENCY("Low Latency", "Fastest continuous capture"),
        LOW_POWER("Low Power", "Battery-friendly sweep"),
        EXTENDED_PHY("Legacy + Ext PHY", "BLE 5 Coded/2M + Legacy"),
    }

    data class AdStructure(
        val type: Int,
        val typeName: String,
        val length: Int,
        val hex: String,
        val summary: String?,
    )

    data class DecodedBeacon(
        val protocol: String,
        val subtype: String,
        val details: List<Pair<String, String>>,
        val trackerHint: String? = null,
    )

    data class BleDecodedFrame(
        val beacons: List<DecodedBeacon>,
        val adStructures: List<AdStructure>,
        val rawHex: String,
        val txPowerDbm: Int? = null,
        val flagsText: String? = null,
    )

    private fun adTypeName(type: Int): String = when (type) {
        0x01 -> "Flags"
        0x02 -> "16-bit UUIDs (Incomplete)"
        0x03 -> "16-bit UUIDs (Complete)"
        0x04 -> "32-bit UUIDs (Incomplete)"
        0x05 -> "32-bit UUIDs (Complete)"
        0x06 -> "128-bit UUIDs (Incomplete)"
        0x07 -> "128-bit UUIDs (Complete)"
        0x08 -> "Short Local Name"
        0x09 -> "Complete Local Name"
        0x0A -> "TX Power Level"
        0x14 -> "16-bit Solicitation UUIDs"
        0x16 -> "Service Data (16-bit)"
        0x19 -> "Appearance"
        0x20 -> "Service Data (32-bit)"
        0x21 -> "Service Data (128-bit)"
        0x24 -> "URI"
        0xFF -> "Manufacturer Data"
        else -> "AD 0x${type.toString(16).uppercase(Locale.US).padStart(2, '0')}"
    }

    private fun formatFlags(flagsByte: Int): String {
        val parts = mutableListOf<String>()
        if ((flagsByte and 0x01) != 0) parts += "LE Limited"
        if ((flagsByte and 0x02) != 0) parts += "LE General"
        if ((flagsByte and 0x04) != 0) parts += "BR/EDR Off"
        if ((flagsByte and 0x08) != 0) parts += "Dual Controller"
        if ((flagsByte and 0x10) != 0) parts += "Dual Host"
        return if (parts.isEmpty()) "0x${flagsByte.toString(16).uppercase(Locale.US)}" else parts.joinToString(", ")
    }

    private fun formatUuid16Bytes(bytes: ByteArray, offset: Int): String {
        val hex = bytesToHex(bytes.copyOfRange(offset, offset + 16), sep = "")
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    private fun appleModelName(modelId: Int): String = when (modelId) {
        0x0220 -> "AirPods (1st gen)"
        0x0F20 -> "AirPods (2nd gen)"
        0x1320 -> "AirPods (3rd gen)"
        0x1920 -> "AirPods (4th gen)"
        0x0E20 -> "AirPods Pro"
        0x1420 -> "AirPods Pro (2nd gen)"
        0x2420 -> "AirPods Pro (2nd gen USB-C)"
        0x0A20 -> "AirPods Max"
        0x0320 -> "Powerbeats3"
        0x0520 -> "BeatsX"
        0x0620 -> "Beats Solo3"
        0x0920 -> "Beats Studio3"
        0x0B20 -> "Powerbeats Pro"
        0x0C20 -> "Beats Solo Pro"
        0x1120 -> "Beats Studio Buds"
        0x1220 -> "Beats Fit Pro"
        else -> "Model 0x${modelId.toString(16).uppercase(Locale.US).padStart(4, '0')}"
    }

    private fun appleNearbyActionName(action: Int): String = when (action) {
        0x01 -> "Apple TV Setup"
        0x04 -> "Mobile Backup"
        0x05 -> "Watch Setup"
        0x06 -> "Apple TV Pair"
        0x07 -> "Internet Relay"
        0x08 -> "Wi-Fi Password Share"
        0x09 -> "iOS Setup"
        0x0A -> "Repair"
        0x0B -> "Speaker Setup"
        0x0C -> "Apple Pay"
        0x0D -> "Whole Home Audio"
        0x0E -> "Developer Tools Pairing"
        0x0F -> "Answered Call"
        0x10 -> "Ended Call"
        0x13 -> "Apple TV Keyboard"
        0x14 -> "AirPods Setup"
        0x19 -> "HomePod Setup"
        0x1B -> "Setup New Device"
        else -> "Action 0x${action.toString(16).uppercase(Locale.US).padStart(2, '0')}"
    }

    /** Decodes Apple manufacturer payload (bytes AFTER the 0x004C company ID). */
    fun decodeAppleContinuity(payload: ByteArray): List<DecodedBeacon> {
        val out = mutableListOf<DecodedBeacon>()
        var pos = 0
        while (pos + 1 < payload.size) {
            val subtype = payload[pos].toInt() and 0xFF
            val subLen = payload[pos + 1].toInt() and 0xFF
            val dataStart = pos + 2
            val dataEnd = (dataStart + subLen).coerceAtMost(payload.size)
            val data = if (dataStart <= dataEnd) payload.copyOfRange(dataStart, dataEnd) else ByteArray(0)

            when (subtype) {
                0x02 -> {
                    // iBeacon: subtype 0x02, length 0x15 (21 bytes: 16B UUID + 2B major + 2B minor + 1B tx)
                    if (subLen == 0x15 && data.size >= 21) {
                        val uuid = formatUuid16Bytes(data, 0)
                        val major = ((data[16].toInt() and 0xFF) shl 8) or (data[17].toInt() and 0xFF)
                        val minor = ((data[18].toInt() and 0xFF) shl 8) or (data[19].toInt() and 0xFF)
                        val tx = data[20].toInt()
                        out += DecodedBeacon(
                            protocol = "iBeacon",
                            subtype = "Apple iBeacon",
                            details = listOf(
                                "UUID" to uuid,
                                "Major" to major.toString(),
                                "Minor" to minor.toString(),
                                "TX @ 1m" to "$tx dBm",
                            ),
                        )
                    } else {
                        out += DecodedBeacon("Apple Continuity", "iBeacon (truncated)", listOf("Hex" to bytesToHex(data)))
                    }
                }
                0x05 -> out += DecodedBeacon(
                    protocol = "Apple Continuity",
                    subtype = "AirDrop",
                    details = listOf("Payload" to "${data.size}B · ${bytesToHex(data)}"),
                )
                0x07 -> {
                    val details = mutableListOf<Pair<String, String>>()
                    if (data.size >= 3) {
                        val model = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                        details += "Device" to appleModelName(model)
                    }
                    if (data.size >= 8) {
                        val batt1 = data[6].toInt() and 0xFF
                        val batt2 = data[7].toInt() and 0xFF
                        val left = (batt1 ushr 4) and 0x0F
                        val right = batt1 and 0x0F
                        val caseB = batt2 and 0x0F
                        val fmt = { v: Int -> if (v <= 10) "${v * 10}%" else "—" }
                        details += "Battery (L/R/Case)" to "${fmt(left)} / ${fmt(right)} / ${fmt(caseB)}"
                    }
                    if (details.isEmpty()) details += "Raw" to bytesToHex(data)
                    out += DecodedBeacon("Apple Continuity", "AirPods / Beats", details)
                }
                0x08 -> out += DecodedBeacon("Apple Continuity", "Hey Siri", listOf("Raw" to bytesToHex(data)))
                0x09 -> {
                    val details = mutableListOf<Pair<String, String>>()
                    if (data.size >= 6) {
                        val ip = "${data[2].toInt() and 0xFF}.${data[3].toInt() and 0xFF}.${data[4].toInt() and 0xFF}.${data[5].toInt() and 0xFF}"
                        details += "Target IPv4" to ip
                    }
                    details += "Raw" to bytesToHex(data)
                    out += DecodedBeacon("Apple Continuity", "AirPlay Target", details)
                }
                0x0A -> out += DecodedBeacon("Apple Continuity", "AirPlay Source", listOf("Raw" to bytesToHex(data)))
                0x0C -> out += DecodedBeacon("Apple Continuity", "Handoff", listOf("Clipboard/Activity" to bytesToHex(data)))
                0x0D -> out += DecodedBeacon("Apple Continuity", "Tethering Target", listOf("Raw" to bytesToHex(data)))
                0x0E -> out += DecodedBeacon("Apple Continuity", "Tethering Source", listOf("Raw" to bytesToHex(data)))
                0x0F -> {
                    val details = mutableListOf<Pair<String, String>>()
                    if (data.size >= 2) {
                        details += "Flags" to "0x${(data[0].toInt() and 0xFF).toString(16).uppercase(Locale.US).padStart(2, '0')}"
                        details += "Action" to appleNearbyActionName(data[1].toInt() and 0xFF)
                    } else {
                        details += "Raw" to bytesToHex(data)
                    }
                    out += DecodedBeacon("Apple Continuity", "Nearby Action", details)
                }
                0x10 -> {
                    val details = mutableListOf<Pair<String, String>>()
                    if (data.size >= 2) {
                        val activity = data[0].toInt() and 0x0F
                        val flags = data[1].toInt() and 0xFF
                        details += "Activity" to "0x${activity.toString(16).uppercase(Locale.US)}"
                        details += "Status Flags" to "0x${flags.toString(16).uppercase(Locale.US).padStart(2, '0')}"
                    } else {
                        details += "Raw" to bytesToHex(data)
                    }
                    out += DecodedBeacon("Apple Continuity", "Nearby Info", details)
                }
                0x12 -> {
                    val details = mutableListOf<Pair<String, String>>()
                    if (data.isNotEmpty()) {
                        val st = data[0].toInt() and 0xFF
                        val batt = when ((st ushr 6) and 0x03) {
                            0 -> "Full"
                            1 -> "Medium"
                            2 -> "Low"
                            else -> "Critical"
                        }
                        val state = if (subLen >= 0x19) "Separated / Offline Finding" else "Nearby / Paired"
                        details += "State" to state
                        details += "Battery" to batt
                        details += "Status Byte" to "0x${st.toString(16).uppercase(Locale.US).padStart(2, '0')}"
                    }
                    out += DecodedBeacon(
                        protocol = "Apple Continuity",
                        subtype = "FindMy / AirTag",
                        details = details,
                        trackerHint = "Apple FindMy / AirTag beacon",
                    )
                }
                else -> {
                    if (subLen == 0 && data.isEmpty()) break
                    out += DecodedBeacon(
                        protocol = "Apple Continuity",
                        subtype = "Type 0x${subtype.toString(16).uppercase(Locale.US).padStart(2, '0')}",
                        details = listOf("Raw" to bytesToHex(data)),
                    )
                }
            }
            if (subLen == 0) {
                pos += 2
            } else {
                pos = dataEnd
            }
        }
        return out
    }

    private val EDDYSTONE_SCHEMES = arrayOf("http://www.", "https://www.", "http://", "https://")
    private val EDDYSTONE_EXPANSIONS = arrayOf(
        ".com/", ".org/", ".edu/", ".net/", ".info/", ".biz/", ".gov/",
        ".com", ".org", ".edu", ".net", ".info", ".biz", ".gov",
    )

    /** Decodes Eddystone service data (bytes AFTER the 0xFEAA 16-bit service UUID). */
    fun decodeEddystone(serviceData: ByteArray): DecodedBeacon? {
        if (serviceData.isEmpty()) return null
        return when (serviceData[0].toInt() and 0xFF) {
            0x00 -> {
                if (serviceData.size < 18) return DecodedBeacon("Eddystone", "UID (truncated)", listOf("Raw" to bytesToHex(serviceData)))
                val tx = serviceData[1].toInt()
                val ns = bytesToHex(serviceData.copyOfRange(2, 12), sep = "")
                val inst = bytesToHex(serviceData.copyOfRange(12, 18), sep = "")
                DecodedBeacon(
                    protocol = "Eddystone",
                    subtype = "Eddystone-UID",
                    details = listOf(
                        "Namespace" to ns,
                        "Instance" to inst,
                        "TX @ 0m" to "$tx dBm",
                    ),
                )
            }
            0x10 -> {
                if (serviceData.size < 3) return DecodedBeacon("Eddystone", "URL (truncated)", listOf("Raw" to bytesToHex(serviceData)))
                val tx = serviceData[1].toInt()
                val schemeIdx = serviceData[2].toInt() and 0xFF
                val sb = StringBuilder(EDDYSTONE_SCHEMES.getOrElse(schemeIdx) { "http://" })
                for (i in 3 until serviceData.size) {
                    val b = serviceData[i].toInt() and 0xFF
                    if (b in EDDYSTONE_EXPANSIONS.indices) {
                        sb.append(EDDYSTONE_EXPANSIONS[b])
                    } else if (b in 0x20..0x7E) {
                        sb.append(b.toChar())
                    }
                }
                DecodedBeacon(
                    protocol = "Eddystone",
                    subtype = "Eddystone-URL",
                    details = listOf(
                        "URL" to sb.toString(),
                        "TX @ 0m" to "$tx dBm",
                    ),
                )
            }
            0x20 -> {
                if (serviceData.size < 14) return DecodedBeacon("Eddystone", "TLM (truncated)", listOf("Raw" to bytesToHex(serviceData)))
                val ver = serviceData[1].toInt() and 0xFF
                if (ver != 0x00) {
                    return DecodedBeacon("Eddystone", "Eddystone-eTLM (encrypted)", listOf("Version" to "0x${ver.toString(16)}", "Raw" to bytesToHex(serviceData)))
                }
                val vbattMv = ((serviceData[2].toInt() and 0xFF) shl 8) or (serviceData[3].toInt() and 0xFF)
                val tempRaw = ((serviceData[4].toInt() and 0xFF) shl 8) or (serviceData[5].toInt() and 0xFF)
                val tempStr = if (tempRaw == 0x8000) "N/A" else String.format(Locale.US, "%.1f °C", tempRaw.toShort().toInt() / 256.0)
                val advCnt = ((serviceData[6].toLong() and 0xFF) shl 24) or
                    ((serviceData[7].toLong() and 0xFF) shl 16) or
                    ((serviceData[8].toLong() and 0xFF) shl 8) or
                    (serviceData[9].toLong() and 0xFF)
                val secTenths = ((serviceData[10].toLong() and 0xFF) shl 24) or
                    ((serviceData[11].toLong() and 0xFF) shl 16) or
                    ((serviceData[12].toLong() and 0xFF) shl 8) or
                    (serviceData[13].toLong() and 0xFF)
                val totalSec = secTenths / 10L
                val days = totalSec / 86400L
                val hours = (totalSec % 86400L) / 3600L
                val mins = (totalSec % 3600L) / 60L
                val uptimeStr = if (days > 0) "${days}d ${hours}h ${mins}m" else "${hours}h ${mins}m ${totalSec % 60L}s"
                DecodedBeacon(
                    protocol = "Eddystone",
                    subtype = "Eddystone-TLM",
                    details = listOf(
                        "Battery" to "$vbattMv mV",
                        "Temp" to tempStr,
                        "PDU Count" to advCnt.toString(),
                        "Uptime" to uptimeStr,
                    ),
                )
            }
            0x30 -> {
                if (serviceData.size < 10) return DecodedBeacon("Eddystone", "EID (truncated)", listOf("Raw" to bytesToHex(serviceData)))
                val tx = serviceData[1].toInt()
                val eid = bytesToHex(serviceData.copyOfRange(2, 10), sep = "")
                DecodedBeacon(
                    protocol = "Eddystone",
                    subtype = "Eddystone-EID",
                    details = listOf("Ephemeral ID" to eid, "TX @ 0m" to "$tx dBm"),
                )
            }
            else -> null
        }
    }

    /** Decodes Microsoft Manufacturer Data (bytes AFTER 0x0006 company ID) for SwiftPair. */
    fun decodeMicrosoftMfg(payload: ByteArray): DecodedBeacon? {
        if (payload.size < 2) return null
        val beaconType = payload[0].toInt() and 0xFF
        if (beaconType != 0x03) return null // 0x03 = Microsoft Swift Pair
        val scenario = payload[1].toInt() and 0xFF
        val scenarioLabel = when (scenario) {
            0x00 -> "Pairing Only"
            0x01 -> "Pairing + Icon"
            0x02 -> "Pairing + Icon + Name"
            else -> "Scenario 0x${scenario.toString(16).uppercase(Locale.US)}"
        }
        val details = mutableListOf("Mode" to scenarioLabel)
        val nameOffset = when (scenario) {
            0x00 -> 3
            0x01 -> 6
            0x02 -> 6
            else -> 2
        }
        if (payload.size > nameOffset) {
            val rawName = String(payload, nameOffset, payload.size - nameOffset, Charsets.UTF_8)
                .filter { it.code in 0x20..0x7E }.trim()
            if (rawName.isNotEmpty()) details += "Display Name" to rawName
        }
        return DecodedBeacon("Microsoft SwiftPair", scenarioLabel, details)
    }

    /** Decodes Google Fast Pair / FMDN service data (bytes AFTER 0xFE2C 16-bit service UUID). */
    fun decodeFastPair(serviceData: ByteArray): DecodedBeacon? {
        if (serviceData.isEmpty()) return null
        return if (serviceData.size == 3) {
            val modelId = bytesToHex(serviceData, sep = "")
            DecodedBeacon(
                protocol = "Google Fast Pair",
                subtype = "Discoverable Pairing",
                details = listOf("Model ID" to "0x$modelId"),
            )
        } else {
            val first = serviceData[0].toInt() and 0xFF
            if (first == 0x40 || first == 0x41) {
                DecodedBeacon(
                    protocol = "Google Fast Pair",
                    subtype = "Find My Device Network (FMDN)",
                    details = listOf("Frame Type" to "0x${first.toString(16).uppercase(Locale.US)}", "Payload" to bytesToHex(serviceData)),
                    trackerHint = "Google Find My Device (0xFE2C)",
                )
            } else {
                DecodedBeacon(
                    protocol = "Google Fast Pair",
                    subtype = "Account Key Filter",
                    details = listOf("Filter Bytes" to "${serviceData.size}B · ${bytesToHex(serviceData)}"),
                )
            }
        }
    }

    /**
     * Parses raw BLE advertisement/scan-response bytes into AD-Structure TLVs and decodes
     * iBeacon, Eddystone (UID/URL/TLM/EID), Apple Continuity subtypes, Microsoft SwiftPair,
     * and Google Fast Pair. Pure offline parser.
     */
    fun decodeBleAdvertisement(rawBytes: ByteArray?): BleDecodedFrame {
        if (rawBytes == null || rawBytes.isEmpty()) {
            return BleDecodedFrame(emptyList(), emptyList(), "")
        }
        val structures = mutableListOf<AdStructure>()
        val beacons = mutableListOf<DecodedBeacon>()
        var txPower: Int? = null
        var flagsText: String? = null

        var i = 0
        var lastNonZeroEnd = 0
        while (i < rawBytes.size) {
            val len = rawBytes[i].toInt() and 0xFF
            if (len == 0) break
            if (i + 1 >= rawBytes.size) break
            val adType = rawBytes[i + 1].toInt() and 0xFF
            val dataStart = i + 2
            val dataEnd = (i + 1 + len).coerceAtMost(rawBytes.size)
            val data = if (dataStart <= dataEnd) rawBytes.copyOfRange(dataStart, dataEnd) else ByteArray(0)
            lastNonZeroEnd = dataEnd

            var summary: String? = null
            when (adType) {
                0x01 -> if (data.isNotEmpty()) {
                    flagsText = formatFlags(data[0].toInt() and 0xFF)
                    summary = flagsText
                }
                0x02, 0x03 -> {
                    val uuids = mutableListOf<String>()
                    var p = 0
                    while (p + 1 < data.size) {
                        val u16 = ((data[p + 1].toInt() and 0xFF) shl 8) or (data[p].toInt() and 0xFF)
                        uuids += "0x${u16.toString(16).uppercase(Locale.US).padStart(4, '0')}"
                        p += 2
                    }
                    if (uuids.isNotEmpty()) summary = uuids.joinToString(", ")
                }
                0x08, 0x09 -> {
                    val txt = String(data, Charsets.UTF_8).filter { it.code in 0x20..0x7E }.trim()
                    if (txt.isNotEmpty()) summary = "\"$txt\""
                }
                0x0A -> if (data.isNotEmpty()) {
                    txPower = data[0].toInt()
                    summary = "$txPower dBm"
                }
                0x16 -> if (data.size >= 2) {
                    val uuid16 = ((data[1].toInt() and 0xFF) shl 8) or (data[0].toInt() and 0xFF)
                    val uuidHex = "0x${uuid16.toString(16).uppercase(Locale.US).padStart(4, '0')}"
                    val sd = data.copyOfRange(2, data.size)
                    summary = "UUID $uuidHex (${sd.size}B)"
                    when (uuid16) {
                        0xFEAA -> decodeEddystone(sd)?.let {
                            beacons += it
                            summary = "UUID $uuidHex · ${it.subtype}"
                        }
                        0xFE2C -> decodeFastPair(sd)?.let {
                            beacons += it
                            summary = "UUID $uuidHex · ${it.subtype}"
                        }
                        0xFEED -> summary = "UUID $uuidHex · Tile Tracker"
                        0xFD5A -> summary = "UUID $uuidHex · Samsung SmartTag"
                        0xFE33 -> summary = "UUID $uuidHex · Chipolo Tracker"
                    }
                }
                0xFF -> if (data.size >= 2) {
                    val cid = ((data[1].toInt() and 0xFF) shl 8) or (data[0].toInt() and 0xFF)
                    val cidHex = "0x${cid.toString(16).uppercase(Locale.US).padStart(4, '0')}"
                    val payload = data.copyOfRange(2, data.size)
                    summary = "Company $cidHex (${payload.size}B)"
                    when (cid) {
                        0x004C -> {
                            val decoded = decodeAppleContinuity(payload)
                            beacons += decoded
                            if (decoded.isNotEmpty()) {
                                summary = "Apple ($cidHex) · ${decoded.joinToString(", ") { it.subtype }}"
                            }
                        }
                        0x0006 -> decodeMicrosoftMfg(payload)?.let {
                            beacons += it
                            summary = "Microsoft ($cidHex) · SwiftPair"
                        }
                    }
                }
            }

            structures += AdStructure(
                type = adType,
                typeName = adTypeName(adType),
                length = data.size,
                hex = bytesToHex(data),
                summary = summary,
            )
            i = dataEnd
        }

        val trimmed = if (lastNonZeroEnd > 0) rawBytes.copyOfRange(0, lastNonZeroEnd) else rawBytes
        return BleDecodedFrame(
            beacons = beacons,
            adStructures = structures,
            rawHex = bytesToHex(trimmed),
            txPowerDbm = txPower,
            flagsText = flagsText,
        )
    }

    fun isFollowingTracker(
        isTracker: Boolean,
        isTrusted: Boolean,
        firstSeenMs: Long,
        lastSeenMs: Long,
        hits: Int,
        minDurationSec: Long,
        minHits: Int,
    ): Boolean {
        if (!isTracker || isTrusted) return false
        val durSec = ((lastSeenMs - firstSeenMs) / 1000L).coerceAtLeast(0L)
        return durSec >= minDurationSec && hits >= minHits
    }

    // ----------------------------- Cellular & GNSS Analyzers -----------------------------

    enum class CellFilter(val label: String) {
        ALL("All"),
        NR_5G("5G NR"),
        LTE_4G("4G LTE"),
        WCDMA_3G("3G"),
        GSM_2G("2G"),
    }

    enum class GnssFilter(val label: String) {
        ALL("All"),
        GPS("GPS"),
        GALILEO("Galileo"),
        GLONASS("GLONASS"),
        BEIDOU("BeiDou"),
        QZSS("QZSS"),
    }

    data class CellBaseline(
        val plmn: String?,
        val maxTechRank: Int,
        val lastTech: String?,
        val observedTacs: Set<String>,
        val lastTac: String?,
        val lastPci: String?,
        val lastArfcn: String?,
        val lastDbm: Int?,
        val samples: Int,
    )

    data class CellAnomaly(
        val severity: Severity,
        val code: String,
        val title: String,
        val detail: String,
    )

    fun techRank(tech: String): Int = when {
        tech.contains("5G", ignoreCase = true) || tech.contains("NR", ignoreCase = true) -> 4
        tech.contains("4G", ignoreCase = true) || tech.contains("LTE", ignoreCase = true) -> 3
        tech.contains("3G", ignoreCase = true) || tech.contains("WCDMA", ignoreCase = true) -> 2
        tech.contains("2G", ignoreCase = true) || tech.contains("GSM", ignoreCase = true) -> 1
        else -> 0
    }

    fun matchesCellFilter(tech: String, filter: CellFilter): Boolean = when (filter) {
        CellFilter.ALL -> true
        CellFilter.NR_5G -> techRank(tech) == 4
        CellFilter.LTE_4G -> techRank(tech) == 3
        CellFilter.WCDMA_3G -> techRank(tech) == 2
        CellFilter.GSM_2G -> techRank(tech) == 1
    }

    private fun isSuspiciousPlmn(plmn: String): Boolean {
        val norm = plmn.trim()
        if (norm.isEmpty() || norm.contains('?')) return true
        val parts = norm.split('-')
        if (parts.size != 2) return true
        val mcc = parts[0]
        val mnc = parts[1]
        if (mcc == "001" || mcc == "999" || mcc == "000") return true
        if (mcc.length != 3 || !mcc.all { it.isDigit() } || mnc.isEmpty() || !mnc.all { it.isDigit() }) return true
        return false
    }

    /**
     * Stateful IMSI-Catcher / Cell Anomaly & Downgrade Monitor.
     * Compares the current tower snapshot against the observed baseline and returns
     * (anomalies, updatedBaseline).
     */
    fun analyzeCellAnomalies(
        current: List<ReconEngine.CellTower>,
        baseline: CellBaseline?,
    ): Pair<List<CellAnomaly>, CellBaseline> {
        val serving = current.firstOrNull { it.registered }
        val neighbors = current.filter { !it.registered }
        val anomalies = mutableListOf<CellAnomaly>()

        if (serving == null) {
            val nextBase = baseline ?: CellBaseline(null, 0, null, emptySet(), null, null, null, null, 0)
            return anomalies to nextBase
        }

        val rank = techRank(serving.tech)
        val validTac = serving.tacLac.takeIf { it.isNotBlank() && it != "?" && it != "-" }

        // 1. Forced NR/LTE -> 2G/3G downgrade (or active 2G GSM attachment)
        if (rank == 1) {
            val fromStr = if (baseline != null && baseline.maxTechRank >= 3) "from ${baseline.lastTech ?: "4G/5G"} " else ""
            anomalies += CellAnomaly(
                severity = Severity.HIGH,
                code = "TECH_DOWNGRADE_2G",
                title = "2G GSM Downgrade Active",
                detail = "Serving cell downgraded ${fromStr}to 2G GSM (PLMN ${serving.plmn}, LAC ${serving.tacLac}). 2G permits A5/0 unencrypted or weak A5/1 ciphering.",
            )
        } else if (rank == 2 && baseline != null && baseline.maxTechRank >= 3) {
            anomalies += CellAnomaly(
                severity = Severity.MEDIUM,
                code = "TECH_DOWNGRADE_3G",
                title = "4G/5G → 3G Downgrade",
                detail = "Serving cell dropped from ${baseline.lastTech ?: "4G/5G"} to 3G WCDMA (PLMN ${serving.plmn}, LAC ${serving.tacLac}).",
            )
        }

        // 2. Unknown / Test / Unencrypted MCC-MNC or unexpected PLMN swap
        if (isSuspiciousPlmn(serving.plmn)) {
            anomalies += CellAnomaly(
                severity = Severity.HIGH,
                code = "UNKNOWN_PLMN",
                title = "Unknown / Test MCC-MNC",
                detail = "Serving tower reports invalid or test PLMN \"${serving.plmn}\" (CellID ${serving.cellId}, ${serving.arfcn}).",
            )
        } else if (baseline?.plmn != null && baseline.plmn != serving.plmn && !isSuspiciousPlmn(baseline.plmn)) {
            anomalies += CellAnomaly(
                severity = Severity.MEDIUM,
                code = "PLMN_SWITCH",
                title = "Unexpected PLMN Change",
                detail = "Serving operator switched from ${baseline.plmn} to ${serving.plmn}. Verify roaming or inspect cell identity.",
            )
        }

        // 3. Sudden TAC / LAC jump on the same PLMN
        if (baseline != null && validTac != null && baseline.lastTac != null &&
            validTac != baseline.lastTac && baseline.plmn == serving.plmn
        ) {
            val unseen = validTac !in baseline.observedTacs
            anomalies += CellAnomaly(
                severity = if (unseen) Severity.HIGH else Severity.MEDIUM,
                code = "TAC_LAC_JUMP",
                title = "Sudden TAC/LAC Jump",
                detail = "Area code jumped ${baseline.lastTac} → $validTac on ${serving.plmn} (PCI ${baseline.lastPci ?: "?"} → ${serving.pciPsc}, ${serving.arfcn}).",
            )
        }

        // 4. Neighbor-list disappearance while serving signal is strong
        if (neighbors.isEmpty() && serving.dbm in -90..-1) {
            anomalies += CellAnomaly(
                severity = Severity.HIGH,
                code = "ZERO_NEIGHBORS",
                title = "Neighbor List Disappeared",
                detail = "0 neighbor cells visible while serving ${serving.tech} signal is strong (${serving.dbm} dBm). Rogue base stations often broadcast empty neighbor lists.",
            )
        }

        // 5. Sharp serving signal spike (+18 dBm) accompanied by PCI/ARFCN switch
        if (baseline?.lastDbm != null && baseline.lastDbm > -200 && serving.dbm > -200 &&
            (serving.dbm - baseline.lastDbm) >= 18 &&
            (serving.pciPsc != baseline.lastPci || serving.arfcn != baseline.lastArfcn)
        ) {
            anomalies += CellAnomaly(
                severity = Severity.LOW,
                code = "SIGNAL_SPIKE_HANDOVER",
                title = "Abrupt Strong-Tower Handover",
                detail = "Signal jumped ${baseline.lastDbm} → ${serving.dbm} dBm on handover to PCI ${serving.pciPsc} (${serving.arfcn}).",
            )
        }

        val updatedTacs = buildSet {
            baseline?.observedTacs?.let { addAll(it) }
            if (validTac != null) add(validTac)
        }
        val nextBaseline = CellBaseline(
            plmn = if (!isSuspiciousPlmn(serving.plmn)) serving.plmn else baseline?.plmn,
            maxTechRank = maxOf(baseline?.maxTechRank ?: 0, rank),
            lastTech = serving.tech,
            observedTacs = updatedTacs,
            lastTac = validTac ?: baseline?.lastTac,
            lastPci = serving.pciPsc,
            lastArfcn = serving.arfcn,
            lastDbm = serving.dbm,
            samples = (baseline?.samples ?: 0) + 1,
        )

        return anomalies.sortedByDescending { it.severity.ordinal } to nextBaseline
    }

    data class GnssSat(
        val constellation: String,
        val svid: Int,
        val cn0DbHz: Float,
        val elevationDeg: Float,
        val azimuthDeg: Float,
        val usedInFix: Boolean,
        val carrierFreqHz: Float? = null,
    )

    data class GnssFixInfo(
        val accuracyM: Float? = null,
        val altitudeM: Double? = null,
        val speedMps: Float? = null,
        val timestampMs: Long = 0L,
    )

    data class GnssAnomaly(
        val severity: Severity,
        val code: String,
        val title: String,
        val detail: String,
    )

    data class GnssIntegrityReport(
        val status: String,
        val trackedCount: Int,
        val usedCount: Int,
        val cn0Mean: Float,
        val cn0StdDev: Float,
        val constellationCount: Int,
        val usedConstellationCount: Int,
        val elevationSpanDeg: Float,
        val l1Count: Int,
        val l5Count: Int,
        val dualFreqDetected: Boolean,
        val anomalies: List<GnssAnomaly>,
    )

    fun classifyGnssBand(carrierFreqHz: Float?): String? {
        if (carrierFreqHz == null || carrierFreqHz <= 0f) return null
        val mhz = carrierFreqHz / 1_000_000f
        return when {
            mhz in 1550f..1620f -> "L1"
            mhz in 1150f..1215f -> "L5"
            mhz in 1215f..1270f -> "L2"
            else -> null
        }
    }

    fun matchesGnssFilter(constellation: String, filter: GnssFilter): Boolean = when (filter) {
        GnssFilter.ALL -> true
        GnssFilter.GPS -> constellation.equals("GPS", ignoreCase = true)
        GnssFilter.GALILEO -> constellation.equals("Galileo", ignoreCase = true)
        GnssFilter.GLONASS -> constellation.equals("GLONASS", ignoreCase = true)
        GnssFilter.BEIDOU -> constellation.equals("BeiDou", ignoreCase = true)
        GnssFilter.QZSS -> constellation.equals("QZSS", ignoreCase = true)
    }

    /**
     * Evaluates GNSS signal integrity for spoofing indicators:
     * - C/N0 mean & std-dev uniformity (single-transmitter spoofers emit nearly uniform power)
     * - Multi-constellation cross-check (GPS-only lock with strong signals)
     * - Elevation spread geometry
     * - Fix altitude & accuracy sanity
     * - Dual-frequency L1 + L5 carrier detection
     */
    fun analyzeGnssIntegrity(
        sats: List<GnssSat>,
        fix: GnssFixInfo? = null,
    ): GnssIntegrityReport {
        val tracked = sats.filter { it.cn0DbHz > 0f }
        val used = sats.filter { it.usedInFix }
        val anomalies = mutableListOf<GnssAnomaly>()

        val cn0Values = tracked.map { it.cn0DbHz }
        val cn0Mean = if (cn0Values.isNotEmpty()) cn0Values.average().toFloat() else 0f
        val cn0StdDev = if (cn0Values.size >= 2) {
            val variance = cn0Values.sumOf { ((it - cn0Mean) * (it - cn0Mean)).toDouble() } / cn0Values.size
            sqrt(variance).toFloat()
        } else 0f

        val visibleConstellations = tracked.map { it.constellation }.toSet()
        val usedConstellations = used.map { it.constellation }.toSet()

        val elevSource = if (used.isNotEmpty()) used else tracked
        val elevSpan = if (elevSource.size >= 2) {
            (elevSource.maxOf { it.elevationDeg } - elevSource.minOf { it.elevationDeg }).coerceAtLeast(0f)
        } else 0f

        var l1Count = 0
        var l5Count = 0
        for (s in tracked) {
            when (classifyGnssBand(s.carrierFreqHz)) {
                "L1" -> l1Count++
                "L5" -> l5Count++
            }
        }
        val dualFreq = l1Count > 0 && l5Count > 0

        // 1. C/N0 uniformity alert
        if (tracked.size >= 6 && cn0Mean >= 28f && cn0StdDev < 1.8f) {
            anomalies += GnssAnomaly(
                severity = Severity.HIGH,
                code = "CN0_UNIFORM",
                title = "Uniform C/N0 Power (Spoof Indicator)",
                detail = String.format(
                    Locale.US,
                    "Tracked %d sats with mean %.1f dB-Hz and std-dev %.2f dB-Hz (<1.8). Single-antenna spoofers broadcast nearly identical C/N0 across elevations.",
                    tracked.size, cn0Mean, cn0StdDev,
                ),
            )
        } else if (tracked.size >= 6 && cn0Mean >= 48f && cn0StdDev < 3.0f) {
            anomalies += GnssAnomaly(
                severity = Severity.MEDIUM,
                code = "CN0_ABNORMALLY_HIGH",
                title = "Abnormally High C/N0 Power",
                detail = String.format(
                    Locale.US,
                    "Mean C/N0 %.1f dB-Hz (σ=%.2f) is unusually high and tight — possible nearby RF transmitter / repeater.",
                    cn0Mean, cn0StdDev,
                ),
            )
        }

        // 2. Multi-constellation cross-check
        if (used.size >= 6 && usedConstellations.size == 1) {
            val only = usedConstellations.first()
            anomalies += GnssAnomaly(
                severity = if (cn0Mean >= 35f) Severity.MEDIUM else Severity.LOW,
                code = "SINGLE_CONSTELLATION",
                title = "Single-Constellation Fix ($only only)",
                detail = "All ${used.size} fix satellites come solely from $only. Basic spoofers frequently simulate GPS L1 only without Galileo/GLONASS/BeiDou.",
            )
        }

        // 3. Elevation spread check
        if (used.size >= 5 && elevSpan < 12f) {
            anomalies += GnssAnomaly(
                severity = Severity.MEDIUM,
                code = "NARROW_ELEVATION_SPREAD",
                title = "Narrow Elevation Spread",
                detail = String.format(Locale.US, "Fix satellites span only %.1f° in elevation — degraded geometry, multipath, or synthetic constellation.", elevSpan),
            )
        }

        // 4. Fix altitude & accuracy sanity
        if (fix != null) {
            val alt = fix.altitudeM
            if (alt != null && (alt < -500.0 || alt > 12000.0)) {
                anomalies += GnssAnomaly(
                    severity = Severity.HIGH,
                    code = "ALTITUDE_SANITY",
                    title = "Implausible GNSS Altitude",
                    detail = String.format(Locale.US, "Reported altitude %.0f m is outside terrestrial bounds (-500m..12,000m).", alt),
                )
            }
            val acc = fix.accuracyM
            if (acc != null && acc <= 0f) {
                anomalies += GnssAnomaly(
                    severity = Severity.MEDIUM,
                    code = "ACCURACY_ZERO",
                    title = "Zero Reported Fix Accuracy",
                    detail = "Fix accuracy is 0.0 m — often seen with mocked or spoofed location providers.",
                )
            } else if (acc != null && acc > 100f && used.size >= 6 && cn0Mean >= 32f) {
                anomalies += GnssAnomaly(
                    severity = Severity.MEDIUM,
                    code = "ACCURACY_MISMATCH",
                    title = "Poor Accuracy Despite Strong Signals",
                    detail = String.format(Locale.US, "Accuracy is ±%.0f m despite %d strong satellites (mean %.1f dB-Hz) — possible jamming or spoofing.", acc, used.size, cn0Mean),
                )
            }
        }

        val status = when {
            anomalies.any { it.severity == Severity.HIGH } -> "SPOOF RISK"
            anomalies.isNotEmpty() -> "CAUTION"
            tracked.isEmpty() -> "WAITING"
            else -> "VERIFIED"
        }

        return GnssIntegrityReport(
            status = status,
            trackedCount = tracked.size,
            usedCount = used.size,
            cn0Mean = cn0Mean,
            cn0StdDev = cn0StdDev,
            constellationCount = visibleConstellations.size,
            usedConstellationCount = usedConstellations.size,
            elevationSpanDeg = elevSpan,
            l1Count = l1Count,
            l5Count = l5Count,
            dualFreqDetected = dualFreq,
            anomalies = anomalies.sortedByDescending { it.severity.ordinal },
        )
    }

    // ----------------------------- LAN Profiles, ARP Audit & Discovery Parsers -----------------------------

    val PORT_NAMES = mapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS",
        80 to "HTTP", 81 to "HTTP-Alt", 110 to "POP3", 111 to "RPCbind", 135 to "MSRPC",
        139 to "NetBIOS", 143 to "IMAP", 161 to "SNMP", 389 to "LDAP", 443 to "HTTPS",
        445 to "SMB", 554 to "RTSP", 636 to "LDAPS", 993 to "IMAPS", 995 to "POP3S",
        1433 to "MSSQL", 1883 to "MQTT", 3000 to "Dev-Web", 3306 to "MySQL", 3389 to "RDP",
        5000 to "UPnP/Web", 5432 to "PostgreSQL", 5555 to "ADB", 5900 to "VNC", 6379 to "Redis",
        8000 to "HTTP-8000", 8008 to "HTTP-8008", 8080 to "HTTP-Alt", 8443 to "HTTPS-Alt",
        8883 to "MQTTS", 8888 to "HTTP-8888", 9090 to "Admin-Web", 9100 to "Printer",
        9200 to "Elasticsearch", 11211 to "Memcached", 27017 to "MongoDB",
    )

    val HTTP_PROBE_PORTS = setOf(80, 81, 3000, 5000, 8000, 8008, 8080, 8888, 9090)
    val TLS_PROBE_PORTS = setOf(443, 636, 993, 995, 8443, 8883)
    val HTTPS_PROBE_PORTS = setOf(443, 8443)

    private fun portMapOf(vararg ports: Int): Map<Int, String> =
        ports.associateWith { PORT_NAMES[it] ?: "TCP-$it" }

    enum class PortScanProfile(val label: String, val ports: Map<Int, String>) {
        QUICK_8("Quick 8", portMapOf(22, 53, 80, 443, 445, 3389, 8080, 8443)),
        WEB_10("Web 10", portMapOf(80, 81, 443, 3000, 5000, 8000, 8008, 8080, 8443, 8888)),
        INFRA_14("Infra/Admin 14", portMapOf(21, 22, 23, 25, 53, 111, 139, 161, 389, 445, 636, 3389, 5900, 9090)),
        DB_IOT_12("DB/IoT 12", portMapOf(554, 1433, 1883, 3306, 5432, 5555, 6379, 8883, 9100, 9200, 11211, 27017)),
        FULL_28(
            "Full 28",
            portMapOf(
                21, 22, 23, 25, 53, 80, 110, 135, 139, 143, 389, 443, 445, 554,
                636, 993, 1433, 1883, 3000, 3306, 3389, 5432, 5555, 5900, 6379, 8080, 8443, 9100,
            ),
        ),
        CUSTOM("Custom", emptyMap()),
    }

    /** Parses comma/space-separated ports and ranges (e.g. "22, 80, 443, 8000-8005") into a port->service map. */
    fun parseCustomPorts(spec: String, maxPorts: Int = 64): Map<Int, String> {
        val result = linkedMapOf<Int, String>()
        val tokens = spec.split(',', ';', ' ', '\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        for (tok in tokens) {
            if (result.size >= maxPorts) break
            if ('-' in tok) {
                val parts = tok.split('-', limit = 2)
                val start = parts[0].trim().toIntOrNull()
                val end = parts.getOrNull(1)?.trim()?.toIntOrNull()
                if (start != null && end != null && start in 1..65535 && end in start..65535) {
                    val limitEnd = minOf(end, start + (maxPorts - result.size) - 1)
                    for (p in start..limitEnd) {
                        result[p] = PORT_NAMES[p] ?: "TCP-$p"
                    }
                }
            } else {
                val p = tok.toIntOrNull()
                if (p != null && p in 1..65535) {
                    result[p] = PORT_NAMES[p] ?: "TCP-$p"
                }
            }
        }
        return result
    }

    data class ArpAlert(
        val severity: Severity,
        val code: String,
        val title: String,
        val detail: String,
        val mac: String,
        val ips: List<String>,
    )

    data class ArpAuditReport(
        val alerts: List<ArpAlert>,
        val gatewayMacs: Map<String, String>,
    )

    private fun isIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }

    private fun isLikelyGatewayIp(ip: String): Boolean =
        isIpv4(ip) && (ip.endsWith(".1") || ip.endsWith(".254"))

    /**
     * Checks ARP/neighbor entries for:
     * 1. Duplicate MAC shared by multiple distinct IPv4 addresses (ARP spoofing / MITM indicator).
     *    Cross-family IPv4 + IPv6 of the same host sharing a MAC is ignored (normal behavior).
     * 2. Gateway MAC address changes across successive refreshes.
     */
    fun analyzeArpTable(
        entries: List<ReconEngine.ArpEntry>,
        previousGatewayMacs: Map<String, String> = emptyMap(),
    ): ArpAuditReport {
        val alerts = mutableListOf<ArpAlert>()
        val valid = entries.filter { e ->
            val m = e.mac.uppercase(Locale.US)
            m.isNotBlank() && m != "00:00:00:00:00:00" && m != "FF:FF:FF:FF:FF:FF"
        }

        // 1. Duplicate MAC across distinct IPv4 addresses
        val v4ByMac = valid.filter { isIpv4(it.ip) }.groupBy { it.mac.uppercase(Locale.US) }
        for ((mac, group) in v4ByMac) {
            val distinctIps = group.map { it.ip }.distinct()
            if (distinctIps.size >= 2) {
                val includesGw = distinctIps.any { isLikelyGatewayIp(it) }
                alerts += ArpAlert(
                    severity = if (includesGw) Severity.HIGH else Severity.MEDIUM,
                    code = "DUPLICATE_MAC",
                    title = if (includesGw) "Possible Gateway ARP Spoofing" else "Duplicate MAC Detected",
                    detail = "MAC $mac (${group.first().vendor}) claims ${distinctIps.size} IPv4 addresses: ${distinctIps.joinToString(", ")}.",
                    mac = mac,
                    ips = distinctIps,
                )
            }
        }

        // 2. Gateway MAC change tracking across scans
        val currentGwMacs = LinkedHashMap<String, String>(previousGatewayMacs)
        for (e in valid) {
            if (isLikelyGatewayIp(e.ip)) {
                val mac = e.mac.uppercase(Locale.US)
                val prev = previousGatewayMacs[e.ip]
                if (prev != null && !prev.equals(mac, ignoreCase = true)) {
                    alerts += ArpAlert(
                        severity = Severity.HIGH,
                        code = "GATEWAY_MAC_CHANGED",
                        title = "Gateway MAC Changed!",
                        detail = "Gateway ${e.ip} changed MAC from $prev to $mac (${e.vendor}) — strong ARP MITM indicator.",
                        mac = mac,
                        ips = listOf(e.ip),
                    )
                }
                currentGwMacs[e.ip] = mac
            }
        }

        return ArpAuditReport(
            alerts = alerts.sortedByDescending { it.severity.ordinal },
            gatewayMacs = currentGwMacs,
        )
    }

    data class HttpProbeResult(
        val statusLine: String?,
        val serverHeader: String?,
        val poweredBy: String?,
        val htmlTitle: String?,
    )

    private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Extracts HTTP status line, Server / X-Powered-By headers, and HTML <title> from raw HTTP response text. */
    fun parseHttpProbeResponse(raw: String): HttpProbeResult {
        if (raw.isBlank()) return HttpProbeResult(null, null, null, null)
        val splitIdx = raw.indexOf("\r\n\r\n").let { if (it >= 0) it else raw.indexOf("\n\n") }
        val head = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
        val body = if (splitIdx >= 0) raw.substring(splitIdx).trim() else ""

        val lines = head.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val statusLine = lines.firstOrNull()?.takeIf { it.startsWith("HTTP/", ignoreCase = true) }
        var server: String? = null
        var poweredBy: String? = null
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val k = line.substring(0, colon).trim().lowercase(Locale.US)
            val v = line.substring(colon + 1).trim()
            if (v.isEmpty()) continue
            when (k) {
                "server" -> if (server == null) server = v
                "x-powered-by" -> if (poweredBy == null) poweredBy = v
            }
        }
        val title = TITLE_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(80)
            ?.takeIf { it.isNotEmpty() }

        return HttpProbeResult(statusLine, server, poweredBy, title)
    }

    data class LanService(
        val protocol: String, // "mDNS" or "SSDP"
        val ip: String,
        val port: Int?,
        val name: String,
        val serviceType: String,
        val detail: String,
    )

    /** Builds a DNS/mDNS PTR query packet (RFC 6762). Sets QU bit (0x8001) for direct unicast responses. */
    fun buildMdnsPtrQuery(serviceName: String, unicastResponse: Boolean = true): ByteArray {
        val labels = serviceName.trim('.').split('.').filter { it.isNotEmpty() }
        val bodyLen = labels.sumOf { 1 + it.length } + 1 + 4
        val buf = ByteArray(12 + bodyLen)
        // Header: ID=0, Flags=0, QDCOUNT=1
        buf[4] = 0
        buf[5] = 1
        var p = 12
        for (lbl in labels) {
            val bytes = lbl.toByteArray(Charsets.UTF_8)
            buf[p++] = bytes.size.toByte()
            System.arraycopy(bytes, 0, buf, p, bytes.size)
            p += bytes.size
        }
        buf[p++] = 0 // root label
        // QTYPE = PTR (12)
        buf[p++] = 0
        buf[p++] = 12
        // QCLASS = IN (1) | optional QU bit (0x8000)
        buf[p++] = if (unicastResponse) 0x80.toByte() else 0x00
        buf[p] = 0x01
        return buf
    }

    private fun readDnsName(data: ByteArray, length: Int, startPos: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = startPos
        var endPos = -1
        var jumps = 0
        while (pos < length && jumps < 16) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) {
                if (endPos < 0) endPos = pos + 1
                break
            }
            if ((len and 0xC0) == 0xC0) {
                if (pos + 1 >= length) return null
                val ptr = ((len and 0x3F) shl 8) or (data[pos + 1].toInt() and 0xFF)
                if (endPos < 0) endPos = pos + 2
                pos = ptr
                jumps++
            } else {
                val next = pos + 1 + len
                if (next > length) return null
                if (sb.isNotEmpty()) sb.append('.')
                sb.append(String(data, pos + 1, len, Charsets.UTF_8))
                pos = next
            }
        }
        if (endPos < 0) endPos = pos
        return sb.toString() to endPos
    }

    /** Parses an mDNS/DNS-SD response packet into LanService items (PTR, SRV, TXT). */
    fun parseMdnsResponse(data: ByteArray, length: Int, sourceIp: String): List<LanService> {
        if (length < 12) return emptyList()
        val flags = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
        if ((flags and 0x8000) == 0) return emptyList() // ignore queries, parse responses only

        val qdCount = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
        val anCount = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)
        val nsCount = ((data[8].toInt() and 0xFF) shl 8) or (data[9].toInt() and 0xFF)
        val arCount = ((data[10].toInt() and 0xFF) shl 8) or (data[11].toInt() and 0xFF)

        var pos = 12
        for (q in 0 until qdCount) {
            val res = readDnsName(data, length, pos) ?: return emptyList()
            pos = res.second + 4
            if (pos > length) return emptyList()
        }

        val ptrServices = mutableListOf<Pair<String, String>>() // (rrName, target)
        val srvMap = linkedMapOf<String, Pair<Int, String>>() // instance -> (port, targetHost)
        val txtMap = linkedMapOf<String, String>() // instance -> txt summary

        val totalRr = (anCount + nsCount + arCount).coerceAtMost(64)
        for (r in 0 until totalRr) {
            if (pos >= length) break
            val nameRes = readDnsName(data, length, pos) ?: break
            val rrName = nameRes.first
            pos = nameRes.second
            if (pos + 10 > length) break
            val rrType = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            val rdLen = ((data[pos + 8].toInt() and 0xFF) shl 8) or (data[pos + 9].toInt() and 0xFF)
            val rdStart = pos + 10
            val rdEnd = rdStart + rdLen
            if (rdEnd > length) break

            when (rrType) {
                12 -> { // PTR
                    readDnsName(data, length, rdStart)?.first?.takeIf { it.isNotBlank() }?.let { target ->
                        ptrServices += rrName to target
                    }
                }
                33 -> { // SRV: priority(2), weight(2), port(2), target
                    if (rdLen >= 7) {
                        val port = ((data[rdStart + 4].toInt() and 0xFF) shl 8) or (data[rdStart + 5].toInt() and 0xFF)
                        val host = readDnsName(data, length, rdStart + 6)?.first.orEmpty()
                        srvMap[rrName] = port to host
                    }
                }
                16 -> { // TXT
                    val pairs = mutableListOf<String>()
                    var tp = rdStart
                    while (tp < rdEnd && pairs.size < 4) {
                        val l = data[tp++].toInt() and 0xFF
                        if (l == 0 || tp + l > rdEnd) break
                        val kv = String(data, tp, l, Charsets.UTF_8).filter { it.code in 0x20..0x7E }.trim()
                        if (kv.isNotEmpty()) pairs += kv
                        tp += l
                    }
                    if (pairs.isNotEmpty()) txtMap[rrName] = pairs.joinToString(" · ")
                }
            }
            pos = rdEnd
        }

        val results = mutableListOf<LanService>()
        val seenInstances = hashSetOf<String>()
        for ((rrName, target) in ptrServices) {
            if (!seenInstances.add(target)) continue
            val srv = srvMap[target]
            val txt = txtMap[target]
            val detail = buildString {
                if (srv != null && srv.second.isNotBlank()) append(srv.second)
                if (!txt.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(txt)
                }
            }
            results += LanService(
                protocol = "mDNS",
                ip = sourceIp,
                port = srv?.first,
                name = target.substringBefore("._").ifBlank { target },
                serviceType = rrName,
                detail = detail.ifBlank { target },
            )
        }
        for ((inst, srv) in srvMap) {
            if (!seenInstances.add(inst)) continue
            results += LanService(
                protocol = "mDNS",
                ip = sourceIp,
                port = srv.first,
                name = inst.substringBefore("._").ifBlank { inst },
                serviceType = inst.substringAfter('.', inst),
                detail = listOfNotNull(srv.second.takeIf { it.isNotBlank() }, txtMap[inst]).joinToString(" · "),
            )
        }
        return results
    }

    /** Parses an SSDP/UPnP M-SEARCH UDP response into a LanService. */
    fun parseSsdpResponse(text: String, sourceIp: String): LanService? {
        if (!text.contains("HTTP/", ignoreCase = true) && !text.contains("NOTIFY", ignoreCase = true)) return null
        val headers = linkedMapOf<String, String>()
        for (line in text.lines().drop(1)) {
            val c = line.indexOf(':')
            if (c <= 0) continue
            val k = line.substring(0, c).trim().uppercase(Locale.US)
            val v = line.substring(c + 1).trim()
            if (v.isNotEmpty()) headers[k] = v
        }
        val st = headers["ST"] ?: headers["NT"] ?: return null
        val server = headers["SERVER"].orEmpty()
        val loc = headers["LOCATION"].orEmpty()
        val port = Regex(":(\\d{2,5})/").find(loc)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val friendlyName = server.substringBefore(' ').ifBlank { st.substringAfterLast(':') }
        val detail = listOf(server, loc).filter { it.isNotBlank() }.joinToString(" · ")
        return LanService(
            protocol = "SSDP",
            ip = sourceIp,
            port = port,
            name = friendlyName,
            serviceType = st,
            detail = detail,
        )
    }
}
