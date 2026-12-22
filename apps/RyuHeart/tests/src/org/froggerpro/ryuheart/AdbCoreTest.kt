// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.ryuheart.AdbCore.Address
import org.froggerpro.ryuheart.AdbCore.Link
import org.froggerpro.ryuheart.AdbCore.Listener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbCoreTest {
    @Test fun readsDeviceList() {
        val list = AdbCore.parseDevices(
            """
            * daemon not running; starting now at tcp:5038
            * daemon started successfully
            List of devices attached
            192.168.1.42:37123    device product:oriole model:Pixel_6 device:oriole transport_id:3
            R5CT12ABCDE            unauthorized usb:1-1 transport_id:4
            adb-1234-abcd._adb-tls-connect._tcp	offline transport_id:5
            0123456789             no permissions (user in plugdev group); see [http://developer.android.com]
            """.trimIndent(),
        )
        assertEquals(listOf(Link.READY, Link.UNAUTHORIZED, Link.OFFLINE, Link.NO_PERMISSION), list.map { it.link })
        assertEquals("Pixel 6", list[0].title)
        assertEquals("R5CT12ABCDE", list[1].title)
        assertEquals(listOf(true, false, true, false), list.map { it.isNetwork })
    }

    @Test fun ignoresErrorsInDeviceList() {
        assertTrue(AdbCore.parseDevices("List of devices attached\n\n").isEmpty())
        assertTrue(AdbCore.parseDevices("adb: failed to check server version\n/bin/sh: adb: not found").isEmpty())
    }

    @Test fun parsesAddresses() {
        assertEquals(Address("192.168.1.5", 5555), AdbCore.parseAddress(" 192.168.1.5 ", 5555))
        assertEquals(Address("phone.lan", 40001), AdbCore.parseAddress("phone.lan:40001"))
        assertEquals("[fe80::1%wlan0]:5555", AdbCore.parseAddress("[fe80::1%wlan0]:5555").toString())
        assertNull(AdbCore.parseAddress("192.168.1.5"))
        for (bad in listOf("", "192.168.1", "192.168.1.256:5555", "host:0", "host:70000", "host:12a", "a;id:5555", "-s:5555", "fe80::1", "[::1", "[::1]x")) {
            assertNull(bad, AdbCore.parseAddress(bad, 5555))
        }
    }

    @Test fun acceptsOnlySixDigitPairingCodes() {
        assertEquals("123456", AdbCore.pairingCode("123 456"))
        assertNull(AdbCore.pairingCode("12345"))
        assertNull(AdbCore.pairingCode("12345a"))
        assertNull(AdbCore.pairingCode("١٢٣٤٥٦"))
    }

    @Test fun refusesTargetsThatAreNotSerials() {
        for (good in listOf("R5CT12ABCDE", "192.168.1.5:5555", "[fe80::1]:5555", "emulator-5554", "adb-1-a._adb-tls-connect._tcp")) {
            assertTrue(good, AdbCore.validTarget(good))
        }
        for (bad in listOf("", "-d", "a'b", "a\nb", "\$(id)", "a;b")) assertFalse(bad, AdbCore.validTarget(bad))
        assertThrows(IllegalArgumentException::class.java) { AdbCore.base("x;reboot") }
        assertEquals("adb", AdbCore.base(""))
    }

    /** Both shells have to see the text as data: ours, and the target's after adb joins its arguments. */
    @Test fun typedTextSurvivesBothShells() {
        val text = "it's \$HOME `id`; \"x\" & y"
        val cmd = AdbCore.typeText("emulator-5554", text)
        val dir = java.nio.file.Files.createTempDirectory("adb").toFile()
        try {
            java.io.File(dir, "adb").apply {
                writeText("#!/bin/sh\nshift 3\nexec /bin/sh -c \"\$*\"\n")
                setExecutable(true)
            }
            java.io.File(dir, "input").apply {
                writeText("#!/bin/sh\nprintf '%s' \"\$2\"\n")
                setExecutable(true)
            }
            val p = ProcessBuilder("/bin/sh", "-c", cmd).redirectErrorStream(true)
            p.environment()["PATH"] = "${dir.path}:${System.getenv("PATH")}"
            val run = p.start()
            assertEquals(text.replace(" ", "%s"), run.inputStream.bufferedReader().readText())
            assertEquals(0, run.waitFor())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun typesOnlyAscii() {
        assertFalse(AdbCore.canType("é"))
        assertFalse(AdbCore.canType("a\nb"))
        assertFalse(AdbCore.canType(""))
    }

    @Test fun readsWhereAdbdListens() {
        assertNull(AdbCore.listener("", "-1"))
        assertNull(AdbCore.listener("", ""))
        assertEquals(Listener(5555, false), AdbCore.listener("", "5555"))
        assertEquals(Listener(5555, true), AdbCore.listener("tcp:localhost:5555", "-1"))
        // listen_addrs wins over tcp.port, and one open address is enough to be reachable.
        assertEquals(Listener(5555, false), AdbCore.listener("tcp:localhost:5555,tcp:5555", "-1"))
        assertEquals(Listener(6000, false), AdbCore.listener("tcp:6000", "5555"))
    }

    @Test fun openingOneListenerClosesTheOther() {
        val local = AdbCore.listenerScript(Listener(5555, true))
        assertTrue("tcp.port -1" in local && "listen_addrs tcp:localhost:5555" in local)
        val open = AdbCore.listenerScript(Listener(5555, false))
        assertTrue("listen_addrs ''" in open && "tcp.port 5555" in open)
        val off = AdbCore.listenerScript(null)
        assertTrue("listen_addrs ''" in off && "tcp.port -1" in off)
    }

    @Test fun readsAuthorizedComputers() {
        val out = "WARNING: linker noise\n${AdbCore.KEYS_OK}\n0\tAB:CD:EF:01\tzed@host\n1\tAB:CD:EF:02\t\nbroken line\n0\tx;id\tevil\n"
        val keys = AdbCore.parseKeys(out)!!
        assertEquals(listOf("AB:CD:EF:02", "AB:CD:EF:01"), keys.map { it.fingerprint })
        assertEquals("Unnamed computer", keys[0].name)
        assertTrue(AdbCore.parseKeys(AdbCore.KEYS_OK)!!.isEmpty())
        assertNull("No marker means the list was not read", AdbCore.parseKeys("Permission denied"))
    }

    @Test fun readsResultsFromText() {
        assertTrue(AdbCore.connected("connected to 10.0.0.2:5555"))
        assertTrue(AdbCore.connected("already connected to 10.0.0.2:5555"))
        assertFalse(AdbCore.connected("failed to connect to '10.0.0.2:5555': Connection refused"))
        assertTrue(AdbCore.paired("Successfully paired to 10.0.0.2:40001 [guid=adb-1]"))
        assertFalse(AdbCore.paired("Failed: Wrong password or connection was dropped."))
        assertEquals("ok", AdbCore.clean("* daemon started successfully\nok\n"))
    }

    @Test fun labelsTimeouts() {
        assertEquals("7 days", AdbCore.timeoutLabel(AdbCore.DEFAULT_TIMEOUT_MS))
        assertEquals("Never", AdbCore.timeoutLabel(0))
        assertEquals("30 min", AdbCore.timeoutLabel(1_800_000))
        assertEquals("2 days", AdbCore.timeoutLabel(172_800_000))
    }
}
