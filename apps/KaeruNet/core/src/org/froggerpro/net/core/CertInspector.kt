// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin DER/ASN.1 X.509 Certificate Inspector (zero openssl CLI dependency, 256 KiB cap).
package org.froggerpro.net.core

import java.math.BigInteger
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64

class CertParseException(message: String) : IllegalArgumentException(message)

data class CertInfo(
    val subjectCn: String,
    val issuerCn: String,
    val serialHex: String,
    val notBeforeUtc: String,
    val notAfterUtc: String,
    val expired: Boolean,
    val notYetValid: Boolean,
    val selfSigned: Boolean,
    val signatureAlgorithm: String,
    val weakSignature: Boolean,
    val publicKeyAlgorithm: String,
    val rsaBits: Int?,
    val weakKey: Boolean,
    val sanDns: List<String>,
    val sanIp: List<String>,
    val certSha256Hex: String,
    val spkiSha256Hex: String,
    val spkiPinB64: String,
    val warnings: List<String>,
) {
    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    fun toJson(): String = buildString {
        val strArr = { xs: List<String> -> xs.joinToString(",") { "\"${esc(it)}\"" } }
        append("{")
        append("\"subject_cn\":\"${esc(subjectCn)}\",")
        append("\"issuer_cn\":\"${esc(issuerCn)}\",")
        append("\"serial_hex\":\"${esc(serialHex)}\",")
        append("\"not_before_utc\":\"${esc(notBeforeUtc)}\",")
        append("\"not_after_utc\":\"${esc(notAfterUtc)}\",")
        append("\"expired\":$expired,")
        append("\"not_yet_valid\":$notYetValid,")
        append("\"self_signed\":$selfSigned,")
        append("\"signature_algorithm\":\"${esc(signatureAlgorithm)}\",")
        append("\"weak_signature\":$weakSignature,")
        append("\"public_key_algorithm\":\"${esc(publicKeyAlgorithm)}\",")
        append("\"rsa_bits\":${rsaBits ?: "null"},")
        append("\"weak_key\":$weakKey,")
        append("\"san_dns\":[${strArr(sanDns)}],")
        append("\"san_ip\":[${strArr(sanIp)}],")
        append("\"cert_sha256_hex\":\"$certSha256Hex\",")
        append("\"spki_sha256_hex\":\"$spkiSha256Hex\",")
        append("\"spki_pin_b64\":\"$spkiPinB64\",")
        append("\"warnings\":[${strArr(warnings)}]")
        append("}")
    }
}

object CertInspector {
    const val MAX_CERT_BYTES = 256 * 1024

    private const val MAX_SAN = 64
    private const val MAX_OID_BYTES = 64

    private val SIG_OIDS = mapOf(
        "1.2.840.113549.1.1.2" to ("md2WithRSAEncryption" to true),
        "1.2.840.113549.1.1.4" to ("md5WithRSAEncryption" to true),
        "1.2.840.113549.1.1.5" to ("sha1WithRSAEncryption" to true),
        "1.2.840.113549.1.1.10" to ("RSASSA-PSS" to false),
        "1.2.840.113549.1.1.11" to ("sha256WithRSAEncryption" to false),
        "1.2.840.113549.1.1.12" to ("sha384WithRSAEncryption" to false),
        "1.2.840.113549.1.1.13" to ("sha512WithRSAEncryption" to false),
        "1.2.840.10040.4.3" to ("dsa-with-SHA1" to true),
        "1.2.840.10045.4.1" to ("ecdsa-with-SHA1" to true),
        "1.2.840.10045.4.3.2" to ("ecdsa-with-SHA256" to false),
        "1.2.840.10045.4.3.3" to ("ecdsa-with-SHA384" to false),
        "1.2.840.10045.4.3.4" to ("ecdsa-with-SHA512" to false),
        "1.3.101.112" to ("Ed25519" to false),
        "1.3.101.113" to ("Ed448" to false),
    )

    private val PK_OIDS = mapOf(
        "1.2.840.113549.1.1.1" to "RSA",
        "1.2.840.10045.2.1" to "EC",
        "1.3.101.112" to "Ed25519",
        "1.3.101.113" to "Ed448",
        "1.2.840.10040.4.1" to "DSA",
    )

    private val PEM_RE = Regex("-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----", RegexOption.DOT_MATCHES_ALL)

    private data class Tlv(val tag: Int, val valStart: Int, val valEnd: Int, val nextPos: Int)

