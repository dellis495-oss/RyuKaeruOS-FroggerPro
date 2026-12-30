// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class PrivacyAuditTest {
    /** Minimal dex: header + string_ids + type_ids + string data (enough for the type table). */
    private fun fakeDex(descriptors: List<String>): ByteArray {
        val n = descriptors.size
        val stringIdsOff = 0x70
        val typeIdsOff = stringIdsOff + n * 4
        var dataOff = typeIdsOff + n * 4
        val data = java.io.ByteArrayOutputStream()
        val offsets = IntArray(n)
        descriptors.forEachIndexed { i, d ->
            offsets[i] = dataOff + data.size()
            data.write(d.length) // ULEB128 (all < 128)
            data.write(d.toByteArray(Charsets.US_ASCII))
            data.write(0)
        }
        val buf = ByteBuffer.allocate(dataOff + data.size()).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("dex\n035\u0000".toByteArray(Charsets.US_ASCII))
        buf.putInt(0x38, n); buf.putInt(0x3C, stringIdsOff)
        buf.putInt(0x40, n); buf.putInt(0x44, typeIdsOff)
        for (i in 0 until n) {
            buf.putInt(stringIdsOff + i * 4, offsets[i])
            buf.putInt(typeIdsOff + i * 4, i)
        }
        buf.position(dataOff); buf.put(data.toByteArray())
        return buf.array()
    }

    @Test fun readsTypeDescriptors() {
        val want = listOf("Lcom/appsflyer/AppsFlyerLib;", "Ljava/lang/Object;")
        val got = mutableListOf<String>()
        DexScanner.forEachTypeDescriptor(fakeDex(want)) { got += it }
        assertEquals(want, got)
    }

    @Test fun findsTrackerInApkCode() {
        val apk = Files.createTempFile("t", ".apk").toFile()
        ZipOutputStream(apk.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("classes.dex"))
            z.write(fakeDex(listOf("Lcom/example/Main;")))
            z.putNextEntry(ZipEntry("classes2.dex"))
            z.write(fakeDex(listOf("Lcom/appsflyer/internal/AFa1;", "Lcom/amplitudes/NotIt;")))
        }
        val sigs = listOf("com.appsflyer." to "AppsFlyer", "com.amplitude." to "Amplitude")
        val found = DexScanner.findTrackers(listOf(apk.path), sigs)
        assertEquals(setOf("AppsFlyer"), found)
        apk.delete()
    }

    @Test fun componentMatchingRespectsPackageBoundaries() {
        val t = PrivacyAuditEngine.matchTrackers(listOf("com.amplitudes.Foo", "com.mixpanel.android.MixpanelAPI"))
        assertTrue("Mixpanel" in t)
        assertTrue("Amplitude" !in t)
    }

    @Test fun wordlistParsingAndStrength() {
        val words = PrivacyAuditEngine.parseWordlist(listOf("11111\tabacus", "11112\tabdomen", "11112\tabdomen", "bad line!", "zebra"))
        assertEquals(listOf("abacus", "abdomen", "zebra"), words)
        assertEquals(6, PrivacyAuditEngine.wordsFor(77.0, 7776))
        // The built-in fallback list (size read back from a one-word passphrase's entropy, since
        // R8 strips test-only accessors from the release app) needs 12 words for the same strength.
        val fallbackSize = Math.round(Math.pow(2.0, PrivacyAuditEngine.generatePassphrase(1).second)).toInt()
        assertEquals(96, fallbackSize)
        assertEquals(12, PrivacyAuditEngine.wordsFor(77.0, fallbackSize))
    }

    @Test fun rejectsUnsafePackageNames() {
        assertTrue(AppControlEngine.isSafePackageName("org.example.app_1"))
        assertTrue(!AppControlEngine.isSafePackageName(".."))
        assertTrue(!AppControlEngine.isSafePackageName("com.example..evil"))
        assertTrue(!AppControlEngine.isSafePackageName(".hidden"))
        assertTrue(!AppControlEngine.isSafePackageName("trailing."))
        assertTrue(!AppControlEngine.isSafePackageName("com.example/../../data"))
        assertTrue(!AppControlEngine.isSafeComponentName("..", "Main"))
        assertTrue(AppControlEngine.isSafeComponentName("org.example.app", "org.example.app.Main\$Inner"))
    }
}
