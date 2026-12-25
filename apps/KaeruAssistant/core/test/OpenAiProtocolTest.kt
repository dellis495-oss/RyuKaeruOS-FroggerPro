// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertEq(expected: Any?, actual: Any?, label: String = "") {
    if (expected != actual) {
        val prefix = if (label.isEmpty()) "" else "$label: "
        throw AssertionError("${prefix}expected <$expected> but was <$actual>")
    }
}

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

fun main() {
    testPresetsAndNormalization()
    testEndpointValidation()
    testChatRequestBuilding()
    testSseParsing()
    testModelsAndErrorParsing()
}

private fun testPresetsAndNormalization() {
    assertEq(CloudPreset.OPENAI, CloudPreset.fromId("openai"))
    assertEq(CloudPreset.OPENROUTER, CloudPreset.fromId("openrouter"))
    assertEq(CloudPreset.GEMINI, CloudPreset.fromId("gemini"))
    assertEq(CloudPreset.OLLAMA, CloudPreset.fromId("ollama"))
    assertEq(CloudPreset.CUSTOM, CloudPreset.fromId("custom"))
    assertEq(CloudPreset.OPENAI, CloudPreset.fromId("unknown"))

    assertEq("https://api.openai.com/v1", OpenAiProtocol.normalizeBaseUrl("https://api.openai.com/v1/"))
    assertEq("https://api.openai.com/v1", OpenAiProtocol.normalizeBaseUrl("https://api.openai.com/v1/chat/completions"))
    assertEq("https://api.openai.com/v1/chat/completions", OpenAiProtocol.chatCompletionsUrl("https://api.openai.com/v1/"))
    assertEq("https://api.openai.com/v1/models", OpenAiProtocol.modelsUrl("https://api.openai.com/v1"))
}

private fun testEndpointValidation() {
    assertEq(null, OpenAiProtocol.validateEndpointUrl("https://api.openai.com/v1"))
    assertEq(null, OpenAiProtocol.validateEndpointUrl("https://openrouter.ai/api/v1"))
    assertEq(null, OpenAiProtocol.validateEndpointUrl("https://generativelanguage.googleapis.com/v1beta/openai"))
    assertEq(null, OpenAiProtocol.validateEndpointUrl("http://127.0.0.1:11434/v1"))
    assertEq(null, OpenAiProtocol.validateEndpointUrl("http://localhost:11434/v1"))

    assertTrue(OpenAiProtocol.validateEndpointUrl("") != null, "empty url rejected")
    assertTrue(OpenAiProtocol.validateEndpointUrl("http://api.openai.com/v1") != null, "remote http rejected")
    assertTrue(OpenAiProtocol.validateEndpointUrl("ftp://api.openai.com/v1") != null, "non-http scheme rejected")
    assertTrue(OpenAiProtocol.validateEndpointUrl("https://user:pass@api.openai.com/v1") != null, "userinfo rejected")
    assertTrue(OpenAiProtocol.validateEndpointUrl("https://api.openai.com/v1 bad") != null, "whitespace rejected")
}

private fun testChatRequestBuilding() {
    val req = OpenAiProtocol.buildChatRequest(
        model = "gpt-4o-mini",
        systemPrompt = "Be concise.",
        history = listOf("hi" to "hello"),
        prompt = "next question",
    )
    val parsed = Json.parse(req) as Map<*, *>
    assertEq("gpt-4o-mini", parsed["model"])
    assertEq(true, parsed["stream"])
    assertTrue(!parsed.containsKey("tools"), "tools must not be sent")
    val msgs = parsed["messages"] as List<*>
    assertEq(4, msgs.size)
    assertEq("system", (msgs[0] as Map<*, *>)["role"])
    assertEq("user", (msgs[1] as Map<*, *>)["role"])
    assertEq("assistant", (msgs[2] as Map<*, *>)["role"])
    assertEq("next question", (msgs[3] as Map<*, *>)["content"])

    val imgReq = OpenAiProtocol.buildChatRequest(
        model = "gpt-4o-mini",
        systemPrompt = "",
        history = emptyList(),
        prompt = "describe",
        imageBase64 = "QUJD",
    )
    val imgParsed = Json.parse(imgReq) as Map<*, *>
    val imgMsgs = imgParsed["messages"] as List<*>
    assertEq(1, imgMsgs.size)
    val parts = (imgMsgs[0] as Map<*, *>)["content"] as List<*>
    assertEq(2, parts.size)
    assertEq("text", (parts[0] as Map<*, *>)["type"])
    assertEq("image_url", (parts[1] as Map<*, *>)["type"])
    val urlObj = (parts[1] as Map<*, *>)["image_url"] as Map<*, *>
    assertEq("data:image/jpeg;base64,QUJD", urlObj["url"])
}

private fun testSseParsing() {
    assertEq(SseEvent.Ignore, OpenAiProtocol.parseSseLine(""))
    assertEq(SseEvent.Ignore, OpenAiProtocol.parseSseLine(": keep-alive"))
    assertEq(SseEvent.Done, OpenAiProtocol.parseSseLine("data: [DONE]"))
    assertEq(
        SseEvent.Delta("Hello"),
        OpenAiProtocol.parseSseLine("""data: {"choices":[{"delta":{"content":"Hello"}}]}"""),
    )
    assertEq(
        SseEvent.Delta("Full reply"),
        OpenAiProtocol.parseSseLine("""{"choices":[{"message":{"content":"Full reply"}}]}"""),
    )
    assertEq(
        SseEvent.ToolCall,
        OpenAiProtocol.parseSseLine("""data: {"choices":[{"delta":{"tool_calls":[{"id":"1"}]}}]}"""),
    )
    val err = OpenAiProtocol.parseSseLine("""data: {"error":{"message":"Quota exceeded"}}""")
    assertEq(SseEvent.Error("Quota exceeded"), err)
}

private fun testModelsAndErrorParsing() {
    val models = OpenAiProtocol.parseModelsList("""{"data":[{"id":"gpt-4o-mini"},{"id":"gpt-4o"},{"id":"gpt-4o-mini"}]}""")
    assertEq(listOf("gpt-4o", "gpt-4o-mini"), models)
    assertTrue(OpenAiProtocol.explainHttpError(401, "", "api.openai.com").contains("API key"), "401 mentions API key")
    assertTrue(OpenAiProtocol.explainHttpError(429, "", "api.openai.com").contains("Rate limit"), "429 mentions rate limit")
    val redacted = OpenAiProtocol.explainHttpError(400, """{"error":{"message":"bad key sk-ant-api03-secret1234567890"}}""", "example.com")
    assertTrue(!redacted.contains("secret1234567890"), "secrets redacted from errors")
}
