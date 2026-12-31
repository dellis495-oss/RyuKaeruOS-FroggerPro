// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline Vault Security Health & Reuse Auditor matching Python kaeru_pass_core.audit_vault_health().
package org.froggerpro.pass.core

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class HealthEntryRef(
    val id: String,
    val title: String,
)

data class HealthReuseGroup(
    val count: Int,
    val entries: List<HealthEntryRef>,
)

data class HealthWeakEntry(
    val id: String,
    val title: String,
    val bits: Double,
)

data class HealthStaleEntry(
    val id: String,
    val title: String,
    val ageDays: Long,
)

data class VaultHealthReport(
    val score: Int,
    val rating: String,
    val totalEntries: Int,
    val reusedCount: Int,
    val reusedGroups: List<HealthReuseGroup>,
    val weakEntries: List<HealthWeakEntry>,
    val staleEntries: List<HealthStaleEntry>,
    val missingTotpEntries: List<HealthEntryRef>,
    val weakThresholdBits: Double,
    val staleThresholdDays: Int,
    val checkedEpoch: Long,
)

object VaultHealthAudit {
    const val WEAK_ENTROPY_BITS = 50.0
    const val STALE_PASSWORD_DAYS = 180

    private val rng = SecureRandom()

    fun audit(
        vault: PassVault,
        nowEpoch: Long = Instant.now().epochSecond,
        hmacKey: ByteArray? = null,
        weakBits: Double = WEAK_ENTROPY_BITS,
        staleDays: Int = STALE_PASSWORD_DAYS,
    ): VaultHealthReport {
        val thresholdDays = staleDays.coerceAtLeast(1)
        val staleCutoffSec = thresholdDays.toLong() * 86_400L
        val entries = vault.entries
        val total = entries.size
        if (total == 0) {
            return VaultHealthReport(
                score = 100,
                rating = "Strong",
                totalEntries = 0,
                reusedCount = 0,
                reusedGroups = emptyList(),
                weakEntries = emptyList(),
                staleEntries = emptyList(),
                missingTotpEntries = emptyList(),
                weakThresholdBits = weakBits,
                staleThresholdDays = thresholdDays,
                checkedEpoch = nowEpoch,
            )
        }

        val keyBytes = if (hmacKey != null) {
            require(hmacKey.size >= 16) { "Audit HMAC key must be at least 16 bytes" }
            hmacKey.copyOf()
        } else {
            ByteArray(32).also { rng.nextBytes(it) }
        }

        val groupsByTag = LinkedHashMap<String, MutableList<HealthEntryRef>>()
        val weakEntries = ArrayList<HealthWeakEntry>()
        val staleEntries = ArrayList<HealthStaleEntry>()
        val missingTotpEntries = ArrayList<HealthEntryRef>()

        try {
            val mac = Mac.getInstance("HmacSHA256")
            val keySpec = SecretKeySpec(keyBytes, "HmacSHA256")
            mac.init(keySpec)

            for (entry in entries) {
                if (entry.password.isNotEmpty()) {
                    val pwBytes = entry.password.toByteArray(StandardCharsets.UTF_8)
                    val digest = try {
                        mac.reset()
                        mac.doFinal(pwBytes)
                    } finally {
                        pwBytes.fill(0)
                    }
                    val tag = digest.joinToString("") { "%02x".format(it) }
                    digest.fill(0)
                    groupsByTag.getOrPut(tag) { ArrayList() }.add(HealthEntryRef(entry.id, entry.title))
                    val (bits, _) = PasswordGen.estimateEntropy(entry.password)
                    if (bits < weakBits) {
                        weakEntries.add(HealthWeakEntry(entry.id, entry.title, bits))
                    }
                } else {
                    weakEntries.add(HealthWeakEntry(entry.id, entry.title, 0.0))
                }

                val entryEpoch = parseEntryEpoch(entry.updatedUtc)
                if (entryEpoch > 0L && (nowEpoch - entryEpoch) > staleCutoffSec) {
                    val ageDays = (nowEpoch - entryEpoch) / 86_400L
                    staleEntries.add(HealthStaleEntry(entry.id, entry.title, ageDays))
                }

                if (entry.totpUri.isBlank()) {
                    missingTotpEntries.add(HealthEntryRef(entry.id, entry.title))
                }
            }
        } finally {
            keyBytes.fill(0)
        }

        val reusedGroups = groupsByTag.values
            .filter { it.size >= 2 }
            .map { members ->
                val sorted = members.sortedWith(compareBy<HealthEntryRef> { it.title.lowercase() }.thenBy { it.id })
                HealthReuseGroup(count = sorted.size, entries = sorted)
            }
            .sortedWith(
                compareByDescending<HealthReuseGroup> { it.count }
                    .thenBy { it.entries[0].title.lowercase() }
                    .thenBy { it.entries[0].id },
            )
        groupsByTag.clear()

        val sortedWeak = weakEntries.sortedWith(
            compareBy<HealthWeakEntry> { it.bits }.thenBy { it.title.lowercase() }.thenBy { it.id },
        )
        val sortedStale = staleEntries.sortedWith(
            compareByDescending<HealthStaleEntry> { it.ageDays }.thenBy { it.title.lowercase() }.thenBy { it.id },
        )
        val sortedMissingTotp = missingTotpEntries.sortedWith(
            compareBy<HealthEntryRef> { it.title.lowercase() }.thenBy { it.id },
        )

        val reusedCount = reusedGroups.sumOf { it.count }
        val penalty = penaltyPoints(35, reusedCount, total) +
            penaltyPoints(35, sortedWeak.size, total) +
            penaltyPoints(15, sortedStale.size, total) +
            penaltyPoints(15, sortedMissingTotp.size, total)
        val score = (100 - penalty).coerceIn(0, 100)
        val rating = when {
            score >= 85 -> "Strong"
            score >= 65 -> "Good"
            score >= 45 -> "Fair"
            else -> "Weak"
        }

        return VaultHealthReport(
            score = score,
            rating = rating,
            totalEntries = total,
            reusedCount = reusedCount,
            reusedGroups = reusedGroups,
            weakEntries = sortedWeak,
            staleEntries = sortedStale,
            missingTotpEntries = sortedMissingTotp,
            weakThresholdBits = weakBits,
            staleThresholdDays = thresholdDays,
            checkedEpoch = nowEpoch,
        )
    }

    private fun penaltyPoints(weight: Int, count: Int, total: Int): Int {
        if (total <= 0 || count <= 0) return 0
        return (weight * count + (total / 2)) / total
    }

    private fun parseEntryEpoch(rawUtc: String): Long {
        val raw = rawUtc.trim()
        if (raw.isEmpty()) return 0L
        return runCatching { Instant.parse(raw).epochSecond }
            .recoverCatching { OffsetDateTime.parse(raw).toEpochSecond() }
            .recoverCatching { LocalDateTime.parse(raw).toEpochSecond(ZoneOffset.UTC) }
            .getOrDefault(0L)
    }
}
