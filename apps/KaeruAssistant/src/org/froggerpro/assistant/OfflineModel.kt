// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import org.froggerpro.assistant.core.AssistantStats
import org.froggerpro.assistant.core.ChatTemplate
import org.froggerpro.assistant.core.GgufInspector
import org.froggerpro.assistant.core.GgufMetadata
import org.froggerpro.assistant.core.InferenceConfig
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Direct subprocess under the app UID. No shell, daemon, network access or prompt files. */
internal object OfflineModel {
    /** The ROM holds the engine and the small model; the standalone app carries the engine and downloads models. */
    private class Engine(val exe: File, val lib: File) {
        val cpu = File(lib, "libggml-cpu-android_armv8.0_1.so")
        fun ready() = exe.canExecute() && cpu.canRead()
    }

    private fun engine(ctx: Context) = if (ctx.standalone) {
        File(ctx.applicationInfo.nativeLibraryDir).let { Engine(File(it, "libkaeru_llama.so"), it) }
    } else {
        Engine(File("/system_ext/bin/kaeru-ai/llama-completion"), File("/system_ext/lib64/kaeru-ai"))
    }

    private fun small(ctx: Context) =
        if (ctx.standalone) ModelLibrary.file(ctx, PinnedModel.SMALL) else File("/system_ext/etc/kaeru-ai/model.gguf")

    private fun weights(ctx: Context) = when (ModelLibrary.selectedSlot(ctx)) {
        ModelSlot.PINNED_15B -> ModelLibrary.file(ctx, PinnedModel.LARGE)
        ModelSlot.CUSTOM_GGUF -> ModelLibrary.customFile(ctx)
        ModelSlot.BUNDLED_05B -> small(ctx)
    }

    private const val END = " [end of text]"
    private const val MAX_OUTPUT_CHARS = 32768
    private val slot = Mutex()

