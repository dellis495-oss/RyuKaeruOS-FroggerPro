// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin KPA1 posture baseline snapshot, drift diff engine, hardening scorecard, and
// KCASE1\0\0 encrypted compliance audit exporter (zero Android deps for host JVM testing).
package org.froggerpro.privacyaudit

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.froggerpro.common.KaeruCaseBundle

data class AppPostureFlags(
    val pkg: String,
    val cleartext: Boolean,
    val debuggable: Boolean,
    val sideloaded: Boolean,
)

data class PostureDriftAlert(
    val kind: String,
    val severity: String, // LOW | MEDIUM | HIGH | CRITICAL
    val target: String,
    val detail: String,
)

data class PostureSnapshot(
    val timestampUtc: String,
    val score: Int,
    val dangerousPerms: Map<String, List<String>>,
    val trackerCounts: Map<String, Int>,
    val appFlags: List<AppPostureFlags>,
    val userCaCerts: List<String>,
)

data class PostureDriftReport(
    val baselineTimestamp: String,
    val currentTimestamp: String,
    val baselineScore: Int,
    val currentScore: Int,
    val alerts: List<PostureDriftAlert>,
) {
    val scoreDelta: Int get() = currentScore - baselineScore
}

object PostureBaseline {
    const val FORMAT = "KPA1"
    const val PLATFORM = "android"
    const val MAX_BYTES = 4 * 1024 * 1024

    private val isoUtc = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun utcNow(): String = isoUtc.format(Instant.now())

    fun computeScore(
        dangerousPerms: Map<String, List<String>>,
        trackerCounts: Map<String, Int>,
        appFlags: List<AppPostureFlags>,
        userCaCerts: List<String>,
    ): Int {
        var score = 100
        val debugCount = appFlags.count { it.debuggable }
        val clearCount = appFlags.count { it.cleartext }
        val sideCount = appFlags.count { it.sideloaded }
        val trackerSum = trackerCounts.values.sum()
        val permSum = dangerousPerms.values.sumOf { it.size }
        score -= minOf(debugCount * 12, 24)
        score -= minOf(clearCount * 6, 18)
        score -= minOf(sideCount * 3, 12)
        score -= minOf(trackerSum * 2, 25)
        score -= minOf(permSum, 20)
        score -= minOf(userCaCerts.size * 10, 20)
        return score.coerceIn(0, 100)
    }

