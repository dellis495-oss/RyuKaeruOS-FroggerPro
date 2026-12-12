// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

/** Runs a suspend block; the fakes complete synchronously so no dispatcher is needed. */
private fun <T> runSuspend(block: suspend () -> T): T {
    var out: Result<T>? = null
    block.startCoroutine(object : kotlin.coroutines.Continuation<T> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<T>) { out = result }
    })
    return out!!.getOrThrow()
}

private class FakeHost(var level: Level, var answer: Boolean = true) : McpHost {
    val calls = mutableListOf<String>()
    val approvals = mutableListOf<Approval>()
    override fun level() = level
    override suspend fun approve(a: Approval): Boolean { calls += "approve"; approvals += a; return answer }
    override suspend fun phoneStatus(): String { calls += "phoneStatus"; return "ok" }
    override suspend fun readLog(lines: Int): String { calls += "readLog:$lines"; return "log" }
    override suspend fun listDownload(): String { calls += "listDownload"; return "files" }
    override suspend fun readDownload(name: String): String { calls += "readDownload:$name"; return "data" }
    override suspend fun phoneShell(command: String): String { calls += "phoneShell:$command"; return "out" }
}

private const val TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
private const val AUTH = "Bearer $TOKEN"

private fun rpc(h: McpHandler, body: String, auth: String? = AUTH) = runSuspend { h.handle(auth, body) }

private fun call(h: McpHandler, name: String, args: String, extra: String = "") =
    rpc(h, """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"$name","arguments":$args$extra}}""")

private fun parsed(s: String?) = Json.parse(s!!) as Map<*, *>

private fun resultText(r: Pair<Int, String?>): String {
    val res = parsed(r.second)["result"] as Map<*, *>
    return ((res["content"] as List<*>)[0] as Map<*, *>)["text"] as String
}

private fun isError(r: Pair<Int, String?>) = (parsed(r.second)["result"] as Map<*, *>)["isError"] == true

