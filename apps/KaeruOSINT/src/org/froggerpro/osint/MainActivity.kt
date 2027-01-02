// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS OSINT Workbench UI shell: navigation, Tor SOCKS5h state, FLAG_SECURE hardening,
// shared target routing, and outbound link/share confirmation dialogs.
package org.froggerpro.osint

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.TabRequest

internal enum class OsintTab { DOMAIN, IDENTITY, URL_CODEC, DORKS, REVIEW }

class MainActivity : ComponentActivity() {
    private val sharedInput: MutableState<String?> = mutableStateOf(null)
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        handleIntent(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(OsintTab.DOMAIN.name, "Domain lookup"),
                KaeruShortcuts.Entry(OsintTab.IDENTITY.name, "Identity lookup"),
                KaeruShortcuts.Entry(OsintTab.URL_CODEC.name, "Link tools"),
                KaeruShortcuts.Entry(OsintTab.DORKS.name, "Case notes"),
            ),
        )
        setContent {
            KaeruTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    OsintApp(
                        sharedText = sharedInput.value,
                        onConsumeShared = { sharedInput.value = null },
                        tabRequest = tabRequest,
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        tabRequest.read(intent)
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        try {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(8192)?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }?.let { sharedInput.value = it }
        } catch (_: BadParcelableException) {
            return
        } catch (_: ClassCastException) {
            return
        }
    }

    override fun onStop() {
        applyFlagSecure(true)
        secureFlag.value = true
        super.onStop()
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

internal fun copyText(ctx: Context, label: String, text: String, sensitive: Boolean = true) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(ctx, "Copied $label", Toast.LENGTH_SHORT).show()
}

internal fun openHttpUrl(ctx: Context, rawUrl: String) {
    val uri = Uri.parse(rawUrl)
    val scheme = uri.scheme?.lowercase(java.util.Locale.US)
    if (scheme != "http" && scheme != "https") {
        Toast.makeText(ctx, "Blocked non-HTTP(S) URL", Toast.LENGTH_SHORT).show()
        return
    }
    if (uri.host.isNullOrBlank() || uri.userInfo != null || rawUrl.any { it.isISOControl() }) {
        Toast.makeText(ctx, "Invalid address or embedded credentials", Toast.LENGTH_SHORT).show()
        return
    }
    reviewOutbound(ctx, rawUrl, true)
}

internal fun shareTarget(ctx: Context, text: String) = reviewOutbound(ctx, text, false)

private fun reviewOutbound(ctx: Context, text: String, browser: Boolean) {
    val uri = Uri.parse(text)
    val isWeb = uri.scheme?.lowercase(java.util.Locale.US) in listOf("https", "http") &&
        !uri.host.isNullOrBlank() && uri.userInfo == null
    val stripped = if (isWeb) uri.buildUpon().clearQuery().fragment(null).build().toString() else text
    fun proceed(value: String) {
        val intent = if (browser) Intent(Intent.ACTION_VIEW, Uri.parse(value)) else
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, value)
                },
                "Share with",
            )
        runCatching { ctx.startActivity(intent) }.onFailure {
            Toast.makeText(ctx, "No compatible app available", Toast.LENGTH_SHORT).show()
        }
    }
    val message = if (browser) "The browser uses its own privacy settings. Opening this link may expose your IP address."
        else "The selected app will receive this text. Review it for private information."
    val dialog = android.app.AlertDialog.Builder(ctx)
        .setTitle(if (browser) "Open external link?" else "Review before sharing")
        .setMessage(message + "\n\n" + text)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(if (browser) "Open full link" else "Share") { _, _ -> proceed(text) }
    if (stripped != text) dialog.setNeutralButton("Omit query and fragment") { _, _ -> proceed(stripped) }
    dialog.create().apply {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        show()
    }
}

/** What a typed target most likely is, so the UI can offer the right module. */
internal enum class TargetKind(val labelRes: Int) {
    URL(R.string.kind_url),
    EMAIL(R.string.kind_email),
    JWT(R.string.kind_jwt),
    CVE(R.string.kind_cve),
    ASN(R.string.kind_asn),
    CIDR(R.string.kind_cidr),
    IPV4(R.string.kind_ipv4),
    IPV6(R.string.kind_ipv6),
    CRYPTO(R.string.kind_crypto),
    HASH(R.string.kind_hash),
    DOMAIN(R.string.kind_domain),
    HANDLE(R.string.kind_handle),
}

