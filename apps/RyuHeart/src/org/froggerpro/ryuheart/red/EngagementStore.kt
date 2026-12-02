// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pure engagement operations. Every function returns a new copy. */
object EngagementOps {
    fun create(name: String, scope: List<String>, roe: String, now: Long): Engagement =
        Engagement(UUID.randomUUID().toString(), name.trim(), scope, roe, now)

    /** Second value is an error message, or null when the target was added. */
    fun addTarget(e: Engagement, input: String, parentId: String? = null): Pair<Engagement, String?> {
        val type = TargetParse.detect(input) ?: return e to "Not a valid IP, CIDR, URL or domain"
        val value = TargetParse.normalize(input, type)
        if (e.targets.any { it.value == value }) return e to "Already a target"
        val t = Target(UUID.randomUUID().toString(), value, type, parentId = parentId)
        return e.copy(targets = e.targets + t) to null
    }

    fun removeTarget(e: Engagement, targetId: String): Engagement = e.copy(
        targets = e.targets.filter { it.id != targetId },
        findings = e.findings.filter { it.targetId != targetId },
        runs = e.runs.filter { it.targetId != targetId },
    )

    private fun update(e: Engagement, id: String, f: (Target) -> Target) =
        e.copy(targets = e.targets.map { if (it.id == id) f(it) else it })

    fun mergeServices(e: Engagement, targetId: String, file: String, services: List<Service>): Engagement =
        update(e, targetId) { t ->
            if (file in t.parsedFiles) t else {
                val have = t.services.map { Triple(it.host, it.port, it.proto) }.toMutableSet()
                val added = services.filter { have.add(Triple(it.host, it.port, it.proto)) }
                t.copy(services = t.services + added, parsedFiles = t.parsedFiles + file)
            }
        }

    fun addSuggestions(e: Engagement, targetId: String, file: String, hosts: List<String>): Engagement =
        update(e, targetId) { t ->
            val key = "sug:$file"
            if (key in t.parsedFiles) t else {
                val known = e.targets.map { it.value }.toSet() + t.suggested
                val fresh = hosts.mapNotNull { h ->
                    TargetParse.detect(h)?.let { TargetParse.normalize(h, it) }
                }.filter { it !in known }.distinct()
                t.copy(suggested = t.suggested + fresh, parsedFiles = t.parsedFiles + key)
            }
        }

    fun markStep(e: Engagement, targetId: String, step: Step, done: Boolean): Engagement =
        update(e, targetId) { it.copy(completed = if (done) it.completed + step else it.completed - step) }

    fun addRun(e: Engagement, run: RunRecord): Engagement = e.copy(runs = e.runs + run)

    fun addFinding(e: Engagement, f: Finding): Engagement = e.copy(findings = e.findings + f)

    fun webTargetsFor(t: Target): List<String> {
        val out = LinkedHashSet<String>()
        for (s in t.services) {
            val n = s.name.lowercase()
            val https = s.port == 443 || s.port == 8443 || n == "ssl/http" || n == "https"
            val http = !https && (s.port == 80 || s.port == 8080 || s.port == 8000 || n.startsWith("http"))
            val host = if (s.host.contains(':') && !s.host.startsWith("[")) "[${s.host}]" else s.host
            if (https) out.add("https://$host:${s.port}") else if (http) out.add("http://$host:${s.port}")
        }
        return out.toList()
    }
}

object EngagementJson {
    fun toJson(list: List<Engagement>): String {
        val a = JSONArray()
        for (e in list) a.put(engagement(e))
        return a.toString()
    }