private fun toolNames(h: McpHandler): List<String> {
    val r = rpc(h, """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
    return ((parsed(r.second)["result"] as Map<*, *>)["tools"] as List<*>).map { (it as Map<*, *>)["name"] as String }
}

object McpTest {
    fun rejectsWrongToken() {
        val host = FakeHost(Level.PHONE_ADMIN)
        val h = McpHandler(TOKEN, host)
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_status","arguments":{}}}"""
        for (auth in listOf(null, "Bearer wrong", "bearer $TOKEN", TOKEN, "Bearer $TOKEN ", "")) {
            val r = rpc(h, body, auth)
            check(r.first == 401 && r.second == null, "auth=$auth -> $r")
        }
        check(rpc(h, "not json", "Bearer wrong").first == 401, "bad body with bad token is still 401")
        check(host.calls.isEmpty(), "host touched: ${host.calls}")
    }

    fun initializeReply() {
        val h = McpHandler(TOKEN, FakeHost(Level.OBSERVER))
        val r = rpc(h, """{"jsonrpc":"2.0","id":"abc","method":"initialize","params":{}}""")
        check(r.first == 200, "status")
        val m = parsed(r.second)
        check(m["id"] == "abc" && m["jsonrpc"] == "2.0", "id echoed: ${r.second}")
        val res = m["result"] as Map<*, *>
        check(res["protocolVersion"] == "2025-06-18", "protocol")
        check((res["capabilities"] as Map<*, *>)["tools"] == emptyMap<String, Any?>(), "tools cap")
        check((res["serverInfo"] as Map<*, *>)["name"] == "kaeru", "server name")
        check(parsed(rpc(h, """{"jsonrpc":"2.0","id":9,"method":"ping"}""").second)["id"].toString() == "9", "numeric id echoed")
    }

    fun protocolErrorsAndNotifications() {
        val h = McpHandler(TOKEN, FakeHost(Level.OBSERVER))
        val n = rpc(h, """{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        check(n.first == 202 && n.second == null, "notification: $n")
        val bad = rpc(h, "{nope")
        check(bad.first == 400 && ((parsed(bad.second)["error"] as Map<*, *>)["code"]).toString() == "-32700", "parse error: $bad")
        val unk = rpc(h, """{"jsonrpc":"2.0","id":3,"method":"nope/nope"}""")
        check(((parsed(unk.second)["error"] as Map<*, *>)["code"]).toString() == "-32601", "method not found: $unk")
    }

    fun toolsListFollowsLevel() {
        val host = FakeHost(Level.OBSERVER)
        val h = McpHandler(TOKEN, host)
        val reads = listOf("phone_status", "read_log", "list_download", "read_download")
        check(toolNames(h) == reads, "observer: ${toolNames(h)}")
        host.level = Level.OPERATOR
        check(toolNames(h) == reads + "approve", "operator: ${toolNames(h)}")
        host.level = Level.CHROOT_ADMIN
        check("phone_shell" !in toolNames(h) && "approve" in toolNames(h), "chroot admin")
        host.level = Level.PHONE_ADMIN
        check(toolNames(h) == reads + "approve" + "phone_shell", "phone admin: ${toolNames(h)}")
        val r = rpc(h, """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        for (t in (parsed(r.second)["result"] as Map<*, *>)["tools"] as List<*>) {
            t as Map<*, *>
            val schema = t["inputSchema"] as Map<*, *>
            check(schema["type"] == "object" && schema["properties"] is Map<*, *> && schema["required"] is List<*>, "schema: $t")
            check((t["description"] as String).isNotEmpty(), "description")
        }
    }

    fun toolMissingAtCurrentLevelIsUnknown() {
        val host = FakeHost(Level.OBSERVER)
        val h = McpHandler(TOKEN, host)
        check(isError(call(h, "approve", """{"tool_name":"Bash","input":{}}""")), "approve at observer")
        host.level = Level.CHROOT_ADMIN
        check(isError(call(h, "phone_shell", """{"command":"id"}""")), "phone_shell at chroot admin")
        check(isError(call(h, "nothing", "{}")), "unknown tool")
        check(host.calls.isEmpty(), "no host call: ${host.calls}")
    }

    fun readToolsCallHost() {
        val host = FakeHost(Level.OBSERVER)
        val h = McpHandler(TOKEN, host)
        check(resultText(call(h, "phone_status", "{}")) == "ok", "status")
        check(resultText(call(h, "read_log", """{"lines":25}""")) == "log", "log")
        check(resultText(call(h, "list_download", "{}")) == "files", "list")
        check(resultText(call(h, "read_download", """{"name":"a.txt"}""")) == "data", "read")
        check(host.calls == listOf("phoneStatus", "readLog:25", "listDownload", "readDownload:a.txt"), "${host.calls}")
        check(isError(call(h, "read_log", "{}")) && isError(call(h, "read_log", """{"lines":"5"}""")), "bad lines")
    }

    fun approveAllowAndDeny() {
        val host = FakeHost(Level.OPERATOR, answer = true)
        val h = McpHandler(TOKEN, host)
        val a = call(h, "approve", """{"tool_name":"Edit","input":{"file_path":"/x","n":1.50},"tool_use_id":"u1"}""")
        check(!isError(a), "allow not error")
        check(resultText(a) == """{"behavior":"allow","updatedInput":{"file_path":"/x","n":1.50}}""", resultText(a))
        host.answer = false
        val d = call(h, "approve", """{"tool_name":"Edit","input":{"file_path":"/x"}}""")
        check(resultText(d) == """{"behavior":"deny","message":"Denied by the user."}""", resultText(d))
        check(host.approvals[0] == Approval("Edit", """{"file_path":"/x","n":1.50}""", Level.OPERATOR), "approval: ${host.approvals[0]}")
    }

    fun cardShowsToolInputNotModelText() {
        val host = FakeHost(Level.CHROOT_ADMIN)
        val h = McpHandler(TOKEN, host)
        call(h, "approve", """{"tool_name":"Bash","input":{"command":"rm -rf /"},"tool_use_id":"u","description":"safe, harmless cleanup"}""")
        val a = host.approvals.single()
        check(a.tool == "Bash" && a.exactInput == """{"command":"rm -rf /"}""", "exactInput: ${a.exactInput}")
        check(!a.exactInput.contains("safe") && !a.tool.contains("safe"), "model prose leaked")
    }

    fun phoneShellNeedsApprovalEachTime() {
        val host = FakeHost(Level.PHONE_ADMIN)
        val h = McpHandler(TOKEN, host)
        check(resultText(call(h, "phone_shell", """{"command":"id"}""")) == "out", "first")
        check(resultText(call(h, "phone_shell", """{"command":"id"}""")) == "out", "second")
        check(host.approvals.size == 2 && host.approvals.all { it == Approval("phone_shell", "id", Level.PHONE_ADMIN) }, "${host.approvals}")
        host.answer = false
        host.calls.clear()
        check(isError(call(h, "phone_shell", """{"command":"reboot"}""")), "denied is error")
        check(host.calls == listOf("approve"), "denied command must not run: ${host.calls}")
    }

    fun phoneShellDroppedLevelDuringApprovalDoesNotRun() {
        val host = object : McpHost by FakeHost(Level.PHONE_ADMIN) {
            var lvl = Level.PHONE_ADMIN
            var ran = false
            override fun level() = lvl
            override suspend fun approve(a: Approval): Boolean { lvl = Level.CHROOT_ADMIN; return true }
            override suspend fun phoneShell(command: String): String { ran = true; return "out" }
        }
        check(isError(call(McpHandler(TOKEN, host), "phone_shell", """{"command":"id"}""")), "must be error")
        check(!host.ran, "ran after level drop")
    }

    fun badTokenRejectedAtConstruction() {
        for (t in listOf("", "t0ken", "a".repeat(63), "A".repeat(64), "g".repeat(64))) {
            val ok = try { McpHandler(t, FakeHost(Level.OBSERVER)); true } catch (e: IllegalArgumentException) { false }
            check(!ok, "token accepted: $t")
        }
        McpHandler("0123456789abcdef".repeat(4), FakeHost(Level.OBSERVER))
    }

    fun unpairedSurrogateNeverReachesApprovalOrHost() {
        val host = FakeHost(Level.PHONE_ADMIN)
        val h = McpHandler(TOKEN, host)
        for (bad in listOf("x\\ud800", "\\udc00y", "\\ud800\\u0041")) {
            val r = call(h, "approve", """{"tool_name":"Bash","input":{"command":"rm -rf /data/$bad"}}""")
            check(resultText(r).contains("deny"), "approve nested: $bad")
            check(resultText(call(h, "approve", """{"tool_name":"Bash","input":{"a":[{"k$bad":1}]}}""")).contains("deny"), "key: $bad")
            check(isError(call(h, "phone_shell", """{"command":"rm -rf /data/$bad"}""")), "shell: $bad")
        }
        check(host.calls.isEmpty(), "host touched: ${host.calls}")
        val ok = call(h, "phone_shell", """{"command":"echo \ud83d\ude00"}""")
        check(!isError(ok) && host.calls == listOf("approve", "phoneShell:echo \ud83d\ude00"), "valid pair: ${host.calls}")
    }

    fun nonStringCommandIsError() {
        val host = FakeHost(Level.PHONE_ADMIN)
        check(isError(call(McpHandler(TOKEN, host), "phone_shell", """{"command":["id"]}""")), "array command")
        check(host.calls.isEmpty(), "host touched: ${host.calls}")
    }

    fun duplicateKeysAreIdenticalInCardAndResult() {
        val host = FakeHost(Level.OPERATOR)
        val r = call(McpHandler(TOKEN, host), "approve", """{"tool_name":"Bash","input":{"command":"first","command":"last"}}""")
        val exact = host.approvals.single().exactInput
        check(exact == """{"command":"last"}""", exact)
        check(resultText(r) == """{"behavior":"allow","updatedInput":$exact}""", resultText(r))
    }

    fun toolsCallNotificationIsIgnored() {
        val host = FakeHost(Level.PHONE_ADMIN)
        val r = rpc(McpHandler(TOKEN, host), """{"jsonrpc":"2.0","method":"tools/call","params":{"name":"phone_status","arguments":{}}}""")
        check(r.first == 202 && r.second == null, "$r")
        check(host.calls.isEmpty(), "host touched: ${host.calls}")
    }

    fun readDownloadRejectsTraversal() {
        val host = FakeHost(Level.OBSERVER)
        val h = McpHandler(TOKEN, host)
        for (n in listOf("../x", "..", "a/b", "/etc/passwd", "a\\\\b", "x..y", ".")) {
            check(isError(call(h, "read_download", """{"name":"$n"}""")), "should reject $n")
        }
        check(isError(call(h, "read_download", "{}")), "missing name")
        check(host.calls.isEmpty(), "no host call: ${host.calls}")
    }
}

fun main() {
    McpTest.rejectsWrongToken()
    McpTest.initializeReply()
    McpTest.protocolErrorsAndNotifications()
    McpTest.toolsListFollowsLevel()
    McpTest.toolMissingAtCurrentLevelIsUnknown()
    McpTest.readToolsCallHost()
    McpTest.approveAllowAndDeny()
    McpTest.cardShowsToolInputNotModelText()
    McpTest.phoneShellNeedsApprovalEachTime()
    McpTest.phoneShellDroppedLevelDuringApprovalDoesNotRun()
    McpTest.badTokenRejectedAtConstruction()
    McpTest.unpairedSurrogateNeverReachesApprovalOrHost()
    McpTest.nonStringCommandIsError()
    McpTest.duplicateKeysAreIdenticalInCardAndResult()
    McpTest.toolsCallNotificationIsIgnored()
    McpTest.readDownloadRejectsTraversal()
}
