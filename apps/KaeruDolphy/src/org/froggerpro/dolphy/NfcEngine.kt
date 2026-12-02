// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native NFC reader/writer/eraser engine and NFC Forum Type 4 NDEF HCE payload builder.
package org.froggerpro.dolphy

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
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

object NfcEngine {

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
            else -> String(payload, StandardCharsets.UTF_8)
        }
        return NfcRecordSummary(
            tnf = tnf,
            type = typeStr.ifBlank { "-" },
            payloadText = decoded,
            payloadHex = BleEngine.toHex(payload),
        )
    }

    fun buildNdefMessage(kind: String, value: String): NdefMessage {
        val record = when (kind) {
            "URI" -> NdefRecord.createUri(value)
            "MIME" -> NdefRecord.createMime("text/plain", value.toByteArray(StandardCharsets.UTF_8))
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
