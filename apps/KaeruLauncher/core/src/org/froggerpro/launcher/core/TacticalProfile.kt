// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/** Tactical launcher visibility profiles. Pure visibility filtering only — zero APK mutation. */
enum class TacticalProfile(val id: String, val label: String, val description: String) {
    DAILY("daily", "Daily", "All installed apps visible."),
    TRAVEL("travel", "Travel", "Hides sensitive ops/security apps from the drawer."),
    FIELD("field", "Field", "Shows core ops/comms tools and hides distracting apps.");

    companion object {
        @JvmStatic
        fun fromId(id: String?): TacticalProfile =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DAILY
    }
}

data class TacticalProfileState(
    val active: TacticalProfile = TacticalProfile.DAILY,
    val hiddenPackages: Map<TacticalProfile, Set<String>> = TacticalProfileRules.DEFAULT_HIDDEN,
)

/**
 * Pure-Kotlin rules, validation, and atomic codec/persistence for [TacticalProfile].
 * Never modifies APKs, PackageManager state, or system settings — drawer filtering only.
 */
object TacticalProfileRules {
    private val PACKAGE_RE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private const val MAX_PACKAGES_PER_PROFILE = 512
    private const val MAX_FILE_BYTES = 65_536

    val DEFAULT_HIDDEN: Map<TacticalProfile, Set<String>> = mapOf(
        TacticalProfile.DAILY to emptySet(),
        TacticalProfile.TRAVEL to setOf(
            "org.froggerpro.ryuheart",
            "org.froggerpro.recon",
            "org.froggerpro.sdr",
            "org.froggerpro.osint",
            "org.froggerpro.dolphy",
            "org.froggerpro.drop",
            "org.froggerpro.net",
        ),
        TacticalProfile.FIELD to emptySet(),
    )

    @JvmStatic
    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..255 && PACKAGE_RE.matches(pkg)

    @JvmStatic
    fun requireValidPackageName(pkg: String): String {
        val trimmed = pkg.trim()
        require(isValidPackageName(trimmed)) { "Invalid package name: $pkg" }
        return trimmed
    }

    /** Returns true if [pkg] should remain visible under [state]. */
    @JvmStatic
    fun isVisible(pkg: String, state: TacticalProfileState): Boolean {
        val hidden = state.hiddenPackages[state.active].orEmpty()
        return pkg !in hidden
    }

    /** Filters an arbitrary list of items by package name using [state]. */
    fun <T> filterVisible(items: List<T>, state: TacticalProfileState, pkgOf: (T) -> String): List<T> {
        val hidden = state.hiddenPackages[state.active].orEmpty()
        if (hidden.isEmpty()) return items
        return items.filter { pkgOf(it) !in hidden }
    }

    /** Returns a new state with [pkg] hidden or shown inside [profile] (validated strictly). */
    @JvmStatic
    fun setHidden(
        state: TacticalProfileState,
        profile: TacticalProfile,
        pkg: String,
        hidden: Boolean,
    ): TacticalProfileState {
        val valid = requireValidPackageName(pkg)
        val cur = state.hiddenPackages[profile].orEmpty()
        val next = if (hidden) {
            require(cur.size < MAX_PACKAGES_PER_PROFILE || valid in cur) { "Too many hidden packages" }
            cur + valid
        } else {
            cur - valid
        }
        return state.copy(hiddenPackages = state.hiddenPackages + (profile to next))
    }

    /** Deterministic line-oriented encoding (no external JSON dependency). */
    @JvmStatic
    fun encode(state: TacticalProfileState): String = buildString {
        append("v=1\n")
        append("active=").append(state.active.id).append('\n')
        for (p in TacticalProfile.entries) {
            val pkgs = state.hiddenPackages[p].orEmpty().filter(::isValidPackageName).sorted()
            if (pkgs.isNotEmpty()) {
                append("hide.").append(p.id).append('=').append(pkgs.joinToString(",")).append('\n')
            }
        }
    }

    /** Strict decoder failing safely to defaults on malformed lines or invalid package names. */
    @JvmStatic
    fun decode(raw: String): TacticalProfileState {
        var active = TacticalProfile.DAILY
        val hidden = LinkedHashMap<TacticalProfile, Set<String>>()
        for (p in TacticalProfile.entries) hidden[p] = DEFAULT_HIDDEN[p].orEmpty()
        var sawHeader = false
        for (line in raw.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            val eq = t.indexOf('=')
            if (eq <= 0) continue
            val k = t.substring(0, eq).trim()
            val v = t.substring(eq + 1).trim()
            when {
                k == "v" -> {
                    if (v != "1") return TacticalProfileState()
                    sawHeader = true
                }
                k == "active" -> active = TacticalProfile.fromId(v)
                k.startsWith("hide.") -> {
                    val profId = k.removePrefix("hide.")
                    val prof = TacticalProfile.entries.firstOrNull { it.id == profId } ?: continue
                    val pkgs = if (v.isEmpty()) {
                        emptySet()
                    } else {
                        v.split(',')
                            .map { it.trim() }
                            .filter(::isValidPackageName)
                            .take(MAX_PACKAGES_PER_PROFILE)
                            .toSet()
                    }
                    hidden[prof] = pkgs
                }
            }
        }
        return if (sawHeader) TacticalProfileState(active, hidden) else TacticalProfileState()
    }

    /** Atomically writes [state] to [file] via temp file + fsync + rename (refuses symlinks). */
    @JvmStatic
    fun saveAtomic(file: File, state: TacticalProfileState) {
        val parent = file.parentFile ?: throw IllegalArgumentException("File must have a parent directory")
        if (!parent.exists()) parent.mkdirs()
        val encoded = encode(state).toByteArray(StandardCharsets.UTF_8)
        require(encoded.size <= MAX_FILE_BYTES) { "Profile state too large" }
        val tmp = File(parent, ".${file.name}.tmp")
        if (file.toPath().toFile().exists() && java.nio.file.Files.isSymbolicLink(file.toPath())) {
            throw IllegalStateException("Refusing symlink at ${file.name}")
        }
        FileOutputStream(tmp).use { out ->
            out.write(encoded)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IllegalStateException("Failed to atomically replace ${file.name}")
        }
    }

    /** Reads [file] safely (returns default state if missing, symlinked, oversized, or corrupt). */
    @JvmStatic
    fun loadSafe(file: File): TacticalProfileState {
        if (!file.exists() || java.nio.file.Files.isSymbolicLink(file.toPath())) return TacticalProfileState()
        if (file.length() > MAX_FILE_BYTES) return TacticalProfileState()
        return runCatching { decode(file.readText(StandardCharsets.UTF_8)) }.getOrDefault(TacticalProfileState())
    }
}