    private fun readTlv(buf: ByteArray, pos0: Int, end: Int): Tlv {
        if (pos0 >= end) throw CertParseException("Unexpected end of ASN.1 DER data")
        var pos = pos0
        val tag = buf[pos++].toInt() and 0xFF
        if (pos >= end) throw CertParseException("Truncated ASN.1 length")
        val first = buf[pos++].toInt() and 0xFF
        if (first == 0x80) throw CertParseException("Indefinite ASN.1 length not permitted in DER")
        val length: Int
        if ((first and 0x80) == 0) {
            length = first
        } else {
            val nBytes = first and 0x7F
            if (nBytes > 4 || pos + nBytes > end) throw CertParseException("Malformed or oversized ASN.1 length")
            if (buf[pos].toInt() == 0) throw CertParseException("Non-minimal DER length encoding")
            var acc = 0L
            for (i in 0 until nBytes) {
                acc = (acc shl 8) or (buf[pos + i].toLong() and 0xFFL)
            }
            pos += nBytes
            if (acc < 128L || acc > MAX_CERT_BYTES.toLong()) throw CertParseException("Non-canonical or oversized DER length")
            length = acc.toInt()
        }
        val valEnd = pos + length
        if (valEnd > end) throw CertParseException("ASN.1 value exceeds buffer bounds")
        return Tlv(tag, pos, valEnd, valEnd)
    }

    /** Text from the certificate, without characters that could fake extra lines or reorder what is shown. */
    private fun printable(s: String): String = buildString(s.length) {
        for (c in s) {
            when (Character.getType(c).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> append('\uFFFD')
                else -> append(c)
            }
        }
    }

    private fun decodeOid(buf: ByteArray, start: Int, end: Int): String {
        if (start >= end) throw CertParseException("Empty ASN.1 OID")
        if (end - start > MAX_OID_BYTES) throw CertParseException("Oversized ASN.1 OID")
        val first = buf[start].toInt() and 0xFF
        val a0 = minOf(2, first / 40)
        val arcs = mutableListOf(a0.toString(), (first - 40 * a0).toString())
        // Unbounded, or a huge number would wrap round to a well-known one.
        var cur = BigInteger.ZERO
        var inNum = false
        for (i in (start + 1) until end) {
            val b = buf[i].toInt() and 0xFF
            if (!inNum && b == 0x80) throw CertParseException("Non-minimal OID subidentifier")
            cur = cur.shiftLeft(7).or(BigInteger.valueOf((b and 0x7F).toLong()))
            inNum = true
            if ((b and 0x80) == 0) {
                arcs.add(cur.toString())
                cur = BigInteger.ZERO
                inNum = false
            }
        }
        if (inNum) throw CertParseException("Truncated ASN.1 OID")
        return arcs.joinToString(".")
    }

    private fun extractCn(buf: ByteArray, start: Int, end: Int): String {
        var pos = start
        while (pos < end) {
            val rdn = readTlv(buf, pos, end)
            pos = rdn.nextPos
            if (rdn.tag != 0x31) continue
            var rpos = rdn.valStart
            while (rpos < rdn.valEnd) {
                val attr = readTlv(buf, rpos, rdn.valEnd)
                rpos = attr.nextPos
                if (attr.tag != 0x30) continue
                val oid = readTlv(buf, attr.valStart, attr.valEnd)
                if (oid.tag != 0x06 || decodeOid(buf, oid.valStart, oid.valEnd) != "2.5.4.3") continue
                val value = readTlv(buf, oid.nextPos, attr.valEnd)
                val charset = if (value.tag == 0x1E) Charsets.UTF_16BE else Charsets.UTF_8 // BMPString or the rest
                return printable(String(buf, value.valStart, value.valEnd - value.valStart, charset).trim())
            }
        }
        return ""
    }

