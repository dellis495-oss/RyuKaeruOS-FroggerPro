// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossSlotInboxTest {
    @Test
    fun manifestRoundTripAndSha256Verification() {
        val payload = """{"site":"office","rogue":0}""".toByteArray(Charsets.UTF_8)
        val env = CrossSlotInbox.newEnvelope(
            sourceSlot = "linux",
            kind = "recon-baseline",
            title = "Office Wi-Fi Baseline",
            filename = "office baseline.json",
            payload = payload,
            id = "abc123def4567890",
            createdUtc = "2026-12-29T18:00:00Z",
        )
        assertEquals("office_baseline.json", env.filename)
        val json = CrossSlotInbox.toManifestJson(env)
        val parsed = CrossSlotInbox.parseManifest(json)
        assertNotNull(parsed)
        assertEquals(env.id, parsed!!.id)
        assertEquals(env.sourceSlot, parsed.sourceSlot)
        assertEquals(env.sha256, parsed.sha256)
        assertEquals(payload.size.toLong(), parsed.bytes)

        val ok = CrossSlotInbox.verifyEnvelope(parsed, payload)
        assertEquals(true, ok.verified)

        val tampered = CrossSlotInbox.verifyEnvelope(parsed, payload.copyOf().apply { this[0] = 'X'.code.toByte() })
        assertEquals(false, tampered.verified)

        val truncated = CrossSlotInbox.verifyEnvelope(parsed, payload.copyOf(payload.size - 1))
        assertEquals(false, truncated.verified)
    }

    @Test
    fun rejectsTraversalAndMalformedManifests() {
        val badPath = """{"version":1,"id":"1","created_utc":"2026-12-29T00:00:00Z","source_slot":"linux","kind":"note","title":"x","filename":"../secret.txt","sha256":"${"a".repeat(64)}","bytes":4}"""
        assertNull(CrossSlotInbox.parseManifest(badPath))

        val badHash = """{"version":1,"id":"1","created_utc":"2026-12-29T00:00:00Z","source_slot":"linux","kind":"note","title":"x","filename":"ok.txt","sha256":"short","bytes":4}"""
        assertNull(CrossSlotInbox.parseManifest(badHash))

        assertNull(CrossSlotInbox.parseManifest("{not json"))
    }

    @Test
    fun parsesStreamOrderedNewestFirst() {
        val p1 = "hello".toByteArray()
        val p2 = "world!".toByteArray()
        val e1 = CrossSlotInbox.newEnvelope("linux", "note", "Older", "old.md", p1, "1", "2026-12-29T10:00:00Z")
        val e2 = CrossSlotInbox.newEnvelope("linux", "note", "Newer", "new.md", p2, "2", "2026-12-29T12:00:00Z")
        val stream = CrossSlotInbox.toManifestJson(e1) + "\n---KAERU-MANIFEST---\n" + CrossSlotInbox.toManifestJson(e2) + "\n---KAERU-MANIFEST---\n"
        val list = CrossSlotInbox.parseManifestStream(stream)
        assertEquals(2, list.size)
        assertEquals("Newer", list[0].title)
        assertEquals("Older", list[1].title)
        assertFalse(list[0].sha256.isEmpty())
        assertTrue(CrossSlotInbox.verifyEnvelope(list[0], p2).verified == true)
    }
}
