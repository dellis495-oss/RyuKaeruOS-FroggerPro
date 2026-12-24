// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import android.util.Log
import android.util.Xml
import java.io.IOException
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** Parses nmap `-oX` output into open [Service]s. Truncated or malformed XML yields what was read so far. */
object NmapXml {
    fun parse(xml: String): List<Service> {
        val out = ArrayList<Service>()
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            var addr: String? = null
            var hostname: String? = null
            var inHost = false
            var port = -1
            var proto = ""
            var open = false
            var name = ""
            var product = ""
            var version = ""
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "host" -> { inHost = true; addr = null; hostname = null }
                        "address" -> if (inHost && addr == null) {
                            val t = p.getAttributeValue(null, "addrtype")
                            if (t == "ipv4" || t == "ipv6") addr = p.getAttributeValue(null, "addr")
                        }
                        "hostname" -> if (inHost && hostname == null) hostname = p.getAttributeValue(null, "name")
                        "port" -> if (inHost) {
                            port = p.getAttributeValue(null, "portid")?.toIntOrNull() ?: -1
                            proto = p.getAttributeValue(null, "protocol") ?: ""
                            open = false; name = ""; product = ""; version = ""
                        }
                        "state" -> if (port >= 0) open = p.getAttributeValue(null, "state") == "open"
                        "service" -> if (port >= 0) {
                            name = p.getAttributeValue(null, "name") ?: ""
                            product = p.getAttributeValue(null, "product") ?: ""
                            version = p.getAttributeValue(null, "version") ?: ""
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    when (p.name) {
                        "port" -> {
                            val host = addr ?: hostname
                            if (inHost && port >= 0 && open && !host.isNullOrEmpty())
                                out.add(Service(host, port, proto, name, product, version))
                            port = -1
                        }
                        "host" -> inHost = false
                    }
                }
                ev = p.next()
            }
        } catch (_: XmlPullParserException) {
            // The parser message can quote scan data, so only the count is logged.
            Log.w("RyuHeart", "nmap XML is malformed or cut short; kept ${out.size} open services")
        } catch (_: IOException) {
            Log.w("RyuHeart", "nmap XML could not be read to the end; kept ${out.size} open services")
        }
        return out
    }
}

/** One host or URL per line; invalid lines dropped, normalized, de-duplicated, capped at [MAX]. */
object HostList {
    const val MAX = 500

    fun parse(text: String): List<String> {
        val seen = LinkedHashSet<String>()
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val type = TargetParse.detect(t) ?: continue
            seen.add(TargetParse.normalize(t, type))
            if (seen.size >= MAX) break
        }
        return seen.toList()
    }
}
