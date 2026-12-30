// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.recon

/**
 * Site Baselines & Rogue AP / BLE Tracker Diffing engine.
 * JSON schema (`version=1`, `site`, `wifi[]`, `ble[]`) is wire-compatible with Linux `kaeru-recon`.
 * Pure Kotlin (no `org.json` or Android calls) so host JUnit tests run directly on JVM.
 */
object SiteBaseline {
    const val SCHEMA_VERSION = 1
    const val DEFAULT_NEW_BLE_THRESHOLD = 3

    data class WifiEntry(
        val bssid: String,
        val ssid: String,
        val band: String,
        val channel: Int,
        val rssi: Int,
        val security: String,
        val hidden: Boolean = ssid.isBlank(),
    )

    data class BleEntry(
        val address: String,
        val name: String,
        val rssi: Int,
        val seenCount: Int = 1,
    )

    data class Snapshot(
        val version: Int = SCHEMA_VERSION,
        val site: String,
        val wifi: List<WifiEntry>,
        val ble: List<BleEntry>,
    )

    enum class AlertKind(val label: String) {
        ROGUE_AP("Rogue AP / Evil Twin"),
        NEW_AP("New BSSID"),
        SECURITY_DOWNGRADE("Encryption Downgrade"),
        HIDDEN_SSID("Hidden SSID"),
        NEW_BLE("New Bluetooth device"),
    }

    enum class Severity(val label: String) { HIGH("HIGH"), WARN("WARN"), INFO("INFO") }

    data class DiffAlert(
        val kind: AlertKind,
        val severity: Severity,
        val identifier: String,
        val summary: String,
    )

    data class DiffResult(
        val site: String,
        val newBssids: List<WifiEntry>,
        val downgrades: List<Pair<WifiEntry, WifiEntry>>,
        val hiddenSsids: List<WifiEntry>,
        val newBle: List<BleEntry>,
        val alerts: List<DiffAlert>,
    ) {
        val clean: Boolean get() = alerts.isEmpty()
    }

    /** Rank encryption strength so downgrades are detected reliably across Android & Linux wording. */
    fun securityRank(raw: String): Int {
        val s = raw.uppercase()
        return when {
            "OWE" in s -> 2     // "Enhanced Open" is encrypted, although its label says open
            "WPA3" in s || "SAE" in s -> 4
            "WPA2" in s || "RSN" in s || "EAP" in s -> 3
            "WPA" in s -> 2
            "WEP" in s -> 1
            "OPEN" in s || "NONE" in s || "ESS" == s.trim(' ', '[', ']') || s.isBlank() -> 0
            else -> 2
        }
    }

    /** Build a snapshot from live KaeruRecon Wi-Fi and BLE scan lists. */
    fun capture(
        site: String,
        wifiAps: List<ReconEngine.WifiAp>,
        bleDevices: List<ReconEngine.BleDevice>,
        bleSeenCounts: Map<String, Int> = emptyMap(),
    ): Snapshot = Snapshot(
        version = SCHEMA_VERSION,
        site = site.trim().ifBlank { "default-site" },
        wifi = wifiAps.map { ap ->
            WifiEntry(
                bssid = ap.bssid.uppercase(),
                ssid = ap.ssid,
                band = ap.band,
                channel = ap.channel,
                rssi = ap.rssi,
                security = ap.security,
                hidden = ap.hidden || ap.ssid.isBlank(),
            )
        }.distinctBy { it.bssid },
        ble = bleDevices.map { d ->
            val addr = d.address.uppercase()
            BleEntry(
                address = addr,
                name = d.name,
                rssi = d.rssi,
                seenCount = (bleSeenCounts[addr] ?: bleSeenCounts[d.address] ?: 1).coerceAtLeast(1),
            )
        }.distinctBy { it.address },
    )

    /** Adds a scan to a saved baseline: a half that was not scanned now (Wi-Fi or Bluetooth) keeps its saved entries. */
    fun merge(old: Snapshot?, new: Snapshot): Snapshot = if (old == null || old.site != new.site) new else new.copy(
        wifi = new.wifi.ifEmpty { old.wifi },
        ble = new.ble.ifEmpty { old.ble },
    )

