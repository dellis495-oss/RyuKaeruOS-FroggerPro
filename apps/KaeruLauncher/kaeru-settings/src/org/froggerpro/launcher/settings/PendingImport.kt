// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.settings

/**
 * A backup file that has been read and checked but not applied. [replaces] says what [apply] will
 * overwrite, one line each; nothing is written until [apply], which returns a summary.
 */
class PendingImport(val replaces: List<String>, val apply: () -> String) {
    /** The confirmation text shown before [apply]. */
    val message: String
        get() = "This replaces:\n" + replaces.joinToString("\n") { "• $it" } +
            "\n\nHome screen icons and widgets are not restored from the file. This cannot be undone."

    companion object {
        const val TITLE = "Replace launcher settings?"
        const val CONFIRM = "Replace"
    }
}
