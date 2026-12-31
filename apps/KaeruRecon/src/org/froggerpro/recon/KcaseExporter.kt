// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Thin KaeruRecon adapter delegating `.kcase` (KCASE1\0\0) packing/unpacking/verification
// to the canonical shared `org.froggerpro.common.KaeruCaseBundle`.
package org.froggerpro.recon

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import org.froggerpro.common.KaeruCaseBundle

object KcaseExporter {
    val MAGIC: ByteArray get() = KaeruCaseBundle.MAGIC
    const val SALT_LEN = KaeruCaseBundle.SALT_LEN
    const val NONCE_LEN = KaeruCaseBundle.NONCE_LEN
    const val HEADER_LEN = KaeruCaseBundle.HEADER_LEN
    const val DEFAULT_ITERATIONS = KaeruCaseBundle.DEFAULT_ITERATIONS
    const val MAX_ENTRIES = KaeruCaseBundle.MAX_ENTRIES
    const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    const val MAX_TOTAL_BYTES = KaeruCaseBundle.MAX_TOTAL_BYTES
    const val MANIFEST_ENTRY = KaeruCaseBundle.MANIFEST_ENTRY
    const val ANOMALIES_PATH = "recon/anomalies.json"
    const val KIND_RECON_BASELINE = "recon_baseline"
    val ALLOWED_KINDS: Set<String> get() = KaeruCaseBundle.ALLOWED_KINDS
    private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
    private val rng = SecureRandom()

    data class CaseItemMeta(
        val kind: String,
        val path: String,
        val sha256: String,
        val lat: Double? = null,
        val lon: Double? = null,
    ) {
        init {
            require(kind in ALLOWED_KINDS) { "Unsupported case item kind: $kind" }
            require(isSafeRelativePath(path)) { "Unsafe case item path: $path" }
            require(SHA256_RE.matches(sha256)) { "Invalid item sha256: $sha256" }
        }
    }

    data class CaseManifest(
        val caseId: String,
        val createdAt: String,
        val origin: String,
        val items: List<CaseItemMeta>,
    )

    data class CaseBundleInput(
        val kind: String,
        val path: String,
        val content: ByteArray,
        val lat: Double? = null,
        val lon: Double? = null,
    )

    data class UnpackedCaseBundle(
        val manifest: CaseManifest,
        val files: Map<String, ByteArray>,
    )

    fun isSafeRelativePath(path: String): Boolean = KaeruCaseBundle.isSafeRelativePath(path)
    fun sha256Hex(data: ByteArray): String = KaeruCaseBundle.sha256Hex(data)
    fun utcIsoNow(): String = KaeruCaseBundle.utcIsoNow()

    /** Convenience packer for a KaeruRecon Tactical Anomaly Watch report. */
    fun packAnomalyReport(
        report: SiteBaseline.AnomalyReport,
        passphrase: CharArray,
        caseId: String = "recon-${report.site.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "site" }}-${System.currentTimeMillis() / 1000}",
        createdAt: String = report.generatedAtUtc.ifBlank { utcIsoNow() },
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        val jsonBytes = SiteBaseline.anomalyReportToJson(report).toByteArray(StandardCharsets.UTF_8)
        return try {
            pack(
                caseId = caseId,
                createdAt = createdAt,
                origin = "android-kaerurecon",
                inputs = listOf(CaseBundleInput(KIND_RECON_BASELINE, ANOMALIES_PATH, jsonBytes)),
                passphrase = passphrase,
                iterations = iterations,
            )
        } finally {
            jsonBytes.fill(0)
        }
    }

    fun pack(
        caseId: String,
        createdAt: String,
        origin: String,
        inputs: List<CaseBundleInput>,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray = ByteArray(SALT_LEN).also { rng.nextBytes(it) },
        nonce: ByteArray = ByteArray(NONCE_LEN).also { rng.nextBytes(it) },
    ): ByteArray = KaeruCaseBundle.pack(
        caseId = caseId,
        createdAt = createdAt,
        origin = origin,
        inputs = inputs.map { KaeruCaseBundle.CaseBundleInput(it.kind, it.path, it.content, it.lat, it.lon) },
        passphrase = passphrase,
        iterations = iterations,
        salt = salt,
        nonce = nonce,
    )

    fun unpackAndVerify(
        blob: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): UnpackedCaseBundle {
        val u = KaeruCaseBundle.unpackAndVerify(blob, passphrase, iterations)
        return UnpackedCaseBundle(u.manifest.toLocal(), u.files)
    }

    internal fun encodeManifest(m: CaseManifest): String = KaeruCaseBundle.encodeManifest(
        KaeruCaseBundle.CaseManifest(
            caseId = m.caseId,
            createdAt = m.createdAt,
            origin = m.origin,
            items = m.items.map { KaeruCaseBundle.CaseItemMeta(it.kind, it.path, it.sha256, it.lat, it.lon) },
        ),
    )

    internal fun decodeManifest(json: String): CaseManifest = KaeruCaseBundle.decodeManifest(json).toLocal()

    private fun KaeruCaseBundle.CaseManifest.toLocal(): CaseManifest = CaseManifest(
        caseId = caseId,
        createdAt = createdAt,
        origin = origin,
        items = items.map { CaseItemMeta(it.kind, it.path, it.sha256, it.lat, it.lon) },
    )
}
