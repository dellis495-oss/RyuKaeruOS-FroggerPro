// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

private fun eqK(expected: Any?, actual: Any?, msg: String) {
    if (expected != actual) throw AssertionError("$msg: expected=$expected actual=$actual")
}

object ShortcutCodecTest {
    fun roundTrip() {
        val list = listOf(Shortcut("$ kali", "shell:kali"), Shortcut("tab\there\nnew\\line", "app:a/b.C"))
        eqK(list, ShortcutCodec.decode(ShortcutCodec.encode(list)), "round trip with escapes")
        eqK(emptyList<Shortcut>(), ShortcutCodec.decode(ShortcutCodec.encode(emptyList())), "empty list stays empty")
    }

    fun defaultsAndGarbage() {
        eqK(ShortcutCodec.DEFAULTS, ShortcutCodec.decode(null), "null → defaults")
        eqK(listOf(Shortcut("$ kali", "shell:kali"), Shortcut("$ blackarch", "shell:blackarch"), Shortcut("$ alpine", "shell:alpine")), ShortcutCodec.DEFAULTS, "defaults")
        eqK(listOf(Shortcut("ok", "shell")), ShortcutCodec.decode("v1\nok\tshell\tEXTRA\n\tnolabel\nnoaction\t\njunk"), "skip bad lines, ignore extra fields")
        eqK(ShortcutCodec.DEFAULTS, ShortcutCodec.decode("not a shortcut file"), "no header → defaults")
    }

    fun bridgeSyntax() {
        for (ok in listOf("shell", "shell:kali", "role:RED", "osmode:hardened", "tool:nmap", "fav:a1"))
            eqK(true, BridgeSyntax.isSendable(ok), "sendable $ok")
        for (bad in listOf("burn", "BURN", "shell:debian", "role:red", "role:../x", "tool:", "fav:x/y", "", "app:x"))
            eqK(false, BridgeSyntax.isSendable(bad), "not sendable '$bad'")
    }
}

fun main() {
    ShortcutCodecTest.roundTrip()
    ShortcutCodecTest.defaultsAndGarbage()
    ShortcutCodecTest.bridgeSyntax()
}