    private fun hasGgufMagic(file: File): Boolean {
        if (!file.canRead() || file.length() < 1024L * 1024L) return false
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(4)
                input.read(header) == 4 &&
                    header[0] == 'G'.code.toByte() &&
                    header[1] == 'G'.code.toByte() &&
                    header[2] == 'U'.code.toByte() &&
                    header[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    suspend fun check(ctx: Context): String = runInterruptible(Dispatchers.IO) {
        when {
            !engine(ctx).ready() ->
                "Missing CPU runtime. " + if (ctx.standalone) "Install Crybaby again." else "Check your ROM version."
            !hasGgufMagic(weights(ctx)) ->
                if (ctx.standalone) "Engine ready. Download a model above first." else "Missing model. Check your ROM version."
            else -> GgufInspector.inspectFile(weights(ctx))?.let { "Runtime ready · ${it.summaryLine()}" }
                ?: "Model and CPU runtime found."
        }
    }

    suspend fun inspectModel(ctx: Context, useLarge: Boolean): GgufMetadata? = runInterruptible(Dispatchers.IO) {
        val target = if (useLarge && ModelLibrary.installed(ctx)) ModelLibrary.file(ctx, PinnedModel.LARGE) else small(ctx)
        GgufInspector.inspectFile(target)
    }

    suspend fun inspectCustomModel(ctx: Context): GgufMetadata? = runInterruptible(Dispatchers.IO) {
        if (!ModelLibrary.customInstalled(ctx)) return@runInterruptible null
        GgufInspector.inspectFile(ModelLibrary.customFile(ctx))
    }

    private fun turn(role: String, text: String) =
        "<|im_start|>$role\n" + text.replace("<|", "< |") + "<|im_end|>\n"

    const val INPUT_LIMIT = 3450
    private fun request(question: String) = turn("user", question) + "<|im_start|>assistant\n"
    fun requestBytes(question: String) = request(question).toByteArray().size

    suspend fun reply(
        ctx: Context,
        question: String,
        previous: List<Pair<String, String>>,
        update: (String) -> Unit,
        config: InferenceConfig = InferenceConfig(),
    ): ChatEngine.Reply = runInterruptible(Dispatchers.IO) {
        fun failure(msg: String) = ChatEngine.Reply(msg, isError = true)
        val engine = engine(ctx)
        val weights = weights(ctx)
        if (!engine.ready()) return@runInterruptible failure("Offline engine missing. Check the model in Setup.")
        if (!hasGgufMagic(weights)) return@runInterruptible failure(
            if (ctx.standalone) "No model yet. Download one in Setup, under Models." else "Offline package missing. Check the bundled model in Setup.",
        )
        val budget = profile(ctx)
        val power = ctx.getSystemService(PowerManager::class.java)
        fun hot() = (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
        if (hot()) return@runInterruptible failure("Phone is hot. Let it cool before using local chat.")
        // The byte budget bounds tokens even with byte fallback on unfamiliar scripts.
        val template = ModelLibrary.activeTemplate(ctx)
        val formatted = template.formatConversation(
            systemPrompt = config.resolveSystemPrompt(),
            previous = previous,
            question = question,
            maxTurns = config.contextTurns.turns,
            inputLimitBytes = INPUT_LIMIT,
        )
        if (!formatted.fits) return@runInterruptible failure("Shorten your text or document to fit the local context (3,450 UTF-8 bytes).")
        val promptBytes = formatted.bodyBytes
        val input = formatted.fullPrompt
        if (!slot.tryLock()) return@runInterruptible failure("Local model is busy in another window.")
        try {
            val startedMs = android.os.SystemClock.elapsedRealtime()
            val maxOut = config.effectiveOutputTokens(budget.output)
            val argv = mutableListOf(
                engine.exe.path, "-m", weights.path, "-t", budget.threads.toString(), "-c", "4096",
                "-n", maxOut.toString(), "--no-display-prompt", "--no-conversation",
                "--no-warmup", "--no-escape",
            )
            argv.addAll(config.samplingArgs())
            argv.add("-f")
            argv.add("/dev/stdin")
            val builder = ProcessBuilder(argv)
            builder.directory(engine.exe.parentFile)
            builder.environment().apply {
                clear()
                put("LD_LIBRARY_PATH", engine.lib.path)
                put("GGML_BACKEND_PATH", engine.cpu.path)
                put("LANG", "C.UTF-8")
            }
            builder.redirectErrorStream(false)
            val process = builder.start()
            try {
                val output = StringBuilder()
                val stderrSnippet = StringBuilder()
                val reader = thread(isDaemon = true, name = "KaeruLocalReply") {
                    try {
                        process.inputStream.bufferedReader().use { reader ->
                            val chunk = CharArray(512)
                            while (true) {
                                val n = reader.read(chunk)
                                if (n <= 0) break
                                val remaining = MAX_OUTPUT_CHARS - output.length
                                if (remaining > 0) {
                                    val take = minOf(n, remaining)
                                    val delta = String(chunk, 0, take)
                                    output.append(delta)
                                    update(delta)
                                }
                            }
                        }
                    } catch (_: java.io.IOException) {
                        // Cancellation closes the pipe.
                    }
                }
                val errReader = thread(isDaemon = true, name = "KaeruLocalErr") {
                    try {
                        process.errorStream.bufferedReader().use { reader ->
                            val chunk = CharArray(512)
                            while (true) {
                                val n = reader.read(chunk)
                                if (n <= 0) break
                                val remaining = 1024 - stderrSnippet.length
                                if (remaining > 0) stderrSnippet.append(chunk, 0, minOf(n, remaining))
                            }
                        }
                    } catch (_: java.io.IOException) {
                        // Cancellation closes the pipe.
                    }
                }
                runCatching { process.outputStream.use { it.write(input.toByteArray()) } }
                val until = android.os.SystemClock.elapsedRealtime() + 120000
                while (!process.waitFor(1, TimeUnit.SECONDS)) {
                    if (hot()) return@runInterruptible failure("Stopped to cool down.")
                    if (android.os.SystemClock.elapsedRealtime() >= until) return@runInterruptible failure("Local inference timed out.")
                }
                reader.join(1500)
                errReader.join(500)
                if (reader.isAlive || process.exitValue() != 0) {
                    val hint = stderrSnippet.toString().lineSequence()
                        .firstOrNull { it.contains("error", true) || it.contains("denied", true) || it.contains("cannot", true) }
                        ?.trim()?.take(160)
                    return@runInterruptible failure(
                        if (!hint.isNullOrBlank()) "Local inference failed ($hint)."
                        else "Local inference failed. Check the CPU runtime.",
                    )
                }
                val answer = template.cleanOutput(output.toString())
                val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedMs
                val telemetry = AssistantStats.formatTelemetry(elapsedMs, answer.length, promptBytes, INPUT_LIMIT)
                if (answer.isEmpty()) failure("The model returned no text.")
                else ChatEngine.Reply(answer, telemetry = telemetry)
            } finally {
                if (process.isAlive) process.destroyForcibly()
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
        } finally {
            slot.unlock()
        }
    }
}
