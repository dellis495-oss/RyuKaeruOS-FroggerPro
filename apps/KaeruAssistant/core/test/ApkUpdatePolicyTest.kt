// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertUpdate(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object ApkUpdatePolicyTest {
    private val installed = ApkUpdatePolicy.InstalledPackage(
        packageName = "org.froggerpro.files",
        versionCode = 38L,
        versionName = "1.0.1",
        signerDigests = setOf("aabbcc"),
    )

    private fun candidate(
        pkg: String = "org.froggerpro.files",
        code: Long = 39L,
        signers: Set<String> = setOf("aabbcc"),
        debuggable: Boolean = false,
    ) = ApkUpdatePolicy.CandidateApk(
        packageName = pkg,
        versionCode = code,
        versionName = "1.0.2",
        signerDigests = signers,
        debuggable = debuggable,
        sha256 = "deadbeef",
        sizeBytes = 1024L,
    )

    fun approvesMatchingNewerRelease() {
        val v = ApkUpdatePolicy.verify(installed, candidate())
        assertUpdate(v is ApkUpdatePolicy.Verdict.Approved, "expected approval: $v")
    }

    fun rejectsMismatchedSigner() {
        val v = ApkUpdatePolicy.verify(installed, candidate(signers = setOf("112233")))
        assertUpdate(v is ApkUpdatePolicy.Verdict.Rejected, "expected signer rejection: $v")
    }

    fun rejectsDowngradeOrEqualVersion() {
        assertUpdate(ApkUpdatePolicy.verify(installed, candidate(code = 38L)) is ApkUpdatePolicy.Verdict.Rejected, "equal rejected")
        assertUpdate(ApkUpdatePolicy.verify(installed, candidate(code = 37L)) is ApkUpdatePolicy.Verdict.Rejected, "downgrade rejected")
    }

    fun rejectsDebuggableAndNonRomPackages() {
        assertUpdate(ApkUpdatePolicy.verify(installed, candidate(debuggable = true)) is ApkUpdatePolicy.Verdict.Rejected, "debug rejected")
        assertUpdate(
            ApkUpdatePolicy.verify(installed, candidate(pkg = "org.froggerpro.files.standalone")) is ApkUpdatePolicy.Verdict.Rejected,
            "standalone rejected",
        )
        assertUpdate(
            ApkUpdatePolicy.verify(installed, candidate(pkg = "com.example.other")) is ApkUpdatePolicy.Verdict.Rejected,
            "third-party rejected",
        )
        assertUpdate(
            ApkUpdatePolicy.verify(null, candidate()) is ApkUpdatePolicy.Verdict.Rejected,
            "uninstalled rejected",
        )
    }

    fun standaloneTakesOnlyItsOwnFlavour() {
        val own = installed.copy(packageName = "org.froggerpro.files.standalone")
        assertUpdate(
            ApkUpdatePolicy.verify(own, candidate(pkg = own.packageName), standalone = true) is ApkUpdatePolicy.Verdict.Approved,
            "own flavour approved",
        )
        assertUpdate(ApkUpdatePolicy.verify(installed, candidate(), standalone = true) is ApkUpdatePolicy.Verdict.Rejected, "ROM app rejected")
        assertUpdate(
            ApkUpdatePolicy.verify(own, candidate(pkg = own.packageName, signers = setOf("112233")), standalone = true)
                is ApkUpdatePolicy.Verdict.Rejected,
            "wrong signer rejected",
        )
    }
}

fun main() {
    ApkUpdatePolicyTest.approvesMatchingNewerRelease()
    ApkUpdatePolicyTest.rejectsMismatchedSigner()
    ApkUpdatePolicyTest.rejectsDowngradeOrEqualVersion()
    ApkUpdatePolicyTest.rejectsDebuggableAndNonRomPackages()
    ApkUpdatePolicyTest.standaloneTakesOnlyItsOwnFlavour()
}
