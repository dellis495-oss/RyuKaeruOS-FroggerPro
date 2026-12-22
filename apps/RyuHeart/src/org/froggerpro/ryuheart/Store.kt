// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import org.froggerpro.ryuheart.Root.q
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** A saved command. [gui] commands run on the chroot's VNC display instead of a terminal. */
data class Fav(val id: String, val chroot: Chroot, val title: String, val command: String, val gui: Boolean = false)

data class Recent(val chroot: Chroot, val command: String, val at: Long, val gui: Boolean = false)

/** A named preset of target/role variables ($TARGET, $DOMAIN, $URL, $ADB_TARGET, ...). */
data class TargetProfile(val id: String, val name: String, val vars: Map<String, String>)

/** Pure JSON codec and SharedPreferences persistence for named [TargetProfile] presets. */
object TargetProfileStore {
    private const val PREFS = "quick"
    private const val KEY_PROFILES = "targetProfiles"
    private const val KEY_ACTIVE = "activeTargetProfile"

    val PROFILE_VAR_KEYS = listOf(
        "TARGET", "DOMAIN", "URL", "IFACE", "APK", "PKG", "PROXY", "ADB_TARGET",
        "LHOST", "LPORT", "WORKSPACE", "TOKEN", "USERNAME", "EMAIL", "PHONE", "FILE", "ONION",
    )

    val SUGGESTED_NAMES = listOf("Lab Router", "Client Web", "Pixel Test", "Default")

    fun encode(list: List<TargetProfile>): String {
        val arr = JSONArray()
        for (p in list) {
            val vo = JSONObject()
            for ((k, v) in p.vars) {
                if (Vars.NAME.matches(k) && v.isNotBlank()) vo.put(k, v)
            }
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("vars", vo))
        }
        return arr.toString()
    }

    fun decode(json: String?): List<TargetProfile> = try {
        val arr = JSONArray(json ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            val vo = o.optJSONObject("vars") ?: JSONObject()
            val map = linkedMapOf<String, String>()
            val it = vo.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (Vars.NAME.matches(k)) {
                    val v = vo.optString(k)
                    if (v.isNotBlank()) map[k] = v
                }
            }
            TargetProfile(id, name, map)
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun load(ctx: Context): List<TargetProfile> =
        decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PROFILES, null))

    fun save(ctx: Context, list: List<TargetProfile>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PROFILES, encode(list)).apply()
    }

    fun activeId(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE, null)

    fun setActiveId(ctx: Context, id: String?) {
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (id == null) e.remove(KEY_ACTIVE) else e.putString(KEY_ACTIVE, id)
        e.apply()
    }
}

/** Favorites, recent commands, variables and launcher state, in app-private preferences. */
object Store {
    private const val PREFS = "quick"
    const val MAX_RECENT = 40

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun chroot(id: String?): Chroot? = Chroot.values().firstOrNull { it.id == id }

    fun favorites(ctx: Context): List<Fav> = parse(p(ctx).getString("favorites", null)) { o ->
        chroot(o.optString("chroot"))?.let { c ->
            Fav(o.getString("id"), c, o.getString("title"), o.getString("command"), o.optBoolean("gui"))
        }
    }

    fun saveFavorites(ctx: Context, list: List<Fav>) {
        val a = JSONArray()
        for (f in list) {
            a.put(JSONObject().put("id", f.id).put("chroot", f.chroot.id).put("title", f.title)
                .put("command", f.command).put("gui", f.gui))
        }
        p(ctx).edit().putString("favorites", a.toString()).apply()
    }

    fun customTools(ctx: Context): List<CustomTool> = decodeCustomTools(p(ctx).getString("custom_tools", null))

    fun saveCustomTools(ctx: Context, list: List<CustomTool>) =
        p(ctx).edit().putString("custom_tools", encodeCustomTools(list)).apply()

    internal fun encodeCustomTools(list: List<CustomTool>): String = JSONArray().apply {
        for (t in list) put(
            JSONObject().put("id", t.id).put("role", t.role).put("title", t.title)
                .put("command", t.command).put("pkg", t.pkg).put("gui", t.gui),
        )
    }.toString()

    /** Entries for a role that no longer exists, or that would not pass the dialog, are dropped. */
    internal fun decodeCustomTools(json: String?): List<CustomTool> = parse(json) { o ->
        CustomTool(
            o.getString("id"), o.getString("role"), o.getString("title"), o.getString("command"),
            o.optString("pkg"), o.optBoolean("gui"),
        ).takeIf { t ->
            Role.values().any { it.name == t.role } && CustomTool.problem(t.title, t.command, t.pkg) == null
        }
    }

