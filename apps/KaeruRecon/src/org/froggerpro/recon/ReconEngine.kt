// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wireless, RF, BLE Tracker Radar, Cellular, GNSS, and LAN/TCP Banner Recon engine.
package org.froggerpro.recon

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.le.ScanResult as BleScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult as WifiScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelUuid
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale

object ReconEngine {
    // ----------------------------- Wi-Fi Recon -----------------------------

    data class WifiAp(
        val ssid: String,
        val bssid: String,
        val vendor: String,
        val freqMhz: Int,
        val channel: Int,
        val band: String,
        val widthMhz: Int,
        val rssi: Int,
        val security: String,
        val riskFlag: String?,
        val hidden: Boolean,
    )

    private val OUI_TABLE = mapOf(
        "00:1A:2B" to "Ayecom", "00:50:56" to "VMware", "08:00:27" to "VirtualBox",
        "B8:27:EB" to "Raspberry Pi", "DC:A6:32" to "Raspberry Pi", "E4:5F:01" to "Raspberry Pi",
        "28:CD:C1" to "Raspberry Pi", "2C:CF:67" to "Raspberry Pi",
        "24:0A:C4" to "Espressif", "30:AE:A4" to "Espressif", "7C:9E:BD" to "Espressif",
        "A4:CF:12" to "Espressif", "C8:C9:A3" to "Espressif",
        "00:1B:63" to "Apple", "3C:07:54" to "Apple", "F0:18:98" to "Apple", "AC:BC:32" to "Apple",
        "00:0C:43" to "Ralink/MediaTek", "00:13:37" to "Hak5/WiFi Pineapple",
        "18:E8:29" to "Ubiquiti", "24:5A:4C" to "Ubiquiti", "44:D9:E7" to "Ubiquiti",
        "68:D7:9A" to "Ubiquiti", "74:83:C2" to "Ubiquiti", "80:2A:A8" to "Ubiquiti",
        "B4:FB:E4" to "Ubiquiti", "F0:9F:C2" to "Ubiquiti", "FC:EC:DA" to "Ubiquiti",
        "00:18:0A" to "Cisco Meraki", "00:1C:B0" to "Cisco", "00:26:CB" to "Cisco",
        "04:18:D6" to "Ubiquiti", "20:4E:7F" to "Netgear", "C0:3F:0E" to "Netgear",
        "50:C7:BF" to "TP-Link", "98:DA:C4" to "TP-Link", "B0:BE:76" to "TP-Link",
        "D8:0D:17" to "TP-Link", "EC:08:6B" to "TP-Link", "F4:F2:6D" to "TP-Link",
        "00:1E:58" to "D-Link", "00:22:B0" to "D-Link", "14:D6:4D" to "D-Link",
        "00:1D:7E" to "Linksys", "C0:56:27" to "Belkin/Linksys",
        "00:24:A5" to "Buffalo", "04:D9:F5" to "ASUS", "2C:56:DC" to "ASUS", "AC:9E:17" to "ASUS",
        "38:D5:47" to "ASUS", "50:46:5D" to "ASUS", "F8:32:E4" to "ASUS",
        "3C:28:6D" to "Google", "54:60:09" to "Google", "F4:F5:D8" to "Google",
        "00:23:69" to "Cisco-Linksys", "70:4F:57" to "TP-Link",
        "14:91:82" to "Belkin", "84:1B:5E" to "Netgear", "A0:40:A0" to "Netgear",
    )

    fun lookupOui(mac: String): String {
        val norm = mac.uppercase(Locale.US).replace('-', ':')
        val prefix = norm.take(8)
        OUI_TABLE[prefix]?.let { return it }
        val first = norm.take(2).toIntOrNull(16) ?: return "Unknown"
        return if ((first and 0x02) != 0) "Local / Randomized MAC" else "OUI $prefix"
    }

    fun freqToChannel(freq: Int): Pair<Int, String> = when {
        freq == 2484 -> 14 to "2.4 GHz"
        freq in 2412..2472 -> ((freq - 2407) / 5) to "2.4 GHz"
        freq in 5180..5885 -> ((freq - 5000) / 5) to "5 GHz"
        freq in 5955..7115 -> ((freq - 5950) / 5) to "6 GHz"
        else -> 0 to "${freq} MHz"
    }

