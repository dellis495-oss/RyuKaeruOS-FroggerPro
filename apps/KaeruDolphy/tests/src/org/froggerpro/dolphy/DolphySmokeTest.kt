// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.dolphy

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress

@RunWith(AndroidJUnit4::class)
class DolphySmokeTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun plugin(src: String, perms: List<String>, builtIn: Boolean = false) = InstalledPlugin(
        id = "smoke-test", name = "Smoke", version = "1", author = "test", description = "",
        format = "dolphy-py", permissions = perms, enabled = true, builtIn = builtIn, sourceText = src,
    )

    @Test fun lanAddressClassification() {
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.1.20", "169.254.3.4", "fe80::1", "fd00::5")
            .forEach { assertTrue(it, NetToolsEngine.isLanAddress(InetAddress.getByName(it))) }
        listOf("8.8.8.8", "1.1.1.1", "2001:4860:4860::8888", "172.32.0.1")
            .forEach { assertFalse(it, NetToolsEngine.isLanAddress(InetAddress.getByName(it))) }
    }

    @Test fun plainHttpRefusedOffLan() {
        try {
            NetToolsEngine.lanHttpPost("8.8.8.8", 80, "/", "text/plain", ByteArray(0))
            fail("plain HTTP to a public address must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("non-LAN"))
        }
    }

    @Test fun headerInjectionInPathRefused() {
        try {
            NetToolsEngine.lanHttpPost("127.0.0.1", 9, "/a\r\nX: y", "text/plain", ByteArray(0))
            fail("CR/LF in the path must be refused")
        } catch (e: IllegalArgumentException) { /* expected */ }
    }

    @Test fun cleartextBlockedForPlatformHttp() {
        assertFalse(android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("example.com"))
    }

    @Test fun rootPluginNeedsApprovalPerVersion() {
        val v1 = plugin("print('a')", listOf("root"))
        val v2 = plugin("print('b')", listOf("root"))
        assertNotEquals(PluginEngine.contentHash(v1), PluginEngine.contentHash(v2))
        assertTrue(PluginEngine.needsRootApproval(ctx, v2))
        PluginEngine.approveRoot(ctx, v1)
        assertFalse(PluginEngine.needsRootApproval(ctx, v1))
        assertTrue("an edited plugin must ask again", PluginEngine.needsRootApproval(ctx, v2))
    }

    @Test fun nonRootAndBuiltInPluginsNeedNoApproval() {
        assertFalse(PluginEngine.needsRootApproval(ctx, plugin("x", listOf("network"))))
        assertFalse(PluginEngine.needsRootApproval(ctx, plugin("x", listOf("root"), builtIn = true)))
        assertEquals(64, PluginEngine.contentHash(plugin("x", emptyList())).length)
    }
}
