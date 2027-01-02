// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.FuzzyMatcher
import org.froggerpro.launcher.core.TacticalProfile
import org.froggerpro.launcher.core.TacticalProfileRules
import java.io.File
import org.froggerpro.launcher.settings.IconPacks
import org.froggerpro.launcher.settings.Prefs

private val drawerIconCache = LruCache<String, ImageBitmap>(256)
private val ObsidianSheenTop = Color(0xFF191922)
private val ObsidianSheenBottom = Color(0xFF121218)
private val ObsidianCard = Color(0xFF14141A)
private val ObsidianElevated = Color(0xFF1C1C24)
private val ObsidianBorder = Color(0xFF2A2B36)
private val ObsidianBorderSpecular = Color(0xFF3A3D4D)
private val EmeraldGlow = Color(0xFF2CE896)
private val DrawerMuted = Color(0xFFA0A9A6)
private val DrawerCardSheenBrush = Brush.verticalGradient(listOf(ObsidianSheenTop, ObsidianSheenBottom))
private val DrawerFolderSheenBrush = Brush.verticalGradient(listOf(Color(0xFF21222C), ObsidianCard))
private val DrawerBorderBrush = Brush.verticalGradient(listOf(ObsidianBorderSpecular, ObsidianBorder))

private enum class DrawerFilter(val label: String) {
    ALL("All"),
    KAERU("Kaeru Suite"),
    USER("User Apps"),
    SYSTEM("System"),
}

private data class DrawerApp(
    val entry: AppEntry,
    val pkg: String,
    val isKaeru: Boolean,
    val isSystem: Boolean,
)

