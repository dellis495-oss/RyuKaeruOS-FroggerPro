// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts.core

import java.io.File
import java.util.Base64
import kotlin.random.Random

private var wrong = 0
private fun same(what: String, got: Any?, want: Any?) { if (got != want) { println("WRONG $what: got <$got>, want <$want>"); wrong++ } }

fun main(args: Array<String>) {
    fun android(name: String) = VCard.parse(File(args[0], "$name.vcf").readBytes())
    val files = File(args[0]).listFiles()!!.filter { it.extension == "vcf" }
    same("Android's files", files.size > 30, true)
    for (f in files) same("cards in ${f.name}", VCard.parse(f.readBytes()).isNotEmpty(), f.name !in setOf("v21_im.vcf", "v21_android_custom_prop.vcf")) // these two have neither name nor number
    android("v21_complicated").single().let { c ->
        same("complicated name", c.name, "Joe Due"); same("company", c.company, "Gump Shrimp Co., Sales Dept.;Manager, Fish keeper"); same("title", c.title, "Shrimp Man")
        same("phones", c.phones.map { it.value to it.kind }, listOf("(111) 555-1212" to "work", "(404) 555-1212" to "home", "(404) 555-1212,*#55" to "fax-home", "0311111111" to "mobile", "0322222222" to "", "0333333333" to ""))
        same("photo", (c.photo?.size ?: 0) > 1000, true); same("birthday", c.birthday, "1980-01-01")
    }

    val jpeg = Random(3).nextBytes(5000)
    val apple = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Müller;Zoë;;Dr.;\r\nFN:Dr. Zoë Müller\r\nNICKNAME:Zo\r\nitem1.TEL;type=pref:+49 151 123\r\nitem1.X-ABLabel:Boat\r\nTEL;type=CELL;type=VOICE:0151 999\r\n" +
        "item2.ADR;type=HOME:;;Main St. 5\\, rear;Köln;;50667;Germany\r\nitem2.X-ABLabel:_\$!<Home>!\$_\r\nBDAY:1604-02-29\r\nNOTE:Line one\\nline\r\n  two\\; end\r\nURL:https\\://a.example\r\n" +
        "PHOTO;ENCODING=b;TYPE=JPEG:" + Base64.getEncoder().encodeToString(jpeg).chunked(74).joinToString("\r\n ") + "\r\nEND:VCARD\r\n"
    VCard.parse(apple.toByteArray()).single().let { c ->
        same("Apple name", c.name, "Dr. Zoë Müller"); same("Apple phones", c.phones, listOf(Entry("+49 151 123", "", "Boat"), Entry("0151 999", "mobile")))
        same("Apple address", c.addresses, listOf(Entry("Main St. 5, rear\nKöln, 50667\nGermany", "home"))); same("no year", c.birthday, "--02-29")
        same("note", c.note, "Line one\nline two; end"); same("photo", c.photo?.contentEquals(jpeg), true); same("web", c.websites, listOf("https://a.example")); same("nick", c.nickname, "Zo")
    }
    same("UTF-16", VCard.parse(byteArrayOf(-1, -2) + "BEGIN:VCARD\nFN:Zoë\nEND:VCARD".toByteArray(Charsets.UTF_16LE)).single().name, "Zoë")
    val v4 = VCard.parse("BEGIN:VCARD\nVERSION:4.0\nN:;Ann;;;\nTEL;VALUE=uri;PREF=1;TYPE=\"voice,home\":tel:+1-555-0100;ext=12\nBDAY:--0131\nPHOTO:data:image/png;base64,${Base64.getEncoder().encodeToString(jpeg)}\nPHOTO:https://spy.example/x.jpg\nEND:VCARD".toByteArray()).single()
    same("4.0", listOf(v4.name, v4.phones, v4.birthday, v4.photo?.size), listOf("Ann", listOf(Entry("+1-555-0100,12", "home")), "--01-31", 5000))
    same("no photo from the net", VCard.parse("BEGIN:VCARD\nFN:A\nPHOTO;VALUE=uri:https://spy.example/x.jpg\nEND:VCARD".toByteArray()).single().photo, null)
    same("quoted", VCard.parse("BEGIN:VCARD\nVERSION:2.1\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:M=C3=BCl=\nler;J=C3=B6rg\nTEL;HOME;VOICE:12345\nEND:VCARD".toByteArray()).single().run { name to phones }, "Jörg Müller" to listOf(Entry("12345", "home")))
    same("only a company", VCard.parse("BEGIN:VCARD\nORG:Pizza;\nTEL:5\nEND:VCARD".toByteArray()).single().shownName, "Pizza")
    same("cut off", VCard.parse("BEGIN:VCARD\nFN:Bo\nTEL:12".toByteArray()).single().phones.size, 1)
    same("nothing", VCard.parse("hello".toByteArray()).size + VCard.parse(ByteArray(0)).size, 0)
    for ((s, w) in listOf("19900131" to "1990-01-31", "1990-01-31T00:00:00Z" to "1990-01-31", "1990-13-40" to "", "soon" to "")) same("birthday $s", VCard.birthday(s), w)

    val started = System.nanoTime()
    val random = Random(5)
    val seeds = files.map { it.readBytes() }.filter { it.size in 50..20_000 } + apple.toByteArray()
    repeat(20_000) { i -> val b = seeds[i % seeds.size].copyOf(); repeat(5) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }; VCard.parse(b) }
    VCard.parse(("BEGIN:VCARD\nNOTE;ENCODING=QUOTED-PRINTABLE:" + "a=\n".repeat(300_000) + "\nFN:x\nEND:VCARD").toByteArray())
    VCard.parse(("BEGIN:VCARD\n" + "TEL:1\n".repeat(100_000) + "END:VCARD\n").toByteArray()); VCard.parse("BEGIN:VCARD\n".repeat(200_000).toByteArray())
    val ms = (System.nanoTime() - started) / 1_000_000
    same("damaged and huge files in time ($ms ms)", ms < 20_000, true)

    fun m(typed: String) = Book.matches("Jörg van der Müller", listOf("ACME Corp"), listOf("+49 (151) 1234-567"), typed)
    for (yes in listOf("", "jorg", "Mül", "van jo", "der mull", "acme", "1511234", "151 12")) same("found by <$yes>", m(yes), true)
    for (no in listOf("org", "jorg x", "999", "a1")) same("not found by <$no>", m(no), false)
    same("no spaces", Book.matches("安藤ロイド", emptyList(), emptyList(), "ロイド"), true)
    same("letters", listOf("élan", "Ωmega", "42", "", " bo", "日本").map(Book::letter), listOf("E", "Ω", "#", "#", "B", "日"))
    val card = Card("Ann", listOf(Entry("+15550100100")), listOf(Entry("A@b.example")))
    same("known", Book.known(card, "ann", listOf("(555) 010-0100", "1"), listOf("a@B.example")), true)
    same("new number", Book.known(card, "Ann", listOf("5550100199"), listOf("a@b.example")), false)
    same("other name", Book.known(card, "Anna", listOf("+15550100100"), listOf("a@b.example")), false)
    if (wrong > 0) { println("$wrong wrong"); kotlin.system.exitProcess(1) }
    println("OK: contacts core")
}
