// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Reads the class names an APK's code defines or references (classes*.dex type table) so tracker
// SDKs are found even when they declare no manifest component, the way Exodus Privacy does.
// Read-only and offline: other apps' APKs under /data/app are world-readable.
package org.froggerpro.privacyaudit

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

object DexScanner {
    /** Skip absurdly large dex entries rather than risk running out of memory. */
    private const val MAX_DEX_BYTES = 96 * 1024 * 1024
    private const val MAX_DESCRIPTOR_CHARS = 4096

    /**
     * Returns the tracker names (values of [signatures]) whose package prefix matches a class
     * in any classes*.dex of the APKs at [apkPaths].
     */
    fun findTrackers(apkPaths: List<String>, signatures: List<Pair<String, String>>): Set<String> {
        // Dex descriptors use slashes: "Lcom/appsflyer/AppsFlyerLib;".
        val prefixes = signatures.map { (sig, name) -> "L" + sig.trimEnd('.').replace('.', '/') to name }
        val found = linkedSetOf<String>()
        for (path in apkPaths) {
            if (!File(path).canRead()) continue
            runCatching {
                ZipFile(path).use { zip ->
                    val dexes = zip.entries().asSequence()
                        .filter { !it.isDirectory && it.name.matches(Regex("classes\\d*\\.dex")) }
                        .toList()
                    for (e in dexes) {
                        if (e.size > MAX_DEX_BYTES) continue
                        val bytes = zip.getInputStream(e).use { readAll(it, e.size) } ?: continue
                        forEachTypeDescriptor(bytes) { desc ->
                            for ((p, name) in prefixes) {
                                if (name !in found && desc.startsWith(p) &&
                                    (desc.length == p.length || desc[p.length] == '/' || desc[p.length] == ';')
                                ) found += name
                            }
                        }
                        if (found.size == prefixes.map { it.second }.toSet().size) return found
                    }
                }
            }
        }
        return found
    }

    private fun readAll(input: InputStream, size: Long): ByteArray? {
        if (size > MAX_DEX_BYTES) return null
        val initCap = if (size in 1..MAX_DEX_BYTES.toLong()) size.toInt().coerceAtMost(1024 * 1024) else 64 * 1024
        val out = java.io.ByteArrayOutputStream(initCap)
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            if (n > MAX_DEX_BYTES - total) return null
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun u32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    /**
     * Calls [block] with every type descriptor in the dex type_ids table, e.g.
     * "Lcom/example/Foo;". Descriptors are ASCII in practice; non-ASCII MUTF-8 bytes are kept
     * as Latin-1 chars, which never match a tracker prefix anyway. Exposed for tests.
     */
    fun forEachTypeDescriptor(dex: ByteArray, block: (String) -> Unit) {
        if (dex.size < 0x70) return
        val magic = String(dex, 0, 4, Charsets.US_ASCII)
        if (magic != "dex\n") return
        val stringIdsSize = u32(dex, 0x38)
        val stringIdsOff = u32(dex, 0x3C)
        val typeIdsSize = u32(dex, 0x40)
        val typeIdsOff = u32(dex, 0x44)
        if (typeIdsSize < 0 || typeIdsOff < 0 || typeIdsOff.toLong() + typeIdsSize * 4L > dex.size) return
        if (stringIdsSize < 0 || stringIdsOff < 0 || stringIdsOff.toLong() + stringIdsSize * 4L > dex.size) return
        val sb = StringBuilder(96)
        for (i in 0 until typeIdsSize) {
            val strIdx = u32(dex, typeIdsOff + i * 4)
            if (strIdx < 0 || strIdx >= stringIdsSize) continue
            var p = u32(dex, stringIdsOff + strIdx * 4)
            if (p < 0 || p >= dex.size) continue
            // Skip the ULEB128 utf16 length.
            while (p < dex.size && (dex[p].toInt() and 0x80) != 0) p++
            p++
            sb.setLength(0)
            while (p < dex.size && sb.length < MAX_DESCRIPTOR_CHARS) {
                val c = dex[p].toInt() and 0xFF
                if (c == 0) break
                sb.append(c.toChar())
                p++
            }
            if (p < dex.size && dex[p] == 0.toByte()) block(sb.toString())
        }
    }
}