    /** Compare a live scan against a saved baseline snapshot. A half the baseline never recorded is not compared. */
    fun diff(
        baseline: Snapshot,
        currentWifi: List<WifiEntry>,
        currentBle: List<BleEntry>,
        newBleThreshold: Int = DEFAULT_NEW_BLE_THRESHOLD,
    ): DiffResult {
        val baseWifiByBssid = baseline.wifi.associateBy { it.bssid.uppercase() }
        val baseSsids = baseline.wifi.mapNotNull { w -> w.ssid.trim().takeIf { it.isNotEmpty() }?.lowercase() }.toSet()
        val baseBleByAddr = baseline.ble.associateBy { it.address.uppercase() }

        val newBssids = mutableListOf<WifiEntry>()
        val downgrades = mutableListOf<Pair<WifiEntry, WifiEntry>>()
        val hiddenSsids = mutableListOf<WifiEntry>()
        val alerts = mutableListOf<DiffAlert>()

        for (ap in if (baseline.wifi.isEmpty()) emptyList() else currentWifi) {
            val key = ap.bssid.uppercase()
            val prev = baseWifiByBssid[key]
            val isHidden = ap.hidden || ap.ssid.isBlank()
            if (isHidden) {
                hiddenSsids += ap
                if (prev == null) {
                    alerts += DiffAlert(
                        AlertKind.HIDDEN_SSID,
                        Severity.WARN,
                        key,
                        "Hidden network ${ap.bssid} on ${ap.band} ch ${ap.channel} (${ap.rssi} dBm)",
                    )
                }
            }
            if (prev == null) {
                newBssids += ap
                val ssidMatch = ap.ssid.trim().lowercase().takeIf { it.isNotEmpty() } in baseSsids
                if (ssidMatch) {
                    alerts += DiffAlert(
                        AlertKind.ROGUE_AP,
                        Severity.HIGH,
                        key,
                        "Evil-twin candidate: '${ap.ssid}' from new BSSID ${ap.bssid} (${ap.security})",
                    )
                } else {
                    alerts += DiffAlert(
                        AlertKind.NEW_AP,
                        if (securityRank(ap.security) == 0) Severity.WARN else Severity.INFO,
                        key,
                        "New AP '${ap.ssid.ifBlank { "<hidden>" }}' (${ap.bssid}, ${ap.security})",
                    )
                }
            } else {
                val oldRank = securityRank(prev.security)
                val newRank = securityRank(ap.security)
                if (newRank < oldRank) {
                    downgrades += prev to ap
                    alerts += DiffAlert(
                        AlertKind.SECURITY_DOWNGRADE,
                        Severity.HIGH,
                        key,
                        "'${ap.ssid.ifBlank { key }}' downgraded ${prev.security} -> ${ap.security}",
                    )
                }
            }
        }

        // Known devices are expected. Phones and headphones change their address, so a new one is no proof of a tracker.
        val newBle = currentBle.filter {
            baseline.ble.isNotEmpty() && it.address.uppercase() !in baseBleByAddr && it.seenCount >= newBleThreshold
        }
        for (dev in newBle) {
            alerts += DiffAlert(
                AlertKind.NEW_BLE,
                Severity.WARN,
                dev.address.uppercase(),
                "${dev.name.ifBlank { "Unnamed device" }} (${dev.address.uppercase()}) seen in ${dev.seenCount} scans",
            )
        }

        val sortedAlerts = alerts.sortedBy { it.severity.ordinal }
        return DiffResult(
            site = baseline.site,
            newBssids = newBssids,
            downgrades = downgrades,
            hiddenSsids = hiddenSsids,
            newBle = newBle,
            alerts = sortedAlerts,
        )
    }

