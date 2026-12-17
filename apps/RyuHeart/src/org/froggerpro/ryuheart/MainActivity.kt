// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.ui.res.stringResource
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import android.Manifest
import android.content.Intent
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    /** Shortcut / tile / share intent waiting for the model. */
    private val pending = mutableStateOf<Intent?>(null)
    /** Default FLAG_SECURE on (blocks screenshots and recents thumbnails); user can toggle in header. */
    private val secureFlag = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        Sessions.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Not on recreation: the intent was already handled.
        if (savedInstanceState == null) pending.value = intent
        setContent {
            ChrootsTheme {
                App(
                    pending = pending,
                    secureScreen = secureFlag.value,
                    onToggleSecure = { on ->
                        secureFlag.value = on
                        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pending.value = intent
    }
}

@Composable
fun ChrootsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = KaeruColors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

@Composable
private fun BrandHeader(
    model: AppModel,
    secureScreen: Boolean = true,
    onToggleSecure: ((Boolean) -> Unit)? = null,
) {
    val isRoot = model.rootOk.value == true
    val osMode = model.osModeStatus.value.mode
    val pillColor = if (isRoot) osMode.accentColor else MaterialTheme.colorScheme.primary
    val pillLabel = if (isRoot) osMode.short else "PROOT"

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "RY\u016a KAERUOS",
                    fontSize = 10.sp,
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onToggleSecure != null) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .clickable { onToggleSecure(!secureScreen) }
                            .padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (secureScreen) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "FLAG_SECURE",
                            tint = if (secureScreen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(pillColor.copy(alpha = 0.16f))
                        .border(1.dp, pillColor.copy(alpha = 0.6f), RoundedCornerShape(50))
                        .clickable { model.tab.value = Tab.QUICK }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(pillColor))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        pillLabel,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = pillColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (c in Chroot.values()) {
                val mounted = model.status[c]?.mounted == true
                val dotColor = if (mounted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, if (mounted) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                        .clickable { model.tab.value = Tab.CHROOTS }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        c.label,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = if (mounted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (model.rootOk.value == true) {
                var confirmLinux by remember { mutableStateOf(false) }
                var switchingLinux by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                if (confirmLinux) {
                    AlertDialog(
                        onDismissRequest = { if (!switchingLinux) confirmLinux = false },
                        title = { Text("Reboot to Ryu Linux?") },
                        text = {
                            Text("Switches the active A/B boot slot to bare-metal Ryu Linux (Slot B) and reboots immediately. You can return to Android anytime from RyuHeart or Boot Android (Slot A).")
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !switchingLinux,
                                onClick = {
                                    switchingLinux = true
                                    scope.launch {
                                        val slot = Root.run("getprop ro.boot.slot_suffix 2>/dev/null | tr -d '_'", 5).out.trim().ifBlank { "a" }
                                        val res = RootTakeover.switchSlotAndReboot(slot)
                                        if (!res.ok) {
                                            switchingLinux = false
                                            confirmLinux = false
                                            model.message.value = "Ryu Linux switch failed: ${res.err.ifBlank { res.out }}"
                                        }
                                    }
                                },
                            ) { Text(if (switchingLinux) "Switching…" else "Reboot to Ryu Linux", color = KaeruTokens.Cyan) }
                        },
                        dismissButton = {
                            TextButton(enabled = !switchingLinux, onClick = { confirmLinux = false }) { Text("Cancel") }
                        },
                    )
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.55f), RoundedCornerShape(50))
                        .clickable { confirmLinux = true }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(KaeruTokens.Cyan))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Ryu Linux",
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.Cyan,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            pillColor.copy(alpha = 0.55f),
                            KaeruTokens.BorderSubtle,
                            Color.Transparent,
                        )
                    )
                ),
        )
    }
}

