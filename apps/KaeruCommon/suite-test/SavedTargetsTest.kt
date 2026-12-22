// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

private fun same(actual: List<Pair<String, String>>, expected: List<Pair<String, String>>, what: String) {
    check(actual == expected) { "$what: expected <$expected> but was <$actual>" }
}

private fun pick(rows: List<Pair<String, String>>, hostOnly: Boolean) =
    SavedTargets.pick(rows, hostOnly).map { it.key to it.value }

fun main() {
    val rows = listOf(
        "API_TOKEN" to "s3cret",
        "URL" to "https://user@example.com:8443/login",
        "TARGET" to " 10.0.0.5 ",
        "DOMAIN" to "example.com",
        "IFACE" to "wlan0",
    )
    same(pick(rows, true), listOf("TARGET" to "10.0.0.5", "DOMAIN" to "example.com"), "hosts, without the duplicate")
    same(
        pick(rows, false),
        listOf("TARGET" to "10.0.0.5", "DOMAIN" to "example.com", "URL" to "https://user@example.com:8443/login"),
        "full values",
    )
    same(pick(listOf("API_TOKEN" to "s3cret"), false), emptyList(), "custom variables stay out")
    same(pick(listOf("TARGET" to "10.0.0.0/24"), true), emptyList(), "a range is not a host")
    same(pick(listOf("TARGET" to "", "DOMAIN" to "  "), false), emptyList(), "blank")
    println("SavedTargetsTest PASS")
}
