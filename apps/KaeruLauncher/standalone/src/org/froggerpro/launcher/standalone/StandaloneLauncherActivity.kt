// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Standalone pure-Compose Android Home Launcher hosting the KaeruLauncher modules
// (All-Apps Drawer, Kaeru Security/Suite/Burn Panel, T-UI Embedded Terminal & Settings)
// with visual and settings parity with the ROM Launcher3 home screen.
package org.froggerpro.launcher.standalone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.text.format.DateFormat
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import org.froggerpro.common.KaeruAlertDialog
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
import org.froggerpro.launcher.settings.IconPacks
import org.froggerpro.launcher.settings.KaeruSettingsActivity
import org.froggerpro.launcher.settings.Prefs
import org.froggerpro.launcher.terminal.TerminalRegistration

class StandaloneLauncherActivity : ComponentActivity() {
    private lateinit var panelHost: PanelHostImpl
    private lateinit var gestureController: HomeGestureController
    private lateinit var pinStore: StandaloneLayoutStore
    private var resumeTick by mutableIntStateOf(0)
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
                    resumeTick = resumeTick,
                    onOpenPanel = { panelHost.open(it) },
                    onOpenSettings = {
                        runCatching { startActivity(Intent(this, KaeruSettingsActivity::class.java)) }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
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
    "contacts.standalone/org.froggerpro.contacts.MainActivity",
    "gallery.standalone/org.froggerpro.gallery.MainActivity",
    "veil.standalone/org.froggerpro.veil.MainActivity",
    "onion.standalone/org.froggerpro.browser.MainActivity",
    "ryuheart.standalone/org.froggerpro.ryuheart.MainActivity",
    "files.standalone/org.froggerpro.files.MainActivity",
    "privacyaudit.standalone/org.froggerpro.privacyaudit.MainActivity",
    "assistant.standalone/org.froggerpro.assistant.MainActivity",
).joinToString("\n") { "org.froggerpro.$it" }

private val DOCK_CANDIDATES = listOf(
    listOf("org.froggerpro.phone.standalone", "org.froggerpro.phone"),
    listOf("org.froggerpro.messages.standalone", "org.froggerpro.messages"),
    listOf("org.froggerpro.browser.standalone", "org.froggerpro.browser"),
    listOf("org.froggerpro.camera.standalone", "org.froggerpro.camera"),
    listOf("org.froggerpro.files.standalone", "org.froggerpro.files"),
    listOf("org.froggerpro.ryuheart.standalone", "org.froggerpro.ryuheart"),
)

private val TopBottomVignette = Brush.verticalGradient(
    0f to Color(0x8A06070B),
    0.26f to Color(0x1806070B),
    0.58f to Color.Transparent,
    0.84f to Color(0x3806070B),
    1f to Color(0x9E06070B),
)

private val DockGlassBrush = Brush.verticalGradient(
    listOf(Color(0xD9191922), Color(0xE60D0D13)),
)

private val QuickBarHairline = Brush.horizontalGradient(
    0f to Color.Transparent,
    0.3f to KaeruTokens.Emerald.copy(alpha = 0.35f),
    0.7f to KaeruTokens.SpecularHighlight,
    1f to Color.Transparent,
)

private class StandaloneLayoutStore(ctx: Context) : HomeLayoutStore {
    private val prefs = ctx.getSharedPreferences("kaeru_standalone_home", Context.MODE_PRIVATE)
    val pinnedKeys = mutableStateListOf<String>().apply {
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

private fun iconShapeFor(shape: String): Shape = when (shape) {
    "circle" -> CircleShape
    "square" -> RoundedCornerShape(6.dp)
    "teardrop" -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 10, bottomStartPercent = 50)
    else -> RoundedCornerShape(27)
}

private fun resolveDockApps(ctx: Context, allApps: List<AppEntry>, maxCount: Int): List<AppEntry> {
    val byPkg = allApps.groupBy { ComponentName.unflattenFromString(it.key)?.packageName ?: it.key.substringBefore('/') }
    val resolved = ArrayList<AppEntry>()
    val usedKeys = HashSet<String>()
    fun pick(entry: AppEntry?) {
        if (entry != null && usedKeys.add(entry.key) && resolved.size < maxCount) resolved.add(entry)
    }
    for (pkgs in DOCK_CANDIDATES) {
        if (resolved.size >= maxCount) break
        val match = pkgs.firstNotNullOfOrNull { byPkg[it]?.firstOrNull() }
        if (match != null) {
            pick(match)
            continue
        }
    }
    // Fill remaining dock slots via standard system category intents if Kaeru counterparts aren't installed.
    if (resolved.size < maxCount) {
        val fallbacks = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            Intent("android.media.action.STILL_IMAGE_CAMERA"),
        )
        val pm = ctx.packageManager
        for (intent in fallbacks) {
            if (resolved.size >= maxCount) break
            val pkg = runCatching { pm.resolveActivity(intent, 0)?.activityInfo?.packageName }.getOrNull() ?: continue
            pick(byPkg[pkg]?.firstOrNull())
        }
    }
    return resolved
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StandaloneHomeScreen(
    catalog: SystemAppCatalog,
    pinStore: StandaloneLayoutStore,
    resumeTick: Int,
    onOpenPanel: (HomePanel) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    var settings by remember(resumeTick) { mutableStateOf(Prefs.get(ctx)) }
    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var nowText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf("") }
    var menuApp by remember { mutableStateOf<AppEntry?>(null) }

