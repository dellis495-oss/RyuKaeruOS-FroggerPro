// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Native Plugin Manager & Multi-Backend Runtime for KaeruDolphy.
// Supports:
//   1. Declarative JSON plugins (.kaeruplugin) with Compose UI actions + native device bridge
//   2. SHA-256 verified DEX plugins (InMemoryDexClassLoader implementing KaeruDexPlugin)
//   3. Readable .dolphyplugin Python metadata/permission inspection + optional chroot python3 runner
package org.froggerpro.dolphy

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Base64
import dalvik.system.InMemoryDexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Public contract for dynamically loaded native DEX plugins. */
interface KaeruDexPlugin {
    fun id(): String
    fun name(): String
    fun run(action: String, bridge: KaeruPluginBridge): String
}

/** Controlled device API bridge exposed to native DEX and declarative plugins. */
class KaeruPluginBridge(private val context: Context) {
    fun localIpv4(): String = NetToolsEngine.localIpv4()
    fun hasIr(): Boolean = IrEngine.hasBuiltInIr(context)
    fun hasUsbHid(): Boolean = HidEngine.hasUsbHidGadget()

    @Suppress("DEPRECATION")
    fun wifiInfoJson(): String {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = runCatching { wm?.connectionInfo }.getOrNull()
        return JSONObject().apply {
            put("ssid", info?.ssid?.trim('"') ?: "disconnected")
            put("bssid", info?.bssid ?: "00:00:00:00:00:00")
            put("rssi", info?.rssi ?: -127)
            put("linkSpeedMbps", info?.linkSpeed ?: 0)
            put("frequencyMhz", info?.frequency ?: 0)
            put("ipv4", NetToolsEngine.localIpv4())
        }.toString(2)
    }

    fun transmitIrPreset(brand: String, name: String): String {
        val sig = IrEngine.builtInPresets().firstOrNull {
            it.brand.equals(brand, ignoreCase = true) && it.name.equals(name, ignoreCase = true)
        } ?: return "IR preset '$brand / $name' not found."
        return IrEngine.transmit(context, sig).second
    }

    fun setHceUrl(url: String): String {
        KaeruHceService.setEmulation(true, NfcEngine.buildNdefMessage("URI", url))
        return "HCE NDEF emulation active for: $url"
    }

    fun runDiagnosticProbe(ip: String, port: Int): String {
        val banner = NetToolsEngine.probeRtsp(ip, port)
        return if (banner.isNotBlank()) "RTSP response: $banner" else "No RTSP banner at $ip:$port"
    }
}

data class PluginAction(
    val id: String,
    val label: String,
    val kind: String, // "wifi_info" | "lan_arp" | "ir_preset" | "hce_url" | "dex" | "python"
    val arg1: String = "",
    val arg2: String = "",
)

data class InstalledPlugin(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val format: String, // "kaeru-json" | "kaeru-dex" | "dolphy-py"
    val permissions: List<String>,
    val enabled: Boolean,
    val builtIn: Boolean,
    val sourceText: String,
    val dexBase64: String = "",
    val dexClassName: String = "",
    val dexSha256: String = "",
    val actions: List<PluginAction> = emptyList(),
)

object PluginEngine {
    private const val PREFS = "kaeru_dolphy_plugins"
    private const val KEY_SAFE_MODE = "safe_mode"
    private const val KEY_DISABLED_PREFIX = "disabled_"

    private fun pluginDir(context: Context): File =
        File(context.filesDir, "plugins").apply { mkdirs() }

