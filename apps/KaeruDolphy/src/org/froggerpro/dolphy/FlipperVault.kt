// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Persistent Flipper-compatible asset vault (.nfc, .ir, .sub, BadUSB .txt) with format parsers.
package org.froggerpro.dolphy

import android.content.Context
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class VaultCategory(val dirName: String, val ext: String, val label: String) {
    NFC("nfc", ".nfc", "NFC"),
    IR("infrared", ".ir", "Infrared"),
    SUBGHZ("subghz", ".sub", "Sub-GHz"),
    BADUSB("badusb", ".txt", "BadUSB"),
}

data class VaultItem(
    val category: VaultCategory,
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
)

data class SubGhzSummary(
    val name: String,
    val fileType: String = "Flipper SubGhz KEY/RAW",
    val frequencyHz: Long = 0L,
    val preset: String = "—",
    val protocol: String = "—",
    val bits: Int = 0,
    val keyHex: String = "",
    val rawSampleCount: Int = 0,
    val teUs: Int = 0,
    val rawMinPulseUs: Int = 0,
    val rawMaxPulseUs: Int = 0,
    val rawTotalDurationMs: Double = 0.0,
    val rawPositiveCount: Int = 0,
    val rawNegativeCount: Int = 0,
) {
    fun frequencyMhzLabel(): String =
        if (frequencyHz > 0L) String.format(Locale.US, "%.2f MHz", frequencyHz / 1_000_000.0) else "—"
}

data class NfcVaultCard(
    val name: String,
    val deviceType: String = "NFC Tag",
    val uid: String = "—",
    val atqa: String = "—",
    val sak: String = "—",
    val ndefText: String = "",
)

object FlipperVault {
    private const val VAULT_ROOT = "flipper_vault"

    private fun categoryDir(context: Context, category: VaultCategory): File {
        val dir = File(File(context.filesDir, VAULT_ROOT), category.dirName)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sanitizeName(rawName: String, ext: String): String {
        val base = rawName.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "asset_${System.currentTimeMillis()}" }
        return if (base.endsWith(ext, ignoreCase = true)) base else "$base$ext"
    }

    fun categoryForFilename(name: String): VaultCategory? = when {
        name.endsWith(".nfc", ignoreCase = true) -> VaultCategory.NFC
        name.endsWith(".ir", ignoreCase = true) -> VaultCategory.IR
        name.endsWith(".sub", ignoreCase = true) -> VaultCategory.SUBGHZ
        name.endsWith(".txt", ignoreCase = true) -> VaultCategory.BADUSB
        else -> null
    }

    fun save(context: Context, category: VaultCategory, rawName: String, content: String, replaceExisting: Boolean = true): File {
        val file = File(categoryDir(context, category), sanitizeName(rawName, category.ext))
        if (!replaceExisting && !file.createNewFile()) throw java.io.IOException("Vault file already exists")
        return try {
            file.writeText(content, StandardCharsets.UTF_8)
            file
        } catch (e: java.io.IOException) {
            if (!replaceExisting) file.delete()
            throw e
        }
    }

    fun list(context: Context, category: VaultCategory): List<VaultItem> {
        val files = categoryDir(context, category).listFiles() ?: return emptyList()
        return files
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .map { VaultItem(category, it.name, it.length(), it.lastModified()) }
    }

    fun listAll(context: Context): List<VaultItem> =
        VaultCategory.entries.flatMap { list(context, it) }.sortedByDescending { it.modifiedMs }

    fun counts(context: Context): Map<VaultCategory, Int> =
        VaultCategory.entries.associateWith { cat -> list(context, cat).size }

