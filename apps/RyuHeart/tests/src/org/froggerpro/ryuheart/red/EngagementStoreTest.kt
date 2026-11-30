// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngagementStoreTest {
    private fun svc(port: Int, name: String) = Service("10.0.0.5", port, "tcp", name, "", "")

    @Test fun addTargetDeduplicates() {
        var e = EngagementOps.create("Lab", listOf("example.com"), "", 0)
        e = EngagementOps.addTarget(e, "Lab.Example.com.").first
        val (e2, err) = EngagementOps.addTarget(e, "lab.example.com")
        assertEquals(1, e2.targets.size); assertNotNull(err)
    }

    @Test fun addTargetRejectsInvalid() =
        assertNotNull(EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "a;b").second)

    @Test fun mergeServicesIsIdempotentPerFile() {
        var e = EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "10.0.0.5").first
        val id = e.targets[0].id
        e = EngagementOps.mergeServices(e, id, "a.xml", listOf(svc(80, "http")))
        e = EngagementOps.mergeServices(e, id, "a.xml", listOf(svc(80, "http")))
        assertEquals(1, e.targets[0].services.size)
        e = EngagementOps.mergeServices(e, id, "b.xml", listOf(svc(80, "http"), svc(22, "ssh")))
        assertEquals(2, e.targets[0].services.size)
    }

    @Test fun addSuggestionsNormalizesAndDedups() {
        var e = EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "foo.example.com").first
        e = EngagementOps.addTarget(e, "10.0.0.5").first
        val id = e.targets[1].id
        e = EngagementOps.addSuggestions(e, id, "h.txt",
            listOf("Foo.example.com.", "bar.example.com", "bar.example.com.", "a;b"))
        assertEquals(listOf("bar.example.com"), e.targets[1].suggested)
    }

    @Test fun servicesAndSuggestionsFromSameFileBothKept() {
        var e = EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "10.0.0.5").first
        val id = e.targets[0].id
        e = EngagementOps.mergeServices(e, id, "nmap-1.xml", listOf(svc(80, "http")))
        e = EngagementOps.addSuggestions(e, id, "nmap-1.xml", listOf("10.0.0.6"))
        assertEquals(1, e.targets[0].services.size)
        assertEquals(listOf("10.0.0.6"), e.targets[0].suggested)
        val again = EngagementOps.addSuggestions(EngagementOps.mergeServices(e, id, "nmap-1.xml", listOf(svc(22, "ssh"))),
            id, "nmap-1.xml", listOf("10.0.0.7"))
        assertEquals(e, again)
    }

    @Test fun webTargetsFromServices() {
        val t = Target("t", "10.0.0.5", TargetType.IP, services = listOf(svc(80, "http"), svc(443, "https")))
        assertEquals(listOf("http://10.0.0.5:80", "https://10.0.0.5:443"), EngagementOps.webTargetsFor(t))
    }

    @Test fun removeTargetDropsItsFindings() {
        var e = EngagementOps.addTarget(EngagementOps.create("L", emptyList(), "", 0), "10.0.0.5").first
        val id = e.targets[0].id
        e = EngagementOps.addFinding(e, Finding("f1", id, Severity.HIGH, "t", "n", null, 1))
        e = EngagementOps.removeTarget(e, id)
        assertTrue(e.findings.isEmpty())
    }

    @Test fun jsonRoundTrip() {
        var e = EngagementOps.create("Lab", listOf("10.0.0.0/24"), "roe", 5)
        e = EngagementOps.addTarget(e, "10.0.0.5").first
        val id = e.targets[0].id
        e = EngagementOps.mergeServices(e, id, "a.xml", listOf(Service("10.0.0.5", 80, "tcp", "http", "nginx", "1.2")))
        e = EngagementOps.addFinding(e, Finding("f1", id, Severity.LOW, "title", "note", "ev", 7))
        e = EngagementOps.addRun(e, RunRecord(id, Step.SCAN, "nmap", "nmap x", "/tmp/o", 9))
        e = EngagementOps.markStep(e, id, Step.SCAN, true)
        assertEquals(listOf(e), EngagementJson.fromJson(EngagementJson.toJson(listOf(e))))
    }

    @Test fun badJsonGivesEmpty() = assertTrue(EngagementJson.fromJson("{oops").isEmpty())

    @Test fun noTraceSaveWritesNothing() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        EngagementStore.wipe(ctx)
        EngagementStore.save(ctx, listOf(EngagementOps.create("X", emptyList(), "", 0)), null, noTrace = true)
        assertTrue(EngagementStore.load(ctx).first.isEmpty())
    }
}
