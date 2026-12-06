// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.froggerpro.ryuheart.AppModel
import org.froggerpro.ryuheart.Blue
import org.froggerpro.ryuheart.Chroot
import org.froggerpro.ryuheart.ProotRuntime
import org.froggerpro.ryuheart.Root

/**
 * Red-team board state and actions on top of the RyuHeart engine. Holds the engagement list and
 * selection as Compose state, runs tools through [AppModel.run] / [AppModel.launchGui] with the
 * shared engagement scope, reads scan outputs back into the model, and renders the report.
 * Persistence and No-Trace are delegated to [EngagementStore]; [wipeAll] backs Burn/Panic.
 */
class RedController(private val model: AppModel) {
    private val ctx: Context get() = model.appCtx
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    val engagements = mutableStateListOf<Engagement>()
    val activeId = mutableStateOf<String?>(null)
    val openTargetId = mutableStateOf<String?>(null)
    val chroot = mutableStateOf(Chroot.KALI)

    /** Set when [runTool] is asked to run a tool against an out-of-scope target; the UI confirms. */
    val pendingOutOfScope = mutableStateOf<Triple<Target, Step, Blue.Tool>?>(null)

    fun active(): Engagement? = engagements.firstOrNull { it.id == activeId.value }

    fun load() {
        val (list, aid) = EngagementStore.load(ctx)
        engagements.clear()
        engagements.addAll(list)
        activeId.value = aid?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
    }

    private fun persist() =
        EngagementStore.save(ctx, engagements.toList(), activeId.value, model.noTraceNow)

    private fun replace(e: Engagement) {
        val i = engagements.indexOfFirst { it.id == e.id }
        if (i >= 0) engagements[i] = e else engagements.add(e)
        persist()
    }

    private inline fun updateActive(f: (Engagement) -> Engagement) {
        val e = active() ?: return
        replace(f(e))
    }

    fun createEngagement(name: String, scope: List<String>, roe: String) {
        val e = EngagementOps.create(name, scope, roe, System.currentTimeMillis())
        engagements.add(e)
        activeId.value = e.id
        openTargetId.value = null
        persist()
    }

    fun editEngagement(id: String, scope: List<String>, roe: String) {
        val i = engagements.indexOfFirst { it.id == id }
        if (i < 0) return
        engagements[i] = engagements[i].copy(scope = scope, roe = roe)
        persist()
    }

    fun select(id: String) {
        activeId.value = id
        openTargetId.value = null
        persist()
    }

    /** Adds a target to the active engagement; returns an error message, or null on success. */
    fun addTarget(input: String, parentId: String? = null): String? {
        val e = active() ?: return "No active engagement"
        val (ne, err) = EngagementOps.addTarget(e, input, parentId)
        if (err == null) replace(ne)
        return err
    }

    fun removeTarget(id: String) {
        updateActive { EngagementOps.removeTarget(it, id) }
        if (openTargetId.value == id) openTargetId.value = null
    }

    fun markStep(targetId: String, step: Step, done: Boolean) =
        updateActive { EngagementOps.markStep(it, targetId, step, done) }

    fun addFinding(targetId: String, severity: Severity, title: String, note: String, evidence: String?) =
        updateActive {
            EngagementOps.addFinding(
                it,
                Finding(UUID.randomUUID().toString(), targetId, severity, title, note, evidence, System.currentTimeMillis()),
            )
        }

    fun runTool(target: Target, step: Step, tool: Blue.Tool) {
        val e = active() ?: return
        if (!Scope.inScope(target.value, target.type, e.scope)) {
            pendingOutOfScope.value = Triple(target, step, tool)
            return
        }
        doRun(target, step, tool)
    }

    fun confirmRun() {
        val (t, s, tool) = pendingOutOfScope.value ?: return
        pendingOutOfScope.value = null
        doRun(t, s, tool)
    }

    fun cancelRun() {
        pendingOutOfScope.value = null
    }

    private fun doRun(target: Target, step: Step, tool: Blue.Tool) {
        val e = active() ?: return
        val root = model.rootOk.value == true
        val rootfs = ProotRuntime.rootfsDir(ctx, chroot.value).absolutePath
        val paths = RedPaths.forEngagement(e, root, model.noTraceNow, rootfs)
        val ts = stamp()
        val built = RedCommand.build(chroot.value, tool, target, paths, ts)
        val title = "${tool.title} · ${target.value}"
        if (tool.gui) model.launchGui(chroot.value, title, built.command, scopeChecked = true)
        else model.run(chroot.value, title, built.command, scopeChecked = true)
        if (!model.noTraceNow) {
            updateActive {
                EngagementOps.addRun(
                    it,
                    RunRecord(target.id, step, tool.exe, built.command, built.outputPath, System.currentTimeMillis()),
                )
            }
        }
        markStep(target.id, step, true)
    }

