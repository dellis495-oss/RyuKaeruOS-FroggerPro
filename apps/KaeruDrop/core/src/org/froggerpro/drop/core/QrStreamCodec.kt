// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Thin wrapper delegating KQR1/KQE0/KQE1/KQA1 + resumable session codec to KaeruCommon.KaeruQrStream.
package org.froggerpro.drop.core

import org.froggerpro.common.KaeruQrStream
import org.froggerpro.common.KaeruQrStreamException

class QrStreamException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class QrStreamFrame(
    val transferId: String,
    val index: Int,
    val total: Int,
    val crc32Hex: String,
    val sha256Prefix: String,
    val data: ByteArray,
    val raw: String,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is QrStreamFrame && raw == other.raw && data.contentEquals(other.data))

    override fun hashCode(): Int = raw.hashCode()
}

data class QrStreamPayload(
    val transferId: String,
    val filename: String,
    val data: ByteArray,
    val payloadSha256: String,
    val envelopeSha256: String,
    val encrypted: Boolean,
    val totalChunks: Int,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is QrStreamPayload &&
            transferId == other.transferId &&
            filename == other.filename &&
            payloadSha256 == other.payloadSha256 &&
            envelopeSha256 == other.envelopeSha256 &&
            encrypted == other.encrypted &&
            totalChunks == other.totalChunks &&
            data.contentEquals(other.data))

    override fun hashCode(): Int = payloadSha256.hashCode()
}

enum class FrameAddStatus { ACCEPTED, DUPLICATE }

data class AddFrameResult(
    val status: FrameAddStatus,
    val received: Int,
    val total: Int,
    val complete: Boolean,
    val transferId: String,
)

object QrStreamCodec {
    const val PROTOCOL_MAGIC = KaeruQrStream.PROTOCOL_MAGIC
    const val MAX_ARCHIVE_FILES = KaeruQrStream.MAX_ARCHIVE_FILES
    const val MAX_PAYLOAD_BYTES = KaeruQrStream.MAX_PAYLOAD_BYTES
    const val MAX_NAME_BYTES = KaeruQrStream.MAX_NAME_BYTES
    const val MAX_CHUNKS = KaeruQrStream.MAX_CHUNKS
    const val MIN_CHUNK_BYTES = KaeruQrStream.MIN_CHUNK_BYTES
    const val MAX_CHUNK_BYTES = KaeruQrStream.MAX_CHUNK_BYTES
    const val DEFAULT_CHUNK_BYTES = KaeruQrStream.DEFAULT_CHUNK_BYTES
    const val DEFAULT_KDF_ITERATIONS = KaeruQrStream.DEFAULT_KDF_ITERATIONS
    const val MIN_KDF_ITERATIONS = KaeruQrStream.MIN_KDF_ITERATIONS
    const val MAX_KDF_ITERATIONS = KaeruQrStream.MAX_KDF_ITERATIONS
    const val SALT_BYTES = KaeruQrStream.SALT_BYTES
    const val NONCE_BYTES = KaeruQrStream.NONCE_BYTES
    const val MAX_ENVELOPE_BYTES = KaeruQrStream.MAX_ENVELOPE_BYTES
    const val MAX_SESSION_BYTES = KaeruQrStream.MAX_SESSION_BYTES