    /** Encode snapshot to canonical JSON compatible with Linux `kaeru-recon`. */
    fun toJson(snapshot: Snapshot): String = buildString {
        append("{\n")
        append("  \"version\": ").append(snapshot.version).append(",\n")
        append("  \"site\": \"").append(esc(snapshot.site)).append("\",\n")
        append("  \"wifi\": [\n")
        snapshot.wifi.forEachIndexed { idx, w ->
            append("    {\"bssid\": \"").append(esc(w.bssid)).append("\", ")
            append("\"ssid\": \"").append(esc(w.ssid)).append("\", ")
            append("\"band\": \"").append(esc(w.band)).append("\", ")
            append("\"channel\": ").append(w.channel).append(", ")
            append("\"rssi\": ").append(w.rssi).append(", ")
            append("\"security\": \"").append(esc(w.security)).append("\", ")
            append("\"hidden\": ").append(w.hidden).append("}")
            if (idx < snapshot.wifi.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"ble\": [\n")
        snapshot.ble.forEachIndexed { idx, b ->
            append("    {\"address\": \"").append(esc(b.address)).append("\", ")
            append("\"name\": \"").append(esc(b.name)).append("\", ")
            append("\"rssi\": ").append(b.rssi).append(", ")
            append("\"seenCount\": ").append(b.seenCount).append("}")
            if (idx < snapshot.ble.lastIndex) append(",")
            append("\n")
        }
        append("  ]\n")
        append("}")
    }

    /** Decode JSON snapshot emitted by Android `KaeruRecon` or Linux `kaeru-recon`. Returns null if invalid. */
    fun fromJson(raw: String?): Snapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val ver = intField(raw, "version") ?: SCHEMA_VERSION
            val site = strField(raw, "site") ?: return null
            val wifiObjects = arrayObjects(raw, "wifi")
            val bleObjects = arrayObjects(raw, "ble")
            val wifi = wifiObjects.mapNotNull { obj ->
                val bssid = strField(obj, "bssid") ?: return@mapNotNull null
                val ssid = strField(obj, "ssid").orEmpty()
                WifiEntry(
                    bssid = bssid.uppercase(),
                    ssid = ssid,
                    band = strField(obj, "band") ?: "2.4 GHz",
                    channel = intField(obj, "channel") ?: 0,
                    rssi = intField(obj, "rssi") ?: intField(obj, "rssi_dbm") ?: -90,
                    security = strField(obj, "security") ?: "Unknown",
                    hidden = boolField(obj, "hidden") ?: ssid.isBlank(),
                )
            }
            val ble = bleObjects.mapNotNull { obj ->
                val addr = strField(obj, "address") ?: strField(obj, "mac") ?: return@mapNotNull null
                BleEntry(
                    address = addr.uppercase(),
                    name = strField(obj, "name").orEmpty(),
                    rssi = intField(obj, "rssi") ?: intField(obj, "rssi_dbm") ?: -90,
                    seenCount = (intField(obj, "seenCount") ?: intField(obj, "seen_count") ?: 1).coerceAtLeast(1),
                )
            }
            Snapshot(version = ver, site = site, wifi = wifi, ble = ble)
        }.getOrNull()
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                append(
                    when (n) {
                        '\\' -> '\\'
                        '"' -> '"'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> n
                    },
                )
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }

    private fun strField(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(json) ?: return null
        return unesc(m.groupValues[1])
    }

    private fun intField(json: String, key: String): Int? =
        Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()

    private fun boolField(json: String, key: String): Boolean? =
        Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()

    private fun arrayObjects(json: String, key: String): List<String> {
        val keyMatch = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\\[").find(json) ?: return emptyList()
        val start = keyMatch.range.last
        var depth = 0
        var inStr = false
        var esc = false
        var objStart = -1
        val out = mutableListOf<String>()
        for (i in start until json.length) {
            val c = json[i]
            if (inStr) {
                if (esc) esc = false
                else if (c == '\\') esc = true
                else if (c == '"') inStr = false
                continue
            }
            when (c) {
                '"' -> inStr = true
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return out
                }
                '{' -> if (depth == 1) objStart = i
                '}' -> if (depth == 1 && objStart >= 0) {
                    out += json.substring(objStart, i + 1)
                    objStart = -1
                }
            }
        }
        return out
    }
}