private val RE_EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
private val RE_IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")
private val RE_CIDR = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)/([0-9]|[12][0-9]|3[0-2])$")
private val RE_CVE = Regex("(?i)^CVE-(?:1999|20\\d{2})-\\d{4,7}$")
private val RE_DOMAIN = Regex("^(?=.{3,253}$)([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z][a-zA-Z0-9-]{1,62}\\.?$")
private val RE_HEX = Regex("^[0-9a-fA-F]+$")
private val RE_CRYPTO = Regex("^(?:bc1[ac-hj-np-z02-9]{25,62}|0x[0-9a-fA-F]{40}|4[0-9AB][1-9A-HJ-NP-Za-km-z]{93})$")
private val RE_HANDLE = Regex("^@?[A-Za-z0-9_.-]{2,40}$")

internal fun detectTargetKind(raw: String): TargetKind? {
    val t = OsintAnalyzers.refang(raw.trim())
    if (t.isEmpty()) return null
    return when {
        t.startsWith("http://", true) || t.startsWith("https://", true) -> TargetKind.URL
        RE_EMAIL.matches(t) -> TargetKind.EMAIL
        t.startsWith("eyJ") && t.count { it == '.' } == 2 -> TargetKind.JWT
        RE_CVE.matches(t) -> TargetKind.CVE
        parseAsn(t) != null -> TargetKind.ASN
        RE_CIDR.matches(t) -> TargetKind.CIDR
        RE_IPV4.matches(t) -> TargetKind.IPV4
        t.contains(':') && t.count { it == ':' } >= 2 && t.all { it.isLetterOrDigit() || it == ':' || it == '.' } -> TargetKind.IPV6
        RE_CRYPTO.matches(t) -> TargetKind.CRYPTO
        RE_HEX.matches(t) && t.length in setOf(32, 40, 56, 64, 96, 128) -> TargetKind.HASH
        RE_DOMAIN.matches(t) -> TargetKind.DOMAIN
        RE_HANDLE.matches(t) -> TargetKind.HANDLE
        else -> null
    }
}