    fun isSafeMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SAFE_MODE, false)

    fun setSafeMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SAFE_MODE, enabled).apply()
    }

    fun isPluginEnabled(context: Context, id: String): Boolean =
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("$KEY_DISABLED_PREFIX$id", false)

    fun setPluginEnabled(context: Context, id: String, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("$KEY_DISABLED_PREFIX$id", !enabled).apply()
    }

    fun builtInPlugins(context: Context): List<InstalledPlugin> = listOf(
        InstalledPlugin(
            id = "kaeru_wifi_diag",
            name = "Wi-Fi Interface Diagnostics",
            version = "1.0.0",
            author = "Ryū KaeruOS",
            description = "Inspects active Wi-Fi link speed, RSSI, frequency, IPv4, and LAN ARP neighbors.",
            format = "kaeru-json",
            permissions = listOf("wifi", "network"),
            enabled = isPluginEnabled(context, "kaeru_wifi_diag"),
            builtIn = true,
            sourceText = "// Built-in native Kotlin declarative plugin",
            actions = listOf(
                PluginAction("wifi", "Read Wi-Fi Status JSON", "wifi_info"),
                PluginAction("arp", "Dump LAN ARP Neighbors", "lan_arp"),
            ),
        ),
        InstalledPlugin(
            id = "kaeru_ir_quick",
            name = "Universal IR Quick Macro",
            version = "1.0.0",
            author = "Ryū KaeruOS",
            description = "One-tap power & mute controls for Samsung, LG, Sony, and Epson displays.",
            format = "kaeru-json",
            permissions = listOf("infrared"),
            enabled = isPluginEnabled(context, "kaeru_ir_quick"),
            builtIn = true,
            sourceText = "// Built-in native Kotlin IR macro plugin",
            actions = listOf(
                PluginAction("sam_pwr", "Samsung TV Power", "ir_preset", "Samsung TV", "Power"),
                PluginAction("lg_pwr", "LG TV Power", "ir_preset", "LG TV", "Power"),
                PluginAction("sony_pwr", "Sony TV Power", "ir_preset", "Sony TV", "Power"),
                PluginAction("epson_mute", "Epson Projector Mute", "ir_preset", "Epson / Generic Projector", "Mute / Blank"),
            ),
        ),
        InstalledPlugin(
            id = "kaeru_nfc_share",
            name = "Quick HCE Tag Share",
            version = "1.0.0",
            author = "Ryū KaeruOS",
            description = "Activates NFC Forum Type 4 HCE emulation for sharing local status or links.",
            format = "kaeru-json",
            permissions = listOf("nfc"),
            enabled = isPluginEnabled(context, "kaeru_nfc_share"),
            builtIn = true,
            sourceText = "// Built-in native Kotlin NFC HCE plugin",
            actions = listOf(
                PluginAction("hce_local", "Emulate Local HTTP Server URL", "hce_url", "local_http"),
            ),
        ),
    )

    fun loadAll(context: Context): List<InstalledPlugin> {
        val list = mutableListOf<InstalledPlugin>()
        list += builtInPlugins(context)
        val dir = pluginDir(context)
        val files = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
        for (f in files) {
            if (!f.isFile) continue
            val text = runCatching { f.readText(StandardCharsets.UTF_8) }.getOrNull() ?: continue
            parsePluginSource(context, f.nameWithoutExtension, text, builtIn = false)?.let { list += it }
        }
        return list
    }

    // Parse either a JSON .kaeruplugin OR a Python .dolphyplugin file into a unified InstalledPlugin.
    fun parsePluginSource(
        context: Context,
        fallbackId: String,
        source: String,
        builtIn: Boolean,
    ): InstalledPlugin? {
        val trimmed = source.trim()
        if (trimmed.startsWith("{")) {
            return runCatching {
                val j = JSONObject(trimmed)
                val id = j.optString("id", fallbackId).replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val perms = mutableListOf<String>()
                val pArr = j.optJSONArray("permissions") ?: JSONArray()
                for (i in 0 until pArr.length()) perms += pArr.optString(i)
                val actions = mutableListOf<PluginAction>()
                val aArr = j.optJSONArray("actions") ?: JSONArray()
                for (i in 0 until aArr.length()) {
                    val a = aArr.optJSONObject(i) ?: continue
                    actions += PluginAction(
                        id = a.optString("id", "act_$i"),
                        label = a.optString("label", "Run"),
                        kind = a.optString("kind", "wifi_info"),
                        arg1 = a.optString("arg1", ""),
                        arg2 = a.optString("arg2", ""),
                    )
                }
                val dexB64 = j.optString("dexBase64", "")
                val dexCls = j.optString("dexClass", "")
                val dexSha = j.optString("dexSha256", "")
                InstalledPlugin(
                    id = id,
                    name = j.optString("name", id),
                    version = j.optString("version", "1.0.0"),
                    author = j.optString("author", "Community"),
                    description = j.optString("description", "Custom KaeruDolphy plugin"),
                    format = if (dexB64.isNotBlank()) "kaeru-dex" else "kaeru-json",
                    permissions = perms,
                    enabled = isPluginEnabled(context, id),
                    builtIn = builtIn,
                    sourceText = source,
                    dexBase64 = dexB64,
                    dexClassName = dexCls,
                    dexSha256 = dexSha,
                    actions = if (actions.isEmpty() && dexB64.isNotBlank()) {
                        listOf(PluginAction("dex_run", "Execute DEX Plugin", "dex", dexCls))
                    } else actions,
                )
            }.getOrNull()
        }

        // Dolphy Python plugin format: __id__, __name__, __version__, __author__, __description__, __permissions__
        fun extractPyStr(varName: String, def: String): String {
            val re = Regex("""^$varName\s*=\s*["']([^"']+)["']""", RegexOption.MULTILINE)
            return re.find(source)?.groupValues?.getOrNull(1) ?: def
        }
        val id = extractPyStr("__id__", fallbackId).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val name = extractPyStr("__name__", id)
        val version = extractPyStr("__version__", "1.0.0")
        val author = extractPyStr("__author__", "Dolphy Community")
        val desc = extractPyStr("__description__", "Imported .dolphyplugin script")
        val permsRe = Regex("""^__permissions__\s*=\s*\[([^\]]*)]""", RegexOption.MULTILINE)
        val perms = permsRe.find(source)?.groupValues?.getOrNull(1)
            ?.split(',')
            ?.map { it.trim().trim('"', '\'') }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

        return InstalledPlugin(
            id = id,
            name = name,
            version = version,
            author = author,
            description = desc,
            format = "dolphy-py",
            permissions = perms,
            enabled = isPluginEnabled(context, id),
            builtIn = builtIn,
            sourceText = source,
            actions = listOf(
                PluginAction("py_run", "Run in Linux chroot (python3)", "python"),
            ),
        )
    }

    private fun safePluginId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_').ifEmpty { "plugin" }

    fun installPlugin(context: Context, plugin: InstalledPlugin): Pair<Boolean, String> {
        val safeId = safePluginId(plugin.id)
        val ext = if (plugin.format == "dolphy-py") "dolphyplugin" else "kaeruplugin"
        val out = File(pluginDir(context), "$safeId.$ext")
        return try {
            out.writeText(plugin.sourceText, StandardCharsets.UTF_8)
            setPluginEnabled(context, safeId, true)
            true to "Installed '${plugin.name}' (${plugin.format})."
        } catch (t: Throwable) {
            false to "Install failed: ${t.message}"
        }
    }

    fun deletePlugin(context: Context, plugin: InstalledPlugin): Boolean {
        if (plugin.builtIn) return false
        val safeId = safePluginId(plugin.id)
        val dir = pluginDir(context)
        val f1 = File(dir, "$safeId.kaeruplugin")
        val f2 = File(dir, "$safeId.dolphyplugin")
        return f1.delete() || f2.delete()
    }

    private const val KEY_ROOT_OK_PREFIX = "root_ok_"

    /** SHA-256 over everything that runs: the source and any embedded DEX. */
    fun contentHash(plugin: InstalledPlugin): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(plugin.sourceText.toByteArray(StandardCharsets.UTF_8))
        md.update(0)
        md.update(plugin.dexBase64.toByteArray(StandardCharsets.US_ASCII))
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun wantsRoot(plugin: InstalledPlugin): Boolean =
        plugin.permissions.any { it.trim().equals("root", ignoreCase = true) }

    /**
     * A user plugin that asks for root runs as root only after the owner approves this exact
     * content. Editing or replacing the plugin changes the hash and asks again.
     */
    fun needsRootApproval(context: Context, plugin: InstalledPlugin): Boolean =
        !plugin.builtIn && wantsRoot(plugin) &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("$KEY_ROOT_OK_PREFIX${plugin.id}", null) != contentHash(plugin)

    fun approveRoot(context: Context, plugin: InstalledPlugin) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$KEY_ROOT_OK_PREFIX${plugin.id}", contentHash(plugin)).apply()
    }

    suspend fun executeAction(
        context: Context,
        plugin: InstalledPlugin,
        action: PluginAction,
    ): String = withContext(Dispatchers.IO) {
        if (isSafeMode(context) && !plugin.builtIn) {
            return@withContext "Safe Mode is enabled. Disable Safe Mode to run user plugins."
        }
        if (needsRootApproval(context, plugin)) {
            return@withContext "Refused: '${plugin.name}' asks for root and this version has not been approved."
        }
        val bridge = KaeruPluginBridge(context)
        when (action.kind) {
            "wifi_info" -> bridge.wifiInfoJson()
            "lan_arp" -> {
                val arp = NetToolsEngine.readArpTable()
                if (arp.isEmpty()) "ARP table is empty."
                else arp.entries.joinToString("\n") { (ip, mac) -> "$ip  ->  $mac" }
            }
            "ir_preset" -> bridge.transmitIrPreset(action.arg1, action.arg2)
            "hce_url" -> {
                val target = if (action.arg1 == "local_http") {
                    NetToolsEngine.httpServerUrl().ifBlank { "http://${NetToolsEngine.localIpv4()}:8080/" }
                } else action.arg1
                bridge.setHceUrl(target)
            }
            "dex" -> executeDexPlugin(plugin, action, bridge)
            "python" -> executeDolphyPython(context, plugin)
            else -> "Unsupported plugin action kind: ${action.kind}"
        }
    }

    private fun executeDexPlugin(
        plugin: InstalledPlugin,
        action: PluginAction,
        bridge: KaeruPluginBridge,
    ): String {
        if (plugin.dexBase64.isBlank() || plugin.dexClassName.isBlank()) {
            return "Plugin is missing dexBase64 or dexClass."
        }
        // The hash travels in the same file as the DEX, so it proves integrity (no corruption or
        // partial edit), not authorship. It is still required: a DEX with no hash is refused.
        if (!Regex("^[0-9a-fA-F]{64}$").matches(plugin.dexSha256)) {
            return "Refused: DEX plugins must declare dexSha256 (64 hex characters)."
        }
        return try {
            val bytes = Base64.decode(plugin.dexBase64, Base64.DEFAULT)
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            if (!actual.equals(plugin.dexSha256, ignoreCase = true)) {
                return "DEX SHA-256 verification FAILED (expected ${plugin.dexSha256.take(12)}..., got ${actual.take(12)}...)."
            }
            val loader = InMemoryDexClassLoader(ByteBuffer.wrap(bytes), PluginEngine::class.java.classLoader)
            val cls = loader.loadClass(plugin.dexClassName)
            val instance = cls.getDeclaredConstructor().newInstance()
            if (instance is KaeruDexPlugin) {
                instance.run(action.id, bridge)
            } else {
                "Loaded ${cls.name} (does not implement KaeruDexPlugin)."
            }
        } catch (t: Throwable) {
            "DEX execution error: ${t.message}"
        }
    }

    /**
     * Python plugins run in a Linux chroot that RyuHeart installed (Android has no python3).
     * Entering a chroot needs root, so the script then drops to `nobody` with setpriv unless the
     * plugin declares the "root" permission; "network"/"internet" adds Android's inet group
     * (3003), without which a non-root process cannot open sockets on Android.
     * The source is fed on stdin (`python3 -`), so nothing has to be copied into the chroot.
     */
    private fun executeDolphyPython(context: Context, plugin: InstalledPlugin): String {
        val perms = plugin.permissions.map { it.trim().lowercase() }.toSet()
        val asRoot = "root" in perms
        val wantsNet = perms.any { it == "network" || it == "internet" || it == "wifi" }
        val shell = pythonLauncherScript(asRoot, wantsNet)
        val native = File("/system/bin/python3").takeIf { it.canExecute() }
        val cmd = if (native != null && !asRoot) {
            listOf(native.absolutePath, "-")
        } else {
            listOf("su", "-c", shell)
        }
        return runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val buf = StringBuilder()
            val reader = Thread {
                runCatching {
                    p.inputStream.bufferedReader().use { r ->
                        val chunk = CharArray(2048)
                        while (true) {
                            val n = r.read(chunk)
                            if (n <= 0) break
                            synchronized(buf) { if (buf.length < PY_OUTPUT_MAX) buf.append(chunk, 0, minOf(n, PY_OUTPUT_MAX - buf.length)) }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            // Write stdin after starting the stdout reader so large scripts or early exits cannot deadlock.
            runCatching { p.outputStream.use { it.write(plugin.sourceText.toByteArray(StandardCharsets.UTF_8)) } }
            val finished = try {
                p.waitFor(PY_TIMEOUT_SEC, java.util.concurrent.TimeUnit.SECONDS)
            } finally {
                if (p.isAlive) p.destroyForcibly()
            }
            reader.join(1000)
            val raw = synchronized(buf) { buf.toString() }
            formatPythonResult(raw, if (finished) p.exitValue() else 124, finished)
        }.getOrElse { "Python exec error: ${it.message}" }
    }

    private const val PY_TIMEOUT_SEC = 60L
    private const val PY_OUTPUT_MAX = 16_000

    /** Chroot roots RyuHeart creates, most common first; any other dir under /data/local/chroots is tried last. */
    private val PY_CHROOTS = listOf(
        "/data/local/nhsystem/kali-arm64",
        "/data/local/chroots/kali",
        "/data/local/chroots/parrot",
        "/data/local/chroots/blackarch",
        "/data/local/chroots/alpine",
        "/data/local/chroots/debian",
    )

    /** Exposed for tests: the root shell that picks a chroot python and runs stdin in it. */
    fun pythonLauncherScript(asRoot: Boolean, wantsNet: Boolean): String {
        val groups = if (wantsNet) "3003" else "65534"
        val drop = if (asRoot) "" else
            "if [ -x \"\$r/usr/bin/setpriv\" ]; then DROP=\"/usr/bin/setpriv --reuid=65534 --regid=65534 --groups=$groups --inh-caps=-all --bounding-set=-all --no-new-privs\"; " +
                "else echo \"@@ERR \$r has no setpriv to drop root; install util-linux in it or declare the root permission\"; continue; fi; "
        return buildString {
            append("for r in ${PY_CHROOTS.joinToString(" ")} /data/local/chroots/*; do ")
            append("{ [ -x \"\$r/usr/bin/python3\" ] || [ -L \"\$r/usr/bin/python3\" ]; } || continue; ")
            append("DROP=''; ")
            append(drop)
            append("echo \"@@RUNTIME \$r${if (asRoot) " (root)" else ""}\"; ")
            append("exec chroot \"\$r\" /usr/bin/env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin ")
            append("HOME=/tmp LANG=C.UTF-8 TERM=dumb PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 \$DROP /usr/bin/python3 -; ")
            append("done; echo @@NORUNTIME; exit 127")
        }
    }

    /** Turns the launcher's markers into a readable header. Pure, for tests. */
    fun formatPythonResult(raw: String, exit: Int, finished: Boolean): String {
        val lines = raw.lines()
        val runtime = lines.firstOrNull { it.startsWith("@@RUNTIME ") }?.removePrefix("@@RUNTIME ")
        val errs = lines.filter { it.startsWith("@@ERR ") }.map { it.removePrefix("@@ERR ") }
        val body = lines.filterNot { it.startsWith("@@") }.joinToString("\n").trim()
        if (lines.any { it.trim() == "@@NORUNTIME" } || (runtime == null && exit == 127)) {
            return buildString {
                append("No Python runtime found. Install a Linux chroot with python3 in RyuHeart → Chroots ")
                append("(Kali, Parrot, Debian or Alpine), then run the plugin again.")
                if (errs.isNotEmpty()) append("\n").append(errs.joinToString("\n"))
                if (body.isNotEmpty()) append("\n").append(body)
            }
        }
        val rootDenied = runtime == null &&
            (body.contains("permission denied", ignoreCase = true) || body.contains("not allowed", ignoreCase = true))
        if (rootDenied) {
            return "Root was denied. Allow KaeruDolphy in your root manager (KernelSU) to run Python plugins.\n$body"
        }
        val head = when {
            !finished -> "exit=124 (timed out after ${PY_TIMEOUT_SEC}s)"
            else -> "exit=$exit"
        }
        return buildString {
            append(head)
            if (runtime != null) append(" · python3 in $runtime")
            if (body.isNotEmpty()) append("\n").append(body)
        }
    }
}