    fun widthMhz(w: Int): Int = when (w) {
        WifiScanResult.CHANNEL_WIDTH_20MHZ -> 20
        WifiScanResult.CHANNEL_WIDTH_40MHZ -> 40
        WifiScanResult.CHANNEL_WIDTH_80MHZ -> 80
        WifiScanResult.CHANNEL_WIDTH_160MHZ, WifiScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
        5 -> 320 // CHANNEL_WIDTH_320MHZ (API 33+)
        else -> 0
    }

    /**
     * Security label and risk note from a ScanResult capabilities string such as
     * "[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS][WPS]". Order matters: OWE and SAE are both
     * advertised inside an RSN element, so they must be checked before plain RSN/WPA2.
     */
    fun classifySecurity(caps: String): Pair<String, String?> {
        val c = caps.uppercase(Locale.US)
        val rsn = c.contains("RSN") || c.contains("WPA2")
        val sae = c.contains("SAE")
        val psk = c.contains("PSK")
        val eap = c.contains("EAP") || c.contains("SUITE_B") || c.contains("SUITE-B")
        val sec = when {
            c.contains("WEP") -> "WEP"
            eap && (c.contains("SUITE_B") || c.contains("SUITE-B")) -> "WPA3-Enterprise 192-bit"
            eap && rsn -> "WPA2/3-Enterprise"
            eap -> "WPA-Enterprise"
            c.contains("OWE_TRANSITION") -> "OPEN"
            c.contains("OWE") -> "OWE (Enhanced Open)"
            sae && psk -> "WPA2/WPA3 transition"
            sae -> "WPA3"
            rsn -> "WPA2"
            c.contains("WPA") -> "WPA"
            else -> "OPEN"
        }
        val risk = when {
            sec == "OPEN" && c.contains("OWE_TRANSITION") -> "OPEN (OWE-capable clients use the encrypted twin BSS)"
            sec == "OPEN" -> "OPEN (unencrypted)"
            sec == "WEP" -> "WEP (broken crypto)"
            sec == "WPA" -> "WPA1 (legacy, TKIP)"
            sec == "WPA2/WPA3 transition" -> "Transition mode: clients can be downgraded to WPA2-PSK"
            c.contains("WPS") -> "WPS enabled"
            c.contains("TKIP") -> "TKIP legacy cipher"
            else -> null
        }
        return sec to risk
    }

    /** Why a Wi-Fi survey can come back empty even with the permission granted. */
    enum class WifiBlocker { NONE, LOCATION_OFF, WIFI_AND_SCANNING_OFF }

