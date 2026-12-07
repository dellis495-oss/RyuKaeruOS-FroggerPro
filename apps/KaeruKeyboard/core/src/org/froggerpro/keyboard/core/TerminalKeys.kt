// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

enum class TermKey(val label: String, val longLabel: String?) {
    CTRL("Ctrl", null),
    ALT("Alt", null),
    ESC("Esc", null),
    TAB("Tab", null),
    LEFT("←", "Home"),
    DOWN("↓", "PgDn"),
    UP("↑", "PgUp"),
    RIGHT("→", "End"),
    PIPE("|", "&"),
    TILDE("~", "`"),
    SLASH("/", "\\"),
    DASH("-", "_"),
}

sealed class Output {
    data class Text(val s: String) : Output()
    data class Key(val keyCode: Int, val meta: Int) : Output()
}
