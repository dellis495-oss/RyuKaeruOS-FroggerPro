// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Pure-Kotlin GGUF v2/v3 header metadata inspector.
 * Reads at most 128 KiB from the beginning of a model file without loading weights.
 */
object GgufInspector {
    const val DEFAULT_HEADER_BYTES = 131_072
    private const val MAX_KV_SCAN = 1024
    private const val MAX_KEY_BYTES = 512
    private const val MAX_VALUE_STRING_BYTES = 1024

    // GGUF value type tags (gguf_type)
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

    sealed class Result {
        data class Valid(
            val version: Int,
            val tensorCount: Long,
            val kvCount: Long,
            val architecture: String?,
            val name: String?,
            val fileType: Int?,
            val fileTypeLabel: String?,
            val quantizationVersion: Int?,
            val contextLength: Long?,
            val blockCount: Long? = null,
            val fileSizeBytes: Long? = null,
            val truncated: Boolean = false,
        ) : Result() {
            fun summaryLine(): String = buildList {
                add("GGUF v$version")
                architecture?.takeIf { it.isNotBlank() }?.let { add(it) }
                fileTypeLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                contextLength?.takeIf { it > 0L }?.let { add("ctx $it") }
                if (tensorCount > 0L) add("$tensorCount tensors")
            }.joinToString(" · ")

            fun detailLines(): List<String> = buildList {
                name?.takeIf { it.isNotBlank() }?.let { add("Name: $it") }
                val arch = architecture ?: "unknown"
                val quant = buildString {
                    append(fileTypeLabel ?: "unknown")
                    if (quantizationVersion != null) append(" (qver $quantizationVersion)")
                }
                add("Format: GGUF v$version · Arch: $arch · Quant: $quant")
                val ctx = contextLength?.toString() ?: "unknown"
                val layers = blockCount?.let { " · Layers: $it" }.orEmpty()
                add("Context: $ctx$layers · Tensors: $tensorCount · Metadata keys: $kvCount")
                fileSizeBytes?.takeIf { it > 0L }?.let { bytes ->
                    val mb = bytes / (1024.0 * 1024.0)
                    val sizeText = if (mb >= 1024.0) {
                        String.format(Locale.US, "%.2f GiB", mb / 1024.0)
                    } else {
                        String.format(Locale.US, "%.1f MiB", mb)
                    }
                    add("Size on disk: $sizeText${if (truncated) " (header scan capped at 128 KiB)" else ""}")
                }
            }
        }

        data class Invalid(val reason: String) : Result()
    }

    fun fileTypeName(code: Int): String = when (code) {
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
        21 -> "Q2_K_S"
        22 -> "IQ3_XS"
        23 -> "IQ3_XXS"
        24 -> "IQ1_S"
        25 -> "IQ4_NL"
        26 -> "IQ3_S"
        27 -> "IQ3_M"
        28 -> "IQ2_S"
        29 -> "IQ2_M"
        30 -> "IQ4_XS"
        31 -> "IQ1_M"
        32 -> "BF16"
        else -> "type $code"
    }

