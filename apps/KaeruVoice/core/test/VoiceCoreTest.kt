// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.voice.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCoreTest {
    @Test
    fun wavEncodeAndAnalyze() {
        val wav = VoiceVault.makeTestToneWav(1.0, 440.0, 16000)
        val stats = VoiceVault.analyzeWav(wav, 32)
        assertEquals(16000, stats.sampleRate)
        assertEquals(1, stats.channels)
        assertTrue(stats.durationMs in 980..1020)
        assertTrue(stats.rmsDbfs in -30.0..-3.0)
        assertEquals(32, stats.peaks.size)
        assertTrue(stats.peaks.all { it in 0f..1f })
    }

    @Test
    fun kvocRoundTripAndTamperRejection() {
        val wav = VoiceVault.makeTestToneWav(0.4, 660.0)
        val meta = VoiceMetadata("vm-01", "Encrypted Note", "2026-12-29T12:00:00Z", 400, 16000, 1, "Sector emerald")
        val blob = VoiceVault.encryptKvoc(wav, "strong-passphrase", meta, iterations = 2000)
        val asText = String(blob, Charsets.ISO_8859_1)
        assertFalse(asText.contains("Encrypted Note"))
        assertFalse(asText.contains("Sector emerald"))

        val peek = VoiceVault.peekHeader(blob)
        assertEquals("vm-01", peek.id)
        assertEquals("[encrypted]", peek.title)

        val (outMeta, outAudio) = VoiceVault.decryptKvoc(blob, "strong-passphrase")
        assertEquals("Encrypted Note", outMeta.title)
        assertEquals("Sector emerald", outMeta.transcript)
        assertArrayEquals(wav, outAudio)

        var wrongFailed = false
        try {
            VoiceVault.decryptKvoc(blob, "bad-pass")
        } catch (_: IllegalArgumentException) {
            wrongFailed = true
        }
        assertTrue(wrongFailed)

        val tampered = blob.clone()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 1).toByte()
        var tamperFailed = false
        try {
            VoiceVault.decryptKvoc(tampered, "strong-passphrase")
        } catch (_: IllegalArgumentException) {
            tamperFailed = true
        }
        assertTrue(tamperFailed)
    }

    @Test
    fun whisperParserAndManifest() {
        val raw = """
            whisper_init_from_file: loading
            [00:00.000 --> 00:01.500]  Channel green.
            [00:01.500 --> 00:03.200]  All clear.
        """.trimIndent()
        val (segs, text) = WhisperRunner.parseOutput(raw)
        assertEquals(2, segs.size)
        assertEquals(1500, segs[0].endMs)
        assertEquals("Channel green. All clear.", text)

        val meta = VoiceMetadata("id-9", "Check", "2026-12-29T12:00:00Z", 3200, transcript = text)
        val md = WhisperRunner.exportMarkdown(meta, segs)
        assertTrue(md.contains("Channel green."))
        val manifest = WhisperRunner.buildSharedManifest(meta, "voice-id-9.md", md.toByteArray())
        assertTrue(manifest.contains("\"source_slot\": \"android\""))
        assertTrue(manifest.contains("\"kind\": \"voice_transcript\""))
    }
}
