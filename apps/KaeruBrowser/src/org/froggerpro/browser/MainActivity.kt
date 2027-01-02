// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.LocaleList
import android.os.Message
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.froggerpro.browser.core.Address
import org.froggerpro.browser.core.Blocker
import org.froggerpro.browser.core.DataUrl
import org.froggerpro.browser.core.Search
import org.froggerpro.browser.core.Torrc
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.LanAccess

private const val MAX_TABS = 12
/** Where Veil offers its Tor. */
private const val VEIL_PORT = 9050
/** Nothing answers here, and no app may: ports this low belong to the system. */
private const val DEAD_PORT = 9
private const val LAN_BLOCKED = "Android keeps this browser out of your home network until you allow it. Type the address again to be asked."

/** Video call technology tells every site the real address, even behind Tor, so pages never get it. */
private const val NO_WEBRTC = "for (const n of ['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel','RTCSessionDescription','RTCIceCandidate'])" +
    " try { Object.defineProperty(window, n, {value: undefined, writable: false, configurable: false}); } catch (e) {}"

/** The data of these outlives "erase", and few sites need them. */
private const val NO_WORKERS = "try { delete Navigator.prototype.serviceWorker; delete window.caches; } catch (e) {}"

/** Parts of the web that are attacked often or tell phones apart. Few sites miss them. */
private const val SAFER = "for (const n of ['WebGLRenderingContext','WebGL2RenderingContext','GPU','WebAssembly','AudioContext','webkitAudioContext','OfflineAudioContext','webkitOfflineAudioContext'])" +
    " try { Object.defineProperty(window, n, {value: undefined, writable: false, configurable: false}); } catch (e) {}" +
    "for (const c of [window.HTMLCanvasElement, window.OffscreenCanvas]) try { const g = c.prototype.getContext;" +
    "c.prototype.getContext = function(t, ...a) { return String(t).toLowerCase() === '2d' ? g.call(this, '2d', ...a) : null }; } catch (e) {}" +
    "try { delete Navigator.prototype.gpu; } catch (e) {}"

internal enum class Safety(val label: String, val about: String) {
    STANDARD("Standard", "Sites work as usual."),
    SAFER("Safer", "3D graphics, WebAssembly and sound processing are hidden from sites. Some will not work."),
    SAFEST("Safest", "No scripts at all. Many sites will not work."),
}

private val HEADERS = mapOf("DNT" to "1", "Sec-GPC" to "1")
private const val LOOP_MS = 15_000L
private const val MAX_BLOB = 24 * 1024 * 1024

/** Asks the keyboard not to learn from what is typed into pages. */
private class PrivateWebView(context: Context) : WebView(context) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
        super.onCreateInputConnection(outAttrs).also { outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
}

/**
 * Compose describes its own text fields to autofill, and Android then skips every view inside it, so the page would be
 * left out. This frame hands over the open page and nothing else; the address field is nobody's business.
 */
private class PageOnlyAutofill(context: Context, private val page: () -> WebView?) : FrameLayout(context) {
    override fun dispatchProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        onProvideAutofillStructure(structure, flags)
        val web = page()?.takeIf { it.isAttachedToWindow } ?: return
        structure.setChildCount(1)
        web.dispatchProvideAutofillStructure(structure.newChild(0), flags)
    }
}

internal class Tab(val web: WebView) {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var problem by mutableStateOf<String?>(null)
    /** An http page that failed to open with https. */
    var plainOffer by mutableStateOf<String?>(null)
    val blocked = AtomicInteger()
    var blockedShown by mutableIntStateOf(0)
    @Volatile var page: String? = null
    /** The last address we corrected and when, to notice a site that keeps sending us back. */
    var corrected: Pair<String, Long>? = null
}