    private fun parseTime(tlv: Tlv, buf: ByteArray): Pair<String, Long> {
        val s = String(buf, tlv.valStart, tlv.valEnd - tlv.valStart, Charsets.US_ASCII)
        if (!s.endsWith("Z")) throw CertParseException("ASN.1 time must be UTC (ending in Z)")
        val body = s.dropLast(1)
        val year: Int
        val rest: String
        when (tlv.tag) {
            0x17 -> {
                if (body.length != 12 || !body.all { it.isDigit() }) throw CertParseException("Malformed UTCTime")
                val yy = body.substring(0, 2).toInt()
                year = if (yy < 50) 2000 + yy else 1900 + yy
                rest = body.substring(2)
            }
            0x18 -> {
                if (body.length != 14 || !body.all { it.isDigit() }) throw CertParseException("Malformed GeneralizedTime")
                year = body.substring(0, 4).toInt()
                rest = body.substring(4)
            }
            else -> throw CertParseException("Expected UTCTime or GeneralizedTime")
        }
        val mon = rest.substring(0, 2).toInt()
        val day = rest.substring(2, 4).toInt()
        val hour = rest.substring(4, 6).toInt()
        val min = rest.substring(6, 8).toInt()
        val sec = rest.substring(8, 10).toInt()
        val instant = try {
            java.time.LocalDateTime.of(year, mon, day, hour, min, sec).toInstant(ZoneOffset.UTC)
        } catch (e: Exception) {
            throw CertParseException("Invalid calendar date in certificate")
        }
        val iso = "%04d-%02d-%02dT%02d:%02d:%02dZ".format(year, mon, day, hour, min, sec)
        return iso to instant.epochSecond
    }

    private fun parseSan(buf: ByteArray, start: Int, end: Int): Pair<List<String>, List<String>> {
        val dnsList = mutableListOf<String>()
        val ipList = mutableListOf<String>()
        val seq = readTlv(buf, start, end)
        if (seq.tag != 0x30 || seq.nextPos != end) throw CertParseException("Malformed SAN extension sequence")
        var pos = seq.valStart
        while (pos < seq.valEnd) {
            val g = readTlv(buf, pos, seq.valEnd)
            pos = g.nextPos
            when (g.tag) {
                0x82 -> {
                    val name = printable(String(buf, g.valStart, g.valEnd - g.valStart, Charsets.US_ASCII).trim())
                    if (name.isNotEmpty()) dnsList.add(name)
                }
                0x87 -> {
                    val len = g.valEnd - g.valStart
                    if (len == 4 || len == 16) {
                        val ip = if (len == 4) {
                            (0 until 4).joinToString(".") { (buf[g.valStart + it].toInt() and 0xFF).toString() }
                        } else {
                            (0 until 8).joinToString(":") { i ->
                                val hi = buf[g.valStart + i * 2].toInt() and 0xFF
                                val lo = buf[g.valStart + i * 2 + 1].toInt() and 0xFF
                                ((hi shl 8) or lo).toString(16)
                            }
                        }
                        ipList.add(ip)
                    }
                }
            }
        }
        return dnsList to ipList
    }

    private fun pemToDer(pem: String): ByteArray {
        if (pem.toByteArray(Charsets.UTF_8).size > MAX_CERT_BYTES) {
            throw CertParseException("Certificate exceeds $MAX_CERT_BYTES bytes")
        }
        val m = PEM_RE.find(pem.trim()) ?: throw CertParseException("No PEM CERTIFICATE block found")
        val b64 = m.groupValues[1].filterNot { it.isWhitespace() }
        if (b64.isEmpty()) throw CertParseException("Empty PEM certificate")
        val der = try {
            Base64.getDecoder().decode(b64)
        } catch (e: Exception) {
            throw CertParseException("Invalid base64 in PEM certificate")
        }
        if (der.isEmpty() || der.size > MAX_CERT_BYTES) throw CertParseException("Certificate size out of bounds")
        return der
    }

    fun inspectPem(pem: String, nowEpochSec: Long = Instant.now().epochSecond): CertInfo =
        inspectDer(pemToDer(pem), nowEpochSec)

    fun inspect(raw: ByteArray, nowEpochSec: Long = Instant.now().epochSecond): CertInfo {
        if (raw.isEmpty()) throw CertParseException("Empty certificate data")
        if (raw.size > MAX_CERT_BYTES) throw CertParseException("Certificate exceeds $MAX_CERT_BYTES bytes")
        val head = String(raw, 0, minOf(raw.size, 64), Charsets.US_ASCII).trimStart()
        return if (head.startsWith("-----BEGIN CERTIFICATE-----")) {
            inspectPem(raw.toString(Charsets.US_ASCII), nowEpochSec)
        } else {
            inspectDer(raw, nowEpochSec)
        }
    }