    fun recent(ctx: Context): List<Recent> = parse(p(ctx).getString("recent", null)) { o ->
        chroot(o.optString("chroot"))?.let { c -> Recent(c, o.getString("command"), o.optLong("at"), o.optBoolean("gui")) }
    }

    fun saveRecent(ctx: Context, list: List<Recent>) {
        val a = JSONArray()
        for (r in list.take(MAX_RECENT)) {
            a.put(JSONObject().put("chroot", r.chroot.id).put("command", r.command).put("at", r.at).put("gui", r.gui))
        }
        p(ctx).edit().putString("recent", a.toString()).apply()
    }

    fun vars(ctx: Context): Map<String, String> = try {
        val o = JSONObject(p(ctx).getString("vars", null) ?: "{}")
        o.keys().asSequence().filter { Vars.NAME.matches(it) }.associateWith { o.optString(it) }
    } catch (e: Exception) { emptyMap() }

    fun saveVars(ctx: Context, vars: Map<String, String>) {
        val o = JSONObject()
        for ((k, v) in vars) if (Vars.NAME.matches(k)) o.put(k, v)
        p(ctx).edit().putString("vars", o.toString()).apply()
    }

    /** Synchronously wipe persisted recent history and all variables (default + custom) on Burn. */
    fun wipeTraces(ctx: Context) {
        p(ctx).edit()
            .putString("recent", "[]")
            .putString("vars", "{}")
            .putString("targetProfiles", "[]")
            .remove("activeTargetProfile")
            .commit()
    }

    fun guiBackend(ctx: Context): GuiBackend? =
        p(ctx).getString("guiBackend", null)?.let { n -> GuiBackend.values().firstOrNull { it.name == n } }

    fun setGuiBackend(ctx: Context, b: GuiBackend) { p(ctx).edit().putString("guiBackend", b.name).apply() }

    fun guiTouchMode(ctx: Context): GuiTouchMode =
        p(ctx).getString("guiTouchMode", null)?.let { n -> GuiTouchMode.values().firstOrNull { it.name == n } } ?: GuiTouchMode.TRACKPAD

    fun setGuiTouchMode(ctx: Context, m: GuiTouchMode) { p(ctx).edit().putString("guiTouchMode", m.name).apply() }

    fun guiScale(ctx: Context): GuiScalePreset =
        p(ctx).getString("guiScale", null)?.let { n -> GuiScalePreset.values().firstOrNull { it.name == n } } ?: GuiScalePreset.AUTO

    fun setGuiScale(ctx: Context, s: GuiScalePreset) { p(ctx).edit().putString("guiScale", s.name).apply() }

    fun guiOrientation(ctx: Context): GuiOrientation =
        p(ctx).getString("guiOrientation", null)?.let { n -> GuiOrientation.values().firstOrNull { it.name == n } } ?: GuiOrientation.AUTO

    fun setGuiOrientation(ctx: Context, o: GuiOrientation) { p(ctx).edit().putString("guiOrientation", o.name).apply() }

    fun guiShowExtraKeys(ctx: Context): Boolean = p(ctx).getBoolean("guiShowExtraKeys", true)

    fun setGuiShowExtraKeys(ctx: Context, show: Boolean) { p(ctx).edit().putBoolean("guiShowExtraKeys", show).apply() }

    fun guiClipboardSync(ctx: Context): Boolean = p(ctx).getBoolean("guiClipboardSync", true)

    fun setGuiClipboardSync(ctx: Context, enable: Boolean) { p(ctx).edit().putBoolean("guiClipboardSync", enable).apply() }

    fun guiExternalMonitor(ctx: Context): Boolean = p(ctx).getBoolean("guiExternalMonitor", false)

    fun setGuiExternalMonitor(ctx: Context, enable: Boolean) { p(ctx).edit().putBoolean("guiExternalMonitor", enable).apply() }

    fun lastChroot(ctx: Context): Chroot = chroot(p(ctx).getString("lastChroot", null)) ?: Chroot.KALI

    fun setLastChroot(ctx: Context, c: Chroot) { p(ctx).edit().putString("lastChroot", c.id).apply() }

    fun lastRole(ctx: Context): Role =
        p(ctx).getString("lastRole", null)?.let { n -> Role.values().firstOrNull { it.name == n } } ?: Role.RED

    fun setLastRole(ctx: Context, r: Role) { p(ctx).edit().putString("lastRole", r.name).apply() }

