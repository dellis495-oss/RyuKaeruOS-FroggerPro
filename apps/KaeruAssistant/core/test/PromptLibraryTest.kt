// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

fun main() {
    check(PromptLibrary.ALL.size >= 14)
    val sec = PromptLibrary.filter(category = PromptCategory.SECURITY)
    check(sec.isNotEmpty() && sec.all { it.category == PromptCategory.SECURITY })

    val search = PromptLibrary.filter(query = "regex")
    check(search.any { it.id == "regex_build" })

    val withAttachment = PromptLibrary.filter(hasAttachment = true)
    check(withAttachment.first().prefersAttachment)
}
