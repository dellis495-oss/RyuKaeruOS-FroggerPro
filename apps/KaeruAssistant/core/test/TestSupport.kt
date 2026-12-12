// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Runs a suspend block; the fakes complete synchronously so no dispatcher is needed. */
internal fun <T> runSuspend(block: suspend () -> T): T {
    var out: Result<T>? = null
    block.startCoroutine(object : kotlin.coroutines.Continuation<T> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<T>) { out = result }
    })
    return out!!.getOrThrow()
}

internal class FakeHost(var level: Level, var answer: Boolean = true) : McpHost {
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
