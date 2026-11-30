// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ParsersTest {
    @Test fun parsesOpenPortsOnly() {
        val s = NmapXml.parse(SAMPLE)
        assertEquals(listOf(22, 80), s.map { it.port })
        assertEquals("ssh", s[0].name); assertEquals("OpenSSH", s[0].product); assertEquals("9.6", s[0].version)
        assertEquals("192.168.1.20", s[1].host)
    }

    @Test fun truncatedXmlKeepsPartialResults() =
        assertEquals(listOf(22), NmapXml.parse(SAMPLE.substring(0, SAMPLE.indexOf("<port protocol=\"tcp\" portid=\"80\""))).map { it.port })

    @Test fun garbageGivesEmpty() = assertTrue(NmapXml.parse("not xml <<<").isEmpty())

    @Test fun hostListValidatesAndDedups() =
        assertEquals(listOf("a.example.com", "http://b.example.com"),
            HostList.parse("a.example.com\nA.example.com.\n\n; rm -rf /\nhttp://b.example.com\n"))

    @Test fun hostListIsCapped() = assertEquals(HostList.MAX, HostList.parse((1..900).joinToString("\n") { "h$it.example.com" }).size)

    private companion object {
        const val SAMPLE = """<?xml version="1.0"?>
<nmaprun scanner="nmap" args="nmap -sV 192.168.1.20">
<host starttime="1" endtime="2"><status state="up"/>
<address addr="192.168.1.20" addrtype="ipv4"/>
<hostnames><hostname name="box.lan" type="PTR"/></hostnames>
<ports>
<port protocol="tcp" portid="22"><state state="open"/><service name="ssh" product="OpenSSH" version="9.6" method="probed"/></port>
<port protocol="tcp" portid="80"><state state="open"/><service name="http" product="nginx" version="1.24" method="probed"/></port>
<port protocol="tcp" portid="443"><state state="closed"/><service name="https" method="table"/></port>
</ports>
</host>
</nmaprun>"""
    }
}
