// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

private fun out(t: TextTransform, s: String): String = when (val r = TextTools.apply(t, s)) {
    is TransformResult.Ok -> r.output
    is TransformResult.Err -> throw AssertionError("$t '$s': ${r.message}")
}
private fun fails(t: TextTransform, s: String) =
    check(TextTools.apply(t, s) is TransformResult.Err) { "$t should refuse '$s'" }

fun main() {
    // The example token from jwt.io
    val head = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"
    val body = "eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ"
    val jwt = "$head.$body.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
    val text = out(TextTransform.JWT_DECODE, jwt)
    check("\"alg\": \"HS256\"" in text) { text }
    check("\"name\": \"John Doe\"" in text) { text }
    check("iat = 2018-01-18 01:30:22 UTC" in text) { text }
    check("signature not checked" in text) { text }
    check(out(TextTransform.JWT_DECODE, "Authorization: Bearer $jwt\n") == text) { "Bearer prefix" }
    fails(TextTransform.JWT_DECODE, "hello")
    fails(TextTransform.JWT_DECODE, "a.b.c")
    fails(TextTransform.JWT_DECODE, "$head.!!!.x")

    check(out(TextTransform.UNIX_TIME, "0") == "1970-01-01 00:00:00 UTC")
    check(out(TextTransform.UNIX_TIME, " 1516239022 ") == "2018-01-18 01:30:22 UTC")
    check(out(TextTransform.UNIX_TIME, "1516239022123") == "2018-01-18 01:30:22 UTC") { "milliseconds" }
    check(out(TextTransform.UNIX_TIME, "-1") == "1969-12-31 23:59:59 UTC")
    fails(TextTransform.UNIX_TIME, "tomorrow")
    fails(TextTransform.UNIX_TIME, "99999999999999999999")
}
