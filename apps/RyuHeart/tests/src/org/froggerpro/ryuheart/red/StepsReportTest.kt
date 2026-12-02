// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.froggerpro.ryuheart.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StepsReportTest {
    @Test fun everyStepHasATool() {
        for (type in TargetType.values()) for (s in RedSteps.steps(type))
            assertTrue("$type/$s", RedSteps.tools(type, s).isNotEmpty())
    }

    @Test fun toolsComeFromRolesOrExtra() {
        val known = (Role.values().flatMap { it.tools } + RedSteps.EXTRA).toSet()
        for (type in TargetType.values()) for (s in RedSteps.steps(type))
            assertTrue("$type/$s", known.containsAll(RedSteps.tools(type, s)))
    }

    @Test fun stepsMatchSpec() {
        assertEquals(listOf(Step.RECON, Step.SCAN, Step.ACCESS, Step.CRACK), RedSteps.steps(TargetType.IP))
        assertEquals(listOf(Step.DISCOVER, Step.SCAN), RedSteps.steps(TargetType.CIDR))
        assertEquals(listOf(Step.RECON, Step.WEB, Step.ACCESS), RedSteps.steps(TargetType.URL))
        assertEquals(listOf(Step.RECON), RedSteps.steps(TargetType.DOMAIN))
    }

    private fun engagement(): Engagement {
        val e = EngagementOps.create("Op One", listOf("192.168.1.0/24"), "No DoS", 1_700_000_000_000L)
        val t = Target("t1", "192.168.1.20", TargetType.IP,
            services = listOf(Service("192.168.1.20", 22, "tcp", "ssh", "OpenSSH", "9.6")))
        return e.copy(
            targets = listOf(t),
            findings = listOf(
                Finding("f1", "t1", Severity.LOW, "Banner leak", "minor", null, 1L),
                Finding("f2", "t1", Severity.CRITICAL, "Default creds", "admin/admin", "out.txt", 2L),
            ),
            runs = listOf(RunRecord("t1", Step.SCAN, "nmap", "nmap -sV x", "/o/a.xml", 5L)),
        )
    }

    @Test fun reportOrdersFindingsBySeverity() {
        val md = RedReport.render(engagement(), 0)
        val c = md.indexOf("**CRITICAL** Default creds")
        val l = md.indexOf("**LOW** Banner leak")
        assertTrue(md, c >= 0 && l >= 0 && c < l)
        assertTrue(md.contains("(evidence: out.txt)"))
    }

    @Test fun reportHasSectionsAndServices() {
        val md = RedReport.render(engagement(), 0)
        assertTrue(md.contains("## Scope"))
        assertTrue(md.contains("## Timeline"))
        assertTrue(md.contains("| 22 | tcp | ssh | OpenSSH 9.6 |"))
    }

    @Test fun emptyEngagementSaysNone() =
        assertTrue(RedReport.render(EngagementOps.create("E", emptyList(), "", 0), 0).contains("None."))

    // RedCommand only exports TARGET, URL, DOMAIN, WORKSPACE: a tool that requires $HASHFILE/$WORDLIST
    // via ${VAR:?} aborts on a red-team step, so those picks must use defaulted vars instead.
    @Test fun crackStepToolsRunWithoutHashfileOrWordlist() {
        val tools = RedSteps.tools(TargetType.IP, Step.CRACK)
        assertTrue(tools.isNotEmpty())
        for (t in tools) {
            assertTrue(t.title, !t.cmd.contains("HASHFILE:?"))
            assertTrue(t.title, !t.cmd.contains("WORDLIST:?"))
        }
    }

    @Test fun webContentDiscoveryRunsWithoutWordlist() {
        val tools = RedSteps.tools(TargetType.URL, Step.WEB)
        val ffuf = tools.firstOrNull { it.exe == "ffuf" }
        assertTrue("expected an ffuf tool", ffuf != null)
        assertTrue(ffuf!!.cmd, !ffuf.cmd.contains("WORDLIST:?"))
    }

    @Test fun cidrDiscoverDoesNotScanPhoneLan() {
        // netdiscover ignores the CIDR target and scans the phone's own Wi-Fi LAN: a scope leak.
        val tools = RedSteps.tools(TargetType.CIDR, Step.DISCOVER)
        assertTrue(tools.isNotEmpty())
        assertTrue(tools.none { it.exe == "netdiscover" })
    }

    @Test fun toolsSkipMissingGracefully() {
        // tools() must resolve picks with firstOrNull and never throw, even for combinations
        // outside the real steps() lists, so a renamed/removed role tool can't crash the board.
        for (type in TargetType.values()) for (s in Step.values()) RedSteps.tools(type, s)
    }

    @Test fun allStepToolsOnlyRequireExportedVars() {
        val exported = setOf("TARGET", "URL", "DOMAIN", "WORKSPACE")
        val reqVar = Regex("""\$\{([A-Z_]+):\?""")
        for (type in TargetType.values()) for (s in RedSteps.steps(type)) {
            val list = RedSteps.tools(type, s)
            assertTrue("$type/$s should have broad coverage (>=4 tools), got ${list.size}", list.size >= 4)
            for (t in list) {
                for (m in reqVar.findAll(t.cmd)) {
                    val v = m.groupValues[1]
                    assertTrue("${t.title} requires unexported var $v", v in exported)
                }
                if (t.exe == "nmap") {
                    assertTrue("${t.title} nmap cmd must stay single-command for -oX", !t.cmd.contains('|') && !t.cmd.contains(';'))
                }
            }
        }
    }
}
