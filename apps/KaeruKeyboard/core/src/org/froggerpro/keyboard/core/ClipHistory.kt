// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.keyboard.core

enum class ClipTtl(val label: String, val durationMs: Long) {
    ONE_MIN("1 min", 60_000L),
    FIVE_MIN("5 min", 300_000L),
    FIFTEEN_MIN("15 min", 900_000L),
    UNTIL_LOCK("Until Lock", Long.MAX_VALUE);

    fun next(): ClipTtl = when (this) {
        ONE_MIN -> FIVE_MIN
        FIVE_MIN -> FIFTEEN_MIN
        FIFTEEN_MIN -> UNTIL_LOCK
        UNTIL_LOCK -> ONE_MIN
    }
}

enum class ClipFilter(val label: String) {
    ALL("All"),
    URLS("URLs"),
    CODE("Code"),
    PINNED("Pinned"),
}

data class ClipEntry(
    val text: String,
    val createdNanos: Long,
    val pinned: Boolean,
)

/** Memory-only clipboard history ring, capped at [max] entries (pinned first, newest first). */
class ClipHistory @JvmOverloads constructor(
    val max: Int = 20,
    private val now: () -> Long = System::nanoTime,
    initialTtl: ClipTtl = ClipTtl.FIVE_MIN,
) {
    private data class Entry(val text: String, val created: Long, var pinned: Boolean = false)
    private val entries = ArrayList<Entry>(max)
    private var ttl: ClipTtl = initialTtl

    private fun ttlNanos(): Long? =
        if (ttl == ClipTtl.UNTIL_LOCK) null else ttl.durationMs * 1_000_000L

    private fun expire() {
        val limit = ttlNanos() ?: return
        val time = now()
        entries.removeAll { !it.pinned && time - it.created >= limit }
    }

    @Synchronized
    fun getTtl(): ClipTtl = ttl

    @Synchronized
    fun setTtl(newTtl: ClipTtl) {
        ttl = newTtl
        expire()
    }

    @Synchronized
    fun offer(text: String, sensitive: Boolean, locked: Boolean, passwordField: Boolean) {
        if (sensitive || locked || passwordField || text.isBlank()) return
        expire()
        val wasPinned = entries.firstOrNull { it.text == text }?.pinned == true
        entries.removeAll { it.text == text }
        entries.add(0, Entry(text, now(), pinned = wasPinned))
        while (entries.size > max) {
            val dropIdx = entries.indexOfLast { !it.pinned }
            if (dropIdx >= 0) {
                entries.removeAt(dropIdx)
            } else {
                entries.removeAt(entries.lastIndex)
            }
        }
    }

    @Synchronized
    fun togglePin(text: String): Boolean {
        expire()
        val entry = entries.firstOrNull { it.text == text } ?: return false
        entry.pinned = !entry.pinned
        return entry.pinned
    }

    @Synchronized
    fun isPinned(text: String): Boolean {
        expire()
        return entries.firstOrNull { it.text == text }?.pinned == true
    }

    @Synchronized
    fun remove(text: String): Boolean {
        expire()
        return entries.removeAll { it.text == text }
    }

    @Synchronized
    fun entries(): List<ClipEntry> {
        expire()
        val pinned = ArrayList<ClipEntry>()
        val unpinned = ArrayList<ClipEntry>()
        for (e in entries) {
            val item = ClipEntry(e.text, e.created, e.pinned)
            if (e.pinned) pinned.add(item) else unpinned.add(item)
        }
        pinned.addAll(unpinned)
        return pinned
    }

    @Synchronized
    fun filteredEntries(filter: ClipFilter): List<ClipEntry> {
        val all = entries()
        return when (filter) {
            ClipFilter.ALL -> all
            ClipFilter.URLS -> all.filter { isUrl(it.text) }
            ClipFilter.CODE -> all.filter { isCode(it.text) }
            ClipFilter.PINNED -> all.filter { it.pinned }
        }
    }

    @Synchronized
    fun items(): List<String> = entries().map { it.text }

    @Synchronized
    fun nextExpiryMs(): Long? {
        expire()
        val limit = ttlNanos() ?: return null
        val oldestUnpinned = entries.lastOrNull { !it.pinned } ?: return null
        return ((limit - (now() - oldestUnpinned.created)) / 1_000_000L + 1).coerceAtLeast(1)
    }

    /** Remaining TTL in ms for a specific unpinned clip, or null if pinned / missing / UNTIL_LOCK. */
    @Synchronized
    fun burnRemainingMs(text: String): Long? {
        expire()
        val limit = ttlNanos() ?: return null
        val entry = entries.firstOrNull { it.text == text && !it.pinned } ?: return null
        return ((limit - (now() - entry.created)) / 1_000_000L + 1).coerceAtLeast(1)
    }

    /** Fraction remaining (0f..1f) for the next unpinned clip to burn, or 0f if none / UNTIL_LOCK. */
    @Synchronized
    fun nextExpiryFraction(): Float {
        val rem = nextExpiryMs() ?: return 0f
        if (ttl == ClipTtl.UNTIL_LOCK || ttl.durationMs <= 0L) return 0f
        return (rem.toFloat() / ttl.durationMs.toFloat()).coerceIn(0f, 1f)
    }

    @Synchronized
    fun burnFractionFor(text: String): Float {
        val rem = burnRemainingMs(text) ?: return 0f
        if (ttl == ClipTtl.UNTIL_LOCK || ttl.durationMs <= 0L) return 0f
        return (rem.toFloat() / ttl.durationMs.toFloat()).coerceIn(0f, 1f)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        private val URL_REGEX = Regex("""(?i)(?:https?|ftp|ssh)://\S+|www\.[a-z0-9.-]+\.[a-z]{2,}\S*""")
        private val CODE_TOKENS = listOf(
            "{", "}", ";", "=>", "->", "::", "#!/", "|", "`",
            "sudo ", "git ", "ssh ", "curl ", "docker ", "kubectl ", "adb ",
            "select ", "insert ", "update ", "delete ",
            "def ", "fun ", "class ", "import ", "const ", "let ", "var ", "val ",
        )

        @JvmStatic
        fun isUrl(text: String): Boolean = URL_REGEX.containsMatchIn(text.trim())

        @JvmStatic
        fun isCode(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            val lower = trimmed.lowercase()
            if (CODE_TOKENS.any { lower.contains(it) }) return true
            if (trimmed.startsWith("/") && trimmed.contains('/') && !trimmed.contains(' ')) return true
            return false
        }

        @JvmStatic
        fun toSingleLine(text: String): String =
            text.replace(Regex("""\s*\r?\n\s*|\s*\r\s*"""), " ").trim()

        @JvmStatic
        fun formatCountdown(remainingMs: Long?): String {
            if (remainingMs == null) return "∞"
            val totalSec = if (remainingMs <= 0L) 0L else ((remainingMs + 500L) / 1000L).coerceAtLeast(1L)
            return if (totalSec < 60L) {
                "${totalSec}s"
            } else {
                val mins = totalSec / 60L
                val secs = totalSec % 60L
                "%d:%02d".format(mins, secs)
            }
        }
    }
}