    fun wifiBlocker(ctx: Context): WifiBlocker {
        val app = ctx.applicationContext
        // Android 13+ with NEARBY_WIFI_DEVICES (declared neverForLocation) receives scan results
        // regardless of the location toggle, so location-off only blocks the legacy FINE_LOCATION path.
        val nearbyWifi = Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (!nearbyWifi && lm != null && Build.VERSION.SDK_INT >= 28 && !lm.isLocationEnabled) return WifiBlocker.LOCATION_OFF
        val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null && !wm.isWifiEnabled && !wm.isScanAlwaysAvailable) return WifiBlocker.WIFI_AND_SCANNING_OFF
        return WifiBlocker.NONE
    }

    /**
     * Asks the framework for a fresh scan. Returns false when the request was refused, which on
     * Android 9+ almost always means foreground scan throttling (4 scans / 2 min per app). The
     * results arrive later through [WifiManager.SCAN_RESULTS_AVAILABLE_ACTION]; read them with
     * [readWifiCache] from that broadcast, never straight after this call.
     */
    fun requestWifiScan(ctx: Context): Boolean = runCatching {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wm.startScan()
    }.getOrDefault(false)

    /** Current scan cache, newest framework results, strongest first. */
    @SuppressLint("MissingPermission")
    fun readWifiCache(ctx: Context): Result<List<WifiAp>> {
        return try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val list = wm.scanResults.orEmpty().map { sr -> toWifiAp(sr) }
                // Same BSSID can be reported twice (MLO links / duplicate cache entries): keep the strongest.
                .groupBy { "${it.bssid}|${it.freqMhz}" }.values.map { dupes -> dupes.maxBy { it.rssi } }
                .sortedByDescending { it.rssi }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun toWifiAp(sr: WifiScanResult): WifiAp {
        val rawSsid = if (Build.VERSION.SDK_INT >= 33) {
            decodeSsid(sr.wifiSsid?.toString(), fromWifiSsid = true)
        } else {
            @Suppress("DEPRECATION")
            decodeSsid(sr.SSID, fromWifiSsid = false)
        }
        val hidden = rawSsid.isBlank()
        val caps = sr.capabilities.orEmpty()
        val (sec, risk) = classifySecurity(caps)
        val (ch, band) = freqToChannel(sr.frequency)
        return WifiAp(
            ssid = if (hidden) "<Hidden SSID>" else rawSsid,
            bssid = sr.BSSID.orEmpty().uppercase(Locale.US),
            vendor = lookupOui(sr.BSSID.orEmpty()),
            freqMhz = sr.frequency,
            channel = ch,
            band = band,
            widthMhz = widthMhz(sr.channelWidth),
            rssi = sr.level,
            security = sec,
            riskFlag = risk,
            hidden = hidden,
        )
    }

    /**
     * WifiSsid.toString() quotes UTF-8 names and gives bare hex for anything else; the legacy
     * SSID field uses "<unknown ssid>" for hidden networks. Pure, for tests.
     */
    fun decodeSsid(raw: String?, fromWifiSsid: Boolean): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s == WifiManager.UNKNOWN_SSID) return ""
        if (s.length >= 2 && s.startsWith('"') && s.endsWith('"')) return s.substring(1, s.length - 1)
        // WifiSsid reports non-UTF-8 names as bare hex: show them readably instead.
        if (fromWifiSsid && s.length % 2 == 0 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            val bytes = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (bytes.all { it == 0.toByte() }) return ""
            return String(bytes, Charsets.ISO_8859_1).filter { it.code in 0x20..0x7E }.ifBlank { "0x$s" }
        }
        return s
    }

    // ----------------------------- BLE & Tracker Radar -----------------------------

    data class BleDevice(
        val address: String,
        val name: String,
        val rssi: Int,
        val vendor: String,
        val trackerAlert: String?,
        val services: List<String>,
        val lastSeenMs: Long,
    )

    private val BLE_COMPANIES = mapOf(
        0x004C to "Apple",
        0x0075 to "Samsung",
        0x00E0 to "Google",
        0x0006 to "Microsoft",
        0x0059 to "Nordic Semiconductor",
        0x02E5 to "Espressif",
        0x0087 to "Garmin",
        0x012D to "Sony",
        0x009E to "Bose",
        0x038F to "Xiaomi",
        0x0157 to "Anhui Huami",
        0x0171 to "Amazon",
        0x067C to "Tile",
        0x022B to "Nothing / CMF",
    )

    private val UUID_TILE = ParcelUuid.fromString("0000feed-0000-1000-8000-00805f9b34fb")
    private val UUID_SMARTTAG = ParcelUuid.fromString("0000fd5a-0000-1000-8000-00805f9b34fb")
    private val UUID_GOOGLE_FMD = ParcelUuid.fromString("0000fe2c-0000-1000-8000-00805f9b34fb")
    private val UUID_CHIPOLO = ParcelUuid.fromString("0000fe33-0000-1000-8000-00805f9b34fb")
    private val UUID_FLIPPER_BLACK = ParcelUuid.fromString("00003081-0000-1000-8000-00805f9b34fb")
    private val UUID_FLIPPER_WHITE = ParcelUuid.fromString("00003082-0000-1000-8000-00805f9b34fb")
    private val UUID_FLIPPER_TRANS = ParcelUuid.fromString("00003083-0000-1000-8000-00805f9b34fb")

    @SuppressLint("MissingPermission")
    fun parseBleResult(sr: BleScanResult): BleDevice {
        val rec = sr.scanRecord
        val addr = sr.device?.address.orEmpty().uppercase(Locale.US)
        val name = rec?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { sr.device?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "<Unnamed BLE>"

        var vendor = lookupOui(addr)
        var tracker: String? = null

        val mfg = rec?.manufacturerSpecificData
        if (mfg != null && mfg.size() > 0) {
            val firstCid = mfg.keyAt(0)
            vendor = BLE_COMPANIES[firstCid] ?: "Company 0x${firstCid.toString(16).uppercase(Locale.US)}"
            for (i in 0 until mfg.size()) {
                val cid = mfg.keyAt(i)
                val payload = mfg.valueAt(i)
                if (vendor.startsWith("Company 0x") && cid in BLE_COMPANIES) {
                    vendor = BLE_COMPANIES[cid]!!
                }
                // Apple Find My / AirTag offline finding advertisement: company 0x004C, type 0x12 (len 0x19) or 0x07
                if (cid == 0x004C && payload != null && payload.size >= 2) {
                    val type = payload[0].toInt() and 0xFF
                    if (type == 0x12) {
                        vendor = "Apple"
                        tracker = "Apple FindMy / AirTag beacon"
                    } else if (type == 0x10 && payload.size >= 3) {
                        vendor = "Apple (Nearby)"
                    }
                }
            }
        }

        val uuids = rec?.serviceUuids.orEmpty()
        val uuidStrs = uuids.map { it.uuid.toString().take(8).uppercase(Locale.US) }
        when {
            UUID_TILE in uuids -> tracker = "Tile Tracker (0xFEED)"
            UUID_SMARTTAG in uuids -> tracker = "Samsung SmartTag (0xFD5A)"
            UUID_GOOGLE_FMD in uuids -> tracker = "Google Find My Device (0xFE2C)"
            UUID_CHIPOLO in uuids -> tracker = "Chipolo Tracker (0xFE33)"
            UUID_FLIPPER_BLACK in uuids || UUID_FLIPPER_WHITE in uuids || UUID_FLIPPER_TRANS in uuids ->
                tracker = "Flipper Zero BLE"
        }
        if (tracker == null && name.contains("Flipper", ignoreCase = true)) {
            tracker = "Flipper Zero BLE"
        }

        return BleDevice(
            address = addr,
            name = name,
            rssi = sr.rssi,
            vendor = vendor,
            trackerAlert = tracker,
            services = uuidStrs,
            lastSeenMs = System.currentTimeMillis(),
        )
    }

    // ----------------------------- Cellular Tower Inspector -----------------------------

    data class CellTower(
        val tech: String,
        val registered: Boolean,
        val plmn: String,
        val cellId: String,
        val tacLac: String,
        val pciPsc: String,
        val arfcn: String,
        val dbm: Int,
        val warning: String?,
    )

    @SuppressLint("MissingPermission")
    fun inspectCells(ctx: Context): Result<List<CellTower>> {
        return try {
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val cells = tm.allCellInfo.orEmpty().mapNotNull { ci ->
                when (ci) {
                    is CellInfoNr -> {
                        val id = ci.cellIdentity as? CellIdentityNr ?: return@mapNotNull null
                        val ss = ci.cellSignalStrength as? CellSignalStrengthNr
                        CellTower(
                            tech = "5G NR",
                            registered = ci.isRegistered,
                            plmn = "${id.mccString ?: "?"}-${id.mncString ?: "?"}",
                            cellId = id.nci.takeIf { it != Long.MAX_VALUE }?.toString() ?: "?",
                            tacLac = id.tac.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            pciPsc = id.pci.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            arfcn = "NRARFCN ${id.nrarfcn.takeIf { it != Int.MAX_VALUE } ?: "?"}",
                            dbm = ss?.dbm?.takeIf { it != Int.MAX_VALUE } ?: -999,
                            warning = null,
                        )
                    }
                    is CellInfoLte -> {
                        val id: CellIdentityLte = ci.cellIdentity
                        CellTower(
                            tech = "4G LTE",
                            registered = ci.isRegistered,
                            plmn = "${id.mccString ?: "?"}-${id.mncString ?: "?"}",
                            cellId = id.ci.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            tacLac = id.tac.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            pciPsc = id.pci.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            arfcn = "EARFCN ${id.earfcn.takeIf { it != Int.MAX_VALUE } ?: "?"}",
                            dbm = ci.cellSignalStrength.dbm.takeIf { it != Int.MAX_VALUE } ?: -999,
                            warning = null,
                        )
                    }
                    is CellInfoWcdma -> {
                        val id: CellIdentityWcdma = ci.cellIdentity
                        CellTower(
                            tech = "3G WCDMA",
                            registered = ci.isRegistered,
                            plmn = "${id.mccString ?: "?"}-${id.mncString ?: "?"}",
                            cellId = id.cid.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            tacLac = id.lac.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            pciPsc = id.psc.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            arfcn = "UARFCN ${id.uarfcn.takeIf { it != Int.MAX_VALUE } ?: "?"}",
                            dbm = ci.cellSignalStrength.dbm.takeIf { it != Int.MAX_VALUE } ?: -999,
                            warning = if (ci.isRegistered) "Legacy 3G fallback" else null,
                        )
                    }
                    is CellInfoGsm -> {
                        val id: CellIdentityGsm = ci.cellIdentity
                        CellTower(
                            tech = "2G GSM",
                            registered = ci.isRegistered,
                            plmn = "${id.mccString ?: "?"}-${id.mncString ?: "?"}",
                            cellId = id.cid.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            tacLac = id.lac.takeIf { it != Int.MAX_VALUE }?.toString() ?: "?",
                            pciPsc = "-",
                            arfcn = "ARFCN ${id.arfcn.takeIf { it != Int.MAX_VALUE } ?: "?"}",
                            dbm = ci.cellSignalStrength.dbm.takeIf { it != Int.MAX_VALUE } ?: -999,
                            warning = if (ci.isRegistered) "2G DOWNGRADE ALERT (weak/no ciphering, IMSI-catcher risk)" else "2G neighbor visible",
                        )
                    }
                    else -> null
                }
            }.sortedWith(compareByDescending<CellTower> { it.registered }.thenByDescending { it.dbm })
            Result.success(cells)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ----------------------------- LAN & TCP Banner Recon -----------------------------

    data class NetIface(val name: String, val ips: List<String>, val isVpn: Boolean)
    data class ArpEntry(val ip: String, val mac: String, val iface: String, val vendor: String)
    data class BannerHit(val host: String, val port: Int, val service: String, val banner: String)

    val BANNER_PORTS = linkedMapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "HTTP",
        139 to "NetBIOS", 443 to "HTTPS", 445 to "SMB", 554 to "RTSP", 1883 to "MQTT",
        3306 to "MySQL", 3389 to "RDP", 5432 to "PostgreSQL", 5555 to "ADB", 5900 to "VNC",
        6379 to "Redis", 8080 to "HTTP-Alt", 8443 to "HTTPS-Alt", 9100 to "Printer",
    )

    /** LAN-facing interfaces first: Wi-Fi, Ethernet, hotspot/tether, then anything else non-VPN. */
    fun lanPriority(name: String): Int = when {
        name.startsWith("wlan") -> 0
        name.startsWith("eth") -> 1
        name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("rndis") || name.startsWith("usb") -> 2
        name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp") -> 9
        name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy") -> 8
        else -> 5
    }

    fun listInterfaces(): Pair<List<NetIface>, String?> {
        val list = mutableListOf<NetIface>()
        val v4ByIface = mutableListOf<Pair<String, String>>()
        runCatching {
            val en = NetworkInterface.getNetworkInterfaces()
            while (en.hasMoreElements()) {
                val ni = en.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val ips = ni.inetAddresses.toList().mapNotNull { addr ->
                    val s = addr.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                    if (addr is Inet4Address && !addr.isLinkLocalAddress) v4ByIface += ni.name to s
                    s
                }
                if (ips.isNotEmpty()) {
                    val vpn = ni.name.startsWith("tun") || ni.name.startsWith("wg") || ni.name.startsWith("ppp")
                    list += NetIface(ni.name, ips, vpn)
                }
            }
        }
        val localV4Prefix = v4ByIface
            .filter { lanPriority(it.first) < 8 }
            .minByOrNull { lanPriority(it.first) }
            ?.second?.split('.')?.takeIf { it.size == 4 }
            ?.let { "${it[0]}.${it[1]}.${it[2]}" }
        return list.sortedWith(compareBy<NetIface> { lanPriority(it.name) }.thenBy { it.name }) to localV4Prefix
    }

    /** Parses /proc/net/arp. Pure, for tests. */
    fun parseProcArp(text: String): List<ArpEntry> = text.lines().drop(1).mapNotNull { line ->
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 6) return@mapNotNull null
        val mac = p[3].uppercase(Locale.US)
        if (mac == "00:00:00:00:00:00") return@mapNotNull null
        ArpEntry(p[0], mac, p[5], lookupOui(mac))
    }

    /** Parses `ip neigh show` ("192.168.1.1 dev wlan0 lladdr aa:bb:cc:dd:ee:ff REACHABLE"). Pure, for tests. */
    fun parseIpNeigh(text: String): List<ArpEntry> = text.lines().mapNotNull { line ->
        val p = line.trim().split(Regex("\\s+"))
        val ll = p.indexOf("lladdr")
        val dev = p.indexOf("dev")
        if (ll < 0 || ll + 1 >= p.size || p.isEmpty()) return@mapNotNull null
        val state = p.last()
        if (state == "FAILED" || state == "INCOMPLETE") return@mapNotNull null
        val mac = p[ll + 1].uppercase(Locale.US)
        ArpEntry(p[0], mac, if (dev >= 0 && dev + 1 < p.size) p[dev + 1] else "?", lookupOui(mac))
    }

    private suspend fun runCmd(vararg cmd: String): String? = runCatching {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        proc.outputStream.close()
        coroutineScope {
            val out = async(Dispatchers.IO) {
                runCatching { proc.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
            }
            if (!proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                runCatching { proc.inputStream.close() }
                out.cancel()
                null
            } else if (proc.exitValue() == 0) {
                out.await()
            } else {
                out.await()
                null
            }
        }
    }.getOrNull()

    /**
     * Neighbour table. Apps cannot read /proc/net/arp on Android 10+, so this falls back to
     * `ip neigh`, and with [useRoot] to `su -c ip neigh` (KernelSU asks the first time).
     */
    suspend fun readArpTable(useRoot: Boolean = false): List<ArpEntry> = withContext(Dispatchers.IO) {
        val f = File("/proc/net/arp")
        if (f.canRead()) {
            runCatching { parseProcArp(f.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        runCmd("/system/bin/ip", "neigh", "show")?.let { parseIpNeigh(it) }?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        if (useRoot) {
            runCmd("su", "-c", "ip neigh show")?.let { parseIpNeigh(it) }?.let { return@withContext it }
        }
        emptyList()
    }

    /** A refused connection still proves the host is up; only timeouts / unreachable mean "no answer". */
    fun isAliveError(e: Exception): Boolean {
        if (e !is java.net.ConnectException) return false
        val m = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return m.contains("ECONNREFUSED") || m.contains("refused", ignoreCase = true)
    }

    suspend fun discoverLanHosts(prefix24: String): List<String> = withContext(Dispatchers.IO) {
        val gate = Semaphore(48)
        val probePorts = listOf(80, 443, 22, 445, 53, 8080, 5555, 62078)
        coroutineScope {
            (1..254).map { host ->
                async {
                    gate.withPermit {
                        val ip = "$prefix24.$host"
                        val alive = probePorts.any { port ->
                            try {
                                Socket().use { s -> s.connect(InetSocketAddress(ip, port), 200); true }
                            } catch (e: Exception) {
                                isAliveError(e)
                            }
                        }
                        if (alive) ip else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun scanAndGrabBanners(host: String): List<BannerHit> = withContext(Dispatchers.IO) {
        val h = host.filter { it.code in 0x21..0x7E }
        if (h.isEmpty()) return@withContext emptyList()
        val gate = Semaphore(24)
        coroutineScope {
            BANNER_PORTS.entries.map { (port, svc) ->
                async {
                    gate.withPermit {
                        try {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(h, port), 650)
                                s.soTimeout = 700
                                if (port == 80 || port == 8080) {
                                    s.getOutputStream().write("HEAD / HTTP/1.0\r\nHost: $h\r\n\r\n".toByteArray())
                                    s.getOutputStream().flush()
                                }
                                val buf = ByteArray(256)
                                val n = runCatching { s.getInputStream().read(buf) }.getOrDefault(-1)
                                val banner = if (n > 0) {
                                    String(buf, 0, n, Charsets.ISO_8859_1)
                                        .replace(Regex("[^\\x20-\\x7E\\n]"), ".")
                                        .lines().take(2).joinToString(" | ").trim()
                                } else {
                                    ""
                                }
                                BannerHit(h, port, svc, banner)
                            }
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull().sortedBy { it.port }
        }
    }
}