    fun fromJson(s: String?): List<Engagement> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).mapNotNull { i -> try { parseEngagement(a.getJSONObject(i)) } catch (x: Exception) { null } }
    } catch (x: Exception) { emptyList() }

    private fun strs(l: Collection<String>) = JSONArray().also { a -> l.forEach { a.put(it) } }

    private fun strList(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    private fun <T> objs(a: JSONArray?, f: (JSONObject) -> T?): List<T> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
            try { f(a.getJSONObject(i)) } catch (x: Exception) { null }
        }

    private fun engagement(e: Engagement) = JSONObject()
        .put("id", e.id).put("name", e.name).put("scope", strs(e.scope)).put("roe", e.roe)
        .put("createdAt", e.createdAt)
        .put("targets", JSONArray().also { a -> e.targets.forEach { a.put(target(it)) } })
        .put("findings", JSONArray().also { a -> e.findings.forEach { a.put(finding(it)) } })
        .put("runs", JSONArray().also { a -> e.runs.forEach { a.put(run(it)) } })

    private fun target(t: Target) = JSONObject()
        .put("id", t.id).put("value", t.value).put("type", t.type.name)
        .put("completed", strs(t.completed.map { it.name }))
        .put("services", JSONArray().also { a -> t.services.forEach { a.put(service(it)) } })
        .put("suggested", strs(t.suggested)).put("parsedFiles", strs(t.parsedFiles))
        .put("parentId", t.parentId ?: JSONObject.NULL)

    private fun service(s: Service) = JSONObject().put("host", s.host).put("port", s.port)
        .put("proto", s.proto).put("name", s.name).put("product", s.product).put("version", s.version)

    private fun finding(f: Finding) = JSONObject().put("id", f.id).put("targetId", f.targetId)
        .put("severity", f.severity.name).put("title", f.title).put("note", f.note)
        .put("evidence", f.evidence ?: JSONObject.NULL).put("at", f.at)

    private fun run(r: RunRecord) = JSONObject().put("targetId", r.targetId).put("step", r.step.name)
        .put("tool", r.tool).put("command", r.command).put("outputPath", r.outputPath).put("at", r.at)

    private fun parseEngagement(o: JSONObject) = Engagement(
        o.getString("id"), o.getString("name"), strList(o.optJSONArray("scope")), o.optString("roe"),
        o.optLong("createdAt"),
        objs(o.optJSONArray("targets")) { parseTarget(it) },
        objs(o.optJSONArray("findings")) { parseFinding(it) },
        objs(o.optJSONArray("runs")) { parseRun(it) },
    )

    private fun parseTarget(o: JSONObject) = Target(
        o.getString("id"), o.getString("value"), TargetType.valueOf(o.getString("type")),
        strList(o.optJSONArray("completed")).mapNotNull { n -> Step.values().firstOrNull { it.name == n } }.toSet(),
        objs(o.optJSONArray("services")) { s ->
            Service(s.getString("host"), s.getInt("port"), s.getString("proto"), s.optString("name"),
                s.optString("product"), s.optString("version"))
        },
        strList(o.optJSONArray("suggested")), strList(o.optJSONArray("parsedFiles")).toSet(),
        if (o.isNull("parentId")) null else o.optString("parentId"),
    )

    private fun parseFinding(o: JSONObject) = Finding(
        o.getString("id"), o.getString("targetId"), Severity.valueOf(o.getString("severity")),
        o.optString("title"), o.optString("note"),
        if (o.isNull("evidence")) null else o.optString("evidence"), o.optLong("at"),
    )

    private fun parseRun(o: JSONObject) = RunRecord(
        o.getString("targetId"), Step.valueOf(o.getString("step")), o.optString("tool"),
        o.optString("command"), o.optString("outputPath"), o.optLong("at"),
    )
}

/** Engagement records in app-private preferences. Nothing is written in No-Trace mode. */
object EngagementStore {
    const val PREFS = "redteam"
    private const val KEY = "engagements"
    private const val ACTIVE = "active"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): Pair<List<Engagement>, String?> {
        val sp = p(ctx)
        return EngagementJson.fromJson(sp.getString(KEY, null)) to sp.getString(ACTIVE, null)
    }

    fun save(ctx: Context, list: List<Engagement>, activeId: String?, noTrace: Boolean) {
        if (noTrace) return
        val ed = p(ctx).edit().putString(KEY, EngagementJson.toJson(list))
        if (activeId == null) ed.remove(ACTIVE) else ed.putString(ACTIVE, activeId)
        ed.commit()
    }

    fun wipe(ctx: Context) {
        p(ctx).edit().clear().commit()
    }
}