    /** Parses any new nmap XML / host-list outputs for [target] into the model. No-op under No-Trace. */
    fun refreshResults(target: Target) {
        if (model.noTraceNow) return
        val e = active() ?: return
        val root = model.rootOk.value == true
        val rootfs = ProotRuntime.rootfsDir(ctx, chroot.value).absolutePath
        val hostDir = RedPaths.forEngagement(e, root, false, rootfs).hostDir ?: return
        val wsHost = "$hostDir/${RedPaths.safeName(target.value)}"
        scope.launch {
            val outputs = withContext(Dispatchers.IO) { readOutputs(wsHost, root) }
            var cur = active() ?: return@launch
            val before = cur
            for ((name, content) in outputs) {
                cur = if (name.endsWith(".xml")) {
                    EngagementOps.mergeServices(cur, target.id, name, NmapXml.parse(content))
                } else {
                    EngagementOps.addSuggestions(cur, target.id, name, HostList.parse(content))
                }
            }
            if (cur != before) replace(cur)
        }
    }

    /** Recorded output file paths for a target, most recent first. */
    fun outputsFor(target: Target): List<String> =
        active()?.runs?.filter { it.targetId == target.id }?.map { it.outputPath }?.distinct()?.reversed()
            ?: emptyList()

    fun writeReport(onReady: (shareUri: Uri?, path: String) -> Unit) {
        val e = active() ?: return
        val root = model.rootOk.value == true
        val rootfs = ProotRuntime.rootfsDir(ctx, chroot.value).absolutePath
        val paths = RedPaths.forEngagement(e, root, model.noTraceNow, rootfs)
        val ts = stamp()
        val md = RedReport.render(e, System.currentTimeMillis())
        val name = "report-$ts.md"
        scope.launch {
            var uri: Uri? = null
            var savedPath = "${paths.chrootDir}/$name"
            withContext(Dispatchers.IO) {
                if (root) {
                    val hostTarget = paths.hostDir
                    if (hostTarget != null) {
                        // Report on stdin: it contains target-controlled scan output, so a heredoc
                        // terminator line inside it would end the heredoc and run the rest as root.
                        val res = Root.run(
                            "mkdir -p ${Root.q(hostTarget)} && cat > ${Root.q("$hostTarget/$name")}",
                            stdin = md,
                        )
                        if (!res.ok) {
                            savedPath = "FAILED (${res.err.ifBlank { "exit ${res.code}" }})"
                        } else {
                            savedPath = "$hostTarget/$name"
                        }
                    } else {
                        // No-Trace mode: keep report out of shared storage; stage in app cache only.
                        val f = File(ctx.cacheDir, "red-report/$name").apply {
                            parentFile?.mkdirs()
                            writeText(md)
                        }
                        savedPath = f.absolutePath
                    }
                } else {
                    paths.hostDir?.let {
                        val f = File(it).apply { mkdirs() }.let { d -> File(d, name).apply { writeText(md) } }
                        savedPath = f.absolutePath
                        uri = runCatching {
                            androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                        }.getOrNull()
                    }
                }
            }
            onReady(uri, savedPath)
        }
    }

    private suspend fun readOutputs(wsHost: String, root: Boolean): Map<String, String> {
        if (root) {
            val m = "@@REDFILE@@"
            val r = Root.run(
                "cd ${Root.q(wsHost)} 2>/dev/null || exit 0; " +
                    "for f in nmap-*.xml subs.txt live.txt; do [ -f \"\$f\" ] && { echo \"$m\$f\"; cat \"\$f\"; }; done",
            )
            if (!r.ok) return emptyMap()
            return r.out.split(m).drop(1).mapNotNull { chunk ->
                val nl = chunk.indexOf('\n')
                if (nl < 0) null else chunk.substring(0, nl).trim() to chunk.substring(nl + 1)
            }.toMap()
        }
        val files = File(wsHost).listFiles() ?: return emptyMap()
        return files.filter {
            it.isFile && ((it.name.startsWith("nmap-") && it.name.endsWith(".xml")) || it.name == "subs.txt" || it.name == "live.txt")
        }.associate { it.name to it.readText() }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    companion object {
        /** Burn/Panic: delete all engagement records and every chroot's engagement folder off the Main thread. */
        suspend fun wipeAll(ctx: Context) = withContext(Dispatchers.IO) {
            EngagementStore.wipe(ctx)
            for (c in Chroot.values()) {
                File(ProotRuntime.rootfsDir(ctx, c), "root/engagements").deleteRecursively()
            }
            withTimeoutOrNull(30_000) {
                Root.run("rm -rf " + Root.q(RedPaths.ROOT_HOST))
            }
        }
    }
}
