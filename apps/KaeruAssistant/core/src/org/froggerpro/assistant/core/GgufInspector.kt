// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Bounded, zero-dependency GGUF v2/v3 binary header metadata inspector for Kaeru Assistant.
package org.froggerpro.assistant.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

data class GgufMetadata(
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val fileSizeBytes: Long,
    val architecture: String?,
    val modelName: String?,
    val quantization: String?,
    val contextLength: Long?,
    val blockCount: Long?,
    val embeddingLength: Long?,
) {
    fun summaryLine(): String {
        val parts = mutableListOf<String>()
        architecture?.let { parts += it.uppercase(Locale.US) }
        quantization?.let { parts += it }
        contextLength?.let { parts += "ctx $it" }
        blockCount?.let { parts += "$it layers" }
        parts += "GGUF v$version · $tensorCount tensors"
        if (fileSizeBytes > 0L) {
            val mb = fileSizeBytes / (1024.0 * 1024.0)
            parts += if (mb >= 1024.0) String.format(Locale.US, "%.2f GiB", mb / 1024.0)
            else String.format(Locale.US, "%.0f MiB", mb)
        }
        return parts.joinToString(" · ")
    }
}

object GgufInspector {
    private const val MAX_HEADER_BYTES = 256 * 1024
    private const val MAX_KV_SCAN = 128
    private const val MAX_STRING_LEN = 16384

    // GGUF value type IDs (spec v2/v3)
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun inspectFile(file: File): GgufMetadata? {
        if (!file.canRead() || file.length() < 24L) return null
        return runCatching {
            val len = minOf(file.length(), MAX_HEADER_BYTES.toLong()).toInt()
            val buf = ByteArray(len)
            val read = file.inputStream().use { input ->
                var off = 0
                while (off < len) {
                    val n = input.read(buf, off, len - off)
                    if (n <= 0) break
                    off += n
                }
                off
            }
            if (read < 24) null else inspect(if (read == len) buf else buf.copyOf(read), file.length())
        }.getOrNull()
    }

    fun inspect(bytes: ByteArray, fileSizeBytes: Long = bytes.size.toLong()): GgufMetadata? {
        if (bytes.size < 24) return null
        if (bytes[0] != 'G'.code.toByte() || bytes[1] != 'G'.code.toByte() ||
            bytes[2] != 'U'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        val version = bb.int
        if (version !in 2..3) return null
        val tensorCount = bb.long
        val kvCount = bb.long
        if (tensorCount < 0L || kvCount < 0L) return null

        var arch: String? = null
        var name: String? = null
        var fileType: Int? = null
        var ctxLen: Long? = null
        var blocks: Long? = null
        var embLen: Long? = null

        fun readStr(): String? {
            if (bb.remaining() < 8) return null
            val n = bb.long
            if (n < 0L || n > MAX_STRING_LEN || n > bb.remaining()) return null
            val arr = ByteArray(n.toInt())
            bb.get(arr)
            return String(arr, Charsets.UTF_8)
        }

        fun skipValue(type: Int): Boolean {
            return when (type) {
                TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> if (bb.remaining() >= 1) { bb.position(bb.position() + 1); true } else false
                TYPE_UINT16, TYPE_INT16 -> if (bb.remaining() >= 2) { bb.position(bb.position() + 2); true } else false
                TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> if (bb.remaining() >= 4) { bb.position(bb.position() + 4); true } else false
                TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> if (bb.remaining() >= 8) { bb.position(bb.position() + 8); true } else false
                TYPE_STRING -> {
                    if (bb.remaining() < 8) return false
                    val n = bb.long
                    if (n < 0L || n > bb.remaining()) return false
                    bb.position(bb.position() + n.toInt())
                    true
                }
                TYPE_ARRAY -> {
                    if (bb.remaining() < 12) return false
                    val elemType = bb.int
                    val count = bb.long
                    if (count < 0L || count > 262144L) return false
                    val fixed = fixedWidth(elemType)
                    if (fixed != null) {
                        val total = count * fixed
                        if (total > bb.remaining()) return false
                        bb.position(bb.position() + total.toInt())
                        true
                    } else {
                        for (i in 0 until count.toInt()) {
                            if (!skipValue(elemType)) return false
                        }
                        true
                    }
                }
                else -> false
            }
        }

        val limit = minOf(kvCount, MAX_KV_SCAN.toLong()).toInt()
        for (i in 0 until limit) {
            val key = readStr() ?: break
            if (bb.remaining() < 4) break
            val vtype = bb.int
            when {
                key == "general.architecture" && vtype == TYPE_STRING -> arch = readStr() ?: break
                key == "general.name" && vtype == TYPE_STRING -> name = readStr() ?: break
                key == "general.file_type" && (vtype == TYPE_UINT32 || vtype == TYPE_INT32) -> {
                    if (bb.remaining() < 4) break
                    fileType = bb.int
                }
                key.endsWith(".context_length") && (vtype == TYPE_UINT32 || vtype == TYPE_INT32 || vtype == TYPE_UINT64) -> {
                    ctxLen = readUnsignedIntOrLong(bb, vtype) ?: break
                }
                key.endsWith(".block_count") && (vtype == TYPE_UINT32 || vtype == TYPE_INT32 || vtype == TYPE_UINT64) -> {
                    blocks = readUnsignedIntOrLong(bb, vtype) ?: break
                }
                key.endsWith(".embedding_length") && (vtype == TYPE_UINT32 || vtype == TYPE_INT32 || vtype == TYPE_UINT64) -> {
                    embLen = readUnsignedIntOrLong(bb, vtype) ?: break
                }
                else -> if (!skipValue(vtype)) break
            }
        }

        return GgufMetadata(
            version = version,
            tensorCount = tensorCount,
            kvCount = kvCount,
            fileSizeBytes = fileSizeBytes,
            architecture = arch,
            modelName = name,
            quantization = fileType?.let(::fileTypeLabel),
            contextLength = ctxLen,
            blockCount = blocks,
            embeddingLength = embLen,
        )
    }

    private fun fixedWidth(type: Int): Int? = when (type) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
        TYPE_UINT16, TYPE_INT16 -> 2
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
        else -> null
    }

    private fun readUnsignedIntOrLong(bb: ByteBuffer, vtype: Int): Long? = when (vtype) {
        TYPE_UINT32 -> if (bb.remaining() >= 4) bb.int.toLong() and 0xFFFFFFFFL else null
        TYPE_INT32 -> if (bb.remaining() >= 4) bb.int.toLong() else null
        TYPE_UINT64 -> if (bb.remaining() >= 8) bb.long else null
        else -> null
    }

    fun fileTypeLabel(ft: Int): String = when (ft) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        else -> "FT#$ft"
    }
}
