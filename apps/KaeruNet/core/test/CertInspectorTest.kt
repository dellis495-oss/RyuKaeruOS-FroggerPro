// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.net.core

import java.util.Base64

private fun assertEq(actual: Any?, expected: Any?, msg: String) {
    if (actual != expected) throw AssertionError("$msg: expected=<$expected> actual=<$actual>")
}

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

fun main() {
    // Exact shared X.509 DER vector matching FB/nethunter-ryu/apps/tests/test_net_core.py
    val derB64 =
        "MIIBcjCCAUygAwIBAgIDASNFMA0GCSqGSIb3DQEBBQUAMBwxGjAYBgNVBAMMEXJ5dS5leGFtcGxlLmxvY2FsMB4XDTI0MDEwMTAwMDAwMFoX" +
        "DTI2MDEwMTAwMDAwMFowHDEaMBgGA1UEAwwRcnl1LmV4YW1wbGUubG9jYWwwgZ8wDQYJKoZIhvcNAQEBBQADgY0AMIGJAoGBAMUBAgMEBQYH" +
        "CAkKCwwNDg8QERITFBUWFxgZGhscHR4fICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj9AQUJDREVGR0hJSktMTU5PUFFSU1RVVldY" +
        "WVpbXF1eX2BhYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5ent8fX5/AgMBAAGjMzAxMC8GA1UdEQQoMCaCEXJ5dS5leGFtcGxlLmxvY2Fsggsq" +
        "LnJ5dS5sb2NhbIcEwAACCjANBgkqhkiG9w0BAQUFAAMRAKurq6urq6urq6urq6urq6s="
    val der = Base64.getDecoder().decode(derB64)
    val pem = "-----BEGIN CERTIFICATE-----\n" +
        derB64.chunked(64).joinToString("\n") +
        "\n-----END CERTIFICATE-----\n"

    for (info in listOf(
        CertInspector.inspect(der, nowEpochSec = 1798761600L),
        CertInspector.inspectPem(pem, nowEpochSec = 1798761600L),
        CertInspector.inspect(pem.toByteArray(Charsets.US_ASCII), nowEpochSec = 1798761600L),
    )) {
        assertEq(info.subjectCn, "ryu.example.local", "subject CN")
        assertEq(info.issuerCn, "ryu.example.local", "issuer CN")
        assertEq(info.serialHex, "012345", "serial")
        assertEq(info.notBeforeUtc, "2024-01-01T00:00:00Z", "notBefore")
        assertEq(info.notAfterUtc, "2026-01-01T00:00:00Z", "notAfter")
        assertTrue(info.expired && !info.notYetValid, "expiry flags")
        assertTrue(info.selfSigned, "self-signed")
        assertEq(info.signatureAlgorithm, "sha1WithRSAEncryption", "sig alg")
        assertTrue(info.weakSignature, "weak sig")
        assertEq(info.publicKeyAlgorithm, "RSA", "pk alg")
        assertEq(info.rsaBits, 1024, "rsa bits")
        assertTrue(info.weakKey, "weak key")
        assertEq(info.sanDns, listOf("ryu.example.local", "*.ryu.local"), "SAN DNS")
        assertEq(info.sanIp, listOf("192.0.2.10"), "SAN IP")
        assertEq(info.certSha256Hex, "57e7ae2e84b6e7a7b0fdac1bf03b9e6a051b334032f7c55cf4a39654b919e714", "cert sha256")
        assertEq(info.spkiSha256Hex, "aaa98df756375bcdba36dbc1049d942e8d0bb5612cc240a28abd3ad25854f293", "spki sha256")
        assertEq(info.spkiPinB64, "qqmN91Y3W826NtvBBJ2ULo0LtWEswkCiir060lhU8pM=", "spki pin b64")
        assertEq(info.warnings.size, 4, "warnings count")
    }

    val validNow = CertInspector.inspectDer(der, nowEpochSec = 1735689600L) // 2025-01-01
    assertTrue(!validNow.expired && !validNow.notYetValid, "valid window")

    assertTrue(runCatching { CertInspector.inspect(ByteArray(0)) }.isFailure, "empty rejected")
    assertTrue(runCatching { CertInspector.inspect(der.copyOf(der.size - 10)) }.isFailure, "truncated rejected")
    assertTrue(runCatching { CertInspector.inspect(der + byteArrayOf(0)) }.isFailure, "trailing rejected")
    assertTrue(runCatching { CertInspector.inspect(byteArrayOf(0x30, 0x80.toByte(), 0, 0)) }.isFailure, "indefinite len rejected")
    assertTrue(runCatching { CertInspector.inspectPem("-----BEGIN CERTIFICATE-----\n!!!\n-----END CERTIFICATE-----") }.isFailure, "bad pem rejected")
    assertTrue(runCatching { CertInspector.inspect(ByteArray(CertInspector.MAX_CERT_BYTES + 1)) }.isFailure, "oversized rejected")

    println("CertInspectorTest: all checks passed")
}
