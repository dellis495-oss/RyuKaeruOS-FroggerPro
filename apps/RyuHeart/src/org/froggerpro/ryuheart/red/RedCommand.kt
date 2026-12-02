// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import org.froggerpro.ryuheart.Blue
import org.froggerpro.ryuheart.Chroot
import org.froggerpro.ryuheart.Root
import org.froggerpro.ryuheart.installCheck

/** Where an engagement's files live: [chrootDir] inside the chroot, [hostDir] where RyuHeart reads them. */
data class EngPaths(val chrootDir: String, val hostDir: String?, val viaRoot: Boolean)

data class Built(val command: String, val outputPath: String, val nmapXml: String?)

object RedPaths {
    const val ROOT_HOST = "/data/media/0/Download/RyuHeart/engagements"
    const val ROOT_CHROOT = "/mnt/sdcard/Download/RyuHeart/engagements"
    const val PROOT_CHROOT = "/root/engagements"
    const val EPHEMERAL_CHROOT = "/tmp/kaeru-red"

    /** One safe path segment: [A-Za-z0-9._-] only, no leading dots, at most 64 chars. */
    fun safeName(s: String): String {
        val sb = StringBuilder()
        for (ch in s.trim()) {
            val ok = (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '.' || ch == '_' || ch == '-'
            val c = if (ok) ch else '_'
            if (c == '_' && sb.isNotEmpty() && sb.last() == '_') continue
            sb.append(c)
        }
        val r = sb.toString().trimStart('.').take(64)
        return r.ifEmpty { "engagement" }
    }

    fun forEngagement(e: Engagement, root: Boolean, noTrace: Boolean, prootRootfs: String): EngPaths {
        val n = safeName(e.name) + "-" + safeName(e.id.take(8))
        return when {
            noTrace -> EngPaths("$EPHEMERAL_CHROOT/$n", null, root)
            root -> EngPaths("$ROOT_CHROOT/$n", "$ROOT_HOST/$n", true)
            else -> EngPaths("$PROOT_CHROOT/$n", "${prootRootfs.trimEnd('/')}/root/engagements/$n", false)
        }
    }
}

object RedCommand {
    private fun hostOf(t: Target): String = when (t.type) {
        TargetType.URL -> {
            val rest = t.value.substringAfter("://", t.value).substringBefore('/').substringBefore('?').substringBefore('#')
            val noUser = rest.substringAfterLast('@')
            if (noUser.startsWith("[")) noUser.substringBefore(']').trimStart('[') else noUser.substringBefore(':')
        }
        else -> t.value
    }

    fun build(c: Chroot, tool: Blue.Tool, target: Target, paths: EngPaths, ts: String): Built {
        val host = hostOf(target)
        val url = if (target.type == TargetType.URL) target.value else "http://" + (if (host.contains(':') && !host.startsWith("[")) "[$host]" else host)
        val ws = "${paths.chrootDir}/${RedPaths.safeName(target.value)}"
        val exe = tool.exe.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "tool" }
        val txt = "$ws/$exe-$ts.txt"
        val xml = if (tool.exe == "nmap") "$ws/nmap-$ts.xml" else null
        val body = tool.cmd + (if (xml != null) " -oX ${Root.q(xml)}" else "")
        val cmd = installCheck(c, tool) +
            "export TARGET=${Root.q(host)} URL=${Root.q(url)} DOMAIN=${Root.q(host)} WORKSPACE=${Root.q(ws)}; " +
            "mkdir -p \"\$WORKSPACE\"; " +
            "( $body ) 2>&1 | tee ${Root.q(txt)}"
        return Built(cmd, txt, xml)
    }
}
