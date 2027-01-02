// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.phone.core

import java.text.Normalizer

/** What was typed on the keypad. */
sealed interface Typed {
    data object Nothing : Typed
    data class Number(val number: String) : Typed
    /** *#*#4636#*#* opens hidden pages of the system. */
    data class Secret(val code: String) : Typed
    /** *#06# shows the serial numbers of the phone. */
    data object Serial : Typed
}

object Dial {
    private val marks = Regex("\\p{M}+")
    private const val KEYS = "22233344455566677778889999"

    fun digits(s: String) = s.filter(Char::isDigit)

    /** Only what a phone can dial. "," waits two seconds, ";" waits for the owner. */
    fun clean(s: String): String = buildString {
        for (c in s) when {
            c in '0'..'9' || c == '*' || c == '#' || c == ',' || c == ';' -> append(c)
            c.isDigit() -> append(Character.digit(c, 10)) // digits of other scripts
            c == '+' && isEmpty() -> append(c)
            c == 'p' || c == 'P' -> append(',')
            c == 'w' || c == 'W' -> append(';')
        }
    }.take(100)

    /** The number another app hands over, cleaned the same way for showing and dialling. */
    fun fromTel(part: String): String {
        val main = part.substringBefore(";ext=").substringBefore(";phone-context").substringBefore(";isub")
        val extension = if (";ext=" in part) part.substringAfter(";ext=").substringBefore(';') else ""
        return clean(main) + if (extension.isEmpty()) "" else "," + clean(extension)
    }

    fun typed(s: String): Typed {
        val t = clean(s)
        Regex("\\*#\\*#(\\d{1,12})#\\*#\\*").matchEntire(t)?.let { return Typed.Secret(it.groupValues[1]) }
        return if (t == "*#06#") Typed.Serial else if (t.none(Char::isDigit)) Typed.Nothing else Typed.Number(t)
    }

    /** A code for the network, such as *100#. It may change settings like call forwarding. */
    fun isCode(number: String) = number.length > 2 && number.first() in "*#" && number.last() == '#'

    private fun keys(name: String): List<String> = Normalizer.normalize(name, Normalizer.Form.NFD).replace(marks, "").lowercase().replace("ß", "ss").replace("ø", "o").replace("ł", "l").replace("æ", "ae")
        .split(' ', '-', '.', ',', '(', ')', '\'', '’').map { w -> w.mapNotNull { c -> if (c in 'a'..'z') KEYS[c - 'a'] else if (c in '0'..'9') c else null }.joinToString("") }.filter { it.isNotEmpty() }

    /**
     * How well a contact fits the digits: 0 the name starts with them, 1 a later word does, 2 the first letters of the words, 3 the number has them.
     * -1 when nothing fits.
     */
    fun fits(name: String, number: String, typed: String): Int {
        val d = digits(typed)
        if (d.isEmpty()) return -1
        if (typed.none { it in "+*#" }) {
            val words = keys(name)
            for (i in words.indices) if (words.drop(i).joinToString("").startsWith(d)) return if (i == 0) 0 else 1
            if (d.length > 1 && words.joinToString("") { it.take(1) }.startsWith(d)) return 2
        }
        val n = digits(number)
        return if (d in n || (d.startsWith("0") && d.length > 3 && !d.startsWith("00") && d.drop(1) in n)) 3 else -1
    }

    fun sameNumber(a: String, b: String): Boolean {
        if ('@' in a || '@' in b) return a.equals(b, true)
        val x = digits(a); val y = digits(b)
        if (x == y) return x.isNotEmpty()
        if (a.trim().startsWith("+") && b.trim().startsWith("+")) return false
        return x.length >= 9 && y.length >= 9 && x.takeLast(9) == y.takeLast(9)
    }

    fun time(seconds: Long): String {
        val s = maxOf(0, seconds)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

/** One finished call. [type] as in Android's call list. */
class Past(val id: Long, val number: String, val hidden: Int, val type: Int, val at: Long, val seconds: Long, val account: String, val isNew: Boolean)

object History {
    /** Calls in a row with the same number become one line, newest first. */
    fun group(calls: List<Past>): List<List<Past>> {
        val out = ArrayList<ArrayList<Past>>()
        for (c in calls) {
            val last = out.lastOrNull()?.first()
            if (last != null && last.hidden == c.hidden && (if (c.number.isEmpty()) last.number.isEmpty() else Dial.sameNumber(last.number, c.number) || last.number == c.number)) out.last() += c else out += arrayListOf(c)
        }
        return out
    }
}

/** The phases of a call this app tells apart. */
enum class Phase { CHOOSE, CALLING, RINGING, ACTIVE, HELD, ENDING, ENDED }

object Stage {
    private val order = listOf(Phase.CHOOSE, Phase.RINGING, Phase.CALLING, Phase.ACTIVE, Phase.HELD, Phase.ENDING, Phase.ENDED)

    /** Which call the screen is about. The others are shown as a line below. */
    fun <T> front(calls: List<T>, phase: (T) -> Phase): T? = calls.minByOrNull { order.indexOf(phase(it)) }

    /** True when the phone is at the ear, so the screen must go dark and ignore touches. */
    fun atEar(phases: List<Phase>, earpiece: Boolean) = earpiece && phases.none { it == Phase.RINGING || it == Phase.CHOOSE } && phases.any { it == Phase.CALLING || it == Phase.ACTIVE || it == Phase.HELD }
}