    private fun safeVaultFile(context: Context, category: VaultCategory, name: String): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name == "." || name == ".." || name.contains("..")) {
            return null
        }
        val dir = categoryDir(context, category)
        val file = File(dir, name)
        return runCatching {
            if (file.canonicalFile.parentFile == dir.canonicalFile) file else null
        }.getOrNull()
    }

    fun read(context: Context, category: VaultCategory, name: String): String =
        runCatching { safeVaultFile(context, category, name)?.readText(StandardCharsets.UTF_8) ?: "" }.getOrDefault("")

    fun delete(context: Context, category: VaultCategory, name: String): Boolean =
        runCatching { safeVaultFile(context, category, name)?.delete() ?: false }.getOrDefault(false)

    fun seedDefaultsIfEmpty(context: Context) {
        val root = File(context.filesDir, VAULT_ROOT)
        val marker = File(root, ".seeded_v1")
        if (marker.exists()) return
        root.mkdirs()

        if (list(context, VaultCategory.BADUSB).isEmpty()) {
            save(
                context,
                VaultCategory.BADUSB,
                "linux_recon.txt",
                """
                REM Quick Linux workstation hardware & network inventory
                DELAY 400
                STRINGLN uname -a && id && ip -br addr
                """.trimIndent(),
            )
            save(
                context,
                VaultCategory.BADUSB,
                "lock_screen.txt",
                """
                REM Lock active desktop session
                DELAY 200
                GUI l
                """.trimIndent(),
            )
        }
        if (list(context, VaultCategory.SUBGHZ).isEmpty()) {
            save(
                context,
                VaultCategory.SUBGHZ,
                "sample_433_princeton.sub",
                """
                Filetype: Flipper SubGhz Key File
                Version: 1
                Frequency: 433920000
                Preset: FuriHalSubGhzPresetOok650Async
                Protocol: Princeton
                Bit: 24
                Key: 00 00 00 00 00 55 AA 01
                TE: 350
                """.trimIndent(),
            )
        }
        runCatching { marker.writeText("1", StandardCharsets.UTF_8) }
    }

    fun exportNfcReportToFlipper(report: NfcTagReport): String = buildString {
        appendLine("Filetype: Flipper NFC device")
        appendLine("Version: 4")
        appendLine("# Exported by KaeruDolphy")
        appendLine("Device type: ${report.tagTypeHint}")
        appendLine("UID: ${report.uidHex.replace(":", " ")}")
        appendLine("ATQA: ${report.atqa}")
        appendLine("SAK: ${report.sak}")
        for (rec in report.records) {
            if (rec.payloadText.isNotBlank()) {
                appendLine("# NDEF [${rec.tnf}/${rec.type}]: ${rec.payloadText.replace('\n', ' ')}")
            }
        }
    }

    fun parseFlipperNfc(name: String, content: String): NfcVaultCard {
        var devType = "NFC Tag"
        var uid = "—"
        var atqa = "—"
        var sak = "—"
        var ndef = ""
        for (raw in content.lines()) {
            val line = raw.trim()
            if (line.startsWith("# NDEF")) {
                val payload = line.substringAfter("]:", "").trim()
                if (ndef.isEmpty() && payload.isNotEmpty()) ndef = payload
                continue
            }
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).trim().lowercase(Locale.US)
            val v = line.substring(idx + 1).trim()
            when (k) {
                "device type" -> devType = v
                "uid" -> uid = v.replace(' ', ':')
                "atqa" -> atqa = v
                "sak" -> sak = v
            }
        }
        return NfcVaultCard(name, devType, uid, atqa, sak, ndef)
    }

    fun parseFlipperSub(name: String, content: String): SubGhzSummary {
        var fileType = "SubGhz File"
        var freq = 0L
        var preset = "—"
        var protocol = "—"
        var bits = 0
        var keyHex = ""
        var teUs = 0
        var rawSamples = 0
        var rawMin = Int.MAX_VALUE
        var rawMax = 0
        var rawTotalUs = 0L
        var rawPos = 0
        var rawNeg = 0
        for (raw in content.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).trim().lowercase(Locale.US)
            val v = line.substring(idx + 1).trim()
            when (k) {
                "filetype" -> fileType = v
                "frequency" -> freq = v.toLongOrNull() ?: 0L
                "preset" -> preset = v.removePrefix("FuriHalSubGhzPreset")
                "protocol" -> protocol = v
                "bit" -> bits = v.toIntOrNull() ?: 0
                "key" -> keyHex = v
                "te" -> teUs = v.toIntOrNull() ?: 0
                "raw_data" -> {
                    for (tok in v.split(Regex("\\s+"))) {
                        val pulse = tok.toIntOrNull() ?: continue
                        val absUs = kotlin.math.abs(pulse)
                        rawSamples++
                        if (pulse >= 0) rawPos++ else rawNeg++
                        if (absUs > 0 && absUs < rawMin) rawMin = absUs
                        if (absUs > rawMax) rawMax = absUs
                        rawTotalUs += absUs
                    }
                }
            }
        }
        return SubGhzSummary(
            name = name,
            fileType = fileType,
            frequencyHz = freq,
            preset = preset,
            protocol = protocol,
            bits = bits,
            keyHex = keyHex,
            rawSampleCount = rawSamples,
            teUs = teUs,
            rawMinPulseUs = if (rawMin == Int.MAX_VALUE) 0 else rawMin,
            rawMaxPulseUs = rawMax,
            rawTotalDurationMs = rawTotalUs / 1000.0,
            rawPositiveCount = rawPos,
            rawNegativeCount = rawNeg,
        )
    }

    fun loadAllSavedIrSignals(context: Context): List<IrSignal> {
        val signals = mutableListOf<IrSignal>()
        for (item in list(context, VaultCategory.IR)) {
            val body = read(context, VaultCategory.IR, item.name)
            if (body.isNotBlank()) {
                signals += IrEngine.parseFlipperIr(body, item.name.removeSuffix(".ir"))
            }
        }
        return signals
    }
}