    fun inspectDer(der: ByteArray, nowEpochSec: Long = Instant.now().epochSecond): CertInfo {
        if (der.isEmpty()) throw CertParseException("Empty certificate data")
        if (der.size > MAX_CERT_BYTES) throw CertParseException("Certificate exceeds $MAX_CERT_BYTES bytes")

        val cert = readTlv(der, 0, der.size)
        if (cert.tag != 0x30 || cert.nextPos != der.size) {
            throw CertParseException("Top-level DER object must be a single Certificate SEQUENCE")
        }
        val tbs = readTlv(der, cert.valStart, cert.valEnd)
        if (tbs.tag != 0x30) throw CertParseException("Expected tbsCertificate SEQUENCE")
        val sigAlg = readTlv(der, tbs.nextPos, cert.valEnd)
        if (sigAlg.tag != 0x30) throw CertParseException("Expected signatureAlgorithm SEQUENCE")
        val sigOidTlv = readTlv(der, sigAlg.valStart, sigAlg.valEnd)
        if (sigOidTlv.tag != 0x06) throw CertParseException("Expected signature algorithm OID")
        val sigOid = decodeOid(der, sigOidTlv.valStart, sigOidTlv.valEnd)
        val sigAlgDer = der.copyOfRange(tbs.nextPos, sigAlg.nextPos)
        val sigVal = readTlv(der, sigAlg.nextPos, cert.valEnd)
        if (sigVal.tag != 0x03 || sigVal.nextPos != cert.valEnd) {
            throw CertParseException("Expected signatureValue BIT STRING with no trailing data")
        }

        // tbsCertificate fields
        var field = readTlv(der, tbs.valStart, tbs.valEnd)
        if (field.tag == 0xA0) field = readTlv(der, field.nextPos, tbs.valEnd) // optional [0] version
        if (field.tag != 0x02 || field.valStart == field.valEnd) throw CertParseException("Expected serialNumber INTEGER")
        val serialHex = (field.valStart until field.valEnd).joinToString("") { "%02x".format(der[it]) }

        val innerSig = readTlv(der, field.nextPos, tbs.valEnd)
        if (innerSig.tag != 0x30) throw CertParseException("Expected tbs signature AlgorithmIdentifier")

        val issuer = readTlv(der, innerSig.nextPos, tbs.valEnd)
        if (issuer.tag != 0x30) throw CertParseException("Expected issuer Name SEQUENCE")
        val issuerDer = der.copyOfRange(innerSig.nextPos, issuer.nextPos)
        val issuerCn = extractCn(der, issuer.valStart, issuer.valEnd)

        val validity = readTlv(der, issuer.nextPos, tbs.valEnd)
        if (validity.tag != 0x30) throw CertParseException("Expected validity SEQUENCE")
        val nbTlv = readTlv(der, validity.valStart, validity.valEnd)
        val (notBeforeStr, notBeforeTs) = parseTime(nbTlv, der)
        val naTlv = readTlv(der, nbTlv.nextPos, validity.valEnd)
        val (notAfterStr, notAfterTs) = parseTime(naTlv, der)
        if (naTlv.nextPos != validity.valEnd) throw CertParseException("Trailing bytes in validity SEQUENCE")

        val subject = readTlv(der, validity.nextPos, tbs.valEnd)
        if (subject.tag != 0x30) throw CertParseException("Expected subject Name SEQUENCE")
        val subjectDer = der.copyOfRange(validity.nextPos, subject.nextPos)
        val subjectCn = extractCn(der, subject.valStart, subject.valEnd)

        val spki = readTlv(der, subject.nextPos, tbs.valEnd)
        if (spki.tag != 0x30) throw CertParseException("Expected subjectPublicKeyInfo SEQUENCE")
        val spkiDer = der.copyOfRange(subject.nextPos, spki.nextPos)

        val pka = readTlv(der, spki.valStart, spki.valEnd)
        if (pka.tag != 0x30) throw CertParseException("Expected public key AlgorithmIdentifier")
        val pkOidTlv = readTlv(der, pka.valStart, pka.valEnd)
        if (pkOidTlv.tag != 0x06) throw CertParseException("Expected public key OID")
        val pkOid = decodeOid(der, pkOidTlv.valStart, pkOidTlv.valEnd)
        val pkAlg = PK_OIDS[pkOid] ?: pkOid

        val pkb = readTlv(der, pka.nextPos, spki.valEnd)
        if (pkb.tag != 0x03 || pkb.valStart == pkb.valEnd) throw CertParseException("Expected subjectPublicKey BIT STRING")
        var rsaBits: Int? = null
        if (pkAlg == "RSA") {
            val rStart = pkb.valStart + 1
            val rSeq = readTlv(der, rStart, pkb.valEnd)
            if (rSeq.tag != 0x30 || rSeq.nextPos != pkb.valEnd) throw CertParseException("Malformed RSA public key")
            val modTlv = readTlv(der, rSeq.valStart, rSeq.valEnd)
            var ms = modTlv.valStart
            while (ms < modTlv.valEnd && der[ms].toInt() == 0) ms++
            if (modTlv.tag != 0x02 || ms == modTlv.valEnd) throw CertParseException("Malformed RSA public key")
            val leadBits = 32 - Integer.numberOfLeadingZeros(der[ms].toInt() and 0xFF)
            rsaBits = leadBits + (modTlv.valEnd - ms - 1) * 8
        }

        // Optional [3] extensions
        val sanDns = mutableListOf<String>()
        val sanIp = mutableListOf<String>()
        var extPos = spki.nextPos
        while (extPos < tbs.valEnd) {
            val extCtx = readTlv(der, extPos, tbs.valEnd)
            extPos = extCtx.nextPos
            if (extCtx.tag != 0xA3) continue
            val extSeq = readTlv(der, extCtx.valStart, extCtx.valEnd)
            if (extSeq.tag != 0x30) throw CertParseException("Malformed extensions SEQUENCE")
            var ep = extSeq.valStart
            while (ep < extSeq.valEnd) {
                val ex = readTlv(der, ep, extSeq.valEnd)
                ep = ex.nextPos
                if (ex.tag != 0x30) continue
                val oidT = readTlv(der, ex.valStart, ex.valEnd)
                if (oidT.tag != 0x06 || decodeOid(der, oidT.valStart, oidT.valEnd) != "2.5.29.17") continue
                var nt = readTlv(der, oidT.nextPos, ex.valEnd)
                if (nt.tag == 0x01) nt = readTlv(der, nt.nextPos, ex.valEnd)
                if (nt.tag != 0x04) throw CertParseException("Expected SAN extnValue OCTET STRING")
                val (dList, iList) = parseSan(der, nt.valStart, nt.valEnd)
                sanDns.addAll(dList)
                sanIp.addAll(iList)
            }
        }

        val (sigName, weakSig) = SIG_OIDS[sigOid] ?: (sigOid to false)
        val weakKey = rsaBits != null && rsaBits < 2048
        val expired = nowEpochSec > notAfterTs
        val notYetValid = nowEpochSec < notBeforeTs
        val selfSigned = subjectDer.contentEquals(issuerDer)

        val md = MessageDigest.getInstance("SHA-256")
        val certSha = md.digest(der).joinToString("") { "%02x".format(it) }
        val spkiDigest = MessageDigest.getInstance("SHA-256").digest(spkiDer)
        val spkiHex = spkiDigest.joinToString("") { "%02x".format(it) }
        val spkiPinB64 = Base64.getEncoder().encodeToString(spkiDigest)

        val warnings = mutableListOf<String>()
        if (expired) warnings.add("Certificate expired ($notAfterStr).")
        if (notYetValid) warnings.add("Certificate not yet valid (starts $notBeforeStr).")
        if (selfSigned) warnings.add("Self-signed certificate (subject DN equals issuer DN).")
        if (weakSig) warnings.add("Weak signature algorithm: $sigName.")
        if (weakKey) warnings.add("Weak RSA key length: $rsaBits bits (< 2048).")
        if (sigOid !in SIG_OIDS) warnings.add("Signature algorithm not recognised: $sigOid.")
        if (!sigAlgDer.contentEquals(der.copyOfRange(field.nextPos, innerSig.nextPos))) {
            warnings.add("The signed and the outer signature algorithm differ.")
        }
        if (sanDns.size > MAX_SAN || sanIp.size > MAX_SAN) {
            warnings.add("Only the first $MAX_SAN of ${maxOf(sanDns.size, sanIp.size)} alternative names are shown.")
        }

        return CertInfo(
            subjectCn = subjectCn,
            issuerCn = issuerCn,
            serialHex = serialHex,
            notBeforeUtc = notBeforeStr,
            notAfterUtc = notAfterStr,
            expired = expired,
            notYetValid = notYetValid,
            selfSigned = selfSigned,
            signatureAlgorithm = sigName,
            weakSignature = weakSig,
            publicKeyAlgorithm = pkAlg,
            rsaBits = rsaBits,
            weakKey = weakKey,
            sanDns = sanDns.take(MAX_SAN),
            sanIp = sanIp.take(MAX_SAN),
            certSha256Hex = certSha,
            spkiSha256Hex = spkiHex,
            spkiPinB64 = spkiPinB64,
            warnings = warnings,
        )
    }
}
