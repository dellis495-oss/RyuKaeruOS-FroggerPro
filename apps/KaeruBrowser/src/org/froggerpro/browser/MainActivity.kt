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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.LanAccess
import org.froggerpro.common.StatusPill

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

    val isPlainHttp = tab?.url?.startsWith("http://") == true
    val isHttps = tab?.url?.startsWith("https://") == true
    val securityIcon: ImageVector
    val securityTint: Color
    val securityDesc: String
    when {
        activity.tor -> {
            securityIcon = Icons.Filled.VpnLock
            securityTint = KaeruTokens.EmeraldGlow
            securityDesc = "Tor connected"
        }
        activity.onlyTor -> {
            securityIcon = Icons.Filled.Warning
            securityTint = if (activity.engineLeaks) KaeruTokens.Crimson else KaeruTokens.Amber
            securityDesc = "Tor is not connected"
        }
        isPlainHttp -> {
            securityIcon = Icons.Filled.Warning
            securityTint = KaeruTokens.Amber
            securityDesc = "Not encrypted"
        }
        isHttps -> {
            securityIcon = Icons.Filled.Lock
            securityTint = KaeruTokens.Emerald
            securityDesc = "Encrypted"
        }
        else -> {
            securityIcon = Icons.Filled.Search
            securityTint = KaeruTokens.TextSecondary
            securityDesc = "Private"
        }
    }

    val capsuleShape = remember { RoundedCornerShape(999.dp) }
    val chromeAccent = when {
        activity.tor -> KaeruTokens.Emerald
        activity.onlyTor && activity.engineLeaks -> KaeruTokens.Crimson
        isPlainHttp || activity.onlyTor -> KaeruTokens.Amber
        else -> KaeruTokens.Emerald
    }
    val chromeHairline = remember(chromeAccent) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.28f to chromeAccent.copy(alpha = 0.30f),
            0.5f to chromeAccent.copy(alpha = 0.56f),
            0.72f to chromeAccent.copy(alpha = 0.30f),
            1f to Color.Transparent,
        )
    }
    val capsuleBorder = remember(editing, chromeAccent) {
        if (editing) {
            Brush.verticalGradient(listOf(chromeAccent.copy(alpha = 0.78f), chromeAccent.copy(alpha = 0.35f)))
        } else {
            KaeruTokens.DefaultSpecularBorderBrush
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(KaeruTokens.NavBarSurface)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(capsuleShape)
                        .background(KaeruTokens.Surface)
                        .border(if (editing) 1.5.dp else 1.dp, capsuleBorder, capsuleShape)
                        .padding(start = 7.dp, end = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(securityTint.copy(alpha = 0.14f))
                                .border(1.dp, securityTint.copy(alpha = 0.30f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = securityIcon,
                                contentDescription = securityDesc,
                                tint = securityTint,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            InterceptPlatformTextInput({ request, next ->
                                // The keyboard must not learn addresses and searches.
                                next.startInputMethod(PlatformTextInputMethodRequest { info ->
                                    request.createInputConnection(info).also {
                                        info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                                    }
                                })
                            }) {
                                BasicTextField(
                                    value = typed,
                                    onValueChange = {
                                        // Lifting the finger sets the cursor, which would undo the selection made by the same tap.
                                        typed = if (justTapped && it.text == typed.text && it.selection.collapsed) {
                                            typed.copy(selection = TextRange(0, typed.text.length))
                                        } else {
                                            it
                                        }
                                        justTapped = false
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged {
                                            if (it.isFocused && !editing) {
                                                typed = typed.copy(selection = TextRange(0, typed.text.length))
                                                justTapped = true
                                            }
                                            editing = it.isFocused
                                        },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = KaeruTokens.TextPrimary,
                                        fontSize = 14.sp,
                                        fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
                                    ),
                                    cursorBrush = SolidColor(KaeruTokens.EmeraldGlow),
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Go,
                                    ),
                                    keyboardActions = KeyboardActions(onGo = {
                                        Address.fromInput(typed.text, activity.search)?.let { activity.open(it) }
                                        focus.clearFocus()
                                    }),
                                    decorationBox = { inner ->
                                        if (typed.text.isEmpty()) {
                                            Text(
                                                text = when {
                                                    activity.onlyTor && !activity.tor -> "Connecting to Tor…"
                                                    activity.tor -> "Search or .onion address"
                                                    else -> "Search or address"
                                                },
                                                fontSize = 14.sp,
                                                color = KaeruTokens.TextMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    },
                                )
                            }
                        }
                        if (editing && typed.text.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(KaeruTokens.SurfaceHighest)
                                    .clickable(role = Role.Button) { typed = TextFieldValue("") },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear address",
                                    tint = KaeruTokens.TextSecondary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        } else if (!editing && isPlainHttp) {
                            StatusPill("HTTP", KaeruTokens.Amber)
                        }
                    }
                }

                val tabBadgeShape = remember { RoundedCornerShape(10.dp) }
                val tabActive = activity.tabs.isNotEmpty()
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .widthIn(min = 38.dp)
                        .clip(tabBadgeShape)
                        .background(if (tabActive) KaeruTokens.SurfaceElevated else KaeruTokens.Surface)
                        .border(
                            width = 1.5.dp,
                            color = if (tabActive) KaeruTokens.Emerald.copy(alpha = 0.60f) else KaeruTokens.BorderSubtle,
                            shape = tabBadgeShape,
                        )
                        .semantics { contentDescription = "Tabs (${activity.tabs.size})" }
                        .clickable(role = Role.Button) { showTabs = true }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${activity.tabs.size}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (tabActive) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(KaeruTokens.Surface)
                        .border(1.dp, KaeruTokens.BorderSubtle, CircleShape)
                        .clickable(role = Role.Button) { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "Menu",
                        tint = KaeruTokens.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (tab != null && tab.progress < 100) {
                LinearProgressIndicator(
                    progress = { tab.progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = KaeruTokens.EmeraldGlow,
                    trackColor = KaeruTokens.SurfaceHighest,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Box(Modifier.fillMaxWidth().height(1.dp).background(chromeHairline))
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == null) {
                if (activity.onlyTor) OnionHome(activity) else Home(activity)
            } else {
                key(tab) {
                    AndroidView({ tab.web.also { w -> (w.parent as? ViewGroup)?.removeView(w) } }, Modifier.fillMaxSize())
                }
                tab.problem?.let { Problem(activity, tab, it) }
            }
        }

        if (tab != null && !editing) {
            val canGoBack = remember(tab, tab.url, tab.progress) { tab.web.canGoBack() }
            val canGoForward = remember(tab, tab.url, tab.progress) { tab.web.canGoForward() }
            val eraseShape = remember { RoundedCornerShape(999.dp) }
            val eraseAccent = Color(0xFFFF7A70)
            val eraseBrush = remember {
                Brush.horizontalGradient(
                    listOf(KaeruTokens.Crimson.copy(alpha = 0.24f), KaeruTokens.Crimson.copy(alpha = 0.14f)),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KaeruTokens.NavBarSurface)
                    .navigationBarsPadding(),
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Box(Modifier.fillMaxWidth().height(1.dp).background(chromeHairline))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (tab.web.canGoBack()) tab.web.goBack() },
                            enabled = canGoBack,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = if (canGoBack) KaeruTokens.TextPrimary else KaeruTokens.TextMuted.copy(alpha = 0.35f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = { if (tab.web.canGoForward()) tab.web.goForward() },
                            enabled = canGoForward,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Forward",
                                tint = if (canGoForward) KaeruTokens.TextPrimary else KaeruTokens.TextMuted.copy(alpha = 0.35f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background((if (tab.blockedShown > 0) KaeruTokens.Emerald else KaeruTokens.SlateMuted).copy(alpha = 0.14f))
                            .border(
                                1.dp,
                                (if (tab.blockedShown > 0) KaeruTokens.Emerald else KaeruTokens.BorderSubtle).copy(alpha = 0.45f),
                                RoundedCornerShape(999.dp),
                            )
                            .semantics { contentDescription = "${tab.blockedShown} trackers blocked" }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = if (tab.blockedShown > 0) KaeruTokens.EmeraldGlow else KaeruTokens.TextMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${tab.blockedShown}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (tab.blockedShown > 0) KaeruTokens.EmeraldGlow else KaeruTokens.TextSecondary,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(eraseShape)
                            .background(eraseBrush)
                            .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.58f), eraseShape)
                            .clickable(role = Role.Button) { activity.newIdentity() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            tint = eraseAccent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (activity.onlyTor) "New Identity" else "Erase",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = eraseAccent,
                            maxLines = 1,
                        )
                    }

                    IconButton(
                        onClick = { if (tab.progress < 100) tab.web.stopLoading() else tab.web.reload() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (tab.progress < 100) Icons.Filled.Close else Icons.Filled.Refresh,
                            contentDescription = if (tab.progress < 100) "Stop loading" else "Reload",
                            tint = if (tab.progress < 100) KaeruTokens.Amber else KaeruTokens.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (menu) MenuDialog(activity) { menu = false }
    if (showTabs) {
        KaeruAlertDialog(
            onDismissRequest = { showTabs = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Public,
                        contentDescription = null,
                        tint = KaeruTokens.Emerald,
                        modifier = Modifier.size(20.dp),
                    )
                    Text("Open Tabs", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    StatusPill("${activity.tabs.size} / $MAX_TABS", KaeruTokens.Emerald)
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activity.tabs.isEmpty()) {
                        Text(
                            text = "No open tabs. Start typing an address or open a new tab.",
                            fontSize = 13.sp,
                            color = KaeruTokens.TextSecondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        activity.tabs.forEachIndexed { i, t ->
                            val selected = i == activity.current
                            val host = Address.host(t.url) ?: t.url.ifBlank { "Blank page" }
                            KaeruCard(
                                accent = if (selected) KaeruTokens.Emerald else null,
                                onClick = { activity.current = i; showTabs = false },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) KaeruTokens.EmeraldGlow else KaeruTokens.BorderSubtle),
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = t.title.ifBlank { host },
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = host,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = KaeruTokens.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (t.blockedShown > 0) {
                                        StatusPill("${t.blockedShown}", KaeruTokens.Cyan)
                                    }
                                    IconButton(
                                        onClick = { activity.closeTab(i) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Close tab",
                                            tint = KaeruTokens.TextSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    activity.current = -1
                    showTabs = false
                    if (!activity.onlyTor && !activity.tor) activity.open(HOME_PAGE, newTab = true)
                }) { Text("New tab", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton({ showTabs = false }) { Text("Done") } },
        )
    }
    activity.download?.let { (url, name) ->
        KaeruAlertDialog(
            onDismissRequest = { activity.download = null },
            icon = { Icon(Icons.Filled.Download, contentDescription = null, tint = KaeruTokens.Emerald) },
            title = { Text("Download $name?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "From ${Address.host(url) ?: "this page"}. Downloads stay on the phone when you erase.",
                    color = KaeruTokens.TextSecondary,
                )
            },
            confirmButton = {
                TextButton({ activity.download = null; activity.save(url, name) }) {
                    Text("Download", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton({ activity.download = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Home(activity: MainActivity) {
    val accent = if (activity.tor) KaeruTokens.EmeraldGlow else KaeruTokens.Emerald
    val haloBrush = remember(accent) {
        Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.04f)))
    }
    val ringBorder = remember(accent) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.72f), accent.copy(alpha = 0.18f)))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(haloBrush)
                .border(1.5.dp, ringBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (activity.tor) Icons.Filled.VpnLock else Icons.Filled.Shield,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(36.dp),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Kaeru Browser",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(
                    text = if (activity.tor) "Tor Active" else "Zero History",
                    color = if (activity.tor) KaeruTokens.EmeraldGlow else KaeruTokens.Emerald,
                )
                StatusPill("Trackers Blocked", KaeruTokens.Cyan)
                if (activity.secure) StatusPill("Anti-Capture", KaeruTokens.Emerald)
                if (!activity.scripts) StatusPill("JS Off", KaeruTokens.Amber)
            }
        }
        KaeruCard(accent = if (activity.tor) KaeruTokens.Emerald else null) {
            Text(
                text = if (activity.tor) {
                    "Everything goes through Tor. For the strongest anonymity use Tor Browser."
                } else {
                    "Nothing is kept. Sites and your network still see your address."
                },
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                color = KaeruTokens.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        HomeLink(activity)
    }
}

/** Our own site. */
@Composable
internal fun HomeLink(activity: MainActivity) {
    val iconShape = remember { RoundedCornerShape(10.dp) }
    val iconBg = remember {
        Brush.verticalGradient(listOf(KaeruTokens.Emerald.copy(alpha = 0.22f), KaeruTokens.Emerald.copy(alpha = 0.08f)))
    }
    KaeruCard(
        accent = KaeruTokens.Emerald,
        onClick = { activity.open(HOME_PAGE) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(iconShape)
                    .background(iconBg)
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = null,
                    tint = KaeruTokens.EmeraldGlow,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "reapingonline.org",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = KaeruTokens.TextPrimary,
                )
                Text(
                    text = "Open Ryū Kaeru home",
                    fontSize = 12.5.sp,
                    color = KaeruTokens.TextSecondary,
                )
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = KaeruTokens.EmeraldGlow,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal const val HOME_PAGE = "https://reapingonline.org/"

@Composable
private fun Problem(activity: MainActivity, tab: Tab, text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KaeruTokens.Obsidian)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        KaeruCard(accent = KaeruTokens.Crimson) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(KaeruTokens.Crimson.copy(alpha = 0.16f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = KaeruTokens.Crimson,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill("Connection Error", KaeruTokens.Crimson)
                    Text(
                        text = "This page did not open",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.TextPrimary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(KaeruTokens.CodeSurface)
                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(12.dp),
            ) {
                Text(
                    text = text,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = KaeruTokens.TextSecondary,
                )
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { tab.problem = null; tab.web.reload() },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Try again", fontWeight = FontWeight.Bold)
            }
            tab.plainOffer?.let { url ->
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(KaeruTokens.Amber.copy(alpha = 0.10f))
                        .border(1.dp, KaeruTokens.Amber.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "The site may not support encryption. Without it, others on the network can read and change the page.",
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        OutlinedButton(
                            onClick = { activity.openPlain(tab, url) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, KaeruTokens.Amber.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = KaeruTokens.Amber),
                        ) {
                            Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Open without encryption", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MenuDialog(activity: MainActivity, onClose: () -> Unit) = KaeruAlertDialog(
    onDismissRequest = onClose,
    title = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (activity.onlyTor) Icons.Filled.VpnLock else Icons.Filled.Shield,
                contentDescription = null,
                tint = KaeruTokens.Emerald,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = if (activity.onlyTor) "Onion Controls" else "Browser Controls",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            StatusPill(
                text = if (activity.tor) "Tor" else if (activity.onlyTor) "Starting" else "Private",
                color = if (activity.tor) KaeruTokens.EmeraldGlow else if (activity.onlyTor) KaeruTokens.Amber else KaeruTokens.Cyan,
            )
        }
    },
    text = {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (activity.onlyTor) {
                OnionSettings(activity, onClose)
            } else {
                Setting(
                    label = "Use Tor",
                    subtitle = "Erases everything first",
                    icon = Icons.Filled.VpnLock,
                    accent = KaeruTokens.Cyan,
                    on = activity.tor,
                ) { activity.useTor(it); onClose() }
                Setting(
                    label = "JavaScript",
                    subtitle = "Many sites need it",
                    icon = Icons.Filled.Language,
                    accent = KaeruTokens.Emerald,
                    on = activity.scripts,
                ) { activity.useScripts(it) }
            }
            Setting(
                label = "Block screenshots",
                subtitle = "Protects screen and app switcher",
                icon = Icons.Filled.Security,
                accent = KaeruTokens.Emerald,
                on = activity.secure,
            ) { activity.setSecureScreen(it) }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Search engine",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = KaeruTokens.TextPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Search.entries.forEach { s ->
                        FilterChip(
                            selected = activity.search == s,
                            onClick = { activity.useSearch(s) },
                            label = { Text(s.label, fontWeight = if (activity.search == s) FontWeight.Bold else FontWeight.Medium) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = KaeruTokens.SurfaceElevated,
                                labelColor = KaeruTokens.TextSecondary,
                                selectedContainerColor = KaeruTokens.ActivePill,
                                selectedLabelColor = KaeruTokens.EmeraldGlow,
                            ),
                        )
                    }
                }
            }

            if (!activity.onlyTor) {
                OutlinedButton(
                    onClick = { activity.askDefault(); onClose() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(vertical = 10.dp),
                ) {
                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Make this my browser", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Close", fontWeight = FontWeight.Bold) } },
)

@Composable
private fun Setting(
    label: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val rowShape = remember { RoundedCornerShape(12.dp) }
    val iconShape = remember { RoundedCornerShape(9.dp) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(KaeruTokens.Surface)
            .border(1.dp, KaeruTokens.BorderSubtle, rowShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(iconShape)
                .background(accent.copy(alpha = if (on) 0.18f else 0.08f))
                .border(1.dp, accent.copy(alpha = if (on) 0.36f else 0.16f), iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (on) accent else KaeruTokens.TextMuted,
                modifier = Modifier.size(17.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = KaeruTokens.TextSecondary,
            )
        }
        Switch(checked = on, onCheckedChange = onChange)
    }
}