    fun osintTor(ctx: Context): Boolean = p(ctx).getBoolean("osintTor", false)
    fun setOsintTor(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("osintTor", on).apply() }

    fun osintSaveOutput(ctx: Context): Boolean = p(ctx).getBoolean("osintSaveOutput", false)
    fun setOsintSaveOutput(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("osintSaveOutput", on).apply() }

    fun darkNoTrace(ctx: Context): Boolean = p(ctx).getBoolean("darkNoTrace", true)
    fun setDarkNoTrace(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("darkNoTrace", on).apply() }

    fun labAirgap(ctx: Context): Boolean = p(ctx).getBoolean("labAirgap", false)
    fun setLabAirgap(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("labAirgap", on).apply() }

    fun webTor(ctx: Context): Boolean = p(ctx).getBoolean("webTor", false)
    fun setWebTor(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("webTor", on).apply() }

    fun webSaveOutput(ctx: Context): Boolean = p(ctx).getBoolean("webSaveOutput", false)
    fun setWebSaveOutput(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("webSaveOutput", on).apply() }

    /**
     * Random per-install token. Launcher shortcuts for favorites carry it, and a favorite only
     * runs from an intent that has it, so other apps cannot fire root commands through us.
     */
    @Synchronized
    fun secret(ctx: Context): String {
        p(ctx).getString("secret", null)?.let { return it }
        return hex(32).also { p(ctx).edit().putString("secret", it).commit() }
    }

    fun newId(): String = hex(8)

    private fun hex(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun <T> parse(json: String?, one: (JSONObject) -> T?): List<T> = try {
        val a = JSONArray(json ?: "[]")
        (0 until a.length()).mapNotNull { one(a.getJSONObject(it)) }
    } catch (e: Exception) { emptyList() }
}

/**
 * Saved variables (TARGET, URL, ...). Every run exports the non-empty ones into the chroot
 * shell, so saved commands can say "$TARGET"; tldr `<placeholders>` can be filled with them.
 */
object Vars {
    val NAME = Regex("^[A-Z_][A-Z0-9_]{0,31}$")

    val DEFAULTS = linkedMapOf(
        "TARGET" to "IP, hostname or CIDR",
        "URL" to "https://target.example/",
        "DOMAIN" to "example.com",
        "IFACE" to "wlan0",
        "LHOST" to "your IP for callbacks",
        "LPORT" to "4444",
        "WORDLIST" to "/usr/share/wordlists/...",
        "YARA_RULES" to "/root/rules/index.yar (Blue team YARA scan)",
        "APK" to "/mnt/sdcard/Download/app.apk",
        "PKG" to "com.example.app (Android package)",
        "PROXY" to "127.0.0.1:8080 (Mobile HTTP proxy)",
        "ADB_TARGET" to "127.0.0.1:5555 or USB serial",
        "USERNAME" to "handle (OSINT username)",
        "EMAIL" to "user@example.com (OSINT email)",
        "PHONE" to "+15551234567 (OSINT phone)",
        "HASHFILE" to "/root/hashes.txt",
        "FILE" to "/mnt/sdcard/Download/sample.bin",
        "ONION" to "example.onion (Darknet target)",
        "TOKEN" to "Bearer eyJ... (API / JWT token)",
        "WORKSPACE" to "/mnt/sdcard/Download/kaeru",
    )

    /** `export K='v'; ` for every non-empty variable, values single-quoted. */
    fun exports(vars: Map<String, String>): String = vars.entries
        .filter { NAME.matches(it.key) && it.value.isNotBlank() }
        .sortedBy { it.key }
        .joinToString("") { "export ${it.key}=${q(it.value.trim())}; " }

    fun wrap(cmd: String, vars: Map<String, String>): String = exports(vars) + cmd

    private val PH = Regex("<([^<>\\n]{1,60})>")

