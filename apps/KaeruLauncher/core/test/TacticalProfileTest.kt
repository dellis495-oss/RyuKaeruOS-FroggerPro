// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

import java.nio.file.Files

fun main() {
    // 1. Package name validation
    check(TacticalProfileRules.isValidPackageName("org.froggerpro.ryuheart"))
    check(TacticalProfileRules.isValidPackageName("com.android.settings"))
    check(!TacticalProfileRules.isValidPackageName(""))
    check(!TacticalProfileRules.isValidPackageName("singleword"))
    check(!TacticalProfileRules.isValidPackageName("../evil.pkg"))
    check(!TacticalProfileRules.isValidPackageName("com.bad;id"))
    check(!TacticalProfileRules.isValidPackageName("123.start.digit"))

    // 2. Default profile visibility filtering
    val sample = listOf("com.android.settings", "org.froggerpro.ryuheart", "org.froggerpro.sdr", "org.froggerpro.notes")
    val dailyState = TacticalProfileState(TacticalProfile.DAILY)
    check(TacticalProfileRules.filterVisible(sample, dailyState) { it } == sample)

    val travelState = TacticalProfileState(TacticalProfile.TRAVEL)
    val travelVisible = TacticalProfileRules.filterVisible(sample, travelState) { it }
    check("org.froggerpro.ryuheart" !in travelVisible)
    check("org.froggerpro.sdr" !in travelVisible)
    check("com.android.settings" in travelVisible)
    check("org.froggerpro.notes" in travelVisible)

    // 3. Mutating hidden packages strictly validates names
    val fieldState = TacticalProfileRules.setHidden(
        TacticalProfileState(TacticalProfile.FIELD),
        TacticalProfile.FIELD,
        "com.example.distraction",
        hidden = true,
    )
    check(!TacticalProfileRules.isVisible("com.example.distraction", fieldState))
    val unhidden = TacticalProfileRules.setHidden(fieldState, TacticalProfile.FIELD, "com.example.distraction", hidden = false)
    check(TacticalProfileRules.isVisible("com.example.distraction", unhidden))
    val badOk = runCatching {
        TacticalProfileRules.setHidden(fieldState, TacticalProfile.FIELD, "bad/pkg", hidden = true)
    }.isFailure
    check(badOk) { "expected invalid package name rejection" }

    // 4. Encode / decode round-trip & malformed fallback
    val enc = TacticalProfileRules.encode(fieldState)
    val dec = TacticalProfileRules.decode(enc)
    check(dec.active == TacticalProfile.FIELD)
    check("com.example.distraction" in dec.hiddenPackages[TacticalProfile.FIELD].orEmpty())
    check(TacticalProfileRules.decode("v=99\nactive=travel\n").active == TacticalProfile.DAILY)
    check(TacticalProfileRules.decode("corrupt junk").active == TacticalProfile.DAILY)

    // 5. Atomic persistence & symlink refusal
    val dir = Files.createTempDirectory("tactical-profile-test").toFile()
    try {
        val file = dir.resolve("tactical_profile.txt")
        TacticalProfileRules.saveAtomic(file, fieldState)
        val loaded = TacticalProfileRules.loadSafe(file)
        check(loaded.active == TacticalProfile.FIELD)
        check("com.example.distraction" in loaded.hiddenPackages[TacticalProfile.FIELD].orEmpty())

        val link = dir.resolve("sym_profile.txt")
        Files.createSymbolicLink(link.toPath(), file.toPath())
        check(TacticalProfileRules.loadSafe(link).active == TacticalProfile.DAILY)
        val symRefused = runCatching { TacticalProfileRules.saveAtomic(link, fieldState) }.isFailure
        check(symRefused) { "expected symlink write refusal" }
    } finally {
        dir.deleteRecursively()
    }
}
