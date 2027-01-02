// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo.core

import java.util.Base64

/**
 * What one person hands the other, once: where the phone is ([host], without ".onion"), the secret that proves
 * who is calling ([key]) and the key without which Tor does not even tell whether the phone is there ([door]).
 */
class Invite(val host: String, val key: ByteArray, val door: ByteArray) {
    init { require(isHost(host) && key.size == 32 && door.size == 32) { "bad invite" } }

    fun text(): String = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1) + Base32.decode(host)!! + key + door)

    companion object {
        const val PREFIX = "kaeruecho:"

        fun parse(text: String): Invite? = runCatching {
            val t = text.trim()
            if (!t.startsWith(PREFIX) || t.length > 300) return null
            val b = Base64.getUrlDecoder().decode(t.substring(PREFIX.length))
            if (b.size != 1 + 35 + 64 || b[0].toInt() != 1) return null
            Invite(Base32.encode(b.copyOfRange(1, 36)), b.copyOfRange(36, 68), b.copyOfRange(68, 100))
        }.getOrNull()

        /** A version 3 onion address. Tor checks the rest of it. */
        fun isHost(h: String) = h.length == 56 && Base32.decode(h)?.last()?.toInt() == 3
    }
}

/** Base32 as Tor writes it: small letters, nothing at the end. */
object Base32 {
    private const val SIGNS = "abcdefghijklmnopqrstuvwxyz234567"

    fun encode(b: ByteArray) = buildString {
        var bits = 0
        var n = 0
        for (x in b) {
            bits = (bits shl 8) or (x.toInt() and 255); n += 8
            while (n >= 5) { n -= 5; append(SIGNS[(bits shr n) and 31]) }
            bits = bits and ((1 shl n) - 1)
        }
        if (n > 0) append(SIGNS[(bits shl (5 - n)) and 31])
    }

    fun decode(s: String): ByteArray? {
        val out = ByteArray(s.length * 5 / 8)
        var bits = 0
        var n = 0
        var at = 0
        for (c in s) {
            val v = SIGNS.indexOf(c)
            if (v < 0) return null
            bits = (bits shl 5) or v; n += 5
            if (n >= 8) { n -= 8; out[at++] = (bits shr n).toByte(); bits = bits and ((1 shl n) - 1) }
        }
        return if (bits == 0) out else null
    }
}