class MainActivity : ComponentActivity() {
    internal val tabs = mutableStateListOf<Tab>()
    internal var current by mutableIntStateOf(-1)
    /** Kaeru Onion: the same browser, but nothing ever leaves it outside Tor. */
    internal val onlyTor by lazy { resources.getBoolean(R.bool.only_tor) }
    internal val ownTor by lazy { TorProcess.of(this) }
    internal var safety by mutableStateOf(Safety.STANDARD)
    /** Pages really go through Tor right now. */
    internal var tor by mutableStateOf(false)
    /** They must not go anywhere else. */
    private val viaTor get() = onlyTor || tor
    @Volatile private var torPort = VEIL_PORT
    private var lastPort: Int? = null
    /** The web engine was tested and keeps the real address to itself. */
    private var engineSafe by mutableStateOf<Boolean?>(null)
    /** What the owner wanted to open while Tor was still starting. */
    private var waiting: Pair<String, Boolean>? = null
    /** Sites learn the phone's time zone, because this web engine could not be told otherwise. */
    internal var clockShows by mutableStateOf(false)
        private set
    internal val engineLeaks get() = engineSafe == false
    internal var search by mutableStateOf(Search.DUCKDUCKGO)
    internal var scripts by mutableStateOf(true)
    internal var secure by mutableStateOf(true)
    internal var fullscreen by mutableStateOf<View?>(null)
    internal var download by mutableStateOf<Pair<String, String>?>(null)
    /** Tor was asked for but is not in use yet; no page may open directly meanwhile. */
    private var torPending = false
    /** Text shared to the browser. It waits in the address field, so nothing is sent before the owner agrees. */
    internal var draft by mutableStateOf<String?>(null)
    /** Running downloads; erasing stops them, because they belong to the session. */
    private val running = java.util.Collections.synchronizedSet(HashSet<HttpURLConnection>())
    private val session = AtomicInteger()
    private var leaveFullscreen: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** Sites the owner opened without encryption, until everything is erased. */
    private val plainAllowed = java.util.Collections.synchronizedSet(HashSet<String>())
    private lateinit var blocker: Blocker
    private lateinit var frame: PageOnlyAutofill
    private var autofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    private val prefs by lazy { getSharedPreferences("browser", MODE_PRIVATE) }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        fileCallback?.onReceiveValue(it.toTypedArray())
        fileCallback = null
    }
    /** The home address that waits for the owner's answer. */
    private var lanWaiting: Pair<String, Boolean>? = null
    private val askLan = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val (url, newTab) = lanWaiting ?: return@registerForActivityResult
        lanWaiting = null
        if (ok) open(url, newTab) else say(LAN_BLOCKED)
    }
    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Our own resources must not be touched before the configuration is changed.
        if (!base.resources.getBoolean(R.bool.only_tor)) return
        OnlyTcp.locked
        // Language and time zone would tell sites a lot about where the owner is. This has to come before the web engine.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        LocaleList.setDefault(LocaleList(Locale.US))
        applyOverrideConfiguration(Configuration().apply { setLocales(LocaleList(Locale.US)) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (onlyTor) {
            safety = runCatching { Safety.valueOf(prefs.getString("safety", "").orEmpty()) }.getOrDefault(Safety.STANDARD)
            if (canUseTor()) proxy(DEAD_PORT) {}
        }
        blocker = assets.open("trackers.txt").bufferedReader().useLines { Blocker(it) }
        search = runCatching { Search.valueOf(prefs.getString("search", "").orEmpty()) }.getOrDefault(Search.DUCKDUCKGO)
        scripts = if (onlyTor) safety != Safety.SAFEST else prefs.getBoolean("scripts", true)
        setSecureScreen(prefs.getBoolean("secure", true))
        // A crash or a killed app leaves data behind, so every start begins empty.
        if (!engineStarted) runCatching { File(dataDir, "app_webview").deleteRecursively() }
        engineStarted = true
        wipeData()
        val torBefore = !onlyTor && prefs.getBoolean("tor", false)
        if (!onlyTor && !torBefore && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) ProxyController.getInstance().clearProxyOverride(mainExecutor) {}
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = check(request.url, null)
        })
        frame = PageOnlyAutofill(this) { tabs.getOrNull(current)?.web }
        frame.addView(ComposeView(this).apply { setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { BrowserApp(this@MainActivity) } } } })
        setContentView(frame)
        // Opened again from recent apps: the old link must not come back after it was erased.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            // Android may have closed the app while Tor was on. Never open the next page without it unasked.
            if (torBefore) useTor(true) { take(intent) } else { take(intent); goHome() }
        } else if (torBefore) useTor(true) else goHome()
        if (onlyTor) startOwnTor()
    }

    private fun canUseTor() = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) &&
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    private fun proxy(port: Int, then: () -> Unit) = ProxyController.getInstance().setProxyOverride(
        ProxyConfig.Builder().addProxyRule("socks5://127.0.0.1:$port").removeImplicitRules().build(), mainExecutor, then)

    private fun startOwnTor() {
        if (!canUseTor() || !OnlyTcp.locked) { engineSafe = false; return }
        ownTor.onPort = { port -> lastPort = port; connect() }
        if (ownTor.percent == 0) ownTor.start(bridges())
        lifecycleScope.launch {
            engineSafe = !leaksAddress()
            clockShows = !hidesClock()
            android.util.Log.i("KaeruOnion", "web engine keeps the address: $engineSafe")
            connect()
        }
    }

    /** Points the web engine at Tor, or at nothing while there is no Tor. */
    private fun connect() {
        val port = lastPort
        if (port == null || engineSafe != true) { tor = false; proxy(DEAD_PORT) {}; return }
        torPort = port
        proxy(port) {
            // Tor may have stopped again in the meantime.
            if (lastPort != port || isDestroyed) return@proxy
            tor = true
            waiting?.let { (url, newTab) -> waiting = null; open(url, newTab) }
        }
    }

    internal fun bridgeText() = prefs.getString("bridges", "").orEmpty()
    private fun bridges() = Torrc.bridges(bridgeText()).orEmpty()
    internal fun builtInBridges() = assets.open("bridges.txt").bufferedReader().use { it.readText().trim() }

    /** False when a line is not a bridge. */
    internal fun useBridges(text: String): Boolean {
        val lines = Torrc.bridges(text) ?: return false
        prefs.edit().putString("bridges", lines.joinToString("\n")).apply()
        ownTor.start(lines)
        return true
    }

    internal fun useSafety(level: Safety) {
        prefs.edit().putString("safety", level.name).apply()
        safety = level
        scripts = level != Safety.SAFEST
        newIdentity()
    }

    internal fun newIdentity() {
        erase()
        if (onlyTor) ownTor.newIdentity() else goHome()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onStop() {
        super.onStop()
        tabs.forEach { it.web.onPause() }
    }

    override fun onStart() {
        super.onStart()
        // Android's setting may have changed in the meantime.
        autofill = if (passFillsIn()) View.IMPORTANT_FOR_AUTOFILL_YES else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        frame.importantForAutofill = autofill
        tabs.forEach { it.web.importantForAutofill = autofill }
        tabs.forEach { it.web.onResume() }
    }

    override fun onDestroy() {
        if (isFinishing) {
            erase()
            if (onlyTor) ownTor.run { onPort = {}; stop() }
        }
        super.onDestroy()
    }

    private fun take(intent: Intent) {
        if (onlyTor) {
            // Another app could send a marked link to tie this session to the owner, so nothing opens by itself.
            (intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT))?.take(8_000)?.replace(Regex("\\s+"), " ")?.trim()?.let { draft = it }
            return
        }
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.take(8_000)?.trim() ?: return
                val link = shared.split(Regex("\\s+")).firstOrNull { it.startsWith("https://", true) || it.startsWith("http://", true) }
                if (link == null) draft = shared.replace(Regex("\\s+"), " ")
                link
            }
            else -> null
        } ?: return
        Address.fromInput(text.take(8_000), search)?.let { open(it, newTab = true) }
    }

    internal fun useSearch(s: Search) { search = s; prefs.edit().putString("search", s.name).apply() }

    internal fun useScripts(on: Boolean) {
        scripts = on
        prefs.edit().putBoolean("scripts", on).apply()
        tabs.forEach { it.web.settings.javaScriptEnabled = on; it.web.reload() }
    }

    internal fun setSecureScreen(on: Boolean) {
        secure = on
        prefs.edit().putBoolean("secure", on).apply()
        window.setFlags(if (on) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
    }

    internal fun askDefault() {
        val roles = getSystemService(RoleManager::class.java)
        if (roles.isRoleHeld(RoleManager.ROLE_BROWSER)) say("Already your browser")
        else askRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
    }

    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    internal fun open(url: String, newTab: Boolean = false) {
        if (onlyTor && !tor) {
            if (engineLeaks) say("This phone's web engine can't be used with Tor") else { waiting = url to newTab; say("This opens when Tor is connected.") }
            return
        }
        if (torPending) { say("Connecting to Tor. Try again in a moment."); return }
        val clean = Address.withoutTracking(url)
        val host = Address.host(clean)
        if (host != null && Address.isOnion(host) && !tor) { say(".onion pages need Tor. Switch it on in the menu."); return }
        if (onlyTor && host != null && Address.isLocal(host)) { say("Your home network can't be reached through Tor."); return }
        if (host != null && lanBlocked(host)) {
            lanWaiting = url to newTab
            askLan.launch(LanAccess.PERMISSION)
            return
        }
        val tab = if (newTab || current !in tabs.indices) addTab() ?: return else tabs[current]
        tab.problem = null
        tab.plainOffer = null
        tab.corrected = null
        tab.web.loadUrl(clean, HEADERS)
    }

    /** Android 17 keeps apps out of the home network until the owner allows it. This phone itself is not meant. */
    private fun lanBlocked(host: String) = !viaTor && Address.isLocal(host) && !Address.isThisPhone(host) && !LanAccess.granted(this)

    internal fun openPlain(tab: Tab, url: String) {
        Address.host(url)?.let { plainAllowed += it }
        tab.problem = null
        tab.plainOffer = null
        tab.web.loadUrl(url, HEADERS)
    }

    /** The start page. Through Tor it never opens by itself, because a visit at every start would make the owner easy to recognise. */
    private fun goHome() { if (!onlyTor && !tor && !torPending && tabs.isEmpty() && lanWaiting == null && draft == null) open(HOME_PAGE) }

    internal fun closeTab(index: Int) {
        val tab = tabs.removeAt(index)
        tab.web.destroy()
        current = if (tabs.isEmpty()) -1 else current.coerceAtMost(tabs.lastIndex).let { if (index < current) current - 1 else it }
    }

    /** Removes every trace: tabs, cookies, site data, cache and passwords typed in this session. */
    internal fun erase() {
        leaveFullscreen()
        waiting = null
        session.incrementAndGet()
        val open = synchronized(running) { running.toList() }
        if (open.isNotEmpty()) thread { open.forEach { runCatching { it.disconnect() } } }
        tabs.forEach { it.web.clearHistory(); it.web.clearFormData(); it.web.clearSslPreferences(); it.web.destroy() }
        tabs.clear()
        current = -1
        plainAllowed.clear()
        wipeData()
    }

    private fun wipeData() {
        CookieManager.getInstance().run { removeAllCookies(null); flush() }
        WebStorage.getInstance().deleteAllData()
        GeolocationPermissions.getInstance().clearAll()
        android.webkit.WebViewDatabase.getInstance(this).run {
            @Suppress("DEPRECATION")
            clearFormData()
            @Suppress("DEPRECATION")
            clearHttpAuthUsernamePassword()
        }
        WebView(this).run { clearCache(true); destroy() }
    }

    /** Only switches when Tor really answers. While it is on, a stopped Tor means no connection, never a direct one. */
    internal fun useTor(on: Boolean, then: () -> Unit = {}) {
        // Without the start script pages could use WebRTC, which shows the real address.
        if (!canUseTor()) {
            prefs.edit().putBoolean("tor", false).apply()
            say("This web engine can't use Tor")
            return
        }
        prefs.edit().putBoolean("tor", on).apply()
        if (!on) {
            erase()
            ProxyController.getInstance().clearProxyOverride(mainExecutor) { tor = false }
            return
        }
        torPending = true
        lifecycleScope.launch {
            val answers = withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", VEIL_PORT), 2_000)
                        s.soTimeout = 2_000
                        s.getOutputStream().write(byteArrayOf(5, 1, 0))
                        s.getInputStream().read() == 5
                    }
                }.getOrDefault(false)
            }
            if (!answers) {
                prefs.edit().putBoolean("tor", false).apply()
                ProxyController.getInstance().clearProxyOverride(mainExecutor) { torPending = false }
                say("Tor is not running, so the browser is not using it. Start it first.")
                return@launch
            }
            if (leaksAddress()) {
                prefs.edit().putBoolean("tor", false).apply()
                ProxyController.getInstance().clearProxyOverride(mainExecutor) { torPending = false }
                say("This phone's web engine can show sites your real address, so Tor can't be used here. Veil in Tor mode protects the whole phone.")
                return@launch
            }
            // Nothing from before may be linked to the Tor session.
            erase()
            torPort = VEIL_PORT
            proxy(VEIL_PORT) { tor = true; torPending = false; then() }
        }
    }

    /**
     * Pages can get around [NO_WEBRTC] with an empty frame, so what counts is whether the engine itself gives
     * them network addresses. An unprotected page tries it here; no clear answer counts as a leak.
     * With a VPN all of this stays inside the VPN.
     */
    private suspend fun leaksAddress(): Boolean {
        val net = getSystemService(ConnectivityManager::class.java)
        if (!onlyTor && net.getNetworkCapabilities(net.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return false
        val web = WebView(this)
        try {
            @SuppressLint("SetJavaScriptEnabled")
            web.settings.javaScriptEnabled = true
            web.loadDataWithBaseURL("https://check.invalid/", "<script>window.k='';try{const p=new RTCPeerConnection();" +
                "p.onicecandidate=e=>{k+=e.candidate?(e.candidate.candidate||'')+'\\n':'.'};p.createDataChannel('x');" +
                "p.createOffer().then(o=>p.setLocalDescription(o)).catch(()=>{k+='.'})}catch(e){k+='.'}</script>", "text/html", "utf-8", null)
            var seen: String? = null
            for (i in 1..25) {
                delay(200)
                val found = js(web, "window.k")
                // With only TCP left and that going through Tor, a random name is all that a site can get.
                if (onlyTor) {
                    val all = org.json.JSONTokener(found).nextValue() as? String ?: continue
                    seen = all
                    if (Torrc.showsAddress(all.removeSuffix("."))) return true
                    if (all.endsWith(".")) break
                    continue
                }
                if ("candidate" in found) return true
                if (found.endsWith(".\"")) return false
            }
            // Where WebRTC has nothing left to look for, it may never say that it is finished.
            android.util.Log.i("KaeruOnion", "WebRTC: ran=${seen != null} finished=${seen?.endsWith(".")} ways=${seen?.count { it == '\n' }}")
            return seen == null || !onlyTor
        } finally {
            web.destroy()
        }
    }

    private fun tellClock() { if (onlyTor) (application as? OnionApp)?.tellClock() }

    /** Whether pages really get UTC instead of the phone's time zone. */
    private suspend fun hidesClock(): Boolean {
        val web = WebView(this)
        try {
            @SuppressLint("SetJavaScriptEnabled")
            web.settings.javaScriptEnabled = true
            web.loadDataWithBaseURL("https://check.invalid/", "<p>", "text/html", "utf-8", null)
            OnlyTcp.setClock()
            var seen = ""
            for (i in 1..25) {
                delay(200)
                tellClock()
                delay(50)
                seen = js(web, "new Date(2027,0,1).getTimezoneOffset()+' '+new Date(2027,6,1).getTimezoneOffset()+' '+Intl.DateTimeFormat().resolvedOptions().timeZone")
                if (seen == "\"0 0 UTC\"") return true
            }
            android.util.Log.i("KaeruOnion", "pages see the time zone $seen")
            return false
        } finally {
            web.destroy()
        }
    }

    private fun check(url: Uri, tab: Tab?): WebResourceResponse? {
        val host = url.host?.lowercase() ?: return null
        val plain = url.scheme == "http" && !Address.isLocal(host) && !Address.isOnion(host) && host !in plainAllowed
        val spy = blocker.blocks(host, tab?.page)
        // A public page must not reach into the home network.
        val inside = Address.isLocal(host) && onlyTor || Address.isLocal(host) && tab?.page?.let { !Address.isLocal(it) } == true
        if (!plain && !spy && !inside) return null
        tab?.blocked?.incrementAndGet()
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /** Kaeru Pass has no internet access and keeps nothing of what it sees. No other password manager gets to read pages. */
    private fun passFillsIn(): Boolean = !onlyTor && runCatching {
        getSystemService(AutofillManager::class.java)?.autofillServiceComponentName?.packageName in listOf("org.froggerpro.pass", "org.froggerpro.pass.standalone")
    }.getOrDefault(false)

    @SuppressLint("SetJavaScriptEnabled")
    private fun addTab(): Tab? {
        if (tabs.size >= MAX_TABS) { say("Close a tab first"); return null }
        val web = PrivateWebView(this)
        val tab = Tab(web)
        web.settings.run {
            javaScriptEnabled = scripts
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
            // Leaves out the phone model and Android build.
            userAgentString = userAgentString.replace(Regex("\\(Linux; Android [^)]*\\)"), "(Linux; Android 10; K)").replace(" Version/4.0", "")
        }
        web.importantForAutofill = autofill
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, "$NO_WEBRTC\n$NO_WORKERS" + if (onlyTor && safety != Safety.STANDARD) "\n$SAFER" else "", setOf("*"))
        }
        web.webViewClient = Client(tab)
        web.webChromeClient = Chrome(tab)
        web.setDownloadListener { url, _, disposition, mime, _ ->
            val name = when {
                URLUtil.isNetworkUrl(url) -> URLUtil.guessFileName(url, disposition, mime)
                // The page made the file itself, so its address says nothing about the name.
                url.startsWith("blob:", true) || url.startsWith("data:", true) -> URLUtil.guessFileName("https://page/download", disposition, mime)
                else -> null
            }
            if (name == null) say("This kind of download does not work here") else download = url to name
        }
        tabs += tab
        current = tabs.lastIndex
        return tab
    }

    private inner class Client(private val tab: Tab) : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame) {
                val scheme = request.url.scheme?.lowercase()
                val host = request.url.host?.lowercase()
                val blocked = scheme !in listOf("http", "https") || host == null ||
                    (Address.isOnion(host) && !tor) || (onlyTor && (!tor || Address.isLocal(host))) ||
                    (scheme == "http" && !Address.isLocal(host) && !Address.isOnion(host) && host !in plainAllowed)
                if (blocked) {
                    view.post { tab.problem = "This page was blocked, because it is not encrypted or can't be opened here." }
                    return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                tab.page = host
                // The page may get a new process, which has to know before its scripts run.
                if (onlyTor) view.post { tellClock() }
                return null
            }
            return check(request.url, tab)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            val host = Address.host(url)
            if (request.url.scheme !in listOf("http", "https") || host == null) {
                if (request.isForMainFrame && request.hasGesture() && request.url.scheme in listOf("mailto", "tel", "geo")) {
                    runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, request.url), null)) }
                }
                return true
            }
            if (!request.isForMainFrame) return false
            val better = Address.withoutTracking(if (host in plainAllowed) url else Address.upgrade(url))
            if (better == url && !(Address.isOnion(host) && !tor)) return false
            if (Address.isOnion(host) && !tor) { say(if (onlyTor) "Tor is not connected right now." else ".onion pages need Tor. Switch it on in the menu."); return true }
            val now = SystemClock.elapsedRealtime()
            if (request.isRedirect && tab.corrected?.let { (u, at) -> u == better && now - at < LOOP_MS } == true) {
                // The site sends us straight back. Only the tracking part is left in then; encryption is not given up.
                if (Address.upgrade(url) == url) return false
                tab.problem = "This site only works without encryption."
                tab.plainOffer = if (viaTor) null else url
                return true
            }
            tab.corrected = better to now
            view.loadUrl(better, HEADERS)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tellClock()
            tab.blocked.set(0)
            tab.blockedShown = 0
            tab.url = url
            tab.problem = null
            // After a redirect this is a different site than the one that was asked for.
            Address.host(url)?.let { tab.page = it }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) { tab.url = url }
        override fun onPageFinished(view: WebView, url: String) { tab.blockedShown = tab.blocked.get() }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            tab.problem = if (request.url.host?.let { lanBlocked(it) } == true) LAN_BLOCKED else error.description.toString()
            val url = request.url.toString()
            // Tor's exit could read and change an unencrypted page, so that is not offered there.
            tab.plainOffer = if (url.startsWith("https://") && !viaTor) "http://" + url.substring(8) else null
        }

        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            tab.problem = "The certificate of this site is not valid. Someone may be listening in, so it was not opened."
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            val i = tabs.indexOf(tab)
            if (i >= 0) closeTab(i)
            say("A page crashed and its tab was closed")
            return true
        }
    }

    private inner class Chrome(private val tab: Tab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { tab.progress = newProgress; tab.blockedShown = tab.blocked.get() }
        override fun onReceivedTitle(view: WebView, title: String?) { tab.title = title.orEmpty() }
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val new = addTab() ?: return false
            (resultMsg.obj as WebView.WebViewTransport).webView = new.web
            resultMsg.sendToTarget()
            return true
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            pickFile.launch(arrayOf("*/*"))
            return true
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreen = view
            leaveFullscreen = callback
        }

        override fun onHideCustomView() = leaveFullscreen()
    }

    internal fun leaveFullscreen() {
        fullscreen = null
        leaveFullscreen?.onCustomViewHidden()
        leaveFullscreen = null
    }

    /** Our own download, because Android's download service would go around Tor. */
    internal fun save(url: String, name: String) {
        val viaTor = viaTor
        if (onlyTor && !tor) { say("Tor is not connected right now."); return }
        val started = session.get()
        val agent = tabs.getOrNull(current)?.web?.settings?.userAgentString
        val safeName = Address.safeDownloadName(name)
        val page = tabs.getOrNull(current)
        say("Downloading $safeName")
        lifecycleScope.launch {
            val problem = runCatching {
                if (URLUtil.isNetworkUrl(url)) withContext(Dispatchers.IO) { fetch(url, safeName, viaTor, agent, started) }
                else {
                    val data = if (url.startsWith("blob:", true)) page?.let { blob(it.web, url) } else url
                    withContext(Dispatchers.IO) {
                        val bytes = data?.let { DataUrl.bytes(it) } ?: throw IOException("the page did not hand over the file")
                        store(safeName) { it.write(bytes); bytes.size.toLong() }
                    }
                }
            }.exceptionOrNull()
            say(if (problem == null) "$safeName is in Downloads" else "Download failed: ${problem.message}")
        }
    }

    /** A file that only exists inside the page. The page reads it for us; it gets no way to call the app. */
    private suspend fun blob(web: WebView, url: String): String? {
        val slot = "k" + java.util.UUID.randomUUID().toString().replace("-", "")
        val from = org.json.JSONObject.quote(url)
        js(web, "(function(){const s={};window.$slot=s;fetch($from).then(r=>r.blob()).then(b=>{if(b.size>$MAX_BLOB)throw 0;" +
            "const f=new FileReader();f.onload=()=>{s.d=f.result};f.onerror=()=>{s.e=1};f.readAsDataURL(b)}).catch(()=>{s.e=1})})()")
        try {
            repeat(150) {
                when (js(web, "window.$slot?(window.$slot.d?1:window.$slot.e?2:0):2")) {
                    "1" -> return org.json.JSONTokener(js(web, "window.$slot.d")).nextValue() as? String
                    "0" -> delay(200)
                    else -> return null
                }
            }
            return null
        } finally {
            web.evaluateJavascript("delete window.$slot", null)
        }
    }

    private suspend fun js(web: WebView, script: String): String =
        suspendCancellableCoroutine { c -> web.evaluateJavascript(script) { c.resume(it.orEmpty()) } }

    /** Writes a file to Downloads. An incomplete one is removed. */
    private fun store(name: String, write: (java.io.OutputStream) -> Long) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no space")
        try {
            contentResolver.openOutputStream(target)!!.use(write)
            contentResolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            contentResolver.delete(target, null, null)
            throw e
        }
    }

    private fun fetch(url: String, name: String, viaTor: Boolean, agent: String?, started: Int) {
        val initialHost = Address.host(url) ?: throw IOException("invalid download address")
        val initialLocal = Address.isLocal(initialHost)
        val proxy = if (viaTor) Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", torPort)) else Proxy.NO_PROXY
        var currentUrl = url
        var hops = 0
        while (true) {
            val hopUri = Uri.parse(currentUrl)
            val hopScheme = hopUri.scheme?.lowercase()
            val hopHost = Address.host(currentUrl) ?: throw IOException("invalid download address")
            if (hopScheme != "https" && hopScheme != "http") throw IOException("unsupported download scheme")
            if (Address.isOnion(hopHost) && !viaTor) throw IOException(".onion downloads require Tor")
            if (hopScheme == "http" && !Address.isLocal(hopHost) && !Address.isOnion(hopHost) && hopHost !in plainAllowed) {
                throw IOException("only encrypted downloads are allowed")
            }
            if (!initialLocal && Address.isLocal(hopHost)) {
                throw IOException("blocked redirect to local network")
            }
            val c = URL(currentUrl).openConnection(proxy) as HttpURLConnection
            running += c
            c.instanceFollowRedirects = false
            c.connectTimeout = 60_000
            c.readTimeout = 60_000
            c.setRequestProperty("DNT", "1")
            c.setRequestProperty("Sec-GPC", "1")
            agent?.let { c.setRequestProperty("User-Agent", it) }
            CookieManager.getInstance().getCookie(currentUrl)?.let { c.setRequestProperty("Cookie", it) }
            try {
                if (session.get() != started) throw IOException("it was stopped by Erase")
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    if (++hops > 5) throw IOException("too many redirects")
                    val loc = c.getHeaderField("Location") ?: throw IOException("redirect missing target")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    continue
                }
                if (code != 200) throw IOException("the site answered $code")
                store(Address.safeDownloadName(name)) { out ->
                    val got = c.inputStream.use { it.copyTo(out) }
                    val want = c.contentLengthLong
                    if (want >= 0 && got != want) throw IOException("the connection was cut")
                    got
                }
                return
            } catch (e: Exception) {
                throw if (session.get() != started) IOException("it was stopped by Erase") else e
            } finally {
                running -= c
                c.disconnect()
            }
        }
    }
}

