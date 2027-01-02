// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ParrotPrivacyTest {
    @Test fun parseStatusReadsExitAndText() {
        assertEquals(AnonState.ACTIVE, PrivacyGate.parseStatus("active\n", 0))
        assertEquals(AnonState.INACTIVE, PrivacyGate.parseStatus("inactive", 1))
        assertEquals(AnonState.UNKNOWN, PrivacyGate.parseStatus("", 127))
        assertEquals(AnonState.UNKNOWN, PrivacyGate.parseStatus("unknown", 2))
    }

    @Test fun cannotStartInDarkOrUnknown() {
        assertFalse(PrivacyGate.canStartAnonSurf(OsMode.DARK, AnonState.INACTIVE))
        assertFalse(PrivacyGate.canStartAnonSurf(null, AnonState.INACTIVE))
        assertFalse(PrivacyGate.canStartAnonSurf(OsMode.OPS, AnonState.UNKNOWN))
        assertTrue(PrivacyGate.canStartAnonSurf(OsMode.OPS, AnonState.INACTIVE))
    }

    @Test fun startBlockedReasonMapping() {
        assertEquals(R.string.parrot_dark_blocked, PrivacyGate.startBlockedReason(OsMode.DARK, AnonState.INACTIVE))
        assertEquals(R.string.parrot_mode_unknown, PrivacyGate.startBlockedReason(null, AnonState.INACTIVE))
        assertEquals(R.string.parrot_state_unknown, PrivacyGate.startBlockedReason(OsMode.OPS, AnonState.UNKNOWN))
        assertNull(PrivacyGate.startBlockedReason(OsMode.OPS, AnonState.INACTIVE))
    }

    @Test fun darkReasonIsTheSpecText() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(
            "Dark mode's kill-switch only lets Tor apps (Veil, Orbot, Tor Browser) and VPNs out, so AnonSurf can't run. Leave Dark mode first.",
            ctx.getString(R.string.parrot_dark_blocked),
        )
    }

    @Test fun onlyActiveBlocksDark() {
        assertTrue(PrivacyGate.needsStopBeforeDark(AnonState.ACTIVE))
        assertFalse(PrivacyGate.needsStopBeforeDark(AnonState.INACTIVE))
        assertFalse(PrivacyGate.needsStopBeforeDark(AnonState.UNKNOWN))
    }
}