@Composable
private fun NavLabel(text: String) = Text(
    text,
    fontSize = 10.sp,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun App(
    model: AppModel = viewModel(),
    pending: MutableState<Intent?>? = null,
    secureScreen: Boolean = true,
    onToggleSecure: ((Boolean) -> Unit)? = null,
) {
    val incoming = pending?.value
    LaunchedEffect(incoming) {
        if (incoming != null) {
            pending.value = null
            try {
                model.handleIntent(incoming)
            } catch (_: BadParcelableException) {
                model.message.value = "RyuHeart could not read the incoming content."
            } catch (_: ClassCastException) {
                model.message.value = "RyuHeart could not read the incoming content."
            }
        }
    }
    val tab = model.tab.value
    val imeVisible = WindowInsets.isImeVisible
    val sessionCount = Sessions.sessions.size
    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (!imeVisible && tab != Tab.TERMINAL) BrandHeader(model, secureScreen, onToggleSecure)
        },
        bottomBar = {
            if (!imeVisible) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                        NavigationBarItem(tab == Tab.QUICK, { model.tab.value = Tab.QUICK },
                            { Icon(Icons.Default.Bolt, null) }, label = { NavLabel(stringResource(R.string.nav_quick)) }, colors = navColors)
                        NavigationBarItem(tab == Tab.CHROOTS, { model.tab.value = Tab.CHROOTS },
                            { Icon(Icons.Default.Storage, null) }, label = { NavLabel(stringResource(R.string.nav_chroots)) }, colors = navColors)
                        NavigationBarItem(tab == Tab.TOOLS, { model.tab.value = Tab.TOOLS },
                            { Icon(Icons.Default.Build, null) }, label = { NavLabel(stringResource(R.string.nav_tools)) }, colors = navColors)
                        NavigationBarItem(tab == Tab.RECON, { model.tab.value = Tab.RECON },
                            { Icon(Icons.Default.TravelExplore, null) }, label = { NavLabel(stringResource(R.string.nav_recon)) }, colors = navColors)
                        NavigationBarItem(tab == Tab.PACKAGES, { model.tab.value = Tab.PACKAGES },
                            { Icon(Icons.Default.Inventory2, null) }, label = { NavLabel(stringResource(R.string.nav_pkgs)) }, colors = navColors)
                        NavigationBarItem(
                            tab == Tab.TERMINAL,
                            { model.tab.value = Tab.TERMINAL },
                            {
                                BadgedBox(badge = {
                                    if (sessionCount > 0) Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ) { Text(sessionCount.toString()) }
                                }) { Icon(Icons.Default.Terminal, null) }
                            },
                            label = { NavLabel(stringResource(R.string.nav_term)) },
                            colors = navColors,
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .consumeWindowInsets(pad)
                .imePadding()
                .then(if (tab == Tab.TERMINAL) Modifier.statusBarsPadding() else Modifier)
                .fillMaxSize()
        ) {
            Column(Modifier.fillMaxSize()) {
                if (model.rootOk.value == false) {
                    val shizRev = ShizukuBridge.revision.value
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val shizStState = androidx.compose.runtime.remember { mutableStateOf(ShizukuBridge.cachedStatus(ctx)) }
                    LaunchedEffect(shizRev) {
                        shizStState.value = ShizukuBridge.statusAsync(ctx)
                    }
                    val shizSt = shizStState.value
                    val bannerBg = if (shizSt.state == ShizukuState.READY) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val bannerFg = if (shizSt.state == ShizukuState.READY) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    val bannerMsg = if (shizSt.state == ShizukuState.READY) {
                        stringResource(R.string.banner_proot_shizuku, shizSt.uid.toString())
                    } else {
                        stringResource(R.string.banner_proot)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(bannerBg)
                            .clickable { model.tab.value = Tab.CHROOTS }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(bannerMsg, color = bannerFg, style = MaterialTheme.typography.bodySmall)
                    }
                }
                when (tab) {
                    Tab.QUICK -> QuickScreen(model)
                    Tab.CHROOTS -> ChrootsScreen(model)
                    Tab.TOOLS -> ToolsScreen(model)
                    Tab.RECON -> ReconScreen(model)
                    Tab.PACKAGES -> PackagesScreen(model)
                    Tab.TERMINAL -> TerminalScreen(model)
                }
            }
        }
    }
    model.shared.value?.let { ShareDialog(model, it) }
    model.pendingScopeRun.value?.let { p ->
        val eng = model.red.active()
        val detail = p.vars.joinToString(", ") { "$it=${model.vars[it].orEmpty()}" }
        AlertDialog(
            onDismissRequest = { model.cancelScopeRun() },
            title = { Text(stringResource(R.string.red_scope_run_title)) },
            text = { Text(stringResource(R.string.red_scope_run_body, detail, eng?.name ?: "")) },
            confirmButton = { TextButton(onClick = { model.confirmScopeRun() }) { Text(stringResource(R.string.red_oos_run)) } },
            dismissButton = { TextButton(onClick = { model.cancelScopeRun() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    model.pendingShell.value?.let { c ->
        AlertDialog(
            onDismissRequest = { model.pendingShell.value = null },
            title = { Text("Open ${c.label} shell?") },
            text = { Text("A shortcut or external intent asked to open a ${c.label} shell. Confirm to launch it.") },
            confirmButton = {
                TextButton(onClick = { model.pendingShell.value = null; model.shell(c) }) {
                    Text(stringResource(R.string.shell))
                }
            },
            dismissButton = {
                TextButton(onClick = { model.pendingShell.value = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    model.guiSetup.value?.let { GuiSetupDialog(model, it) }
    model.guiLogOutput.value?.let { (c, text) -> GuiLogDialog(model, c, text) }
    model.guiMissing.value?.let { (c, exe) -> GuiMissingDialog(model, c, exe) }
    model.message.value?.let { msg ->
        AlertDialog(
            onDismissRequest = { model.message.value = null },
            confirmButton = { TextButton(onClick = { model.message.value = null }) { Text(stringResource(R.string.ok)) } },
            text = { Text(msg) },
        )
    }
}