    DisposableEffect(catalog) {
        val refresh = {
            settings = Prefs.get(ctx)
            allApps = catalog.apps()
        }
        refresh()
        catalog.addListener(refresh)
        onDispose { catalog.removeListener(refresh) }
    }

    LaunchedEffect(Unit) {
        val dFmt = SimpleDateFormat("EEEE, MMM d", Locale.getDefault())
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
    val dockApps = remember(allApps, settings.dockSize) {
        resolveDockApps(ctx, allApps, settings.dockSize.coerceIn(1, 5))
    }
    val iconShape = remember(settings.iconShape) { iconShapeFor(settings.iconShape) }
    val iconSize = (50f * settings.iconScale.coerceIn(0.75f, 1.3f)).dp
    val cols = settings.gridCols.coerceIn(3, 6)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TopBottomVignette)
            .pointerInput(settings.doubleTap) {
                detectTapGestures(
                    onDoubleTap = {
                        when (settings.doubleTap) {
                            "drawer" -> onOpenPanel(HomePanel.DRAWER_LEFT)
                            "panel" -> onOpenPanel(HomePanel.KAERU_RIGHT)
                            "terminal" -> onOpenPanel(HomePanel.TERMINAL_BOTTOM)
                        }
                    },
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Subtle frosted settings trigger pinned to top-right
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 16.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0x9914141A))
                .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, CircleShape)
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Settings,
                contentDescription = "Launcher settings",
                tint = KaeruTokens.TextPrimary.copy(alpha = 0.88f),
                modifier = Modifier.size(20.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Centered wallpaper-first Clock Hero (mirrors ROM widget position)
            if (settings.showClock) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { openClockApp(ctx) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = nowText.ifBlank { "--:--" },
                        fontSize = 62.sp,
                        lineHeight = 64.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = dateText.uppercase(Locale.getDefault()),
                        fontSize = 12.sp,
                        letterSpacing = 1.4.sp,
                        color = KaeruTokens.EmeraldGlow.copy(alpha = 0.92f),
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else {
                Spacer(Modifier.height(48.dp))
            }

            // Open center wallpaper space (kept clear for panel swipe gestures, matching ROM 4x5 layout)
            Spacer(Modifier.weight(1f))

            if (pinnedApps.isEmpty() && !hintClosed) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xCC121218),
                    border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.30f)),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "GESTURE NAVIGATION",
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.Bold,
                                color = KaeruTokens.EmeraldGlow,
                                fontSize = 12.sp,
                                letterSpacing = 1.0.sp,
                            )
                            IconButton(
                                modifier = Modifier.size(28.dp),
                                onClick = {
                                    hintClosed = true
                                    hintPrefs.edit().putBoolean("hint_closed", true).apply()
                                },
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Close this help", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(
                            "Swipe right for all apps (long-press to pin)\nSwipe left for Kaeru security & suite panel\nSwipe up for embedded T-UI terminal",
                            fontSize = 13.sp,
                            color = KaeruTokens.TextPrimary.copy(alpha = 0.88f),
                            lineHeight = 19.sp,
                        )
                    }
                }
            } else if (pinnedApps.isNotEmpty()) {
                val maxRows = settings.gridRows.coerceIn(2, 6).coerceAtMost(3)
                val displayed = pinnedApps.take(cols * maxRows)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(displayed, key = { it.key }) { app ->
                        LauncherIconTile(
                            app = app,
                            catalog = catalog,
                            iconPack = settings.iconPack,
                            iconSize = iconSize,
                            shape = iconShape,
                            showLabel = settings.showLabels,
                            onClick = {
                                if (catalog.launch(app.key)) Prefs.recordLaunch(ctx, app.key)
                            },
                            onLongClick = { menuApp = app },
                        )
                    }
                }
            }

            // Frosted obsidian quick-access pill bar (Apps / Terminal / Kaeru)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickPanelPill(Icons.Filled.Apps, "Apps", Modifier.weight(1f)) { onOpenPanel(HomePanel.DRAWER_LEFT) }
                QuickPanelPill(Icons.Filled.Terminal, "Terminal", Modifier.weight(1f), primary = true) { onOpenPanel(HomePanel.TERMINAL_BOTTOM) }
                QuickPanelPill(Icons.Filled.Shield, "Kaeru", Modifier.weight(1f)) { onOpenPanel(HomePanel.KAERU_RIGHT) }
            }

            // Bottom Hotseat Dock mirroring ROM Launcher3 dock
            if (dockApps.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(DockGlassBrush)
                        .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, RoundedCornerShape(22.dp)),
                ) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(QuickBarHairline))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (app in dockApps) {
                            LauncherIconTile(
                                app = app,
                                catalog = catalog,
                                iconPack = settings.iconPack,
                                iconSize = (48f * settings.iconScale.coerceIn(0.8f, 1.2f)).dp,
                                shape = iconShape,
                                showLabel = false,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (catalog.launch(app.key)) Prefs.recordLaunch(ctx, app.key)
                                },
                                onLongClick = { openAppInfo(ctx, app.key) },
                            )
                        }
                    }
                }
            }
        }
    }

    val activeMenu = menuApp
    if (activeMenu != null) {
        KaeruAlertDialog(
            onDismissRequest = { menuApp = null },
            confirmButton = { TextButton(onClick = { menuApp = null }) { Text("Close") } },
            title = {
                Column {
                    Text(activeMenu.label, fontWeight = FontWeight.Bold)
                    Text(
                        ComponentName.unflattenFromString(activeMenu.key)?.packageName ?: activeMenu.key,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuActionRow(Icons.Filled.PushPin, "Unpin from Home") {
                        pinStore.unpin(activeMenu.key)
                        menuApp = null
                    }
                    MenuActionRow(Icons.Filled.Info, "App Info") {
                        openAppInfo(ctx, activeMenu.key)
                        menuApp = null
                    }
                    MenuActionRow(Icons.Filled.Settings, "Launcher Settings") {
                        menuApp = null
                        onOpenSettings()
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LauncherIconTile(
    app: AppEntry,
    catalog: SystemAppCatalog,
    iconPack: String?,
    iconSize: Dp,
    shape: Shape,
    showLabel: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val sizePx = with(LocalDensity.current) { iconSize.roundToPx().coerceAtLeast(48) }
    val bmp: ImageBitmap? = remember(app.key, iconPack, sizePx) {
        val drawable = ComponentName.unflattenFromString(app.key)
            ?.let { IconPacks.iconFor(ctx, it, ctx.resources.displayMetrics.densityDpi) }
            ?: catalog.icon(app.key)
        runCatching { drawable?.toBitmap(sizePx, sizePx)?.asImageBitmap() }.getOrNull()
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (bmp != null) {
            Image(
                bmp,
                contentDescription = app.label,
                modifier = Modifier.size(iconSize).clip(shape),
            )
        } else {
            Box(
                Modifier
                    .size(iconSize)
                    .clip(shape)
                    .background(KaeruTokens.CardSheenBrush)
                    .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, shape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    app.label.take(1).uppercase(),
                    color = KaeruTokens.EmeraldGlow,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(5.dp))
            Text(
                app.label.removePrefix("Kaeru "),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QuickPanelPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg = if (primary) Color(0xD90F3524) else Color(0xC214141A)
    val border = if (primary) KaeruTokens.Emerald.copy(alpha = 0.65f) else KaeruTokens.BorderSubtle
    val tint = if (primary) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary.copy(alpha = 0.88f)
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MenuActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.SurfaceElevated, shape)
            .border(1.dp, KaeruTokens.BorderSubtle, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    }
}

private fun openClockApp(ctx: Context) {
    val pm = ctx.packageManager
    val candidates = listOf("org.froggerpro.clock.standalone", "org.froggerpro.clock")
    for (pkg in candidates) {
        val i = pm.getLaunchIntentForPackage(pkg) ?: continue
        if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
    runCatching { ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun openAppInfo(ctx: Context, key: String) {
    val pkg = ComponentName.unflattenFromString(key)?.packageName ?: key.substringBefore('/')
    runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
