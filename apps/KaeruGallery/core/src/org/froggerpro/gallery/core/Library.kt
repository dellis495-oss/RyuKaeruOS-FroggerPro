// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Media(
    val id: Long,
    val video: Boolean,
    val name: String,
    val mime: String,
    val size: Long,
    val takenMs: Long,
    val durationMs: Long,
    val albumId: Long,
    val album: String,
    val favorite: Boolean = false,
    val trashed: Boolean = false,
)

data class Album(val id: Long, val name: String, val cover: Media, val count: Int)

object Library {
    /** Newest day first; inside a day the order of [items] stays. */
    fun byDay(items: List<Media>, zone: ZoneId): List<Pair<LocalDate, List<Media>>> =
        items.groupBy { Instant.ofEpochMilli(it.takenMs).atZone(zone).toLocalDate() }
            .toList().sortedByDescending { it.first }

    /** Camera first, then by name. */
    fun albums(items: List<Media>): List<Album> = items.groupBy { it.albumId }
        .map { (id, list) -> Album(id, list.first().album.ifBlank { "Phone storage" }, list.maxBy { it.takenMs }, list.size) }
        .sortedWith(compareByDescending<Album> { it.name.equals("Camera", true) }.thenBy { it.name.lowercase() })

    fun search(items: List<Media>, text: String): List<Media> {
        val words = text.lowercase().split(' ').filter { it.isNotBlank() }
        return items.filter { m -> words.all { it in m.name.lowercase() || it in m.album.lowercase() } }
    }

    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
