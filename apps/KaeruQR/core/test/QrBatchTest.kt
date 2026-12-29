// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

fun main() {
    val a = QrBatch().add("https://example.com", "QR", "Link", 0L)
    val b = a.add("https://example.com", "QR", "Link", 5L)
    check(b.items.size == 1) { "the same code twice is one line" }
    check(!b.lastWasNew && a.lastWasNew)
    val c = b.add("https://example.com", "Code 128", "Text", 9L).add("two\nlines, \"quoted\"", "QR", "Text", 1000L)
    check(c.items.size == 3) { "same text in another code type is its own line" }

    val csv = c.toCsv()
    check(csv.startsWith("number,time_utc,type,kind,content\r\n")) { csv }
    check("1,1970-01-01T00:00:00Z,QR,Link,https://example.com\r\n" in csv) { csv }
    check("3,1970-01-01T00:00:01Z,QR,Text,\"two\nlines, \"\"quoted\"\"\"\r\n" in csv) { csv }

    // A code must not be able to run a formula in the spreadsheet that opens the list.
    for (bad in listOf("=1+1", "+1", "-1", "@SUM(A1)", "\t=1", " =1")) {
        val line = QrBatch().add(bad, "QR", "Text", 0L).toCsv().substringAfter("\r\n")
        check(",'$bad" in line || ",\"'$bad" in line) { "formula '$bad' -> $line" }
    }
    check(QrBatch().remove(0).items.isEmpty())
    check(c.remove(0).items.size == 2)

    var full = QrBatch()
    repeat(QrBatch.MAX + 5) { full = full.add("n$it", "QR", "Text", 0L) }
    check(full.items.size == QrBatch.MAX && full.isFull)
}
