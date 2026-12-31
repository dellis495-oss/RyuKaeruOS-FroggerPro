// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.Manifest
import android.content.Intent
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.froggerpro.common.KaeruReadableColors
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.SuiteMenu

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_PAGE = "page" }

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
        Thread({ runCatching { applicationContext.captureBootReport() } }, "KaeruHealth").start()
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
    KaeruTheme(KaeruReadableColors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

private val Tab.label: Int
    get() = when (this) {
        Tab.HOME -> R.string.nav_home
        Tab.LINUX -> R.string.nav_linux
        Tab.TOOLS -> R.string.nav_tools
        Tab.DEVICES -> R.string.nav_devices
        Tab.TERMINAL -> R.string.nav_terminal
    }

private val Tab.icon: ImageVector
    get() = when (this) {
        Tab.HOME -> Icons.Default.Home
        Tab.LINUX -> Icons.Default.Storage
        Tab.TOOLS -> Icons.Default.Build
        Tab.DEVICES -> Icons.Default.PhoneAndroid
        Tab.TERMINAL -> Icons.Default.Terminal
    }

private val Page.label: Int
    get() = when (this) {
        Page.HOME -> R.string.nav_home
        Page.TAKEOVER -> R.string.page_takeover
        Page.ACCESS -> R.string.page_access
        Page.ENVIRONMENTS -> R.string.page_environments
        Page.PACKAGES -> R.string.page_packages
        Page.DESKTOP -> R.string.page_desktop
        Page.BACKUP -> R.string.page_backup
        Page.WORKSPACE -> R.string.page_workspace
        Page.RECON -> R.string.page_recon
        Page.ARSENAL -> R.string.page_arsenal
        Page.INSTALLED -> R.string.page_installed
        Page.PHONE -> R.string.page_phone
        Page.TARGETS -> R.string.page_targets
        Page.USB -> R.string.page_usb
        Page.TERMINAL -> R.string.nav_terminal
    }

/** Title bar and, for tabs with several pages, the page tabs. */
@Composable
private fun Header(model: AppModel, secureScreen: Boolean, onToggleSecure: ((Boolean) -> Unit)?) {
    val page = model.page.value
    val pages = remember(page.tab) { Page.of(page.tab) }
    val mode = model.osModeStatus.value.mode
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SuiteMenu(mode.accentColor)
            Text(
                stringResource(if (page == Page.HOME) R.string.app_name else page.tab.label),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp).semantics { heading() },
            )
            when (model.rootOk.value) {
                true -> Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(mode.accentColor.copy(alpha = 0.14f))
                        .border(1.dp, mode.accentColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                        .clickable { model.go(Page.HOME) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = mode.accentColor, modifier = Modifier.size(13.dp))
                    Text(mode.short.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = mode.accentColor)
                }
                false -> TextButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("No root") }
                null -> Unit
            }
            if (onToggleSecure != null) {
                IconToggleButton(checked = secureScreen, onCheckedChange = onToggleSecure) {
                    Icon(
                        if (secureScreen) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = "Block screenshots",
                        tint = if (secureScreen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        if (pages.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (p in pages) {
                    val selected = p == page
                    val bg by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        label = "subTabBg",
                    )
                    val borderColor by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                        label = "subTabBorder",
                    )
                    val fg by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "subTabFg",
                    )
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(bg)
                            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
                            .clickable { model.go(p) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(p.label),
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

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
    val page = model.page.value
    val imeVisible = WindowInsets.isImeVisible
    val pages = rememberSaveableStateHolder()
    BackHandler(enabled = page != Page.HOME) { model.go(Page.HOME) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { if (page != Page.TERMINAL) Header(model, secureScreen, onToggleSecure) },
        bottomBar = { if (!imeVisible) BottomBar(model) },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .consumeWindowInsets(pad)
                .imePadding()
                .then(if (page == Page.TERMINAL) Modifier.statusBarsPadding() else Modifier)
                .fillMaxSize()
        ) {
            // Keeps each page's scroll position and typed text while another page is open.
            pages.SaveableStateProvider(page.name) {
                when (page) {
                    Page.HOME -> HomeScreen(model)
                    Page.TAKEOVER -> TakeoverScreen(model)
                    Page.ACCESS -> AccessScreen(model)
                    Page.ENVIRONMENTS -> EnvironmentsScreen(model)
                    Page.PACKAGES -> PackagesScreen(model)
                    Page.DESKTOP -> DesktopScreen(model)
                    Page.BACKUP -> PageColumn { UsbBackupCard(model) }
                    Page.WORKSPACE -> WorkspaceScreen(model)
                    Page.RECON -> ReconScreen(model)
                    Page.ARSENAL -> ArsenalScreen(model)
                    Page.INSTALLED -> ToolsScreen(model)
                    Page.PHONE -> ThisPhoneScreen(model)
                    Page.TARGETS -> TargetsScreen(model)
                    Page.USB -> UsbScreen(model)
                    Page.TERMINAL -> TerminalScreen(model)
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

@Composable
private fun BottomBar(model: AppModel) {
    val current = model.page.value.tab
    val sessions = Sessions.sessions.size
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
            for (tab in Tab.values()) NavigationBarItem(
                selected = tab == current,
                onClick = { model.open(tab) },
                icon = {
                    if (tab == Tab.TERMINAL && sessions > 0) BadgedBox(badge = {
                        Badge(
                            Modifier.semantics { contentDescription = "$sessions open sessions" },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) { Text(sessions.toString()) }
                    }) { Icon(tab.icon, null) } else Icon(tab.icon, null)
                },
                label = {
                    // Five labels share the width, so they stop growing before they would be cut off.
                    val density = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f)),
                    ) { Text(stringResource(tab.label), maxLines = 1, softWrap = false) }
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        }
    }
}
