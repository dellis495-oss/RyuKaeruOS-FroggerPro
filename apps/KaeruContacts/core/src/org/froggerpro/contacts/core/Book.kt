// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.contacts.core

import java.text.Normalizer

object Book {
    /** Letters without accents and case, so "joerg" does not matter but "Jörg" is found by "jorg". */
    fun simple(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase().replace("ß", "ss").replace("ø", "o").replace("ł", "l")
    private val marks = Regex("\\p{M}+")

    fun digits(s: String) = s.filter(Char::isDigit)

    /** Every word typed must begin a word of the name, or the digits must be part of a number. */
    fun matches(name: String, more: List<String>, numbers: List<String>, typed: String): Boolean {
        val want = simple(typed).split(' ', ',').filter { it.isNotEmpty() }
        if (want.isEmpty()) return true
        val have = (more + name).flatMap { simple(it).split(' ', ',', '-', '.', '@', '(', ')') }.filter { it.isNotEmpty() }
        if (want.all { w -> have.any { it.startsWith(w) } }) return true
        // Chinese, Japanese and Korean names have no spaces between their parts.
        if (typed.any { it.code >= 0x2E80 } && simple(name).contains(simple(typed).trim())) return true
        val d = digits(typed)
        return d.length >= 2 && typed.none(Char::isLetter) && numbers.any { d in digits(it) }
    }

    /** The heading a name stands under. */
    fun letter(name: String): String {
        val c = simple(name).firstOrNull { !it.isWhitespace() } ?: return "#"
        return if (c.isLetter()) c.uppercase() else "#"
    }

    fun sameNumber(a: String, b: String): Boolean {
        val x = digits(a); val y = digits(b)
        if (x == y) return x.isNotEmpty()
        if (a.trim().startsWith("+") && b.trim().startsWith("+")) return false
        return x.length >= 9 && y.length >= 9 && x.takeLast(9) == y.takeLast(9)
    }

    /** True when [card] would add nothing: the same name is there with all its numbers and addresses. */
    fun known(card: Card, name: String, phones: List<String>, emails: List<String>): Boolean =
        simple(card.shownName).trim() == simple(name).trim() &&
            card.phones.all { c -> phones.any { sameNumber(it, c.value) } } && card.emails.all { c -> emails.any { it.equals(c.value, true) } }
}