    private fun words(placeholder: String) =
        placeholder.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    /** Which variable a tldr placeholder such as `<ip_address>` or `<path/to/wordlist.txt>` means. */
    fun varFor(placeholder: String): String? {
        val w = words(placeholder)
        fun has(vararg s: String) = w.any { it in s }
        return when {
            has("url", "uri", "website") -> "URL"
            w.any { it.endsWith("wordlist") || it == "dictionary" || it == "wordlists" } -> "WORDLIST"
            has("interface", "iface", "wlan0", "eth0", "wlan") -> "IFACE"
            has("domain") -> "DOMAIN"
            has("apk") -> "APK"
            has("package", "pkg") -> "PKG"
            has("proxy") -> "PROXY"
            has("username", "user", "handle") -> "USERNAME"
            has("email", "mail") -> "EMAIL"
            has("phone", "number") -> "PHONE"
            has("hashfile", "hashes") -> "HASHFILE"
            has("onion") -> "ONION"
            has("token", "jwt", "bearer") -> "TOKEN"
            has("workspace", "outdir") -> "WORKSPACE"
            has("lhost") || (has("local", "listen", "attacker") && has("ip", "host", "address")) -> "LHOST"
            has("lport") || (has("local", "listen") && has("port")) -> "LPORT"
            has("ip", "ipv4", "ipv6", "host", "hostname", "target", "address", "server", "range", "cidr", "subnet") -> "TARGET"
            has("file", "image", "sample") -> "FILE"
            else -> null
        }
    }

    /** Replace placeholders that map to a set variable with "$VAR" (kept symbolic for favorites). */
    fun fill(cmd: String, vars: Map<String, String>): String = PH.replace(cmd) { m ->
        val v = varFor(m.groupValues[1])
        if (v != null && !vars[v].isNullOrBlank()) "\"\$$v\"" else m.value
    }

    fun canFill(cmd: String, vars: Map<String, String>): Boolean = fill(cmd, vars) != cmd
}

/** A URL, hostname or IP address shared from another app. Never trusted beyond these checks. */
data class SharedTarget(val host: String, val url: String?) {
    /** URL for web tools: the shared one, or https://host. */
    val webUrl get() = url ?: "https://$host/"
}

object ShareParse {
    private val URL = Regex("https?://[^\\s\"'<>`]+", RegexOption.IGNORE_CASE)
    private val HOST = Regex("^(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}$")
    private val IPV4 = Regex("^(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:/(?:3[0-2]|[12]?\\d))?$")
    private val IPV6 = Regex("^(?=.*:)[0-9A-Fa-f:.]{2,45}$")

    fun validHost(s: String) = HOST.matches(s) || IPV4.matches(s) || IPV6.matches(s)

    fun parse(text: String?): SharedTarget? {
        val t = text?.trim()?.take(4000) ?: return null
        URL.find(t)?.let { m ->
            val u = m.value.trimEnd('.', ',', ';', ')', ']', '!', '?')
            val rest = u.substringAfter("://")
            val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfter('@')
            val host = if (authority.startsWith("[")) authority.substringAfter('[').substringBefore(']')
                else authority.substringBefore(':')
            if (validHost(host)) return SharedTarget(host, u)
        }
        for (tok in t.split(Regex("\\s+"))) {
            val s = tok.trim('.', ',', ';', '(', ')', '[', ']', '"', '\'', '<', '>')
            if (validHost(s)) return SharedTarget(s, null)
        }
        return null
    }
}

/** One-tap actions offered for a shared target. Values are always single-quoted. */
data class QuickAction(val label: String, val web: Boolean, val build: (SharedTarget) -> String)

val SHARE_ACTIONS = listOf(
    QuickAction("nmap: service scan", false) { "nmap -sV -T4 ${q(it.host)}" },
    QuickAction("nmap: all TCP ports", false) { "nmap -p- -T4 ${q(it.host)}" },
    QuickAction("whois", false) { "whois ${q(it.host)}" },
    QuickAction("dig: DNS records", false) { "dig ${q(it.host)} ANY +noall +answer" },
    QuickAction("sslscan", false) { "sslscan ${q(it.host)}" },
    QuickAction("subfinder: subdomains", false) { "subfinder -d ${q(it.host)}" },
    QuickAction("curl: HTTP headers", true) { "curl -sSIk ${q(it.webUrl)}" },
    QuickAction("whatweb", true) { "whatweb -a 3 ${q(it.webUrl)}" },
    QuickAction("nikto", true) { "nikto -h ${q(it.webUrl)}" },
    QuickAction("nuclei", true) { "nuclei -u ${q(it.webUrl)}" },
    QuickAction("sqlmap", true) { "sqlmap -u ${q(it.webUrl)} --batch" },
    QuickAction("gobuster: directories (\$WORDLIST)", true) { "gobuster dir -u ${q(it.webUrl)} -w \"\$WORDLIST\"" },
    QuickAction("ffuf: fuzz path (\$WORDLIST)", true) { "ffuf -u ${q(it.webUrl.trimEnd('/') + "/FUZZ")} -w \"\$WORDLIST\"" },
    QuickAction("wpscan", true) { "wpscan --url ${q(it.webUrl)}" },
)