    data class ArchiveEntry(val name: String, val data: ByteArray, val sha256: String) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is ArchiveEntry && name == other.name && sha256 == other.sha256 && data.contentEquals(other.data))

        override fun hashCode(): Int = 31 * name.hashCode() + sha256.hashCode()
    }

    private inline fun <T> mapErr(block: () -> T): T =
        try { block() } catch (e: KaeruQrStreamException) { throw QrStreamException(e.message.orEmpty(), e) }

    private fun KaeruQrStream.Frame.toLocal() = QrStreamFrame(transferId, index, total, crc32Hex, sha256Prefix, data, raw)
    private fun KaeruQrStream.Payload.toLocal() = QrStreamPayload(transferId, filename, data, payloadSha256, envelopeSha256, encrypted, totalChunks)
    private fun KaeruQrStream.ArchiveEntry.toLocal() = ArchiveEntry(name, data, sha256)
    private fun KaeruQrStream.AddFrameResult.toLocal() = AddFrameResult(
        if (status == KaeruQrStream.FrameAddStatus.ACCEPTED) FrameAddStatus.ACCEPTED else FrameAddStatus.DUPLICATE,
        received, total, complete, transferId,
    )

    fun isQrStreamFrame(raw: String): Boolean = KaeruQrStream.isQrStreamFrame(raw)
    fun b64UrlEncode(data: ByteArray): String = KaeruQrStream.b64UrlEncode(data)
    fun b64UrlDecodeStrict(text: String): ByteArray = mapErr { KaeruQrStream.b64UrlDecodeStrict(text) }
    fun crc32Hex(data: ByteArray): String = KaeruQrStream.crc32Hex(data)
    fun sha256Bytes(data: ByteArray): ByteArray = KaeruQrStream.sha256Bytes(data)
    fun sha256Hex(data: ByteArray): String = KaeruQrStream.sha256Hex(data)
    fun validateFilename(name: String): String = mapErr { KaeruQrStream.validateFilename(name) }
    fun sanitizeFilename(name: String): String = mapErr { KaeruQrStream.sanitizeFilename(name) }

    fun buildEnvelope(
        data: ByteArray,
        filename: String = "payload.bin",
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): ByteArray = mapErr { KaeruQrStream.buildEnvelope(data, filename, passphrase, salt, nonce, iterations) }

    fun encodeStream(
        data: ByteArray,
        filename: String = "payload.bin",
        chunkBytes: Int = DEFAULT_CHUNK_BYTES,
        transferId: String? = null,
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): List<String> = mapErr {
        KaeruQrStream.encodeStream(data, filename, chunkBytes, transferId, passphrase, salt, nonce, iterations)
    }

    fun parseFrame(raw: String): QrStreamFrame = mapErr { KaeruQrStream.parseFrame(raw).toLocal() }
    fun decodeStream(frames: List<String>, passphrase: String? = null): QrStreamPayload = mapErr {
        KaeruQrStream.decodeStream(frames, passphrase).toLocal()
    }

    class StreamReassembler internal constructor(
        private val inner: KaeruQrStream.StreamReassembler = KaeruQrStream.StreamReassembler(),
    ) {
        constructor() : this(KaeruQrStream.StreamReassembler())

        val transferId: String? get() = inner.transferId
        val total: Int? get() = inner.total
        val sha256Prefix: String? get() = inner.sha256Prefix
        val receivedCount: Int get() = inner.receivedCount
        val isComplete: Boolean get() = inner.isComplete
        val missingIndices: List<Int> get() = inner.missingIndices

        fun reset() = inner.reset()
        fun snapshot(): StreamReassembler = StreamReassembler(inner.snapshot())
        fun addFrame(raw: String): AddFrameResult = mapErr { inner.addFrame(raw).toLocal() }
        fun addFrame(frame: QrStreamFrame): AddFrameResult = mapErr {
            inner.addFrame(KaeruQrStream.Frame(frame.transferId, frame.index, frame.total, frame.crc32Hex, frame.sha256Prefix, frame.data, frame.raw)).toLocal()
        }
        fun assemble(passphrase: String? = null): QrStreamPayload = mapErr { inner.assemble(passphrase).toLocal() }
        fun toSessionJson(): String = mapErr { inner.toSessionJson() }
    }

    fun saveSessionJson(reassembler: StreamReassembler): String = mapErr { reassembler.toSessionJson() }
    fun loadSessionJson(jsonText: String): StreamReassembler = mapErr {
        StreamReassembler(KaeruQrStream.loadSessionJson(jsonText))
    }

    fun isArchivePayload(data: ByteArray): Boolean = KaeruQrStream.isArchivePayload(data)
    fun packArchive(files: List<Pair<String, ByteArray>>): ByteArray = mapErr { KaeruQrStream.packArchive(files) }
    fun unpackArchive(blob: ByteArray): List<ArchiveEntry> = mapErr {
        KaeruQrStream.unpackArchive(blob).map { it.toLocal() }
    }

    fun encodeArchiveStream(
        files: List<Pair<String, ByteArray>>,
        archiveName: String = "bundle.kqa1",
        chunkBytes: Int = DEFAULT_CHUNK_BYTES,
        transferId: String? = null,
        passphrase: String? = null,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
    ): List<String> = mapErr {
        KaeruQrStream.encodeArchiveStream(files, archiveName, chunkBytes, transferId, passphrase, salt, nonce, iterations)
    }

    fun decodeArchiveStream(frames: List<String>, passphrase: String? = null): List<ArchiveEntry> = mapErr {
        KaeruQrStream.decodeArchiveStream(frames, passphrase).map { it.toLocal() }
    }
}