/** The web engine must not be running yet when its old data is deleted. */
private var engineStarted = false

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BrowserApp(activity: MainActivity) {
    val tab = activity.tabs.getOrNull(activity.current)
    var typed by remember { mutableStateOf(TextFieldValue("")) }
    var justTapped by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showTabs by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    activity.fullscreen?.let { view ->
        AndroidView({ FrameLayout(it) }, Modifier.fillMaxSize(), update = { box ->
            (view.parent as? ViewGroup)?.removeView(view)
            box.removeAllViews()
            box.addView(view)
        }, onRelease = { it.removeAllViews() })
        BackHandler { activity.leaveFullscreen() }
        return
    }

    BackHandler(tab != null || menu || showTabs) {
        when {
            menu -> menu = false
            showTabs -> showTabs = false
            tab?.web?.canGoBack() == true -> tab.web.goBack()
            tab != null -> activity.closeTab(activity.current)
        }
    }
    LaunchedEffect(tab, tab?.url, editing) { if (!editing) typed = TextFieldValue(tab?.url.orEmpty()) }
    LaunchedEffect(activity.draft) { activity.draft?.let { typed = TextFieldValue(it); activity.draft = null } }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            InterceptPlatformTextInput({ request, next ->
                // The keyboard must not learn addresses and searches.
                next.startInputMethod(PlatformTextInputMethodRequest { info ->
                    request.createInputConnection(info).also { info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
                })
            }) { OutlinedTextField(
                typed, {
                    // Lifting the finger sets the cursor, which would undo the selection made by the same tap.
                    typed = if (justTapped && it.text == typed.text && it.selection.collapsed) typed.copy(selection = TextRange(0, typed.text.length)) else it
                    justTapped = false
                },
                Modifier.weight(1f).onFocusChanged {
                    if (it.isFocused && !editing) { typed = typed.copy(selection = TextRange(0, typed.text.length)); justTapped = true }
                    editing = it.isFocused
                },
                singleLine = true, placeholder = { Text("Search or address") },
                label = { Text(if (activity.tor) "Tor" else if (activity.onlyTor) "Tor is not connected" else if (tab?.url?.startsWith("http://") == true) "Not encrypted" else "Private") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    Address.fromInput(typed.text, activity.search)?.let { activity.open(it) }
                    focus.clearFocus()
                }),
            ) }
            TextButton({ showTabs = true }) { Text("${activity.tabs.size}") }
            TextButton({ menu = true }) { Text("Menu") }
        }
        if (tab != null && tab.progress < 100) LinearProgressIndicator({ tab.progress / 100f }, Modifier.fillMaxWidth().height(2.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == null) if (activity.onlyTor) OnionHome(activity) else Home(activity)
            else {
                key(tab) {
                    AndroidView({ tab.web.also { w -> (w.parent as? ViewGroup)?.removeView(w) } }, Modifier.fillMaxSize())
                }
                tab.problem?.let { Problem(activity, tab, it) }
            }
        }
        if (tab != null && !editing) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(
                if (tab.blockedShown > 0) "${tab.blockedShown} blocked" else "", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button({ activity.newIdentity() }) { Text(if (activity.onlyTor) "New identity" else "Erase") }
            TextButton({ if (tab.progress < 100) tab.web.stopLoading() else tab.web.reload() }) { Text(if (tab.progress < 100) "Stop" else "Reload") }
        }
    }

    if (menu) MenuDialog(activity) { menu = false }
    if (showTabs) AlertDialog(
        onDismissRequest = { showTabs = false },
        title = { Text("Tabs") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                activity.tabs.forEachIndexed { i, t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ activity.current = i; showTabs = false }, Modifier.weight(1f)) {
                            Text(t.title.ifBlank { t.url.ifBlank { "New tab" } }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton({ activity.closeTab(i) }) { Text("Close") }
                    }
                }
                if (activity.tabs.isEmpty()) Text("No open tabs")
            }
        },
        confirmButton = { TextButton({ activity.current = -1; showTabs = false; if (!activity.onlyTor && !activity.tor) activity.open(HOME_PAGE, newTab = true) }) { Text("New tab") } },
        dismissButton = { TextButton({ showTabs = false }) { Text("Done") } },
    )
    activity.download?.let { (url, name) ->
        AlertDialog(
            onDismissRequest = { activity.download = null },
            title = { Text("Download $name?") },
            text = { Text("From ${Address.host(url) ?: "this page"}. Downloads stay on the phone when you erase.") },
            confirmButton = { TextButton({ activity.download = null; activity.save(url, name) }) { Text("Download") } },
            dismissButton = { TextButton({ activity.download = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Home(activity: MainActivity) = Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Text("Kaeru Browser", style = MaterialTheme.typography.headlineMedium)
    Text(
        if (activity.tor) "Everything goes through Tor. For the strongest anonymity use Tor Browser."
        else "Nothing is kept. Sites and your network still see your address.",
        Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HomeLink(activity)
}

/** Our own site. */
@Composable
internal fun HomeLink(activity: MainActivity) = TextButton({ activity.open(HOME_PAGE) }) { Text("reapingonline.org") }
internal const val HOME_PAGE = "https://reapingonline.org/"

@Composable
private fun Problem(activity: MainActivity, tab: Tab, text: String) = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Text("This page did not open", style = MaterialTheme.typography.titleLarge)
        Text(text)
        Button({ tab.problem = null; tab.web.reload() }) { Text("Try again") }
        tab.plainOffer?.let { url ->
            Text("The site may not support encryption. Without it, others on the network can read and change the page.")
            TextButton({ activity.openPlain(tab, url) }) { Text("Open without encryption") }
        }
    }
}

@Composable
private fun MenuDialog(activity: MainActivity, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Menu") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            if (activity.onlyTor) OnionSettings(activity, onClose) else {
                Setting("Use Tor (erases everything first)", activity.tor) { activity.useTor(it); onClose() }
                Setting("JavaScript (many sites need it)", activity.scripts) { activity.useScripts(it) }
            }
            Setting("Block screenshots", activity.secure) { activity.setSecureScreen(it) }
            Text("Search with")
            Search.entries.forEach { s -> FilterChip(activity.search == s, { activity.useSearch(s) }, { Text(s.label) }) }
            if (!activity.onlyTor) TextButton({ activity.askDefault(); onClose() }) { Text("Make this my browser") }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Close") } },
)

@Composable
private fun Setting(label: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, onChange)
    }
