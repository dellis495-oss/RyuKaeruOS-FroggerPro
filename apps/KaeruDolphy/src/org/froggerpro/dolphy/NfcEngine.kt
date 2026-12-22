// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native NFC reader/writer/eraser engine, raw memory/sector key prober, ISO-DEP APDU console,
// and structured NDEF (URI/Text/MIME/Wi-Fi WSC/vCard) builder.
package org.froggerpro.dolphy

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

data class NfcRecordSummary(
    val tnf: String,
    val type: String,
    val payloadText: String,
    val payloadHex: String,
)

data class NfcTagReport(
    val uidHex: String,
    val techs: List<String>,
    val atqa: String,
    val sak: String,
    val maxNdefBytes: Int,
    val writable: Boolean,
    val tagTypeHint: String,
    val records: List<NfcRecordSummary>,
    val timestampMs: Long = System.currentTimeMillis(),
)

enum class MifareKeyPreset(val label: String, val description: String, val keysHex: List<String>) {
    ALL_COMMON(
        "All Common",
        "Factory + MAD + NDEF + Zero + Transport",
        listOf(
            "FFFFFFFFFFFF",
            "A0A1A2A3A4A5",
            "D3F7D3F7D3F7",
            "000000000000",
            "B0B1B2B3B4B5",
            "4D3A99C351DD",
            "1A982C7E459A",
            "AABBCCDDEEFF",
            "A0B0C0D0E0F0",
        ),
    ),
    FACTORY("Factory FFFF", "Default factory key FF FF FF FF FF FF", listOf("FFFFFFFFFFFF")),
    MAD("MAD", "MIFARE Application Directory A0 A1 A2 A3 A4 A5", listOf("A0A1A2A3A4A5")),
    NDEF("NDEF", "NFC Forum NDEF D3 F7 D3 F7 D3 F7", listOf("D3F7D3F7D3F7")),
    ZERO("Zero 0000", "Blank key 00 00 00 00 00 00", listOf("000000000000")),
    TRANSPORT(
        "Infineon / Transport",
        "Common transit & Infineon test keys",
        listOf("A0B0C0D0E0F0", "B0B1B2B3B4B5", "4D3A99C351DD", "1A982C7E459A", "AABBCCDDEEFF"),
    ),
}

data class NfcPageEntry(
    val page: Int,
    val hex: String,
    val ascii: String,
    val note: String = "",
)

data class MifareSectorProbe(
    val sector: Int,
    val blockCount: Int,
    val keyAFound: String?,
    val keyBFound: String?,
    val firstBlockHex: String = "",
)

