// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Thin KaeruOSINT adapter delegating `.kcase` (KCASE1\0\0) packing/unpacking/verification
// to the canonical shared `org.froggerpro.common.KaeruCaseBundle`.
package org.froggerpro.osint

import java.security.SecureRandom
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import org.froggerpro.common.KaeruCaseBundle

data class CaseItemMeta(
    val kind: String,
    val path: String,
    val sha256: String,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    init {
        require(kind in FieldCaseBundle.ALLOWED_KINDS) { "Unsupported case item kind: $kind" }
        require(FieldCaseBundle.isSafeRelativePath(path)) { "Unsafe case item path: $path" }
        require(FieldCaseBundle.SHA256_RE.matches(sha256)) { "Invalid item sha256: $sha256" }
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

data class MbTilesRef(
    val name: String,
    val zoom: Int,
    val lat: Double,
    val lon: Double,
    val tileX: Int,
    val tileY: Int,
) {
    companion object {
        /** Convert WGS84 coordinates into Web Mercator slippy tile coordinates for offline MBTiles lookup. */
        fun fromLatLon(name: String, lat: Double, lon: Double, zoom: Int): MbTilesRef {
            require(zoom in 0..22) { "Zoom out of range: $zoom" }
            require(lat in -85.05112878..85.05112878) { "Latitude out of Web Mercator bounds: $lat" }
            require(lon in -180.0..180.0) { "Longitude out of range: $lon" }
            val n = 1 shl zoom
            val latRad = lat * PI / 180.0
            val x = floor(((lon + 180.0) / 360.0) * n).toInt().coerceIn(0, n - 1)
            val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
            return MbTilesRef(name, zoom, lat, lon, x, y)
        }
    }
}

object FieldCaseBundle {
    val MAGIC: ByteArray get() = KaeruCaseBundle.MAGIC
    const val SALT_LEN = KaeruCaseBundle.SALT_LEN
    const val NONCE_LEN = KaeruCaseBundle.NONCE_LEN
    const val HEADER_LEN = KaeruCaseBundle.HEADER_LEN
    const val DEFAULT_ITERATIONS = KaeruCaseBundle.DEFAULT_ITERATIONS
    const val MAX_ENTRIES = KaeruCaseBundle.MAX_ENTRIES
    const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    const val MAX_TOTAL_BYTES = KaeruCaseBundle.MAX_TOTAL_BYTES
    const val MANIFEST_ENTRY = KaeruCaseBundle.MANIFEST_ENTRY
    val ALLOWED_KINDS: Set<String> get() = KaeruCaseBundle.ALLOWED_KINDS
    internal val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
    private val rng = SecureRandom()

    fun isSafeRelativePath(path: String): Boolean = KaeruCaseBundle.isSafeRelativePath(path)
    fun sha256Hex(data: ByteArray): String = KaeruCaseBundle.sha256Hex(data)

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
        return UnpackedCaseBundle(
            manifest = u.manifest.toLocal(),
            files = u.files,
        )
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