    fun buildSnapshot(
        dangerousPerms: Map<String, List<String>>,
        trackerCounts: Map<String, Int>,
        appFlags: List<AppPostureFlags>,
        userCaCerts: List<String>,
        timestampUtc: String = utcNow(),
    ): PostureSnapshot {
        val normPerms = dangerousPerms
            .mapValues { (_, v) -> v.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted() }
            .filterValues { it.isNotEmpty() }
            .toSortedMap()
        val normTrackers = trackerCounts
            .filterValues { it > 0 }
            .toSortedMap()
        val normFlags = appFlags
            .filter { it.cleartext || it.debuggable || it.sideloaded }
            .sortedBy { it.pkg }
        val normCerts = userCaCerts.map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }.distinct().sorted()
        val score = computeScore(normPerms, normTrackers, normFlags, normCerts)
        return PostureSnapshot(timestampUtc, score, normPerms, normTrackers, normFlags, normCerts)
    }

    /** Canonical sorted-key compact JSON matching Python kaeru_privacy_core.py KPA1 convention. */
    fun serialize(s: PostureSnapshot): String = buildString {
        append('{')
        append("\"app_flags\":[")
        s.appFlags.sortedBy { it.pkg }.forEachIndexed { i, f ->
            if (i > 0) append(',')
            append('{')
            append("\"cleartext\":").append(f.cleartext)
            append(",\"debuggable\":").append(f.debuggable)
            append(",\"pkg\":").append(jsonStr(f.pkg))
            append(",\"sideloaded\":").append(f.sideloaded)
            append('}')
        }
        append("],\"dangerous_perms\":{")
        s.dangerousPerms.toSortedMap().entries.forEachIndexed { i, (pkg, perms) ->
            if (i > 0) append(',')
            append(jsonStr(pkg)).append(":[")
            perms.sorted().forEachIndexed { j, p ->
                if (j > 0) append(',')
                append(jsonStr(p))
            }
            append(']')
        }
        append("},\"format\":").append(jsonStr(FORMAT))
        append(",\"platform\":").append(jsonStr(PLATFORM))
        append(",\"score\":").append(s.score)
        append(",\"timestamp_utc\":").append(jsonStr(s.timestampUtc))
        append(",\"tracker_counts\":{")
        s.trackerCounts.toSortedMap().entries.forEachIndexed { i, (pkg, cnt) ->
            if (i > 0) append(',')
            append(jsonStr(pkg)).append(':').append(cnt)
        }
        append("},\"user_ca_certs\":[")
        s.userCaCerts.sorted().forEachIndexed { i, c ->
            if (i > 0) append(',')
            append(jsonStr(c))
        }
        append("]}")
    }

    fun serializeDrift(report: PostureDriftReport): String = buildString {
        append('{')
        append("\"alerts\":[")
        report.alerts.forEachIndexed { i, a ->
            if (i > 0) append(',')
            append('{')
            append("\"detail\":").append(jsonStr(a.detail))
            append(",\"kind\":").append(jsonStr(a.kind))
            append(",\"severity\":").append(jsonStr(a.severity))
            append(",\"target\":").append(jsonStr(a.target))
            append('}')
        }
        append("],\"baseline_score\":").append(report.baselineScore)
        append(",\"baseline_timestamp\":").append(jsonStr(report.baselineTimestamp))
        append(",\"current_score\":").append(report.currentScore)
        append(",\"current_timestamp\":").append(jsonStr(report.currentTimestamp))
        append(",\"format\":").append(jsonStr(FORMAT))
        append(",\"platform\":").append(jsonStr(PLATFORM))
        append(",\"score_delta\":").append(report.scoreDelta)
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun parse(text: String): PostureSnapshot {
        require(text.toByteArray(StandardCharsets.UTF_8).size <= MAX_BYTES) { "Baseline exceeds size limit" }
        val root = StrictJson.parse(text) as? Map<String, Any?> ?: error("Malformed KPA1 baseline")
        require(root["format"] == FORMAT) { "Invalid KPA1 format" }
        require(root["platform"] == PLATFORM) { "Expected android KPA1 snapshot" }
        val score = (root["score"] as? Number)?.toInt() ?: error("Missing KPA1 score")
        require(score in 0..100) { "Invalid KPA1 score: $score" }
        val ts = root["timestamp_utc"] as? String ?: ""

        val permsMap = sortedMapOf<String, List<String>>()
        (root["dangerous_perms"] as? Map<String, Any?>)?.forEach { (k, v) ->
            val list = (v as? List<*>)?.mapNotNull { it as? String }?.sorted().orEmpty()
            if (list.isNotEmpty()) permsMap[k] = list
        }

        val trackersMap = sortedMapOf<String, Int>()
        (root["tracker_counts"] as? Map<String, Any?>)?.forEach { (k, v) ->
            val cnt = (v as? Number)?.toInt() ?: 0
            if (cnt > 0) trackersMap[k] = cnt
        }

        val flags = ((root["app_flags"] as? List<*>) ?: emptyList<Any?>()).mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val pkg = m["pkg"] as? String ?: return@mapNotNull null
            AppPostureFlags(
                pkg = pkg,
                cleartext = m["cleartext"] as? Boolean ?: false,
                debuggable = m["debuggable"] as? Boolean ?: false,
                sideloaded = m["sideloaded"] as? Boolean ?: false,
            )
        }.sortedBy { it.pkg }

        val certs = ((root["user_ca_certs"] as? List<*>) ?: emptyList<Any?>())
            .mapNotNull { it as? String }
            .sorted()

        return PostureSnapshot(ts, score, permsMap, trackersMap, flags, certs)
    }

    fun diff(baseline: PostureSnapshot, current: PostureSnapshot): PostureDriftReport {
        val alerts = ArrayList<PostureDriftAlert>()

        // Dangerous permissions added per package
        for ((pkg, curPerms) in current.dangerousPerms.toSortedMap()) {
            val baseSet = baseline.dangerousPerms[pkg]?.toSet().orEmpty()
            for (perm in curPerms.sorted()) {
                if (perm !in baseSet) {
                    alerts += PostureDriftAlert("NEW_DANGEROUS_PERM", "HIGH", "$pkg:$perm", "New dangerous permission granted: $perm")
                }
            }
        }

        // Tracker count increases
        for ((pkg, curCnt) in current.trackerCounts.toSortedMap()) {
            val baseCnt = baseline.trackerCounts[pkg] ?: 0
            if (curCnt > baseCnt) {
                alerts += PostureDriftAlert("NEW_TRACKER", "MEDIUM", pkg, "Tracker count increased from $baseCnt to $curCnt")
            }
        }

        // New user-installed CA certificates
        val baseCerts = baseline.userCaCerts.toSet()
        for (cert in current.userCaCerts.sorted()) {
            if (cert !in baseCerts) {
                alerts += PostureDriftAlert("NEW_USER_CA", "CRITICAL", cert.take(16), "New user CA certificate installed")
            }
        }

        // App flag regressions (cleartext, debuggable, sideloaded)
        val baseFlags = baseline.appFlags.associateBy { it.pkg }
        for (cur in current.appFlags.sortedBy { it.pkg }) {
            val prev = baseFlags[cur.pkg]
            if (cur.cleartext && prev?.cleartext != true) {
                alerts += PostureDriftAlert("CLEARTEXT_REGRESSION", "HIGH", cur.pkg, "Cleartext HTTP traffic enabled")
            }
            if (cur.debuggable && prev?.debuggable != true) {
                alerts += PostureDriftAlert("DEBUGGABLE_REGRESSION", "CRITICAL", cur.pkg, "App became debuggable")
            }
            if (cur.sideloaded && prev?.sideloaded != true) {
                alerts += PostureDriftAlert("NEW_SIDELOAD", "MEDIUM", cur.pkg, "Sideloaded app appeared")
            }
        }

        if (current.score < baseline.score) {
            val drop = baseline.score - current.score
            val sev = when {
                drop >= 15 -> "HIGH"
                drop >= 5 -> "MEDIUM"
                else -> "LOW"
            }
            alerts += PostureDriftAlert("SCORE_DROP", sev, "score", "Hardening score dropped from ${baseline.score} to ${current.score} (-$drop)")
        }

        return PostureDriftReport(
            baselineTimestamp = baseline.timestampUtc,
            currentTimestamp = current.timestampUtc,
            baselineScore = baseline.score,
            currentScore = current.score,
            alerts = alerts,
        )
    }

    fun saveAtomic(file: File, snapshot: PostureSnapshot) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) throw IOException("Refusing symlink baseline path")
        val parent = file.absoluteFile.parentFile ?: throw IOException("Missing parent directory")
        if (Files.isSymbolicLink(parent.toPath())) throw IOException("Refusing symlink baseline directory")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create baseline directory")
        val bytes = serialize(snapshot).toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Baseline exceeds size limit" }
        val tmp = File.createTempFile(".${file.name}.", ".tmp", parent)
        try {
            FileOutputStream(tmp).use {
                it.write(bytes)
                it.fd.sync()
            }
            runCatching {
                Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
            Files.move(tmp.toPath(), path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            runCatching {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            }
        } finally {
            tmp.delete()
        }
    }

    fun load(file: File): PostureSnapshot {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) throw IOException("Refusing symlink baseline file")
        if (!file.isFile) throw IOException("Baseline file not found")
        if (file.length() > MAX_BYTES) throw IOException("Baseline exceeds size limit")
        return parse(String(file.readBytes(), StandardCharsets.UTF_8))
    }

    internal fun jsonStr(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}

