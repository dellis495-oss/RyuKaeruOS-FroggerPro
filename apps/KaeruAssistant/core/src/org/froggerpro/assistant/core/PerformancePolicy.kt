// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Pure policy for system-wide performance profiles, automatic game detection and
 * per-app soft frame-rate hints.
 *
 * Physical display mode stays locked at 120 Hz on FroggerPro so optical UDFPS
 * local high-brightness timing is never disrupted.
 */
object PerformancePolicy {
    enum class RefreshHint(val id: String, val label: String, val softFps: Int) {
        AUTO("AUTO", "Auto", 0),
        HIGH("HIGH", "120 Hz (Soft)", 120),
        STANDARD("STANDARD", "60 Hz (Soft)", 60),
        SAVER("SAVER", "Low (Saver)", 48),
        ;

        companion object {
            fun fromId(raw: String?): RefreshHint =
                entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
        }
    }

    enum class SystemProfile(
        val id: String,
        val threads: Int,
        val outputTokens: Int,
        val gameMode: String,
        val defaultHint: RefreshHint,
    ) {
        DAILY("Daily", 3, 384, "standard", RefreshHint.AUTO),
        GAMING("Gaming", 1, 192, "performance", RefreshHint.HIGH),
        TRAVEL("Travel", 2, 256, "standard", RefreshHint.STANDARD),
        SAVER("Saver", 1, 128, "battery", RefreshHint.SAVER),
        ;

        companion object {
            fun fromId(raw: String?): SystemProfile? =
                entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
        }
    }

    data class Signals(
        val thermalStatus: Int,
        val powerSave: Boolean,
        val batteryPct: Int,
        val charging: Boolean,
        val foregroundIsGame: Boolean = false,
    )

    private const val THERMAL_MODERATE = 2

    fun resolveProfile(selected: String?, signals: Signals): SystemProfile {
        if (signals.thermalStatus >= THERMAL_MODERATE || signals.powerSave) {
            return SystemProfile.SAVER
        }
        SystemProfile.fromId(selected)?.let { return it }
        return when {
            signals.foregroundIsGame -> SystemProfile.GAMING
            signals.batteryPct in 0..20 -> SystemProfile.SAVER
            signals.batteryPct in 21..40 && !signals.charging -> SystemProfile.TRAVEL
            else -> SystemProfile.DAILY
        }
    }

    fun resolveAppHint(
        packageName: String,
        profile: SystemProfile,
        overrides: Map<String, RefreshHint>,
        constrained: Boolean,
    ): RefreshHint {
        if (constrained) return RefreshHint.SAVER
        overrides[packageName]?.takeIf { it != RefreshHint.AUTO }?.let { return it }
        if (profile.defaultHint != RefreshHint.AUTO) return profile.defaultHint
        return if (packageName.removeSuffix(".standalone") in setOf("org.froggerpro.privacyaudit", "org.froggerpro.assistant")) {
            RefreshHint.STANDARD
        } else {
            RefreshHint.AUTO
        }
    }

    fun encodeOverrides(overrides: Map<String, RefreshHint>): String =
        overrides.entries
            .filter { it.key.isNotBlank() && it.value != RefreshHint.AUTO }
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value.id}" }

    fun decodeOverrides(raw: String?): Map<String, RefreshHint> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, RefreshHint>()
        for (part in raw.split(',')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val pkg = part.substring(0, eq).trim()
            val hint = RefreshHint.fromId(part.substring(eq + 1))
            if (pkg.isNotEmpty() && hint != RefreshHint.AUTO) out[pkg] = hint
        }
        return out
    }
}