@Composable
private fun OsintApp(
    sharedText: String?,
    onConsumeShared: () -> Unit,
    tabRequest: TabRequest,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(OsintTab.DOMAIN) }
    tabRequest.Handle { name -> OsintTab.entries.firstOrNull { it.name == name }?.let { tab = it } }
    // Back returns to the first tab before it leaves the app. Review is left out: closing that tab
    // clears the draft, so a back gesture there must not discard it.
    BackHandler(enabled = tab != OsintTab.DOMAIN && tab != OsintTab.REVIEW) { tab = OsintTab.DOMAIN }
    var reviewDraft by remember { mutableStateOf("") }
    LaunchedEffect(tab) { if (tab == OsintTab.REVIEW) reviewDraft = "" }
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("osint", Context.MODE_PRIVATE) }
    // Remembered across launches. On first run it follows Tor: if a Tor SOCKS listener is up
    // (Veil, Orbot, or Kaeru Dark mode, whose kill switch would block direct traffic anyway), Tor is on.
    var useTor by remember { mutableStateOf(prefs.getBoolean("use_tor", false)) }
    var torUp by remember { mutableStateOf<Boolean?>(null) }
    var dohProviderId by tabStringPreference("infra_doh_provider", DohProvider.QUAD9.id)
    val dohProvider = remember(dohProviderId) { DohProvider.fromId(dohProviderId) }

    LaunchedEffect(Unit) {
        val up = OsintEngine.torReachable()
        torUp = up
        if (!prefs.contains("use_tor") && up) useTor = true
    }
    LaunchedEffect(useTor) {
        if (useTor) torUp = OsintEngine.torReachable()
    }
    var target by remember { mutableStateOf("") }

    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            target = sharedText
            tab = when (detectTargetKind(sharedText)) {
                TargetKind.URL -> OsintTab.URL_CODEC
                TargetKind.EMAIL, TargetKind.CVE, TargetKind.CRYPTO, TargetKind.JWT, TargetKind.HASH, TargetKind.HANDLE -> OsintTab.IDENTITY
                else -> OsintTab.DOMAIN
            }
            onConsumeShared()
        }
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = KaeruTokens.Emerald,
        selectedTextColor = KaeruTokens.Emerald,
        indicatorColor = Color(0xFF0F3524),
        unselectedIconColor = KaeruTokens.SlateMuted,
        unselectedTextColor = KaeruTokens.SlateMuted,
    )

    Scaffold(
        containerColor = Color(0xFF08080B),
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_osint),
                subtitle = when {
                    tab == OsintTab.REVIEW -> "Private review · Local draft"
                    useTor && torUp == false -> "Tor ON — 127.0.0.1:9050 offline (start Veil)"
                    useTor -> "Tor SOCKS5h (127.0.0.1:9050) · DoH: ${dohProvider.label}"
                    else -> "Direct HTTPS · DoH: ${dohProvider.label} — IP visible"
                },
                subtitleColor = when {
                    useTor && torUp == false -> KaeruTokens.Crimson
                    useTor -> KaeruTokens.Emerald
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                icon = Icons.Filled.Shield,
                accent = if (useTor && torUp != false) KaeruTokens.Emerald else KaeruTokens.Cyan,
                liveDot = useTor && torUp == true,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
                actions = {
                    if (tab != OsintTab.REVIEW) FilterChip(
                        selected = useTor,
                        onClick = {
                            useTor = !useTor
                            prefs.edit().putBoolean("use_tor", useTor).apply()
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF0F3524),
                            selectedLabelColor = KaeruTokens.Emerald,
                        ),
                        label = { Text(stringResource(R.string.tor), fontSize = 13.sp) },
                    )
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = Color(0xFF2A2B33), thickness = 1.dp)
                NavigationBar(
                    containerColor = Color(0xFF0D0D11),
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = tab == OsintTab.DOMAIN,
                        onClick = { tab = OsintTab.DOMAIN },
                        icon = { Icon(Icons.Filled.Language, null) },
                        label = { Text(stringResource(R.string.infra)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == OsintTab.IDENTITY,
                        onClick = { tab = OsintTab.IDENTITY },
                        icon = { Icon(Icons.Filled.PersonSearch, null) },
                        label = { Text(stringResource(R.string.identity)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == OsintTab.URL_CODEC,
                        onClick = { tab = OsintTab.URL_CODEC },
                        icon = { Icon(Icons.Filled.Link, null) },
                        label = { Text(stringResource(R.string.url_codec)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == OsintTab.DORKS,
                        onClick = { tab = OsintTab.DORKS },
                        icon = { Icon(Icons.Filled.Bookmark, null) },
                        label = { Text("Notes") },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == OsintTab.REVIEW,
                        onClick = { tab = OsintTab.REVIEW },
                        icon = { Icon(Icons.Filled.VerifiedUser, null) },
                        label = { Text("Review") },
                        colors = navColors,
                    )
                }
            }
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            when (tab) {
                OsintTab.DOMAIN -> DomainTab(
                    target = target,
                    onTargetChange = { target = it },
                    useTor = useTor,
                    torUp = torUp,
                    dohProviderId = dohProviderId,
                    onDohProviderChange = { dohProviderId = it },
                    onSwitchTab = { tab = it },
                )
                OsintTab.IDENTITY -> IdentityTab(
                    target = target,
                    onTargetChange = { target = it },
                    useTor = useTor,
                    torUp = torUp,
                    dohProvider = dohProvider,
                    onPivotInfra = { next ->
                        target = next
                        tab = OsintTab.DOMAIN
                    },
                    onPivotUrl = { next ->
                        target = next
                        tab = OsintTab.URL_CODEC
                    },
                )
                OsintTab.URL_CODEC -> UrlCodecTab(
                    target = target,
                    onTargetChange = { target = it },
                    useTor = useTor,
                    onPivotInfra = { next ->
                        target = next
                        tab = OsintTab.DOMAIN
                    },
                )
                OsintTab.DORKS -> DorksCasebookTab(
                    target = target,
                    onTargetChange = { target = it },
                    onPivot = { next, dest ->
                        target = next
                        tab = dest
                    },
                    review = { excerpt ->
                        reviewDraft = excerpt
                        tab = OsintTab.REVIEW
                    },
                )
                OsintTab.REVIEW -> ReviewTab(reviewDraft)
            }
        }
    }
}
