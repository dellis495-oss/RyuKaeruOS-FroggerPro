// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun buildSyntheticGguf(): ByteArray {
    val out = ByteArrayOutputStream()
    fun putInt(v: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
    fun putLong(v: Long) { out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()) }
    fun putStr(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        putLong(b.size.toLong())
        out.write(b)
    }

    out.write("GGUF".toByteArray(Charsets.US_ASCII))
    putInt(3) // version 3
    putLong(290L) // tensor count
    putLong(5L) // kv count

    // 1. general.architecture = "qwen2"
    putStr("general.architecture"); putInt(8); putStr("qwen2")
    // 2. general.name = "Qwen2.5-0.5B-Instruct"
    putStr("general.name"); putInt(8); putStr("Qwen2.5-0.5B-Instruct")
    // 3. general.file_type = 15 (Q4_K_M)
    putStr("general.file_type"); putInt(4); putInt(15)
    // 4. qwen2.context_length = 32768
    putStr("qwen2.context_length"); putInt(4); putInt(32768)
    // 5. qwen2.block_count = 24
    putStr("qwen2.block_count"); putInt(4); putInt(24)
    return out.toByteArray()
}

fun main() {
    val valid = buildSyntheticGguf()
    val meta = GgufInspector.inspect(valid, 491_000_000L)
    check(meta != null)
    check(meta.version == 3)
    check(meta.tensorCount == 290L)
    check(meta.architecture == "qwen2")
    check(meta.modelName == "Qwen2.5-0.5B-Instruct")
    check(meta.quantization == "Q4_K_M")
    check(meta.contextLength == 32768L)
    check(meta.blockCount == 24L)
    check(meta.summaryLine().contains("QWEN2") && meta.summaryLine().contains("Q4_K_M") && meta.summaryLine().contains("ctx 32768"))

    // Reject bad magic / truncated buffers cleanly
    check(GgufInspector.inspect("NOT_GGUF_DATA_1234567890123456".toByteArray()) == null)
    check(GgufInspector.inspect(ByteArray(8)) == null)
}
