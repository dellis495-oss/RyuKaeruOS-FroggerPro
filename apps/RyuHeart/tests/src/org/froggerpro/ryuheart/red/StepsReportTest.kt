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
}