/** Pure-Kotlin FieldCaseBundle-compatible (.kcase) packer & verifier delegating to KaeruCaseBundle. */
object PrivacyCaseBundle {
    val MAGIC: ByteArray = KaeruCaseBundle.MAGIC
    const val SALT_LEN = KaeruCaseBundle.SALT_LEN
    const val NONCE_LEN = KaeruCaseBundle.NONCE_LEN
    const val HEADER_LEN = KaeruCaseBundle.HEADER_LEN
    const val DEFAULT_ITERATIONS = KaeruCaseBundle.DEFAULT_ITERATIONS
    val ALLOWED_KINDS: Set<String> = KaeruCaseBundle.ALLOWED_KINDS

    data class UnpackedPrivacyCase(
        val caseId: String,
        val createdAt: String,
        val files: Map<String, ByteArray>,
    )

    fun pack(
        caseId: String,
        snapshot: PostureSnapshot,
        passphrase: CharArray,
        driftReport: PostureDriftReport? = null,
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        val inputs = ArrayList<KaeruCaseBundle.CaseBundleInput>(2)
        val postureBytes = PostureBaseline.serialize(snapshot).toByteArray(StandardCharsets.UTF_8)
        inputs += KaeruCaseBundle.CaseBundleInput("recon_baseline", "privacy/posture.json", postureBytes)
        val driftBytes = driftReport?.let {
            PostureBaseline.serializeDrift(it).toByteArray(StandardCharsets.UTF_8).also { bytes ->
                inputs += KaeruCaseBundle.CaseBundleInput("recon_baseline", "privacy/drift.json", bytes)
            }
        }
        return try {
            KaeruCaseBundle.pack(
                caseId = caseId,
                createdAt = Instant.now().epochSecond.toString(),
                origin = "android",
                inputs = inputs,
                passphrase = passphrase,
                iterations = iterations,
            )
        } finally {
            postureBytes.fill(0)
            driftBytes?.fill(0)
        }
    }

