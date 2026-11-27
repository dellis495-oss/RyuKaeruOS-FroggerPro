// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.glyph

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationCueTest {
    private fun cue(
        own: Boolean = false, ongoing: Boolean = false, summary: Boolean = false,
        repeat: Boolean = false, importance: Int = NotificationManager.IMPORTANCE_DEFAULT, dndAllows: Boolean = true,
    ) = GlyphNotificationListener.shouldCue(own, ongoing, summary, repeat, importance, dndAllows)

    @Test fun normalNotificationCues() = assertTrue(cue())
    @Test fun highImportanceCues() = assertTrue(cue(importance = NotificationManager.IMPORTANCE_HIGH))
    @Test fun ownIgnored() = assertFalse(cue(own = true))
    @Test fun ongoingIgnored() = assertFalse(cue(ongoing = true))
    @Test fun groupSummaryIgnored() = assertFalse(cue(summary = true))
    @Test fun alertOnceRepeatIgnored() = assertFalse(cue(repeat = true))
    @Test fun silentIgnored() = assertFalse(cue(importance = NotificationManager.IMPORTANCE_LOW))
    @Test fun blockedByDnd() = assertFalse(cue(dndAllows = false))
}
