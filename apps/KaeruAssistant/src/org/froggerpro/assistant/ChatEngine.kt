// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.froggerpro.assistant.core.CloudConfig
import org.froggerpro.assistant.core.OpenAiProtocol
import org.froggerpro.assistant.core.SseEvent

/** Android Keystore AES-256-GCM vault for the user's cloud API key. Never backed up or exported. */
internal object CloudSecrets {
    private const val ALIAS = "kaeru.cloudkey.v1"
    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, "cloud_key.gcm"))

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    fun hasKey(ctx: Context): Boolean = file(ctx).baseFile.let { it.isFile && it.length() > 28L }

    fun load(ctx: Context): String = synchronized(this) {
        val input = file(ctx)
        if (!input.baseFile.exists()) return ""
        if (input.baseFile.length() !in 29L..8192L) return ""
        runCatching {
            val bytes = input.readFully()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(12)))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8).trim()
        }.getOrDefault("")
    }

    fun save(ctx: Context, rawKey: String): Boolean = synchronized(this) {
        val trimmed = rawKey.trim()
        val out = file(ctx)
        if (trimmed.isEmpty()) {
            out.delete()
            return true
        }
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val stream = out.startWrite()
            try {
                stream.write(cipher.iv)
                stream.write(encrypted)
                out.finishWrite(stream)
            } catch (e: Exception) {
                out.failWrite(stream)
                throw e
            }
        }.isSuccess
    }

    fun clear(ctx: Context) = synchronized(this) {
        file(ctx).delete()
    }
}

internal object ChatEngine {
    data class Reply(
        val text: String,
        val sessionId: String? = null,
        val isError: Boolean = false,
        val telemetry: String? = null,
    )

    data class TestResult(
        val ok: Boolean,
        val message: String,
        val models: List<String> = emptyList(),
    )

