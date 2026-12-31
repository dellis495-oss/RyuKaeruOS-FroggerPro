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
    const val DEFAULT_TRACKER_MIN_WINDOWS = 3
    const val DEFAULT_TRACKER_WINDOW_MS = 300_000L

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
        PERSISTENT_TRACKER("Persistent BLE tracker"),
    }

    data class BleWindowSighting(
        val address: String,
        val name: String = "",
        val fingerprint: String = "",
        val rssi: Int = -90,
        val windowId: String = "",
        val timestampMs: Long = 0L,
    )

    data class PersistentTracker(
        val key: String,
        val address: String,
        val name: String,
        val distinctWindows: List<String>,
        val windowCount: Int,
        val sightingCount: Int,
        val firstSeenMs: Long,
        val lastSeenMs: Long,
        val maxRssi: Int,
    )

    data class AnomalyReport(
        val site: String,
        val generatedAtUtc: String,
        val baselineWifiCount: Int,
        val baselineBleCount: Int,
        val alerts: List<DiffAlert>,
        val persistentTrackers: List<PersistentTracker>,
    ) {
        val clean: Boolean get() = alerts.isEmpty() && persistentTrackers.isEmpty()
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

    data class OuiInfo(
        val oui: String,
        val vendor: String,
        val locallyAdministered: Boolean,
        val rogueRisk: Boolean,
    )

    data class ChannelRiskSummary(
        val maxScore: Int,
        val riskLevel: String,
        val best24GhzChannel: Int,
        val best5GhzChannel: Int,
        val scores24Ghz: Map<Int, Int>,
        val scores5Ghz: Map<Int, Int>,
    )

    private val CURATED_OUI_TABLE: Map<String, Pair<String, Boolean>> = mapOf(
        "24:0A:C4" to ("Espressif" to true),
        "30:AE:A4" to ("Espressif" to true),
        "84:CC:A8" to ("Espressif" to true),
        "A4:CF:12" to ("Espressif" to true),
        "EC:FA:BC" to ("Espressif" to true),
        "00:C0:CA" to ("Alfa Network" to true),
        "00:13:37" to ("Hak5 / Pineapple" to true),
        "80:E1:26" to ("Flipper Devices" to true),
        "80:E1:27" to ("Flipper Devices" to true),
        "B8:27:EB" to ("Raspberry Pi" to true),
        "DC:A6:32" to ("Raspberry Pi" to true),
        "E4:5F:01" to ("Raspberry Pi" to true),
        "D8:3A:DD" to ("Raspberry Pi" to true),
        "04:18:D6" to ("Ubiquiti" to false),
        "18:E8:29" to ("Ubiquiti" to false),
        "78:8A:20" to ("Ubiquiti" to false),
        "F0:9F:C2" to ("Ubiquiti" to false),
        "00:1B:D5" to ("Cisco" to false),
        "00:26:99" to ("Cisco" to false),
        "58:BF:EA" to ("Cisco" to false),
        "F4:CF:E2" to ("Cisco" to false),
        "00:1C:B3" to ("Apple" to false),
        "3C:15:C2" to ("Apple" to false),
        "F0:18:98" to ("Apple" to false),
        "3C:5A:B4" to ("Google" to false),
        "54:60:09" to ("Google" to false),
        "F4:F5:D8" to ("Google" to false),
        "2C:BE:EB" to ("Nothing" to false),
        "A0:A2:3C" to ("Nothing" to false),
    )

    /** Classify MAC/BSSID for locally-administered bit (0x02), curated vendor, and rogue hardware risk. */
    fun classifyMacOui(mac: String): OuiInfo {
        val parts = mac.trim().uppercase().replace('-', ':').split(':')
        val hex2 = Regex("""^[0-9A-F]{2}$""")
        if (parts.size < 3 || !hex2.matches(parts[0]) || !hex2.matches(parts[1]) || !hex2.matches(parts[2])) {
            return OuiInfo("", "Unknown", locallyAdministered = false, rogueRisk = false)
        }
        val firstOctet = parts[0].toInt(16)
        val locallyAdmin = (firstOctet and 0x02) != 0
        val oui = "${parts[0]}:${parts[1]}:${parts[2]}"
        val hit = CURATED_OUI_TABLE[oui]
        return if (hit != null) {
            OuiInfo(oui, hit.first, locallyAdmin, hit.second)
        } else if (locallyAdmin) {
            OuiInfo(oui, "Locally Administered (Randomized)", true, false)
        } else {
            OuiInfo(oui, "Unknown", false, false)
        }
    }

    /** Analyze 2.4/5 GHz channel congestion & overlap risk and recommend cleanest channels. */
    fun analyzeChannelRisk(aps: List<WifiEntry>): ChannelRiskSummary {
        val scores24 = linkedMapOf<Int, Int>()
        for (ch in listOf(1, 6, 11)) {
            var weight = 0.0
            for (ap in aps) {
                if (!ap.band.contains("2.4") || ap.channel <= 0) continue
                val diff = kotlin.math.abs(ap.channel - ch)
                if (diff <= 4) {
                    val strength = ((ap.rssi + 100) / 60.0).coerceIn(0.1, 1.0)
                    val overlap = if (diff == 0) 1.0 else (1.0 - diff / 5.0) * 0.65
                    weight += strength * overlap * 24.0
                }
            }
            scores24[ch] = kotlin.math.round(weight).toInt().coerceIn(0, 100)
        }
        val best24 = scores24.entries.minWithOrNull(compareBy({ it.value }, { it.key }))?.key ?: 1

        val cands5 = listOf(36, 40, 44, 48, 149, 153, 157, 161)
        val scores5 = linkedMapOf<Int, Int>()
        for (ch in cands5) {
            var weight = 0.0
            for (ap in aps) {
                if (!ap.band.contains("5") || ap.channel != ch) continue
                val strength = ((ap.rssi + 100) / 60.0).coerceIn(0.1, 1.0)
                weight += strength * 22.0
            }
            scores5[ch] = kotlin.math.round(weight).toInt().coerceIn(0, 100)
        }
        val best5 = scores5.entries.minWithOrNull(compareBy({ it.value }, { it.key }))?.key ?: 36

        val maxScore = maxOf(scores24.values.maxOrNull() ?: 0, scores5.values.maxOrNull() ?: 0)
        val level = when {
            maxScore >= 70 -> "HIGH"
            maxScore >= 35 -> "MODERATE"
            else -> "LOW"
        }
        return ChannelRiskSummary(maxScore, level, best24, best5, scores24, scores5)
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
                val normSsid = ap.ssid.trim().lowercase().takeIf { it.isNotEmpty() }
                val ssidMatch = normSsid != null && normSsid in baseSsids
                if (ssidMatch) {
                    val baseSameSsid = baseline.wifi.filter { it.ssid.trim().lowercase() == normSsid }
                    val bestBaseSec = baseSameSsid.maxByOrNull { securityRank(it.security) }?.security
                    val downgraded = bestBaseSec != null && securityRank(ap.security) < securityRank(bestBaseSec)
                    val extra = if (downgraded) " [DOWNGRADE vs baseline $bestBaseSec]" else ""
                    alerts += DiffAlert(
                        AlertKind.ROGUE_AP,
                        Severity.HIGH,
                        key,
                        "Evil-twin candidate: '${ap.ssid}' from new BSSID ${ap.bssid} (${ap.security})$extra",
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

    /** Build a stable tracker fingerprint from advertised name, services, and tracker type (survives MAC rotation). */
    fun bleFingerprint(name: String, services: List<String>, trackerAlert: String? = null): String {
        val normName = name.trim().lowercase().takeIf { it.isNotEmpty() && it != "<unnamed ble>" }
        val normSvc = services.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.sorted().distinct()
        val normAlert = trackerAlert?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normAlert == null && normName == null && normSvc.isEmpty()) return ""
        return listOfNotNull(
            normAlert?.let { "alert:$it" },
            normName?.let { "name:$it" },
            normSvc.takeIf { it.isNotEmpty() }?.let { "svc:${it.joinToString(",")}" },
        ).joinToString("|")
    }

    /**
     * Sliding/windowed persistent BLE tracker detector.
     * Groups sightings by normalized fingerprint (when present) or MAC address and flags devices
     * observed across at least [minWindows] distinct time/location windows.
     */
    fun detectPersistentTrackers(
        sightings: List<BleWindowSighting>,
        baselineBleAddresses: Set<String> = emptySet(),
        minWindows: Int = DEFAULT_TRACKER_MIN_WINDOWS,
        windowDurationMs: Long = DEFAULT_TRACKER_WINDOW_MS,
    ): List<PersistentTracker> {
        require(minWindows >= 2) { "minWindows must be >= 2" }
        require(windowDurationMs > 0L) { "windowDurationMs must be > 0" }
        val baselineUpper = baselineBleAddresses.map { it.uppercase() }.toSet()
        val groups = LinkedHashMap<String, MutableList<BleWindowSighting>>()
        for (s in sightings) {
            val addr = s.address.trim().uppercase()
            if (addr in baselineUpper) continue
            val fp = s.fingerprint.trim()
            val key = if (fp.isNotEmpty()) "fp:$fp" else if (addr.isNotEmpty()) "mac:$addr" else continue
            groups.getOrPut(key) { mutableListOf() }.add(s.copy(address = addr))
        }
        val out = mutableListOf<PersistentTracker>()
        for ((key, items) in groups) {
            if (items.any { it.address in baselineUpper }) continue
            val windows = items.map { s ->
                s.windowId.trim().ifEmpty { "t${s.timestampMs / windowDurationMs}" }
            }.distinct().sorted()
            if (windows.size < minWindows) continue
            val latest = items.maxByOrNull { it.timestampMs } ?: items.last()
            out += PersistentTracker(
                key = key,
                address = latest.address,
                name = items.firstOrNull { it.name.isNotBlank() && it.name != "<Unnamed BLE>" }?.name.orEmpty(),
                distinctWindows = windows,
                windowCount = windows.size,
                sightingCount = items.size,
                firstSeenMs = items.minOf { it.timestampMs },
                lastSeenMs = items.maxOf { it.timestampMs },
                maxRssi = items.maxOf { it.rssi },
            )
        }
        return out.sortedWith(compareByDescending<PersistentTracker> { it.windowCount }.thenByDescending { it.maxRssi })
    }

    /**
     * Tactical Anomaly Watch: continuous baseline diffing (Evil Twin, security downgrade,
     * hidden/rogue AP, new BLE) combined with windowed persistent BLE tracker correlation.
     */
    fun watch(
        baseline: Snapshot,
        currentWifi: List<WifiEntry>,
        currentBle: List<BleEntry>,
        bleSightings: List<BleWindowSighting> = emptyList(),
        newBleThreshold: Int = DEFAULT_NEW_BLE_THRESHOLD,
        minTrackerWindows: Int = DEFAULT_TRACKER_MIN_WINDOWS,
        windowDurationMs: Long = DEFAULT_TRACKER_WINDOW_MS,
        generatedAtUtc: String = "",
    ): AnomalyReport {
        val diffResult = diff(baseline, currentWifi, currentBle, newBleThreshold)
        val baseBleAddrs = baseline.ble.map { it.address.uppercase() }.toSet()
        val trackers = detectPersistentTrackers(
            sightings = bleSightings,
            baselineBleAddresses = baseBleAddrs,
            minWindows = minTrackerWindows,
            windowDurationMs = windowDurationMs,
        )
        val allAlerts = diffResult.alerts.toMutableList()
        for (t in trackers) {
            val label = t.name.ifBlank { t.address.ifBlank { t.key } }
            allAlerts += DiffAlert(
                kind = AlertKind.PERSISTENT_TRACKER,
                severity = Severity.HIGH,
                identifier = t.address.ifBlank { t.key },
                summary = "$label seen across ${t.windowCount} distinct windows (${t.sightingCount} hits, peak ${t.maxRssi} dBm)",
            )
        }
        return AnomalyReport(
            site = baseline.site,
            generatedAtUtc = generatedAtUtc,
            baselineWifiCount = baseline.wifi.size,
            baselineBleCount = baseline.ble.size,
            alerts = allAlerts.sortedBy { it.severity.ordinal },
            persistentTrackers = trackers,
        )
    }

    /** Encode an AnomalyReport into deterministic JSON for `.kcase` export (`recon/anomalies.json`). */
    fun anomalyReportToJson(report: AnomalyReport): String = buildString {
        append("{\n")
        append("  \"version\": ").append(SCHEMA_VERSION).append(",\n")
        append("  \"site\": \"").append(esc(report.site)).append("\",\n")
        append("  \"generated_at_utc\": \"").append(esc(report.generatedAtUtc)).append("\",\n")
        append("  \"baseline_wifi_count\": ").append(report.baselineWifiCount).append(",\n")
        append("  \"baseline_ble_count\": ").append(report.baselineBleCount).append(",\n")
        append("  \"anomaly_count\": ").append(report.alerts.size).append(",\n")
        append("  \"alerts\": [\n")
        report.alerts.forEachIndexed { idx, a ->
            append("    {\"kind\": \"").append(esc(a.kind.name)).append("\", ")
            append("\"severity\": \"").append(esc(a.severity.name)).append("\", ")
            append("\"identifier\": \"").append(esc(a.identifier)).append("\", ")
            append("\"summary\": \"").append(esc(a.summary)).append("\"}")
            if (idx < report.alerts.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"persistent_trackers\": [\n")
        report.persistentTrackers.forEachIndexed { idx, t ->
            append("    {\"key\": \"").append(esc(t.key)).append("\", ")
            append("\"address\": \"").append(esc(t.address)).append("\", ")
            append("\"name\": \"").append(esc(t.name)).append("\", ")
            append("\"window_count\": ").append(t.windowCount).append(", ")
            append("\"sighting_count\": ").append(t.sightingCount).append(", ")
            append("\"first_seen_ms\": ").append(t.firstSeenMs).append(", ")
            append("\"last_seen_ms\": ").append(t.lastSeenMs).append(", ")
            append("\"max_rssi\": ").append(t.maxRssi).append(", ")
            append("\"windows\": [")
            t.distinctWindows.forEachIndexed { wi, w ->
                if (wi > 0) append(", ")
                append("\"").append(esc(w)).append("\"")
            }
            append("]}")
            if (idx < report.persistentTrackers.lastIndex) append(",")
            append("\n")
        }
        append("  ]\n")
        append("}")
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
                // Anyone nearby can put control characters in a network name.
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                val code = if (n == 'u' && i + 6 <= s.length) s.substring(i + 2, i + 6).toIntOrNull(16) else null
                if (code != null) {
                    append(code.toChar())
                    i += 6
                    continue
                }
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