/**
 * All-apps drawer (swipe right): A–Z / Usage grid with category filters, 2×2 folder previews,
 * A–Z quick-jump index rail, search, and full long-press app action menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KaeruDrawer(close: () -> Unit) {
    val ctx = LocalContext.current
    val catalog = KaeruLauncherHost.apps
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    var settings by remember { mutableStateOf(Prefs.get(ctx)) }
    val profileFile = remember(ctx) { File(ctx.filesDir, "tactical_profile.txt") }
    var profileState by remember { mutableStateOf(TacticalProfileRules.loadSafe(profileFile)) }
    var apps by remember { mutableStateOf<List<DrawerApp>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(DrawerFilter.ALL) }
    var folder by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var menuApp by remember { mutableStateOf<DrawerApp?>(null) }
    var folderPickerApp by remember { mutableStateOf<DrawerApp?>(null) }

    LaunchedEffect(reload) {
        settings = Prefs.get(ctx)
        apps = withContext(Dispatchers.IO) { load(ctx) }
    }
    DisposableEffect(Unit) {
        val l: () -> Unit = { reload++ }
        catalog.addListener(l)
        onDispose { catalog.removeListener(l) }
    }

    val open = folder
    val reveal = remember { Animatable(1f) }
    LaunchedEffect(open) {
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(155))
        } else reveal.snapTo(1f)
    }
    val iconMask = remember(settings.iconShape) {
        when (settings.iconShape) {
            "circle" -> RoundedCornerShape(50)
            "square" -> RoundedCornerShape(0)
            "teardrop" -> RoundedCornerShape(50, 50, 0, 50)
            else -> RoundedCornerShape(27)
        }
    }
    val inFolders = remember(settings.drawerFolders) { settings.drawerFolders.values.flatten().toSet() }
    val visibleApps = remember(apps, profileState) {
        TacticalProfileRules.filterVisible(apps, profileState) { it.pkg }
    }
    val byFilter = remember(visibleApps, filter) {
        when (filter) {
            DrawerFilter.ALL -> visibleApps
            DrawerFilter.KAERU -> visibleApps.filter { it.isKaeru }
            DrawerFilter.USER -> visibleApps.filter { !it.isSystem }
            DrawerFilter.SYSTEM -> visibleApps.filter { it.isSystem }
        }
    }
    val byKey = remember(apps) { apps.associateBy { it.entry.key } }

    val shown = remember(query, open, byFilter, settings.drawerFolders, inFolders, filter) {
        when {
            query.isNotBlank() -> {
                val ranked = FuzzyMatcher.rank(query, byFilter.map { it.entry }, limit = byFilter.size)
                ranked.mapNotNull { byKey[it.key] }
            }
            open != null -> {
                val keys = settings.drawerFolders[open].orEmpty().toSet()
                apps.filter { it.entry.key in keys }
            }
            filter != DrawerFilter.ALL -> byFilter
            else -> byFilter.filter { it.entry.key !in inFolders }
        }
    }

    val folderNames = remember(query, open, filter, settings.drawerFolders) {
        if (query.isBlank() && open == null && filter == DrawerFilter.ALL) {
            settings.drawerFolders.keys.sorted()
        } else {
            emptyList()
        }
    }

    val showIndexRail = settings.drawerSort == "az" && query.isBlank() && open == null && shown.isNotEmpty()
    val indexMap = remember(shown, folderNames.size, showIndexRail) {
        if (!showIndexRail) emptyMap() else buildIndexMap(shown, folderNames.size)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = {
                Text(
                    "Search ${apps.size} apps…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            },
            leadingIcon = {
                Text(
                    "/",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = KaeruTokens.Emerald,
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    TextButton(onClick = { query = "" }) {
                        Text("×", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else null,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = ObsidianSheenTop,
                unfocusedContainerColor = ObsidianCard,
                focusedBorderColor = EmeraldGlow.copy(alpha = 0.78f),
                unfocusedBorderColor = ObsidianBorderSpecular,
                cursorColor = EmeraldGlow,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val chipColors = FilterChipDefaults.filterChipColors(
                containerColor = ObsidianCard,
                labelColor = DrawerMuted,
                selectedContainerColor = KaeruTokens.ActivePill,
                selectedLabelColor = EmeraldGlow,
            )
            for (f in DrawerFilter.entries) {
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f; folder = null },
                    shape = RoundedCornerShape(999.dp),
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = filter == f,
                        borderColor = ObsidianBorder,
                        selectedBorderColor = EmeraldGlow.copy(alpha = 0.58f),
                    ),
                    label = { Text(f.label, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                )
            }
            for (p in TacticalProfile.entries) {
                val sel = profileState.active == p
                FilterChip(
                    selected = sel,
                    onClick = {
                        val next = profileState.copy(active = p)
                        profileState = next
                        scope.launch(Dispatchers.IO) {
                            runCatching { TacticalProfileRules.saveAtomic(profileFile, next) }
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = sel,
                        borderColor = ObsidianBorder,
                        selectedBorderColor = EmeraldGlow.copy(alpha = 0.58f),
                    ),
                    label = { Text(p.label, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                )
            }
            val nextSort = if (settings.drawerSort == "az") "usage" else "az"
            val sortLabel = if (settings.drawerSort == "az") "Sort: A–Z" else "Sort: Usage"
            FilterChip(
                selected = settings.drawerSort == "usage",
                onClick = {
                    Prefs.update(ctx) { it.copy(drawerSort = nextSort) }
                    reload++
                },
                shape = RoundedCornerShape(999.dp),
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = settings.drawerSort == "usage",
                    borderColor = ObsidianBorder,
                    selectedBorderColor = EmeraldGlow.copy(alpha = 0.58f),
                ),
                label = { Text(sortLabel, fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
            )
        }

        if (query.isNotBlank() && shown.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DrawerCardSheenBrush)
                    .border(1.dp, DrawerBorderBrush, RoundedCornerShape(14.dp))
                    .padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.kaeru_drawer_empty_search),
                    color = DrawerMuted,
                    fontSize = 15.sp,
                )
            }
        } else if (shown.isEmpty() && folderNames.isEmpty() && open == null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DrawerCardSheenBrush)
                    .border(1.dp, DrawerBorderBrush, RoundedCornerShape(14.dp))
                    .padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "No apps in ${filter.label}",
                    color = DrawerMuted,
                    fontSize = 15.sp,
                )
            }
        }

        Row(Modifier.fillMaxSize().padding(top = 8.dp)) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                    alpha = 0.65f + 0.35f * reveal.value
                    translationY = (1f - reveal.value) * 8.dp.toPx()
                },
                contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (open != null) {
                    item(key = "folder:back") {
                        FolderBackCell(open, onClick = { folder = null })
                    }
                }
                items(folderNames, key = { "folder:$it" }) { name ->
                    val keys = settings.drawerFolders[name].orEmpty()
                    FolderCell(name = name, appKeys = keys, iconPack = settings.iconPack, onClick = { folder = name })
                }
                items(shown, key = { it.entry.key }) { app ->
                    AppCell(
                        app = app.entry,
                        mask = iconMask,
                        iconPack = settings.iconPack,
                        onClick = {
                            if (catalog.launch(app.entry.key)) {
                                Prefs.recordLaunch(ctx, app.entry.key)
                                close()
                            }
                        },
                        onLongClick = { menuApp = app },
                    )
                }
            }
            if (showIndexRail && indexMap.isNotEmpty()) {
                AzIndexRail(
                    letters = indexMap.keys.toList(),
                    onJump = { letter ->
                        indexMap[letter]?.let { idx ->
                            scope.launch { gridState.scrollToItem(idx) }
                        }
                    },
                )
            }
        }
    }

    val activeMenuApp = menuApp
    if (activeMenuApp != null) {
        AppActionMenuDialog(
            app = activeMenuApp,
            onDismiss = { menuApp = null },
            onPin = {
                KaeruLauncherHost.layout.pinToHome(activeMenuApp.entry.key)
                menuApp = null
                close()
            },
            onAppInfo = {
                openAppInfo(ctx, activeMenuApp.pkg)
                menuApp = null
                close()
            },
            onAddToFolder = {
                menuApp = null
                folderPickerApp = activeMenuApp
            },
            onHide = {
                Prefs.update(ctx) { it.copy(hiddenApps = it.hiddenApps + activeMenuApp.entry.key) }
                menuApp = null
                reload++
                Toast.makeText(ctx, "Hidden ${activeMenuApp.entry.label}", Toast.LENGTH_SHORT).show()
            },
            onCopyPackage = {
                copyText(ctx, "Package", activeMenuApp.pkg)
                menuApp = null
                Toast.makeText(ctx, "Copied ${activeMenuApp.pkg}", Toast.LENGTH_SHORT).show()
            },
            onUninstall = {
                requestUninstall(ctx, activeMenuApp.pkg)
                menuApp = null
                close()
            },
        )
    }

    val activeFolderApp = folderPickerApp
    if (activeFolderApp != null) {
        AddToFolderDialog(
            app = activeFolderApp,
            folders = settings.drawerFolders,
            onDismiss = { folderPickerApp = null },
            onPick = { targetFolder ->
                Prefs.update(ctx) { cur ->
                    val existing = cur.drawerFolders[targetFolder].orEmpty()
                    val updated = if (activeFolderApp.entry.key in existing) existing else existing + activeFolderApp.entry.key
                    cur.copy(drawerFolders = cur.drawerFolders + (targetFolder to updated))
                }
                folderPickerApp = null
                reload++
                Toast.makeText(ctx, "Added to $targetFolder", Toast.LENGTH_SHORT).show()
            },
        )
    }
}

private fun buildIndexMap(apps: List<DrawerApp>, offset: Int): Map<Char, Int> {
    val map = LinkedHashMap<Char, Int>()
    for ((i, app) in apps.withIndex()) {
        val first = app.entry.label.trim().firstOrNull()?.uppercaseChar() ?: '#'
        val bucket = if (first in 'A'..'Z') first else '#'
        if (bucket !in map) map[bucket] = offset + i
    }
    return map
}

private fun load(ctx: Context): List<DrawerApp> {
    val s = Prefs.get(ctx)
    val pm = ctx.packageManager
    val az = KaeruLauncherHost.apps.apps()
        .filter { it.key !in s.hiddenApps }
        .sortedWith(compareBy({ it.label.lowercase() }, { it.key }))
        .map { entry ->
            val pkg = ComponentName.unflattenFromString(entry.key)?.packageName
                ?: entry.key.substringBefore('/')
            val isKaeru = pkg.startsWith("org.froggerpro.")
            val isSystem = runCatching {
                val flags = pm.getApplicationInfo(pkg, 0).flags
                (flags and ApplicationInfo.FLAG_SYSTEM) != 0
            }.getOrDefault(false)
            DrawerApp(entry = entry, pkg = pkg, isKaeru = isKaeru, isSystem = isSystem)
        }
    if (s.drawerSort != "usage") return az
    val counts = Prefs.launchCounts(ctx)
    return az.sortedByDescending { counts[it.entry.key] ?: 0 } // stable: ties stay A–Z
}

@Composable
private fun AzIndexRail(letters: List<Char>, onJump: (Char) -> Unit) {
    var heightPx by remember { mutableIntStateOf(1) }
    Column(
        modifier = Modifier
            .width(22.dp)
            .fillMaxHeight()
            .padding(start = 2.dp)
            .onSizeChanged { heightPx = it.height.coerceAtLeast(1) }
            .pointerInput(letters) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    val fraction = (change.position.y / heightPx.toFloat()).coerceIn(0f, 0.999f)
                    val idx = (fraction * letters.size).toInt().coerceIn(0, letters.lastIndex)
                    onJump(letters[idx])
                }
            },
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (ch in letters) {
            Text(
                ch.toString(),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { onJump(ch) }.padding(vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun FolderBackCell(name: String, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(52.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("←", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(6.dp))
        Text(name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun FolderCell(name: String, appKeys: List<String>, iconPack: String?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val previewPx = with(LocalDensity.current) { 20.dp.roundToPx() }
    val previewKeys = remember(appKeys) { appKeys.take(4) }
    val previewIcons by produceState<List<ImageBitmap?>>(emptyList(), previewKeys, iconPack, previewPx) {
        value = withContext(Dispatchers.IO) {
            previewKeys.map { key -> loadCachedIcon(ctx, key, iconPack, previewPx) }
        }
    }
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .size(52.dp)
                    .background(DrawerFolderSheenBrush, RoundedCornerShape(14.dp))
                    .border(1.dp, DrawerBorderBrush, RoundedCornerShape(14.dp))
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    MiniFolderSlot(previewIcons.getOrNull(0), Modifier.weight(1f).fillMaxHeight())
                    MiniFolderSlot(previewIcons.getOrNull(1), Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    MiniFolderSlot(previewIcons.getOrNull(2), Modifier.weight(1f).fillMaxHeight())
                    MiniFolderSlot(previewIcons.getOrNull(3), Modifier.weight(1f).fillMaxHeight())
                }
            }
            if (appKeys.isNotEmpty()) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        "${appKeys.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun MiniFolderSlot(bmp: ImageBitmap?, modifier: Modifier) {
    if (bmp != null) {
        Image(bmp, contentDescription = null, modifier = modifier.clip(RoundedCornerShape(4.dp)))
    } else {
        Box(modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)))
    }
}

private fun loadCachedIcon(ctx: Context, key: String, iconPack: String?, sizePx: Int): ImageBitmap? {
    val cacheKey = "$key|${iconPack.orEmpty()}|$sizePx"
    drawerIconCache.get(cacheKey)?.let { return it }
    val d = ComponentName.unflattenFromString(key)
        ?.let { IconPacks.iconFor(ctx, it, ctx.resources.displayMetrics.densityDpi) }
        ?: KaeruLauncherHost.apps.icon(key)
    val bmp = d?.toBitmap(sizePx, sizePx)?.asImageBitmap() ?: return null
    drawerIconCache.put(cacheKey, bmp)
    return bmp
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(app: AppEntry, mask: androidx.compose.ui.graphics.Shape, iconPack: String?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val ctx = LocalContext.current
    val sizePx = with(LocalDensity.current) { 52.dp.roundToPx() }
    val cacheKey = "${app.key}|${iconPack.orEmpty()}|$sizePx"
    val initial = remember(cacheKey) { drawerIconCache.get(cacheKey) }
    val icon by produceState(initial, cacheKey) {
        value = initial
        if (initial == null) {
            value = withContext(Dispatchers.IO) { loadCachedIcon(ctx, app.key, iconPack, sizePx) }
        }
    }
    Column(
        Modifier
            .clip(mask)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bmp = icon
        if (bmp != null) {
            Image(bmp, contentDescription = null, modifier = Modifier.size(52.dp).clip(mask))
        } else {
            Box(
                Modifier
                    .size(52.dp)
                    .background(DrawerCardSheenBrush, mask)
                    .border(1.dp, DrawerBorderBrush, mask),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            app.label,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
        )
    }
}

@Composable
private fun AppActionMenuDialog(
    app: DrawerApp,
    onDismiss: () -> Unit,
    onPin: () -> Unit,
    onAppInfo: () -> Unit,
    onAddToFolder: () -> Unit,
    onHide: () -> Unit,
    onCopyPackage: () -> Unit,
    onUninstall: () -> Unit,
) {
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = {
            Column {
                Text(app.entry.label, fontWeight = FontWeight.SemiBold)
                Text(
                    app.pkg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionMenuItem("Pin to Home", onPin)
                ActionMenuItem("App Info", onAppInfo)
                ActionMenuItem("Add to Folder", onAddToFolder)
                ActionMenuItem("Hide App", onHide)
                ActionMenuItem("Copy Package Name", onCopyPackage)
                if (!app.isSystem) {
                    ActionMenuItem("Uninstall", onUninstall, destructive = true)
                }
            }
        },
    )
}

@Composable
private fun ActionMenuItem(label: String, onClick: () -> Unit, destructive: Boolean = false) {
    val shape = RoundedCornerShape(12.dp)
    val accent = if (destructive) KaeruTokens.Crimson else ObsidianBorder
    val bg = if (destructive) Color(0xFF281214) else ObsidianElevated
    Text(
        label,
        color = if (destructive) Color(0xFFFF8E8A) else MaterialTheme.colorScheme.onSurface,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, accent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

@Composable
private fun AddToFolderDialog(
    app: DrawerApp,
    folders: Map<String, List<String>>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Add ${app.entry.label} to folder", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (name in folders.keys.sorted()) {
                    TextButton(onClick = { onPick(name) }, modifier = Modifier.fillMaxWidth()) {
                        Text("$name (${folders[name]?.size ?: 0})", modifier = Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(32) },
                    singleLine = true,
                    label = { Text("New folder name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = { onPick(newName.trim()) },
                ) { Text("Create & Add") }
            }
        },
    )
}

private fun openAppInfo(ctx: Context, pkg: String) {
    runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun requestUninstall(ctx: Context, pkg: String) {
    runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun copyText(ctx: Context, label: String, text: String) {
    org.froggerpro.common.copyText(ctx, label, text)
}
