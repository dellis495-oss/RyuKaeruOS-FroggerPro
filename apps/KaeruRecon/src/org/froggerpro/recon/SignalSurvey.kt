// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

import java.time.Instant
import java.util.Base64

/** Wi-Fi strength saved per named spot, to compare rooms. A spot is only the name you type; no position is read. */
object SignalSurvey {
    const val MAX_SPOTS = 60

    data class Reading(val ssid: String, val bssid: String, val band: String, val rssi: Int)
    data class Spot(val name: String, val timeMs: Long, val readings: List<Reading>)
    data class Row(val spot: String, val rssi: Int?) {
        val word: String get() = when {
            rssi == null -> "Not seen"
            rssi >= -55 -> "Strong"
            rssi >= -67 -> "Good"
            rssi >= -75 -> "Fair"
            else -> "Weak"
        }
    }

    /** Adds a spot; the same name again replaces the older measurement. */
    fun save(spots: List<Spot>, spot: Spot): List<Spot> {
        val clean = spot.copy(name = spot.name.trim())
        if (clean.name.isEmpty()) return spots
        return (spots.filterNot { it.name.equals(clean.name, ignoreCase = true) } + clean).takeLast(MAX_SPOTS)
    }

    /** One network in every spot, by its strongest access point there. */
    fun compare(spots: List<Spot>, ssid: String): List<Row> =
        spots.map { s -> Row(s.name, s.readings.filter { it.ssid == ssid }.maxOfOrNull { it.rssi }) }

    /** Network names, the ones seen in most spots first. */
    fun networks(spots: List<Spot>): List<String> {
        val seen = spots.flatMap { s -> s.readings.groupBy { it.ssid }.map { (n, r) -> n to r.maxOf { it.rssi } } }.groupBy({ it.first }, { it.second })
        return seen.keys.sortedWith(compareByDescending<String> { seen.getValue(it).size }.thenByDescending { seen.getValue(it).max() })
    }

    fun csv(spots: List<Spot>): String = buildString {
        append("spot,time_utc,network,access_point,band,dbm\n")
        for (s in spots) for (r in s.readings) {
            append(listOf(cell(s.name), Instant.ofEpochMilli(s.timeMs).toString(), cell(r.ssid), cell(r.bssid), cell(r.band), r.rssi).joinToString(","))
            append('\n')
        }
    }

    /** One CSV cell; a network name that a spreadsheet would run as a formula stays text. */
    private fun cell(text: String): String {
        val safe = if (text.trimStart().firstOrNull()?.let { it in "=+-@" } == true || text.startsWith('\t')) "'$text" else text
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    fun encode(spots: List<Spot>): String = spots.joinToString("\n") { s ->
        (listOf(b64(s.name), s.timeMs.toString()) + s.readings.map { "${b64(it.ssid)},${b64(it.bssid)},${b64(it.band)},${it.rssi}" }).joinToString("\t")
    }

    fun decode(text: String?): List<Spot> = text.orEmpty().lines().mapNotNull { line ->
        runCatching {
            val f = line.split('\t')
            Spot(unb64(f[0]).also { require(it.isNotEmpty()) }, f[1].toLong(), f.drop(2).map { r ->
                val (ssid, bssid, band, rssi) = r.split(',')
                Reading(unb64(ssid), unb64(bssid), unb64(band), rssi.toInt())
            })
        }.getOrNull()
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun unb64(s: String) = String(Base64.getDecoder().decode(s))
}