    private fun readBounded(stream: java.io.InputStream?, maxChars: Int): String = runCatching {
        stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            val out = StringBuilder(minOf(maxChars, 4096))
            val buf = CharArray(4096)
            while (out.length < maxChars) {
                val n = reader.read(buf, 0, minOf(buf.size, maxChars - out.length))
                if (n <= 0) break
                out.append(buf, 0, n)
            }
            out.toString()
        }.orEmpty()
    }.getOrDefault("")

    private fun isBlockedByOsMode(config: CloudConfig): Boolean = !config.isLoopback && cloudBlocked()

    fun cloudBlocked(): Boolean {
        val mode = runCatching { File("/data/local/kaeru/mode").readText().trim() }.getOrDefault("")
        val guard = runCatching { File("/data/local/kaeru/guard").readText().trim() }.getOrDefault("")
        return mode == "dark" || mode == "rf" || guard == "lab_airgap"
    }

    suspend fun testConnection(ctx: Context, config: CloudConfig): TestResult = runInterruptible(Dispatchers.IO) {
        val baseUrl = config.effectiveBaseUrl
        OpenAiProtocol.validateEndpointUrl(baseUrl)?.let { return@runInterruptible TestResult(false, it) }
        if (isBlockedByOsMode(config)) {
            return@runInterruptible TestResult(false, "Cloud access is disabled in Dark, RF Silent, or the Lab airgap.")
        }
        val apiKey = CloudSecrets.load(ctx)
        if (config.preset.requiresApiKey && apiKey.isEmpty()) {
            return@runInterruptible TestResult(false, "Save an API key for ${config.preset.label} first.")
        }
        val conn = (URL(OpenAiProtocol.modelsUrl(baseUrl)).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            val code = conn.responseCode
            val body = readBounded(if (code in 200..299) conn.inputStream else conn.errorStream, 262_144)
            if (code !in 200..299) {
                return@runInterruptible TestResult(false, OpenAiProtocol.explainHttpError(code, body, config.hostLabel))
            }
            val models = OpenAiProtocol.parseModelsList(body)
            val summary = if (models.isNotEmpty()) {
                "Connected to ${config.hostLabel} · ${models.size} models available"
            } else {
                "Connected to ${config.hostLabel}"
            }
            TestResult(true, summary, models)
        } catch (_: UnknownHostException) {
            TestResult(false, "Could not reach ${config.hostLabel}. Check the URL and network connection.")
        } catch (_: SocketTimeoutException) {
            TestResult(false, "Connection to ${config.hostLabel} timed out.")
        } catch (e: Exception) {
            val kind = e.javaClass.simpleName
            TestResult(false, "Could not connect to ${config.hostLabel} ($kind).")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun send(
        ctx: Context,
        config: CloudConfig,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        prompt: String,
        image: String?,
        update: (String) -> Unit,
    ): Reply = runInterruptible(Dispatchers.IO) {
        val baseUrl = config.effectiveBaseUrl
        OpenAiProtocol.validateEndpointUrl(baseUrl)?.let { return@runInterruptible Reply(it, isError = true) }
        if (isBlockedByOsMode(config)) {
            return@runInterruptible Reply("Cloud chat is unavailable in Dark, RF Silent, or the Lab airgap.", isError = true)
        }
        val model = config.effectiveModel
        if (model.isBlank()) {
            return@runInterruptible Reply("Set a model name in Cloud setup first.", isError = true)
        }
        val apiKey = CloudSecrets.load(ctx)
        if (config.preset.requiresApiKey && apiKey.isEmpty()) {
            return@runInterruptible Reply("Save an API key for ${config.preset.label} in Cloud setup first.", isError = true)
        }
        val payload = OpenAiProtocol.buildChatRequest(
            model = model,
            systemPrompt = systemPrompt,
            history = history,
            prompt = prompt,
            imageBase64 = image,
        ).toByteArray(Charsets.UTF_8)

        val conn = (URL(OpenAiProtocol.chatCompletionsUrl(baseUrl)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream, application/json")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = readBounded(conn.errorStream, 16_384)
                return@runInterruptible Reply(
                    OpenAiProtocol.explainHttpError(code, errBody, config.hostLabel),
                    isError = true,
                )
            }
            val collected = StringBuilder()
            var streamError: String? = null
            var unexpectedTool = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    if (Thread.currentThread().isInterrupted) break
                    val line = reader.readLine() ?: break
                    when (val ev = OpenAiProtocol.parseSseLine(line)) {
                        is SseEvent.Delta -> {
                            val room = 32_000 - collected.length
                            if (room > 0) {
                                val chunk = ev.text.take(room)
                                collected.append(chunk)
                                update(chunk)
                            }
                        }
                        SseEvent.Done -> break
                        SseEvent.ToolCall -> {
                            unexpectedTool = true
                            break
                        }
                        is SseEvent.Error -> {
                            streamError = ev.message
                            break
                        }
                        SseEvent.Ignore -> Unit
                    }
                }
            }
            if (unexpectedTool) {
                return@runInterruptible Reply("The reply was dropped because the provider returned a tool call.", isError = true)
            }
            if (streamError != null) {
                return@runInterruptible Reply("Provider error: ${streamError.take(160)}", isError = true)
            }
            val answer = collected.toString().trim()
            if (answer.isNotBlank()) {
                Reply(answer)
            } else {
                Reply("No reply received from ${config.hostLabel}. Check the model name and try again.", isError = true)
            }
        } catch (_: UnknownHostException) {
            Reply("Could not reach ${config.hostLabel}. Check the URL and network connection.", isError = true)
        } catch (_: SocketTimeoutException) {
            Reply("The request to ${config.hostLabel} timed out. Try again.", isError = true)
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            val kind = e.javaClass.simpleName
            Reply("Cloud request failed ($kind). Check Cloud setup and network connection.", isError = true)
        } finally {
            conn.disconnect()
        }
    }
}
