// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages.core

import android.content.Context
import com.google.android.mms.pdu.EncodedStringValue
import com.google.android.mms.pdu.GenericPdu
import com.google.android.mms.pdu.NotificationInd
import com.google.android.mms.pdu.NotifyRespInd
import com.google.android.mms.pdu.PduBody
import com.google.android.mms.pdu.PduComposer
import com.google.android.mms.pdu.PduHeaders
import com.google.android.mms.pdu.PduParser
import com.google.android.mms.pdu.PduPart
import com.google.android.mms.pdu.SendReq
import java.io.ByteArrayOutputStream
import kotlin.random.Random

private var wrong = 0
private fun same(what: String, got: Any?, want: Any?) { if (got != want) { println("WRONG $what: got <$got>, want <$want>"); wrong++ } }
private fun theirs(b: ByteArray): GenericPdu? = PduParser(b, true).parse()
private fun bytes(vararg v: Any) = ByteArrayOutputStream().also { o ->
    for (x in v) when (x) { is Int -> o.write(x); is String -> o.write(x.toByteArray()); is ByteArray -> o.write(x) }
}.toByteArray()

fun main() {
    val now = 1_798_800_000L
    val photo = Random(1).nextBytes(70_000)
    val parts = listOf(MmsPart("text/plain", "Grüße 🐸\nline two".toByteArray()), MmsPart("image/jpeg", photo), MmsPart("text/x-vCard", "BEGIN:VCARD".toByteArray()), MmsPart("video/mp4", ByteArray(9)))

    // What we write, Android reads the same way.
    val sent = Mms.compose("T123", listOf("+15551234567", "a@b.example"), "Ärger 🐸", parts, now)
    val req = theirs(sent) as SendReq
    same("transaction", String(req.transactionId), "T123")
    same("to", req.to.map { it.string }, listOf("+15551234567", "a@b.example"))
    same("address type", "+15551234567/TYPE=PLMN" in String(sent, Charsets.ISO_8859_1), true)
    same("subject", req.subject.string, "Ärger 🐸")
    same("date", req.date, now)
    same("expiry", req.expiry - System.currentTimeMillis() / 1000 in 604_790L..604_810L, true) // Android makes a date of it
    same("delivery report", req.deliveryReport, PduHeaders.VALUE_NO)
    same("read report", req.readReport, PduHeaders.VALUE_NO)
    same("type", String(req.contentType), "application/vnd.wap.multipart.related")
    same("parts", (0 until req.body.partsNum).map { String(req.body.getPart(it).contentType) }, listOf("application/smil", "text/plain", "image/jpeg", "text/x-vCard", "video/mp4"))
    same("text", String(req.body.getPart(1).data), "Grüße 🐸\nline two")
    same("text charset", req.body.getPart(1).charset, 106)
    same("photo", req.body.getPart(2).data.contentEquals(photo), true)
    same("photo name", String(req.body.getPart(2).contentLocation), "part1.jpg")
    val smil = String(req.body.getPart(0).data)
    javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(smil.byteInputStream())
    for (i in 1..4) same("smil names part $i", "src=\"${String(req.body.getPart(i).contentLocation)}\"" in smil, true)

    // We read our own message back.
    val own = Mms.parse(sent, now)!!
    same("own to", own.to, listOf("+15551234567", "a@b.example"))
    same("own subject", own.subject, "Ärger 🐸")
    same("own date", own.date, now)
    same("own parts", own.parts.map { it.type }, listOf("application/smil", "text/plain", "image/jpeg", "text/x-vCard", "video/mp4"))
    same("own text", own.parts[1].text, "Grüße 🐸\nline two")
    same("own photo", own.parts[2].data.contentEquals(photo), true)
    // Sizes around every step of the length coding.
    for (n in listOf(0, 1, 30, 31, 127, 128, 16383, 16384, 300_000)) {
        val p = ByteArray(n) { 7 }
        val m = Mms.compose("x", listOf("1234"), "s".repeat(minOf(n, 200)), listOf(MmsPart("image/gif", p)), now)
        same("size $n", Mms.parse(m, now)!!.parts[1].data.size, n)
        same("size $n Android", (theirs(m) as SendReq).body.getPart(1).data?.size ?: 0, n)
    }

    val ack = theirs(Mms.notifyResponse("T9", Mms.RETRIEVED)) as NotifyRespInd
    same("ack", String(ack.transactionId) to ack.status, "T9" to PduHeaders.STATUS_RETRIEVED)
    same("ack without read report", ack.reportAllowed, PduHeaders.VALUE_NO)

    // What Android writes, we read the same way.
    val body = PduBody()
    body.addPart(PduPart().apply { contentType = "text/plain".toByteArray(); charset = 106; name = "a.txt".toByteArray(); contentLocation = "a.txt".toByteArray(); contentId = "a".toByteArray(); data = "Hallo ü".toByteArray() })
    body.addPart(PduPart().apply { contentType = "image/png".toByteArray(); name = "b.png".toByteArray(); contentLocation = "b.png".toByteArray(); contentId = "b".toByteArray(); data = photo })
    val android = SendReq().apply {
        to = arrayOf(EncodedStringValue("+4915112345678/TYPE=PLMN")); addCc(EncodedStringValue("+1555/TYPE=PLMN")); subject = EncodedStringValue("Ünder"); date = now
        transactionId = "AT".toByteArray(); from = EncodedStringValue(PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR.toByteArray()); this.body = body
    }
    val read = Mms.parse(PduComposer(Context(), android).make(), now)!!
    same("Android to", read.to, listOf("+4915112345678"))
    same("Android cc", read.cc, listOf("+1555"))
    same("Android subject", read.subject, "Ünder")
    same("Android transaction", read.transaction, "AT")
    same("Android parts", read.parts.map { it.type to it.name }, listOf("text/plain" to "a.txt", "image/png" to "b.png"))
    same("Android text", read.parts[0].text, "Hallo ü")
    same("Android photo", read.parts[1].data.contentEquals(photo), true)

    // A waiting message, built by hand in the forms networks use. Android must agree.
    val from = bytes(0x80, 0x0E, 0xEA, "+15557654321", 0)
    val wait = bytes(0x8C, 0x82, 0x98, "tr-1", 0, 0x8D, 0x90, 0x89, from.size, from, 0x8A, 0x80, 0x8E, 0x02, 0x40, 0x00,
        0x88, 0x05, 0x81, 0x03, 0x03, 0xF4, 0x80, 0x83, "http://mms.example/x?id=1", 0)
    val note = Mms.parse(wait, now)!!
    val noteA = theirs(wait) as NotificationInd
    same("note kind", note.kind, Mms.NOTIFICATION)
    same("note from", note.from, noteA.from.string)
    same("note place", note.location, String(noteA.contentLocation))
    same("note size", note.size, noteA.messageSize)
    same("note size value", note.size, 0x4000L)
    same("note expiry", note.expires, now + 259200)
    same("note transaction", note.transaction, "tr-1")
    // The same with the address as plain text, and with an unknown header and a spelled-out one in between.
    val plainFrom = bytes(0x80, "+1555/TYPE=PLMN", 0)
    val odd = Mms.parse(bytes(0x8C, 0x82, 0xB7, 0x03, 1, 2, 3, "X-Thing", 0, "value", 0, 0x89, plainFrom.size, plainFrom, 0x83, "http://a", 0), now)!!
    same("odd", odd.from to odd.location, "+1555" to "http://a")
    same("hidden sender", Mms.parse(bytes(0x8C, 0x82, 0x89, 0x01, 0x81, 0x83, "http://a", 0), now)!!.from, "")

    val conf = Mms.parse(bytes(0x8C, 0x81, 0x98, "T1", 0, 0x8D, 0x90, 0x92, 0x80, 0x8B, "mid", 0), now)!!
    same("sent ok", Triple(conf.kind, conf.status, conf.messageId), Triple(Mms.SEND_CONF, Mms.STATUS_OK, "mid"))
    same("sent refused", Mms.parse(bytes(0x8C, 0x81, 0x92, 0xE0), now)!!.status, 0xE0)

    // A fetched message: several forms of the same text, base64, quoted-printable, UTF-16, cut off at the end.
    fun part(head: ByteArray, data: ByteArray, claim: Int = data.size): ByteArray {
        fun n(v: Int) = if (v < 128) bytes(v) else bytes((v shr 7) or 0x80, v and 0x7F)
        return bytes(n(head.size), n(claim), head, data)
    }
    val alt = bytes(2, part(bytes(0x83), "plain".toByteArray()), part(bytes(0x82), "<b>html</b>".toByteArray()))
    val mixed = bytes(0x8C, 0x84, 0x84, 0xA3, 6,
        part(bytes(0xA6), alt),
        part(bytes(0x9E, "Content-Transfer-Encoding", 0, "base64", 0), "AQID\r\nBA==".toByteArray()),
        part(bytes(0x83, 0xC8, "quoted-printable", 0), "a=3Db=\r\nc".toByteArray()),
        part(bytes(0x04, 0x83, 0x81, 0x02, 0x03, 0xE8.toByte().toInt()), ByteArray(0)),
        part(bytes("IMAGE/JPG; x=y", 0, 0xAE, 0x07, 0x81, 0x86, "x.jp", 0), byteArrayOf(9)),
        part(bytes(0x9D), byteArrayOf(1, 2, 3), claim = 5))
    val got = Mms.parse(mixed, now)!!
    same("mixed types", got.parts.map { it.type }, listOf("text/plain", "image/jpeg", "text/plain", "text/plain", "image/jpeg", "image/gif"))
    same("first form", got.parts[0].text, "plain")
    same("base64", got.parts[1].data.toList(), listOf<Byte>(1, 2, 3, 4))
    same("quoted", got.parts[2].text, "a=bc")
    same("file name", got.parts[4].name, "x.jp")
    same("cut off", got.parts[5].data.size, 3)
    same("utf16", Mms.decode("hé".toByteArray(Charsets.UTF_16BE), 1000), "hé")
    same("unknown charset", Mms.decode("ok".toByteArray(), 9999), "ok")

    // Damaged messages never crash, hang or eat memory.
    val random = Random(7)
    val samples = listOf(sent.copyOf(900), wait, mixed)
    val started = System.nanoTime()
    repeat(60_000) { i ->
        val s = samples[i % 3].copyOf()
        repeat(random.nextInt(1, 6)) { s[random.nextInt(s.size)] = random.nextInt(256).toByte() }
        Mms.parse(if (i % 2 == 0) s else s.copyOf(random.nextInt(s.size)), now)?.parts?.forEach { it.text }
    }
    same("damaged messages in time", System.nanoTime() - started < 20_000_000_000, true)
    same("nothing", Mms.parse(ByteArray(0), now), null)
    same("nested without end", Mms.parse(bytes(0x8C, 0x84, 0x84, 0xA3, *Array(500) { 1 }), now)?.parts.orEmpty().size < 5, true)

    // One-time codes.
    for ((text, code) in listOf(
        "Your verification code is 482913. Don't share it." to "482913",
        "G-712345 is your Google verification code." to "712345",
        "123-456 is your code for Discord" to "123456",
        "Use code 8841 to log in. Expires in 10 minutes." to "8841",
        "Dein Bestätigungscode lautet 90210" to "90210",
        "Ihre TAN: 553201 für 1250,00 EUR" to "553201",
        "Your code: 2026" to "2026",
        "您的验证码是 551234" to "551234",
        "Chase: verify the $1500 payment to card ending in 4821. Code 771204" to "771204",
        "Your order 12345 has shipped" to null,
        "Lunch at 1230?" to null,
        "Call 5551234 to reset your password" to null,
        "Your code will arrive on 12/05/2026" to null,
        "Pay $4500 with promo code SAVE" to null,
        "Your pin was changed. Questions? Call 1-800-555-1234" to null,
    )) same("code in <$text>", Texts.code(text), code)

    // Web addresses.
    fun link(t: String) = Texts.links(t).map { it.address to it.host }
    same("link", link("See https://example.com/a?b=1. Bye"), listOf("https://example.com/a?b=1" to "example.com"))
    same("bare link", link("go to example.com/x, now"), listOf("https://example.com/x" to "example.com"))
    same("brackets", link("(https://en.wikipedia.org/wiki/A_(b))"), listOf("https://en.wikipedia.org/wiki/A_(b)" to "en.wikipedia.org"))
    same("no links", link("ok.then mail me@example.com at 3.50 or v1.2.com4, e.g. this...thanks"), emptyList<Any>())
    fun warn(t: String) = Texts.links(t).single().let { it.host to (it.warning != null) }
    same("honest", warn("https://www.bank.com"), "www.bank.com" to false)
    same("familiar part", warn("https://www.bank.com@evil.ru/login"), "evil.ru" to true)
    same("backslash", warn("https://evil.ru\\@www.bank.com/"), "evil.ru" to true)
    same("look-alike letters", warn("https://www.аpple.com/").let { it.first.startsWith("www.xn--") to it.second }, true to true)
    same("number", warn("http://192.0.2.7:8080/a"), "192.0.2.7" to true)
    same("short link", warn("bit.ly/abc"), "bit.ly" to true)
    same("wrapped", link("\"example.com\" (www.a.de/b) «x.org» 网址https://c.cn/1"), listOf("https://example.com" to "example.com", "https://www.a.de/b" to "www.a.de", "https://c.cn/1" to "c.cn"))
    same("position", Texts.links("ab https://x.com c").single().let { it.start to it.end }, 3 to 16)
    val long = System.nanoTime()
    Texts.links("a.".repeat(20_000)); Texts.links("a-".repeat(20_000)); Texts.code("code " + "1 ".repeat(20_000)); Texts.code("code ".repeat(5_000) + "1234 ".repeat(5_000))
    same("long texts in time (${(System.nanoTime() - long) / 1_000_000} ms)", System.nanoTime() - long < 3_000_000_000, true)

    // Recipients.
    same("number", Texts.recipient(" +1 (555) 123-4567 "), "+15551234567")
    same("short code", Texts.recipient("72975"), "72975")
    same("mail", Texts.recipient("a@b.example"), "a@b.example")
    for (bad in listOf("", "Anna", "1", "555-CALL", "a@b", "1".repeat(20))) same("not a recipient <$bad>", Texts.recipient(bad), null)
    same("sms address", Texts.smsAddress("smsto:%2B15551234567;5550000?subject=x&body=Hi%20%F0%9F%90%B8+you"), listOf("+15551234567", "5550000") to "Hi 🐸+you")
    same("sms address bare", Texts.smsAddress("sms://123456"), listOf("123456") to "")
    same("sms address broken", Texts.smsAddress("sms:?body=%zz%"), emptyList<String>() to "%zz%")
    same("same number", Texts.sameNumber("+1 555 123 4567", "5551234567"), true)
    same("same number with 0", Texts.sameNumber("+49 151 12345678", "0151 12345678"), true)
    same("other number", Texts.sameNumber("+15551234567", "+25551234567"), false)
    same("short numbers", Texts.sameNumber("72975", "2975"), false)
    if (wrong > 0) { println("$wrong wrong"); kotlin.system.exitProcess(1) }
    println("OK: messages core")
}
