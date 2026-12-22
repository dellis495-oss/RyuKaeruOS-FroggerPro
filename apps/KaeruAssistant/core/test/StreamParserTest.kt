// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private const val INIT =
    """{"type":"system","subtype":"init","session_id":"s-123","tools":["Bash"],"model":"claude-opus-5-5"}"""
private const val ASSISTANT =
    """{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"text","text":"Hello"},{"type":"tool_use","id":"tu1","name":"Bash","input":{"command":"ls -la"}}]},"session_id":"s-123"}"""
private const val TOOL_RESULT =
    """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"tu1","content":"total 0","is_error":false}]},"session_id":"s-123"}"""
private const val TOOL_RESULT_LIST =
    """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"tu2","content":[{"type":"text","text":"a"},{"type":"text","text":"b"}],"is_error":true}]},"session_id":"s-123"}"""
private const val RESULT_OK =
    """{"type":"result","subtype":"success","is_error":false,"result":"Done.","session_id":"s-123"}"""
private const val RESULT_ERR =
    """{"type":"result","subtype":"error_during_execution","is_error":true,"session_id":"s-123"}"""

object StreamParserTest {
    fun initMapsToStarted() {
        check(StreamParser().line(INIT) == listOf(EngineEvent.Started("s-123")), "init")
    }

    fun assistantMapsToTextAndToolUse() {
        val e = StreamParser().line(ASSISTANT)
        check(e == listOf(
            EngineEvent.Text("Hello"),
            EngineEvent.ToolUse("tu1", "Bash", """{"command":"ls -la"}"""),
        ), "assistant: $e")
    }

    fun toolUseInputKeepsKeyOrder() {
        val l = """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t","name":"Edit","input":{"path":"/a","old":"x\ny","new":"z","n":2}}]}}"""
        val e = StreamParser().line(l)
        check(e == listOf(EngineEvent.ToolUse("t", "Edit", """{"path":"/a","old":"x\ny","new":"z","n":2}""")), "order: $e")
    }

    fun toolUseInputKeepsNumberTokens() {
        val l = """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t","name":"X","input":{"a":12345678901234567890,"b":1.0E-4,"c":1e999}}]}}"""
        val e = StreamParser().line(l)
        check(e == listOf(EngineEvent.ToolUse("t", "X", """{"a":12345678901234567890,"b":1.0E-4,"c":1e999}""")), "numbers: $e")
    }

    fun toolResultString() {
        check(StreamParser().line(TOOL_RESULT) == listOf(EngineEvent.ToolResult("tu1", "total 0", false)), "tr")
    }

    fun toolResultListJoinsWithNewline() {
        check(StreamParser().line(TOOL_RESULT_LIST) == listOf(EngineEvent.ToolResult("tu2", "a\nb", true)), "trl")
    }

    fun resultSuccessAndError() {
        check(StreamParser().line(RESULT_OK) == listOf(EngineEvent.Finished(true, "Done.", "s-123")), "ok")
        val e = StreamParser().line(RESULT_ERR)
        check(e.size == 1 && e[0] is EngineEvent.Finished, "err: $e")
        val f = e[0] as EngineEvent.Finished
        check(!f.ok && f.sessionId == "s-123", "err fields: $f")
    }

    fun nonJsonAndUnknownLinesIgnored() {
        val p = StreamParser()
        check(p.line("").isEmpty() && p.line("  ").isEmpty(), "blank")
        check(p.line("warning: something").isEmpty(), "text")
        check(p.line("""{"type":"stream_event","x":1}""").isEmpty(), "unknown type")
        check(p.line("[1,2]").isEmpty(), "array")
        check(p.line("""{"type":"assistant","message":{"content":"plain"}}""").isEmpty(), "string content")
    }

    fun truncatedLineIsIgnoredAndEndWithoutResultIsError() {
        val p = StreamParser()
        check(p.line(INIT).size == 1, "init")
        check(p.line(ASSISTANT.substring(0, ASSISTANT.length / 2)).isEmpty(), "truncated line ignored")
        val e = p.end()
        check(e == listOf(EngineEvent.Finished(false, "The assistant stopped unexpectedly.", null)), "end: $e")
    }

    fun endAfterResultAddsNothing() {
        val p = StreamParser()
        p.line(RESULT_OK)
        check(p.end().isEmpty(), "end after result")
    }
}

fun main() {
    val partial = """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"hi"}}}"""
    check(StreamParser().line(partial) == listOf(EngineEvent.Text("hi")), "text delta")
    check(StreamParser().line(partial.replace("text_delta", "thinking_delta")).isEmpty(), "private delta")
    StreamParserTest.initMapsToStarted()
    StreamParserTest.assistantMapsToTextAndToolUse()
    StreamParserTest.toolUseInputKeepsKeyOrder()
    StreamParserTest.toolUseInputKeepsNumberTokens()
    StreamParserTest.toolResultString()
    StreamParserTest.toolResultListJoinsWithNewline()
    StreamParserTest.resultSuccessAndError()
    StreamParserTest.nonJsonAndUnknownLinesIgnored()
    StreamParserTest.truncatedLineIsIgnoredAndEndWithoutResultIsError()
    StreamParserTest.endAfterResultAddsNothing()
}
