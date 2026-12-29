// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

/** Names somebody could register to pass for a domain. Making the list is offline; checking it is not. */
object Lookalikes {
    const val MAX = 120

    data class Candidate(val domain: String, val kind: String)
    data class Result(val domain: String, val kind: String, val state: State)

    enum class State(val word: String) { REGISTERED("registered"), FREE("not found"), UNKNOWN("no answer") }

    /** DNS reply code: 0 means the name exists, 3 that it does not. Everything else says nothing. */
    fun stateOf(dnsStatus: Int?): State = when (dnsStatus) {
        0 -> State.REGISTERED
        3 -> State.FREE
        else -> State.UNKNOWN
    }

    private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "ac", "edu", "or", "ne", "gob", "nom")
    private val ENDINGS = listOf("com", "net", "org", "co", "io", "info", "app", "shop", "online", "xyz", "cm", "om")
    private val SIMILAR = listOf(
        "o" to "0", "l" to "1", "l" to "i", "i" to "l", "i" to "1", "m" to "rn", "rn" to "m", "w" to "vv",
        "e" to "3", "a" to "4", "s" to "5", "g" to "q", "d" to "cl", "u" to "v", "0" to "o", "1" to "l",
    )
    private val ROWS = listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")

    fun generate(input: String): List<Candidate> {
        val host = input.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?')
            .substringAfterLast('@').substringBefore(':').trimEnd('.')
        val parts = host.split('.')
        if (parts.size < 2 || parts.any { !LABEL.matches(it) } || parts.last().all { it.isDigit() }) return emptyList()
        val endingParts = if (parts.size > 2 && parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL) 2 else 1
        val ending = parts.takeLast(endingParts).joinToString(".")
        val name = parts[parts.size - endingParts - 1]
        val self = "$name.$ending"
        val found = LinkedHashMap<String, String>()
        fun add(label: String, kind: String, end: String = ending) {
            val domain = "$label.$end"
            if (domain != self && LABEL.matches(label) && ("--" !in label || label == name)) found.putIfAbsent(domain, kind)
        }
        if (!name.startsWith("xn--")) {
            for ((from, to) in SIMILAR) {
                add(name.replace(from, to), "Looks alike")
                add(name.replaceFirst(from, to), "Looks alike")
            }
            for (i in name.indices) add(name.removeRange(i, i + 1), "Missing letter")
            for (i in 0 until name.length - 1) add(name.substring(0, i) + name[i + 1] + name[i] + name.substring(i + 2), "Swapped letters")
            for (i in name.indices) add(name.substring(0, i + 1) + name.substring(i), "Double letter")
        }
        for (end in ENDINGS) add(name, "Other ending", end)
        if (!name.startsWith("xn--")) {
            for (i in 1 until name.length) add(name.substring(0, i) + "-" + name.substring(i), "Added hyphen")
            for (i in name.indices) for (n in neighbours(name[i])) add(name.replaceRange(i, i + 1, n.toString()), "Wrong key")
        }
        return found.entries.take(MAX).map { Candidate(it.key, it.value) }
    }

    private fun neighbours(c: Char): List<Char> {
        val row = ROWS.firstOrNull { c in it } ?: return emptyList()
        val i = row.indexOf(c)
        return listOfNotNull(row.getOrNull(i - 1), row.getOrNull(i + 1))
    }

    fun csv(results: List<Result>): String =
        "domain,change,state\n" + results.joinToString("") { "${it.domain},${it.kind},${it.state.word}\n" }
}