    fun unpackAndVerify(
        blob: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): UnpackedPrivacyCase {
        val unpacked = KaeruCaseBundle.unpackAndVerify(blob, passphrase, iterations)
        return UnpackedPrivacyCase(
            caseId = unpacked.manifest.caseId,
            createdAt = unpacked.manifest.createdAt,
            files = unpacked.files,
        )
    }
}

/** Tiny strict pure-Kotlin JSON parser (avoids org.json dependency in standalone host JVM tests). */
private object StrictJson {
    fun parse(text: String): Any? = Parser(text).parseRoot()

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val v = parseValue()
            skipWs()
            if (pos != src.length) error("Trailing JSON at $pos")
            return v
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected EOF")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLit("true", true)
                'f' -> parseLit("false", false)
                'n' -> parseLit("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '${src[pos]}' at $pos")
            }
        }

        private fun parseLit(lit: String, v: Any?): Any? {
            if (!src.startsWith(lit, pos)) error("Expected $lit")
            pos += lit.length
            return v
        }

        private fun parseObject(): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') error("Expected key")
                val k = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') error("Expected ':'")
                pos++
                map[k] = parseValue()
                skipWs()
                if (pos >= src.length) error("Unterminated object")
                when (src[pos++]) {
                    ',' -> Unit
                    '}' -> return map
                    else -> error("Expected ',' or '}'")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') { pos++; return list }
            while (true) {
                list += parseValue()
                skipWs()
                if (pos >= src.length) error("Unterminated array")
                when (src[pos++]) {
                    ',' -> Unit
                    ']' -> return list
                    else -> error("Expected ',' or ']'")
                }
            }
        }

        private fun parseString(): String {
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) error("Unterminated escape")
                        when (val e = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) error("Truncated unicode")
                                sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("Bad escape '\\$e'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val tok = src.substring(start, pos)
            return if (isFloat) tok.toDouble() else tok.toLong()
        }
    }
}
