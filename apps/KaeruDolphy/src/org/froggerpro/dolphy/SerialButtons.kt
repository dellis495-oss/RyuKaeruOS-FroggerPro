// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.dolphy

import java.util.Base64

/** A serial command you saved. [hex] sends the bytes as written, without a line ending. */
data class SerialButton(val label: String, val command: String, val hex: Boolean)

object SerialButtons {
    const val MAX = 40

    /** Why this cannot be saved, or null when it is fine. */
    fun problem(b: SerialButton): String? = when {
        b.command.isBlank() -> "Type a command first"
        b.hex && UartEngine.parseHexTx(b.command) == null -> "Hex must look like AA 55 0D"
        else -> null
    }

    /** Adds a button; the same label again replaces the older one. */
    fun save(list: List<SerialButton>, b: SerialButton): List<SerialButton> {
        val clean = b.copy(label = b.label.trim().ifEmpty { b.command.trim() })
        val at = list.indexOfFirst { it.label == clean.label }
        return if (at >= 0) list.toMutableList().also { it[at] = clean } else (list + clean).takeLast(MAX)
    }

    fun encode(list: List<SerialButton>): String =
        list.joinToString("\n") { "${b64(it.label)}\t${b64(it.command)}\t${if (it.hex) 1 else 0}" }

    fun decode(text: String?): List<SerialButton> = text.orEmpty().lines().mapNotNull { line ->
        runCatching {
            val (label, command, hex) = line.split('\t')
            SerialButton(unb64(label), unb64(command), hex == "1")
        }.getOrNull()
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun unb64(s: String) = String(Base64.getDecoder().decode(s))
}
