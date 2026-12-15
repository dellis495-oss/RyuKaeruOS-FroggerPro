// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Pure verification policy for individual first-party Kaeru APK updates.
 * Enforces package allowlist, non-debuggable builds, exact signer match and monotonic versionCode.
 */
object ApkUpdatePolicy {
    const val FIRST_PARTY_PREFIX = "org.froggerpro."

    data class InstalledPackage(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val signerDigests: Set<String>,
    )

    data class CandidateApk(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val signerDigests: Set<String>,
        val debuggable: Boolean,
        val sha256: String,
        val sizeBytes: Long,
    )

    sealed class Verdict {
        data class Approved(val summary: String) : Verdict()
        data class Rejected(val reason: String) : Verdict()
    }

    fun isFirstPartyRomPackage(packageName: String): Boolean {
        if (!packageName.startsWith(FIRST_PARTY_PREFIX)) return false
        if (packageName.endsWith(".standalone")) return false
        val suffix = packageName.removePrefix(FIRST_PARTY_PREFIX)
        return suffix.isNotEmpty() && suffix.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }
    }

    fun verify(installed: InstalledPackage?, candidate: CandidateApk): Verdict {
        if (!isFirstPartyRomPackage(candidate.packageName)) {
            return Verdict.Rejected("Only ROM-bundled org.froggerpro.* packages are supported here.")
        }
        if (candidate.debuggable) {
            return Verdict.Rejected("Rejected: candidate APK has debuggable enabled.")
        }
        if (candidate.signerDigests.isEmpty()) {
            return Verdict.Rejected("Rejected: candidate APK has no verified signing certificate.")
        }
        if (installed == null) {
            return Verdict.Rejected("Rejected: ${candidate.packageName} is not currently installed.")
        }
        if (installed.packageName != candidate.packageName) {
            return Verdict.Rejected("Rejected: package mismatch (${candidate.packageName} != ${installed.packageName}).")
        }
        if (installed.signerDigests.isEmpty() || installed.signerDigests != candidate.signerDigests) {
            return Verdict.Rejected("Rejected: signing certificate does not match the installed ROM package.")
        }
        if (candidate.versionCode <= installed.versionCode) {
            return Verdict.Rejected(
                "Rejected: version ${candidate.versionName} (${candidate.versionCode}) is not newer than installed ${installed.versionName} (${installed.versionCode}).",
            )
        }
        return Verdict.Approved(
            "${candidate.packageName}: ${installed.versionName} (${installed.versionCode}) -> ${candidate.versionName} (${candidate.versionCode})",
        )
    }
}
