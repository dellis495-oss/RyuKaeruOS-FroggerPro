// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone.core

import kotlin.random.Random

private var wrong = 0
private fun same(what: String, got: Any?, want: Any?) { if (got != want) { println("WRONG $what: got <$got>, want <$want>"); wrong++ } }

fun main() {
    for ((s, w) in listOf("+1 (555) 010-0100" to "+15550100100", "555p12w3" to "555,12;3", "1+2" to "12", "٠١٢" to "012", "abc" to "", "*#06#" to "*#06#")) same("clean $s", Dial.clean(s), w)
    same("tel", listOf("+1-555-0100;ext=12", "555;phone-context=+1", "911").map(Dial::fromTel), listOf("+15550100,12", "555", "911"))
    same("typed", listOf("*#*#4636#*#*", "*#06#", "", "**", "112", "*100#").map(Dial::typed), listOf(Typed.Secret("4636"), Typed.Serial, Typed.Nothing, Typed.Nothing, Typed.Number("112"), Typed.Number("*100#")))
    same("codes", listOf("*100#", "**21*555#", "#31#555", "555#", "*#").map(Dial::isCode), listOf(true, true, false, false, false))
    for ((typed, w) in listOf("56" to 0, "5674" to 0, "6855" to 1, "58" to 0, "15550" to 3, "0155" to 3, "999" to -1, "+1555" to 3, "" to -1, "586" to 2, "1" to 3)) same("Jörg von Müller <$typed>", Dial.fits("Jörg von Müller", "+1 555 010 0100", typed), if (typed == "58") 2 else w)
    same("own digits", Dial.fits("Taxi 24", "555", "829424"), 0); same("across words", Dial.fits("Jo Ann", "", "56266"), 0)
    same("leading zero", Dial.fits("X", "+49 151 2345678", "015123"), 3)
    same("other script", Dial.fits("安藤", "555", "2"), -1)
    same("same", listOf("+15550100100" to "555-010-0100", "+15550100100" to "+445550100100", "911" to "911", "" to "", "a@b.c" to "A@b.c").map { Dial.sameNumber(it.first, it.second) }, listOf(true, false, true, false, true))
    same("time", listOf(0L, 65, 3661, -4).map(Dial::time), listOf("0:00", "1:05", "1:01:01", "0:00"))
    fun p(n: String, hidden: Int = 1) = Past(0, n, hidden, 1, 0, 0, "", false)
    same("groups", History.group(listOf(p("+15550100100"), p("5550100100"), p("911"), p("", 2), p("", 2), p("", 3), p("911"))).map { it.size }, listOf(2, 1, 2, 1, 1))
    fun front(vararg x: Phase) = Stage.front(x.toList()) { it }
    same("front", listOf(front(), front(Phase.ACTIVE, Phase.RINGING), front(Phase.HELD, Phase.ACTIVE), front(Phase.HELD, Phase.CALLING), front(Phase.ENDED, Phase.HELD)), listOf(null, Phase.RINGING, Phase.ACTIVE, Phase.CALLING, Phase.HELD))
    same("ear", listOf(Stage.atEar(listOf(Phase.ACTIVE), true), Stage.atEar(listOf(Phase.ACTIVE), false), Stage.atEar(listOf(Phase.ACTIVE, Phase.RINGING), true), Stage.atEar(emptyList(), true), Stage.atEar(listOf(Phase.ENDED), true)), listOf(true, false, false, false, false))
    // Nothing that can't be dialled may come through, whatever another app sends.
    val r = Random(7)
    repeat(50_000) {
        val s = String(CharArray(r.nextInt(40)) { if (r.nextBoolean()) "+*#,;pw0123456789".random(r) else r.nextInt(0x3000).toChar() })
        val c = Dial.fromTel(s)
        if (c.any { it !in "+*#,;0123456789" } || c.lastIndexOf('+') > 0 || Dial.clean(c) != c) same("dialled <$s>", c, "only digits")
        Dial.fits(s, s, c); Dial.typed(s)
    }
    if (wrong > 0) { println("$wrong wrong"); kotlin.system.exitProcess(1) }
    println("OK: phone core")
}
