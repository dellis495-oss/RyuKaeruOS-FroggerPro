// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Standalone pure-Compose Android Home Launcher hosting the KaeruLauncher modules
// (All-Apps Drawer, Kaeru Security/Suite/Burn Panel, T-UI Embedded Terminal & Settings)
// on any ARM64 Android 12+ device with zero Launcher3 private API dependencies.
package org.froggerpro.launcher.standalone

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.launcher.api.HomeLayoutStore
import org.froggerpro.launcher.api.IconProvider
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SystemAppCatalog
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.HomePanel
import org.froggerpro.launcher.home.HomeGestureController
import org.froggerpro.launcher.home.PanelHostImpl
import org.froggerpro.launcher.panel.KaeruPanelRegistration
import org.froggerpro.launcher.settings.KaeruSettingsActivity
import org.froggerpro.launcher.terminal.TerminalRegistration
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StandaloneLauncherActivity : ComponentActivity() {
    private lateinit var panelHost: PanelHostImpl
    private lateinit var gestureController: HomeGestureController
    private lateinit var pinStore: StandaloneLayoutStore
    private var trackingGesture = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        val catalog = SystemAppCatalog(applicationContext)
        pinStore = StandaloneLayoutStore(applicationContext)
        val iconProvider = StandaloneIconProvider(applicationContext)
        panelHost = PanelHostImpl(
            activity = this,
            homeView = { window.decorView.findViewById(android.R.id.content) },
        )

        KaeruLauncherHost.apps = catalog
        KaeruLauncherHost.layout = pinStore
        KaeruLauncherHost.icons = iconProvider
        KaeruLauncherHost.panels = panelHost

        KaeruPanelRegistration.register()
        TerminalRegistration.register(panelHost)

        val bottomInsetPx = (56 * resources.displayMetrics.density)
        gestureController = HomeGestureController(
            context = this,
            panels = panelHost,
            isHomeIdle = { panelHost.current == HomePanel.NONE },
            inBottomGestureArea = { rawY -> rawY >= resources.displayMetrics.heightPixels - bottomInsetPx },
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (panelHost.current != HomePanel.NONE) {
                    panelHost.close()
                }
            }
        })

        setContent {
            KaeruTheme {
                StandaloneHomeScreen(
                    catalog = catalog,
                    pinStore = pinStore,
                    onOpenPanel = { panelHost.open(it) },
                    onOpenSettings = {
                        runCatching { startActivity(Intent(this, KaeruSettingsActivity::class.java)) }
                    },
                )
            }
        }
    }

    /** Pressing Home while the launcher is showing must lead home, not leave a panel open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) panelHost.close()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (panelHost.current == HomePanel.NONE) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                trackingGesture = false
            }
            if (!trackingGesture && gestureController.onIntercept(ev)) {
                trackingGesture = true
                return true
            }
            if (trackingGesture) {
                gestureController.onTouch(ev)
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    trackingGesture = false
                }
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        panelHost.destroy()
        super.onDestroy()
    }
}

private val EVERYDAY = listOf(
    "phone.standalone/org.froggerpro.phone.MainActivity", "messages.standalone/org.froggerpro.messages.MainActivity",
    "contacts.standalone/org.froggerpro.contacts.MainActivity", "camera.standalone/org.froggerpro.camera.MainActivity",
    "gallery.standalone/org.froggerpro.gallery.MainActivity", "browser.standalone/org.froggerpro.browser.MainActivity",
    "files.standalone/org.froggerpro.files.MainActivity", "clock.standalone/org.froggerpro.clock.MainActivity",
    "echo.standalone/org.froggerpro.echo.MainActivity", "onion.standalone/org.froggerpro.browser.MainActivity",
    "assistant.standalone/org.froggerpro.assistant.MainActivity", "ryuheart.standalone/org.froggerpro.ryuheart.MainActivity",
).joinToString("\n") { "org.froggerpro.$it" }

private class StandaloneLayoutStore(ctx: Context) : HomeLayoutStore {
    private val prefs = ctx.getSharedPreferences("kaeru_standalone_home", Context.MODE_PRIVATE)
    val pinnedKeys = mutableStateListOf<String>().apply {
        // Until the owner pins or unpins something: the everyday apps, as far as they are installed.
        val saved = prefs.getString("pins", null) ?: EVERYDAY
        addAll(saved.split('\n').filter { it.isNotBlank() })
    }

    override fun pinToHome(key: String) {
        if (key.isBlank() || key in pinnedKeys) return
        pinnedKeys.add(key)
        persist()
    }

    fun unpin(key: String) {
        if (pinnedKeys.remove(key)) persist()
    }

    private fun persist() {
        prefs.edit().putString("pins", pinnedKeys.joinToString("\n")).apply()
    }
}

private class StandaloneIconProvider(ctx: Context) : IconProvider {
    private val prefs = ctx.getSharedPreferences("kaeru_standalone_home", Context.MODE_PRIVATE)
    override fun setIconPack(pkg: String?) {
        prefs.edit().putString("icon_pack", pkg ?: "").apply()
    }
    override fun setShape(shape: String) {
        prefs.edit().putString("icon_shape", shape).apply()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StandaloneHomeScreen(
    catalog: SystemAppCatalog,
    pinStore: StandaloneLayoutStore,
    onOpenPanel: (HomePanel) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var nowText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf("") }

    DisposableEffect(catalog) {
        val refresh = { allApps = catalog.apps() }
        refresh()
        catalog.addListener(refresh)
        onDispose { catalog.removeListener(refresh) }
    }

    LaunchedEffect(Unit) {
        val dFmt = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
        while (true) {
            val d = Date()
            nowText = SimpleDateFormat(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", Locale.getDefault()).format(d)
            dateText = dFmt.format(d)
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    val appMap = remember(allApps) { allApps.associateBy { it.key } }
    val hintPrefs = remember { ctx.getSharedPreferences("kaeru_standalone_home", Context.MODE_PRIVATE) }
    var hintClosed by remember { mutableStateOf(hintPrefs.getBoolean("hint_closed", false)) }
    val pinnedApps by remember(pinStore, appMap) {
        derivedStateOf { pinStore.pinnedKeys.mapNotNull { appMap[it] } }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66060A10))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            // Top bar: Clock + Date + Settings
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = nowText.ifBlank { "--:--" },
                        fontSize = 46.sp,
                        fontWeight = FontWeight.Light,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                    )
                    Text(
                        text = "$dateText · KaeruLauncher",
                        fontSize = 15.sp,
                        color = KaeruTokens.Emerald,
                        fontWeight = FontWeight.Medium,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Launcher settings", tint = Color.White.copy(alpha = 0.85f))
                }
            }

            Spacer(Modifier.height(16.dp))

            // Pinned Home Apps or Gesture Hint
            if (pinnedApps.isEmpty() && hintClosed) {
                Spacer(Modifier.weight(1f))
            } else if (pinnedApps.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xAA0C131D),
                    border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.25f)),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Swipe Navigation",
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.SemiBold,
                                color = KaeruTokens.Emerald,
                                fontSize = 14.sp,
                            )
                            IconButton(onClick = {
                                hintClosed = true
                                hintPrefs.edit().putBoolean("hint_closed", true).apply()
                            }) {
                                Icon(Icons.Filled.Close, contentDescription = "Close this help", tint = Color.White.copy(alpha = 0.7f))
                            }
                        }
                        Text(
                            "• Swipe Right → All-Apps Drawer (long-press any app to pin here)\n" +
                                "• Swipe Left → Kaeru Security, Suite, Notes & Burn Panel\n" +
                                "• Swipe Up → Embedded T-UI Terminal",
                            fontSize = 14.sp,
                            color = Color(0xFFD6E2F0),
                            lineHeight = 18.sp,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(pinnedApps, key = { it.key }) { app ->
                        val bmp = remember(app.key) {
                            runCatching { catalog.icon(app.key)?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
                        }
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .combinedClickable(
                                    onClick = { catalog.launch(app.key) },
                                    onLongClick = { pinStore.unpin(app.key) },
                                )
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (bmp != null) {
                                Image(bmp, contentDescription = app.label, modifier = Modifier.size(46.dp))
                            } else {
                                Box(
                                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1A2535)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(app.label.take(1).uppercase(), color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                app.label.removePrefix("Kaeru "),
                                fontSize = 13.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Bottom Dock: Apps / Terminal / Kaeru Panel
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xCC0A1018),
                border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DockPill(Icons.Filled.Apps, "Apps", KaeruTokens.Cyan) { onOpenPanel(HomePanel.DRAWER_LEFT) }
                    DockPill(Icons.Filled.Terminal, "Terminal", KaeruTokens.Emerald) { onOpenPanel(HomePanel.TERMINAL_BOTTOM) }
                    DockPill(Icons.Filled.Shield, "Kaeru", KaeruTokens.Violet) { onOpenPanel(HomePanel.KAERU_RIGHT) }
                }
            }
        }
    }
}

@Composable
private fun DockPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