    fun inspectFile(file: File, maxHeaderBytes: Int = DEFAULT_HEADER_BYTES): Result {
        if (!file.exists() || !file.isFile || !file.canRead()) {
            return Result.Invalid("Model file not found or unreadable.")
        }
        val size = file.length()
        if (size < 24L) return Result.Invalid("File too small to contain a GGUF header.")
        val toRead = minOf(size, maxHeaderBytes.coerceAtLeast(24).toLong()).toInt()
        val buf = ByteArray(toRead)
        val read = runCatching {
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < toRead) {
                    val n = input.read(buf, offset, toRead - offset)
                    if (n <= 0) break
                    offset += n
                }
                offset
            }
        }.getOrElse { return Result.Invalid("Could not read model header.") }
        val slice = if (read == buf.size) buf else buf.copyOf(read)
        return inspectBytes(slice, totalFileSizeBytes = size)
    }

    fun inspectBytes(bytes: ByteArray, totalFileSizeBytes: Long? = bytes.size.toLong()): Result {
        if (bytes.size < 24) return Result.Invalid("Buffer too short for GGUF header.")
        if (bytes[0] != 'G'.code.toByte() ||
            bytes[1] != 'G'.code.toByte() ||
            bytes[2] != 'U'.code.toByte() ||
            bytes[3] != 'F'.code.toByte()
        ) {
            return Result.Invalid("Invalid GGUF magic bytes.")
        }

        val reader = Cursor(bytes, 4)
        val versionLong = reader.readU32() ?: return Result.Invalid("Truncated GGUF version.")
        if (versionLong != 2L && versionLong != 3L) {
            return Result.Invalid("Unsupported GGUF version: $versionLong.")
        }
        val tensorCount = reader.readU64() ?: return Result.Invalid("Truncated tensor count.")
        val kvCount = reader.readU64() ?: return Result.Invalid("Truncated metadata KV count.")
        if (tensorCount < 0L || kvCount < 0L) {
            return Result.Invalid("Corrupt negative GGUF header count.")
        }

        var architecture: String? = null
        var name: String? = null
        var fileType: Int? = null
        var quantVersion: Int? = null
        var contextLength: Long? = null
        var blockCount: Long? = null
        val pendingContext = LinkedHashMap<String, Long>()
        val pendingBlocks = LinkedHashMap<String, Long>()
        var truncated = false

        val limit = minOf(kvCount, MAX_KV_SCAN.toLong()).toInt()
        for (i in 0 until limit) {
            if (reader.remaining() == 0) {
                truncated = true
                break
            }
            val key = reader.readString(MAX_KEY_BYTES)
            if (key == null) {
                truncated = true
                break
            }
            val vType = reader.readU32()?.toInt()
            if (vType == null) {
                truncated = true
                break
            }
            val wantString = key == "general.architecture" || key == "general.name"
            val wantInt = key == "general.file_type" ||
                key == "general.quantization_version" ||
                key.endsWith(".context_length") ||
                key.endsWith(".block_count")

            when {
                wantString && vType == TYPE_STRING -> {
                    val v = reader.readString(MAX_VALUE_STRING_BYTES)
                    if (v == null) {
                        truncated = true
                        break
                    }
                    when (key) {
                        "general.architecture" -> architecture = v
                        "general.name" -> name = v
                    }
                }
                wantInt && isIntegerType(vType) -> {
                    val v = reader.readIntLike(vType)
                    if (v == null) {
                        truncated = true
                        break
                    }
                    when {
                        key == "general.file_type" -> fileType = v.toInt()
                        key == "general.quantization_version" -> quantVersion = v.toInt()
                        key.endsWith(".context_length") -> pendingContext[key] = v
                        key.endsWith(".block_count") -> pendingBlocks[key] = v
                    }
                }
                else -> {
                    if (!skipValue(reader, vType, depth = 0)) {
                        truncated = true
                        break
                    }
                }
            }
        }
        if (kvCount > MAX_KV_SCAN.toLong()) truncated = true

        contextLength = architecture?.let { pendingContext["$it.context_length"] }
            ?: pendingContext.values.firstOrNull()
        blockCount = architecture?.let { pendingBlocks["$it.block_count"] }
            ?: pendingBlocks.values.firstOrNull()

        return Result.Valid(
            version = versionLong.toInt(),
            tensorCount = tensorCount,
            kvCount = kvCount,
            architecture = architecture,
            name = name,
            fileType = fileType,
            fileTypeLabel = fileType?.let { fileTypeName(it) },
            quantizationVersion = quantVersion,
            contextLength = contextLength,
            blockCount = blockCount,
            fileSizeBytes = totalFileSizeBytes,
            truncated = truncated,
        )
    }

    private fun isIntegerType(type: Int): Boolean =
        type == TYPE_UINT8 || type == TYPE_INT8 ||
            type == TYPE_UINT16 || type == TYPE_INT16 ||
            type == TYPE_UINT32 || type == TYPE_INT32 ||
            type == TYPE_UINT64 || type == TYPE_INT64

    private fun scalarSize(type: Int): Int = when (type) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
        TYPE_UINT16, TYPE_INT16 -> 2
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
        else -> -1
    }

    private fun skipValue(reader: Cursor, type: Int, depth: Int): Boolean {
        if (depth > 4) return false
        val fixed = scalarSize(type)
        if (fixed > 0) return reader.skip(fixed.toLong())
        return when (type) {
            TYPE_STRING -> reader.skipString()
            TYPE_ARRAY -> {
                val elemType = reader.readU32()?.toInt() ?: return false
                val count = reader.readU64() ?: return false
                if (count < 0L) return false
                val elemSize = scalarSize(elemType)
                if (elemSize > 0) {
                    if (count > reader.remaining().toLong() / elemSize.toLong()) return false
                    reader.skip(count * elemSize.toLong())
                } else if (elemType == TYPE_STRING) {
                    if (count > reader.remaining().toLong() / 8L) return false
                    var i = 0L
                    while (i < count) {
                        if (!reader.skipString()) return false
                        i++
                    }
                    true
                } else if (elemType == TYPE_ARRAY) {
                    if (count > 256L) return false
                    var i = 0L
                    while (i < count) {
                        if (!skipValue(reader, TYPE_ARRAY, depth + 1)) return false
                        i++
                    }
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    private class Cursor(private val buf: ByteArray, var pos: Int = 0) {
        fun remaining(): Int = buf.size - pos

        fun skip(bytes: Long): Boolean {
            if (bytes < 0L || bytes > remaining().toLong()) return false
            pos += bytes.toInt()
            return true
        }

        fun readU8(): Int? {
            if (remaining() < 1) return null
            return buf[pos++].toInt() and 0xFF
        }

        fun readU16(): Int? {
            if (remaining() < 2) return null
            val b0 = buf[pos++].toInt() and 0xFF
            val b1 = buf[pos++].toInt() and 0xFF
            return b0 or (b1 shl 8)
        }

        fun readU32(): Long? {
            if (remaining() < 4) return null
            val b0 = (buf[pos++].toLong() and 0xFFL)
            val b1 = (buf[pos++].toLong() and 0xFFL) shl 8
            val b2 = (buf[pos++].toLong() and 0xFFL) shl 16
            val b3 = (buf[pos++].toLong() and 0xFFL) shl 24
            return b0 or b1 or b2 or b3
        }

        fun readU64(): Long? {
            if (remaining() < 8) return null
            var v = 0L
            for (shift in 0 until 64 step 8) {
                v = v or ((buf[pos++].toLong() and 0xFFL) shl shift)
            }
            return v
        }

        fun readIntLike(type: Int): Long? = when (type) {
            TYPE_UINT8 -> readU8()?.toLong()
            TYPE_INT8 -> readU8()?.toByte()?.toLong()
            TYPE_UINT16 -> readU16()?.toLong()
            TYPE_INT16 -> readU16()?.toShort()?.toLong()
            TYPE_UINT32 -> readU32()
            TYPE_INT32 -> readU32()?.toInt()?.toLong()
            TYPE_UINT64, TYPE_INT64 -> readU64()
            else -> null
        }

        fun skipString(): Boolean {
            val len = readU64() ?: return false
            return skip(len)
        }

        fun readString(maxLen: Int): String? {
            val len = readU64() ?: return null
            if (len < 0L || len > remaining().toLong() || len > maxLen.toLong()) return null
            val n = len.toInt()
            val out = String(buf, pos, n, Charsets.UTF_8)
            pos += n
            return out
        }
    }
}
