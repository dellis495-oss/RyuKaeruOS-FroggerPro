// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

enum class TerminalOverride { AUTO, FORCE_ON, FORCE_OFF }

object TerminalDetector {
    // Plain android.text.InputType constants so core stays Android-free.
    const val TYPE_NULL = 0x00000000
    const val TYPE_MASK_CLASS = 0x0000000F
    const val TYPE_MASK_VARIATION = 0x00000FF0
    const val TYPE_MASK_FLAGS = 0x00FFF000
    const val TYPE_CLASS_TEXT = 0x00000001
    const val TYPE_CLASS_NUMBER = 0x00000002
    const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000E0
    const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010
    const val TYPE_TEXT_FLAG_NO_SUGGESTIONS = 0x00080000

    val TERMINAL_PACKAGES: Set<String> = setOf(
        "org.froggerpro.ryuheart",
        "com.termux",
        "org.connectbot",
        "com.sonelli.juicessh",
    )

    fun isRealPassword(inputType: Int): Boolean {
        val cls = inputType and TYPE_MASK_CLASS
        val variation = inputType and TYPE_MASK_VARIATION
        return (cls == TYPE_CLASS_TEXT &&
            (variation == TYPE_TEXT_VARIATION_PASSWORD || variation == TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == TYPE_CLASS_NUMBER && variation == TYPE_NUMBER_VARIATION_PASSWORD)
    }

    @JvmOverloads
    fun isTerminal(
        inputType: Int,
        packageName: String?,
        override: TerminalOverride,
        autoDetect: Boolean = true,
    ): Boolean {
        // Real password fields always stay password mode, even in terminal apps or with FORCE_ON.
        if (isRealPassword(inputType)) return false

        return when (override) {
            TerminalOverride.FORCE_ON -> true
            TerminalOverride.FORCE_OFF -> false
            TerminalOverride.AUTO -> {
                if (!autoDetect) return false
                if (inputType == TYPE_NULL) return true
                val cls = inputType and TYPE_MASK_CLASS
                val variation = inputType and TYPE_MASK_VARIATION
                val flags = inputType and TYPE_MASK_FLAGS
                if (cls == TYPE_CLASS_TEXT &&
                    variation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
                    (flags and TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
                ) {
                    return true
                }
                packageName != null && packageName in TERMINAL_PACKAGES
            }
        }
    }
}