data class NfcRawMemoryDump(
    val uidHex: String,
    val tech: String,
    val summary: String,
    val capabilityContainer: String = "",
    val lockBytes: String = "",
    val pages: List<NfcPageEntry> = emptyList(),
    val sectors: List<MifareSectorProbe> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ApduPreset(
    val id: String,
    val label: String,
    val apduHex: String,
    val description: String,
)

data class ApduResponse(
    val ok: Boolean,
    val commandHex: String,
    val responseHex: String,
    val dataHex: String,
    val dataAscii: String,
    val swHex: String,
    val swMeaning: String,
    val error: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

enum class WifiAuthType(val label: String, val wscAuthCode: Int, val wscEncCode: Int, val qrToken: String) {
    WPA2("WPA2-PSK", 0x0020, 0x0008, "WPA"),
    WPA3("WPA3-SAE", 0x0040, 0x0008, "SAE"),
    OPEN("Open", 0x0001, 0x0001, "nopass"),
}

object NfcEngine {

    val APDU_PRESETS: List<ApduPreset> = listOf(
        ApduPreset(
            id = "NDEF4",
            label = "NDEF Type-4",
            apduHex = "00 A4 04 00 07 D2 76 00 00 85 01 01 00",
            description = "SELECT NFC Forum Type 4 NDEF Tag Application (AID D2760000850101)",
        ),
        ApduPreset(
            id = "PPSE",
            label = "EMV PPSE",
            apduHex = "00 A4 04 00 0E 32 50 41 59 2E 53 59 53 2E 44 44 46 30 31 00",
            description = "SELECT 2PAY.SYS.DDF01 contactless payment directory (read-only)",
        ),
        ApduPreset(
            id = "FIDO2",
            label = "FIDO2 / CTAP",
            apduHex = "00 A4 04 00 08 A0 00 00 06 47 2F 00 01 00",
            description = "SELECT FIDO U2F / CTAP2 security key application",
        ),
        ApduPreset(
            id = "PIV",
            label = "PIV",
            apduHex = "00 A4 04 00 09 A0 00 00 03 08 00 00 10 00 00",
            description = "SELECT NIST SP 800-73 PIV card application",
        ),
        ApduPreset(
            id = "OPENPGP",
            label = "OpenPGP Card",
            apduHex = "00 A4 04 00 06 D2 76 00 01 24 01 00",
            description = "SELECT OpenPGP smartcard application",
        ),
        ApduPreset(
            id = "CUSTOM",
            label = "Custom APDU",
            apduHex = "00 A4 04 00 07 D2 76 00 00 85 01 01 00",
            description = "Enter any ISO 7816-4 command APDU in hexadecimal",
        ),
    )

    fun inspectTag(tag: Tag): NfcTagReport {
        val uidHex = tag.id.joinToString(":") { "%02X".format(it) }
        val techs = tag.techList.map { it.substringAfterLast('.') }
        var atqa = "-"
        var sak = "-"
        runCatching {
            NfcA.get(tag)?.let { nfcA ->
                atqa = nfcA.atqa.joinToString(" ") { "%02X".format(it) }
                sak = "0x%02X".format(nfcA.sak.toInt() and 0xFFFF)
            }
        }
        var maxBytes = 0
        var writable = false
        val records = mutableListOf<NfcRecordSummary>()
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            runCatching {
                ndef.connect()
                maxBytes = ndef.maxSize
                writable = ndef.isWritable
                val msg = ndef.ndefMessage ?: ndef.cachedNdefMessage
                if (msg != null) {
                    for (rec in msg.records) {
                        records += summarizeRecord(rec)
                    }
                }
            }
            runCatching { ndef.close() }
        } else if (NdefFormatable.get(tag) != null) {
            writable = true
        }

        val hint = when {
            MifareClassic.get(tag) != null -> "MIFARE Classic"
            MifareUltralight.get(tag) != null -> "MIFARE Ultralight / NTAG"
            IsoDep.get(tag) != null -> "ISO-DEP (ISO 14443-4)"
            ndef != null -> ndef.type ?: "NDEF Tag"
            else -> techs.firstOrNull() ?: "Unknown Tag"
        }

        return NfcTagReport(
            uidHex = uidHex,
            techs = techs,
            atqa = atqa,
            sak = sak,
            maxNdefBytes = maxBytes,
            writable = writable,
            tagTypeHint = hint,
            records = records,
        )
    }

    fun formatAscii(bytes: ByteArray): String = buildString(bytes.size) {
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            append(if (c in 0x20..0x7E) c.toChar() else '.')
        }
    }

    fun decodeCapabilityContainer(ccBytes: ByteArray): String {
        if (ccBytes.size < 4) return "Invalid CC (${ccBytes.size} B)"
        val magic = ccBytes[0].toInt() and 0xFF
        val ver = ccBytes[1].toInt() and 0xFF
        val sizeField = ccBytes[2].toInt() and 0xFF
        val access = ccBytes[3].toInt() and 0xFF
        val hex = BleEngine.toHex(ccBytes.copyOf(4))
        if (magic != 0xE1) return "$hex (non-NDEF magic 0x%02X)".format(magic)
        val memBytes = sizeField * 8
        val chipGuess = when (sizeField) {
            0x06 -> "Ultralight (48 B)"
            0x12 -> "NTAG213 (144 B)"
            0x3E -> "NTAG215 (504 B)"
            0x6D -> "NTAG216 (888 B)"
            else -> "$memBytes B user mem"
        }
        val major = (ver ushr 4) and 0x0F
        val minor = ver and 0x0F
        val readAccess = if ((access ushr 4) == 0) "R:open" else "R:0x%X".format(access ushr 4)
        val writeAccess = when (access and 0x0F) {
            0x0 -> "W:open"
            0xF -> "W:locked"
            else -> "W:0x%X".format(access and 0x0F)
        }
        return "$hex · NDEF v$major.$minor · $chipGuess · $readAccess/$writeAccess"
    }

    fun dumpRawMemory(tag: Tag, keyPreset: MifareKeyPreset = MifareKeyPreset.ALL_COMMON): NfcRawMemoryDump {
        val uidHex = tag.id.joinToString(":") { "%02X".format(it) }

        val ul = MifareUltralight.get(tag)
        if (ul != null) {
            val pages = mutableListOf<NfcPageEntry>()
            var ccDesc = "—"
            var lockDesc = "—"
            var errorNote = ""
            try {
                ul.connect()
                val typeLabel = when (ul.type) {
                    MifareUltralight.TYPE_ULTRALIGHT -> "MIFARE Ultralight"
                    MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C"
                    else -> "MIFARE Ultralight / NTAG"
                }
                // Read in 4-page (16-byte) increments up to page 63 (covers NTAG213 45p + start of NTAG215/216).
                var pageIdx = 0
                while (pageIdx < 64) {
                    val block = try {
                        ul.readPages(pageIdx)
                    } catch (_: Throwable) {
                        break
                    }
                    if (block.size < 16) break
                    for (offset in 0..3) {
                        val p = pageIdx + offset
                        val slice = block.copyOfRange(offset * 4, offset * 4 + 4)
                        val note = when (p) {
                            0 -> "UID0..2 / BCC0"
                            1 -> "UID3..6"
                            2 -> {
                                lockDesc = "%02X %02X (internal %02X)".format(
                                    slice[2].toInt() and 0xFF,
                                    slice[3].toInt() and 0xFF,
                                    slice[1].toInt() and 0xFF,
                                )
                                "BCC1 / Int / Lock"
                            }
                            3 -> {
                                ccDesc = decodeCapabilityContainer(slice)
                                "Capability Container"
                            }
                            else -> "User / Config"
                        }
                        pages += NfcPageEntry(
                            page = p,
                            hex = BleEngine.toHex(slice),
                            ascii = formatAscii(slice),
                            note = note,
                        )
                    }
                    pageIdx += 4
                }
                return NfcRawMemoryDump(
                    uidHex = uidHex,
                    tech = typeLabel,
                    summary = "Read ${pages.size} pages (${pages.size * 4} bytes) from $typeLabel.",
                    capabilityContainer = ccDesc,
                    lockBytes = lockDesc,
                    pages = pages,
                )
            } catch (t: Throwable) {
                errorNote = t.message ?: "I/O error"
            } finally {
                runCatching { ul.close() }
            }
            return NfcRawMemoryDump(
                uidHex = uidHex,
                tech = "MIFARE Ultralight / NTAG",
                summary = if (pages.isNotEmpty()) {
                    "Partial dump: ${pages.size} pages ($errorNote)."
                } else {
                    "Ultralight read failed: $errorNote"
                },
                capabilityContainer = ccDesc,
                lockBytes = lockDesc,
                pages = pages,
            )
        }

        val mc = MifareClassic.get(tag)
        if (mc != null) {
            val sectors = mutableListOf<MifareSectorProbe>()
            val keyPairs = keyPreset.keysHex.mapNotNull { hex ->
                BleEngine.parseHex(hex)?.takeIf { it.size == 6 }?.let { hex to it }
            }
            try {
                mc.connect()
                val sectorCount = mc.sectorCount
                var authed = 0
                for (s in 0 until sectorCount) {
                    var keyA: String? = null
                    var keyB: String? = null
                    var firstBlockHex = ""
                    val blkCount = mc.getBlockCountInSector(s)
                    val firstBlock = mc.sectorToBlock(s)

                    for ((hex, keyBytes) in keyPairs) {
                        if (keyA == null && runCatching { mc.authenticateSectorWithKeyA(s, keyBytes) }.getOrDefault(false)) {
                            keyA = hex
                            if (firstBlockHex.isEmpty()) {
                                firstBlockHex = runCatching { BleEngine.toHex(mc.readBlock(firstBlock)) }.getOrDefault("")
                            }
                        }
                        if (keyB == null && runCatching { mc.authenticateSectorWithKeyB(s, keyBytes) }.getOrDefault(false)) {
                            keyB = hex
                            if (firstBlockHex.isEmpty()) {
                                firstBlockHex = runCatching { BleEngine.toHex(mc.readBlock(firstBlock)) }.getOrDefault("")
                            }
                        }
                        if (keyA != null && keyB != null) break
                    }
                    if (keyA != null || keyB != null) authed++
                    sectors += MifareSectorProbe(
                        sector = s,
                        blockCount = blkCount,
                        keyAFound = keyA,
                        keyBFound = keyB,
                        firstBlockHex = firstBlockHex,
                    )
                }
                val sizeLabel = "${mc.size} B ($sectorCount sectors)"
                return NfcRawMemoryDump(
                    uidHex = uidHex,
                    tech = "MIFARE Classic $sizeLabel",
                    summary = "Probed $sectorCount sectors with ${keyPreset.label} (${keyPairs.size} keys): $authed/$sectorCount authenticated.",
                    sectors = sectors,
                )
            } catch (t: Throwable) {
                return NfcRawMemoryDump(
                    uidHex = uidHex,
                    tech = "MIFARE Classic",
                    summary = "MIFARE Classic probe failed: ${t.message}",
                    sectors = sectors,
                )
            } finally {
                runCatching { mc.close() }
            }
        }

        val techs = tag.techList.map { it.substringAfterLast('.') }
        return NfcRawMemoryDump(
            uidHex = uidHex,
            tech = techs.joinToString(),
            summary = "Raw page/sector dump supports MIFARE Ultralight/NTAG and MIFARE Classic. Detected: ${techs.joinToString()}. Use APDU Console for ISO-DEP cards.",
        )
    }

    fun decodeStatusWord(sw1: Int, sw2: Int): String {
        val w1 = sw1 and 0xFF
        val w2 = sw2 and 0xFF
        val code = (w1 shl 8) or w2
        return when {
            code == 0x9000 -> "OK — Command completed successfully"
            w1 == 0x61 -> "OK — More response data available ($w2 bytes)"
            code == 0x6281 -> "Warning — Part of returned data may be corrupted"
            code == 0x6282 -> "Warning — End of file reached before Le bytes"
            code == 0x6283 -> "Warning — Selected file invalidated"
            w1 == 0x63 && (w2 and 0xF0) == 0xC0 -> "Verification failed (${w2 and 0x0F} retries left)"
            code == 0x6400 -> "Execution error — NVM unchanged"
            code == 0x6700 -> "Wrong length (Lc / Le)"
            code == 0x6881 -> "Logical channel not supported"
            code == 0x6882 -> "Secure messaging not supported"
            code == 0x6982 -> "Security status not satisfied"
            code == 0x6983 -> "Authentication method blocked"
            code == 0x6984 -> "Reference data invalidated"
            code == 0x6985 -> "Conditions of use not satisfied"
            code == 0x6986 -> "Command not allowed (no current EF)"
            code == 0x6A80 -> "Incorrect parameters in command data field"
            code == 0x6A81 -> "Function not supported"
            code == 0x6A82 -> "File or application not found"
            code == 0x6A83 -> "Record not found"
            code == 0x6A86 -> "Incorrect P1-P2 parameters"
            code == 0x6A88 -> "Referenced data not found"
            code == 0x6B00 -> "Wrong P1-P2 offset"
            w1 == 0x6C -> "Wrong Le — exact length is 0x%02X ($w2 bytes)".format(w2)
            code == 0x6D00 -> "Instruction (INS) not supported"
            code == 0x6E00 -> "Class (CLA) not supported"
            code == 0x6F00 -> "Internal / unspecified error"
            else -> "ISO 7816 status 0x%02X%02X".format(w1, w2)
        }
    }

    fun parseApduResponse(commandHex: String, raw: ByteArray): ApduResponse {
        if (raw.size < 2) {
            return ApduResponse(
                ok = false,
                commandHex = commandHex,
                responseHex = BleEngine.toHex(raw),
                dataHex = "",
                dataAscii = "",
                swHex = "—",
                swMeaning = "Truncated APDU response (< 2 bytes)",
                error = "Response shorter than 2 bytes",
            )
        }
        val sw1 = raw[raw.size - 2].toInt() and 0xFF
        val sw2 = raw[raw.size - 1].toInt() and 0xFF
        val data = raw.copyOf(raw.size - 2)
        val swHex = "%02X%02X".format(sw1, sw2)
        val ok = (sw1 == 0x90 && sw2 == 0x00) || sw1 == 0x61
        return ApduResponse(
            ok = ok,
            commandHex = commandHex,
            responseHex = BleEngine.toHex(raw),
            dataHex = BleEngine.toHex(data),
            dataAscii = formatAscii(data),
            swHex = swHex,
            swMeaning = decodeStatusWord(sw1, sw2),
        )
    }

    fun transceiveIsoDep(tag: Tag, apduHex: String): ApduResponse {
        val cmdBytes = BleEngine.parseHex(apduHex)
            ?: return ApduResponse(
                ok = false,
                commandHex = apduHex.trim(),
                responseHex = "",
                dataHex = "",
                dataAscii = "",
                swHex = "ERR",
                swMeaning = "Invalid hexadecimal APDU",
                error = "Enter an even number of hex digits (at least 4 bytes: CLA INS P1 P2).",
            )
        if (cmdBytes.size < 4) {
            return ApduResponse(
                ok = false,
                commandHex = BleEngine.toHex(cmdBytes),
                responseHex = "",
                dataHex = "",
                dataAscii = "",
                swHex = "ERR",
                swMeaning = "APDU too short (< 4 bytes)",
                error = "ISO 7816-4 APDU requires at least CLA INS P1 P2.",
            )
        }
        val isoDep = IsoDep.get(tag)
            ?: return ApduResponse(
                ok = false,
                commandHex = BleEngine.toHex(cmdBytes),
                responseHex = "",
                dataHex = "",
                dataAscii = "",
                swHex = "ERR",
                swMeaning = "Tag does not support ISO-DEP",
                error = "Hold an ISO 14443-4 smartcard / Type-4 / FIDO / EMV tag.",
            )
        return try {
            isoDep.connect()
            isoDep.timeout = 3000
            val resp = isoDep.transceive(cmdBytes)
            parseApduResponse(BleEngine.toHex(cmdBytes), resp)
        } catch (t: Throwable) {
            ApduResponse(
                ok = false,
                commandHex = BleEngine.toHex(cmdBytes),
                responseHex = "",
                dataHex = "",
                dataAscii = "",
                swHex = "ERR",
                swMeaning = "Transceive failed",
                error = t.message ?: "ISO-DEP I/O error",
            )
        } finally {
            runCatching { isoDep.close() }
        }
    }

    private fun summarizeRecord(rec: NdefRecord): NfcRecordSummary {
        val tnf = when (rec.tnf) {
            NdefRecord.TNF_EMPTY -> "EMPTY"
            NdefRecord.TNF_WELL_KNOWN -> "WELL_KNOWN"
            NdefRecord.TNF_MIME_MEDIA -> "MIME"
            NdefRecord.TNF_ABSOLUTE_URI -> "ABS_URI"
            NdefRecord.TNF_EXTERNAL_TYPE -> "EXTERNAL"
            else -> "TNF_${rec.tnf}"
        }
        val typeStr = String(rec.type, StandardCharsets.UTF_8)
        val payload = rec.payload ?: ByteArray(0)
        val decoded = when {
            rec.tnf == NdefRecord.TNF_WELL_KNOWN && rec.type.contentEquals(NdefRecord.RTD_URI) -> {
                rec.toUri()?.toString() ?: String(payload, StandardCharsets.UTF_8)
            }
            rec.tnf == NdefRecord.TNF_WELL_KNOWN && rec.type.contentEquals(NdefRecord.RTD_TEXT) && payload.isNotEmpty() -> {
                val langLen = payload[0].toInt() and 0x3F
                if (payload.size > 1 + langLen) {
                    String(payload, 1 + langLen, payload.size - 1 - langLen, StandardCharsets.UTF_8)
                } else ""
            }
            rec.tnf == NdefRecord.TNF_MIME_MEDIA && typeStr.equals("application/vnd.wfa.wsc", ignoreCase = true) -> {
                "Wi-Fi WSC Config (${payload.size} B)"
            }
            else -> String(payload, StandardCharsets.UTF_8)
        }
        return NfcRecordSummary(
            tnf = tnf,
            type = typeStr.ifBlank { "-" },
            payloadText = decoded,
            payloadHex = BleEngine.toHex(payload),
        )
    }

    private fun writeWscTlv(out: ByteArrayOutputStream, type: Int, value: ByteArray) {
        out.write((type ushr 8) and 0xFF)
        out.write(type and 0xFF)
        out.write((value.size ushr 8) and 0xFF)
        out.write(value.size and 0xFF)
        out.write(value)
    }

    // Standard Wi-Fi Simple Configuration (WSC / WPS) TLV credential payload for application/vnd.wfa.wsc.
    fun buildWifiWscPayload(ssid: String, auth: WifiAuthType, passphrase: String): ByteArray {
        val inner = ByteArrayOutputStream()
        // Network Index = 0x01
        writeWscTlv(inner, 0x1026, byteArrayOf(0x01))
        // SSID (0x1045)
        writeWscTlv(inner, 0x1045, ssid.toByteArray(StandardCharsets.UTF_8))
        // Authentication Type (0x1003)
        writeWscTlv(inner, 0x1003, byteArrayOf(((auth.wscAuthCode ushr 8) and 0xFF).toByte(), (auth.wscAuthCode and 0xFF).toByte()))
        // Encryption Type (0x100F)
        writeWscTlv(inner, 0x100F, byteArrayOf(((auth.wscEncCode ushr 8) and 0xFF).toByte(), (auth.wscEncCode and 0xFF).toByte()))
        // Network Key (0x1027)
        val keyBytes = if (auth == WifiAuthType.OPEN) ByteArray(0) else passphrase.toByteArray(StandardCharsets.UTF_8)
        writeWscTlv(inner, 0x1027, keyBytes)
        // Broadcast MAC Address (0x1020)
        writeWscTlv(inner, 0x1020, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))

        val outer = ByteArrayOutputStream()
        writeWscTlv(outer, 0x100E, inner.toByteArray())
        return outer.toByteArray()
    }

    fun buildWifiNdefMessage(ssid: String, auth: WifiAuthType, passphrase: String): NdefMessage {
        val payload = buildWifiWscPayload(ssid, auth, passphrase)
        val record = NdefRecord.createMime("application/vnd.wfa.wsc", payload)
        return NdefMessage(arrayOf(record))
    }

    fun buildVcardPayload(fullName: String, phone: String, email: String, org: String = ""): String = buildString {
        append("BEGIN:VCARD\r\n")
        append("VERSION:3.0\r\n")
        append("FN:").append(fullName.replace("\r", "").replace("\n", " ")).append("\r\n")
        if (org.isNotBlank()) append("ORG:").append(org.replace("\r", "").replace("\n", " ")).append("\r\n")
        if (phone.isNotBlank()) append("TEL;TYPE=CELL:").append(phone.trim()).append("\r\n")
        if (email.isNotBlank()) append("EMAIL:").append(email.trim()).append("\r\n")
        append("END:VCARD")
    }

    fun buildVcardNdefMessage(fullName: String, phone: String, email: String, org: String = ""): NdefMessage {
        val vcard = buildVcardPayload(fullName, phone, email, org)
        val record = NdefRecord.createMime("text/vcard", vcard.toByteArray(StandardCharsets.UTF_8))
        return NdefMessage(arrayOf(record))
    }

    fun buildNdefMessage(kind: String, value: String): NdefMessage {
        val record = when (kind) {
            "URI" -> NdefRecord.createUri(value)
            "MIME" -> NdefRecord.createMime("text/plain", value.toByteArray(StandardCharsets.UTF_8))
            "VCARD" -> NdefRecord.createMime("text/vcard", value.toByteArray(StandardCharsets.UTF_8))
            else -> NdefRecord.createTextRecord("en", value)
        }
        return NdefMessage(arrayOf(record))
    }

    fun writeTag(tag: Tag, message: NdefMessage): Pair<Boolean, String> {
        val rawSize = message.toByteArray().size
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    false to "Tag is read-only."
                } else if (ndef.maxSize < rawSize) {
                    false to "Tag capacity (${ndef.maxSize} B) is smaller than payload ($rawSize B)."
                } else {
                    ndef.writeNdefMessage(message)
                    true to "Wrote $rawSize bytes to NDEF tag."
                }
            } catch (t: Throwable) {
                false to "NDEF write failed: ${t.message}"
            } finally {
                runCatching { ndef.close() }
            }
        }
        val fmt = NdefFormatable.get(tag) ?: return false to "Tag does not support NDEF writing."
        return try {
            fmt.connect()
            fmt.format(message)
            true to "Formatted and wrote $rawSize bytes."
        } catch (t: Throwable) {
            false to "NDEF format failed: ${t.message}"
        } finally {
            runCatching { fmt.close() }
        }
    }

    fun eraseTag(tag: Tag): Pair<Boolean, String> {
        val empty = NdefMessage(arrayOf(NdefRecord(NdefRecord.TNF_EMPTY, null, null, null)))
        return writeTag(tag, empty)
    }
}
