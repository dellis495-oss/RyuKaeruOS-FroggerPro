// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Dedicated Offline QR & Barcode Scanner / Generator UI (zero INTERNET permission).
package org.froggerpro.qr

import org.froggerpro.common.HeroPanel
import org.froggerpro.common.HeroArt
import androidx.compose.runtime.rememberUpdatedState
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.qr.core.QrBatch
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.StatusPill
import org.froggerpro.common.SuiteSendChip
import org.froggerpro.common.TabRequest
import org.froggerpro.common.copyText
import org.froggerpro.qr.core.ParsedQrPayload
import org.froggerpro.qr.core.FrameAddStatus
import org.froggerpro.qr.core.QrHistoryCodec
import org.froggerpro.qr.core.QrHistoryEntry
import org.froggerpro.qr.core.QrPayloadKind
import org.froggerpro.qr.core.QrPayloadParser
import org.froggerpro.qr.core.QrRiskLevel
import org.froggerpro.qr.core.QrStreamCodec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private enum class QrTab { SCAN, GENERATE, HISTORY }
private enum class GenKind(val label: String) {
    TEXT_URL("Text / URL"),
    STREAM("Air-Gap KQR1"),
    WIFI("Wi-Fi"),
    CONTACT("Contact"),
    EMAIL("Email"),
    SMS("SMS"),
    GEO("Location"),
}

class MainActivity : ComponentActivity() {
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private val incomingImage: MutableState<Pair<Long, Uri>?> = mutableStateOf(null)
    private val incomingText: MutableState<Pair<Long, String>?> = mutableStateOf(null)
    private var seq = 0L
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        consumeIntent(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(QrTab.SCAN.name, "Scan a code"),
                KaeruShortcuts.Entry(QrTab.GENERATE.name, "Make a code"),
                KaeruShortcuts.Entry(QrTab.HISTORY.name, "Scan history"),
            ),
        )
        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KaeruQrApp(
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                        incomingImage = incomingImage,
                        incomingText = incomingText,
                        tabRequest = tabRequest,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(i: Intent?) {
        tabRequest.read(i)
        if (i?.action != Intent.ACTION_SEND) return
        val type = i.type.orEmpty()
        if (type.startsWith("image/")) {
            val u = runCatching {
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }.getOrNull()
            if (u != null) incomingImage.value = ++seq to u
        } else if (type.startsWith("text/")) {
            val t = runCatching { i.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()?.trim()?.take(2048)
            if (!t.isNullOrEmpty()) incomingText.value = ++seq to t
        }
    }

    private fun applyFlagSecure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

private fun hapticTick(ctx: Context) {
    runCatching {
        val vib = if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        }
        vib?.vibrate(VibrationEffect.createOneShot(32L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaeruQrApp(
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
    incomingImage: MutableState<Pair<Long, Uri>?>,
    incomingText: MutableState<Pair<Long, String>?>,
    tabRequest: TabRequest,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("kaeru_qr", Context.MODE_PRIVATE) }

    var tab by rememberSaveable { mutableStateOf(QrTab.SCAN) }
    tabRequest.Handle { name -> QrTab.entries.firstOrNull { it.name == name }?.let { tab = it } }
    var ephemeralMode by remember { mutableStateOf(prefs.getBoolean("ephemeral", false)) }
    var history by remember { mutableStateOf(QrHistoryCodec.decode(prefs.getString("history", null))) }
    var activeDecoded by remember { mutableStateOf<Pair<ParsedQrPayload, DecodedBarcode>?>(null) }
    var genPrefill by remember { mutableStateOf("") }
    // Back closes a decoded result, then returns to Scan, before it leaves the app.
    BackHandler(enabled = tab != QrTab.SCAN || activeDecoded != null) {
        if (tab == QrTab.SCAN) activeDecoded = null else tab = QrTab.SCAN
    }

    // Many codes in a row. Held in memory only; null means normal single scans.
    var batch by remember { mutableStateOf<QrBatch?>(null) }
    fun recordInBatch(decoded: DecodedBarcode) {
        val now = batch ?: return
        val next = now.add(decoded.text, decoded.formatLabel, QrPayloadParser.parse(decoded.text, decoded.formatLabel).kind.label, System.currentTimeMillis())
        batch = next
        if (next.lastWasNew) hapticTick(ctx)
    }

    fun saveHistory(next: List<QrHistoryEntry>) {
        history = next
        prefs.edit().putString("history", QrHistoryCodec.encode(next)).apply()
    }

    // Air-gap KQR1 receiver state (in-memory only, never written to persistent history).
    var streamActive by remember { mutableStateOf(false) }
    val streamAssembler = remember { QrStreamCodec.StreamReassembler() }
    var streamPassphrase by remember { mutableStateOf("") }
    var streamState by remember { mutableStateOf(QrStreamRecvState()) }
    var streamJob by remember { mutableStateOf<Job?>(null) }

    // The sender picks the PBKDF2 rounds (up to 2 million), so this never runs on the main thread.
    fun tryAssembleStream() {
        if (!streamAssembler.isComplete || streamJob?.isActive == true) return
        val chunks = streamAssembler.snapshot()
        val pass = streamPassphrase.ifEmpty { null }
        streamState = streamState.copy(status = "All chunks received. Verifying…", isError = false, complete = true, verifying = true)
        streamJob = scope.launch {
            val res = withContext(Dispatchers.Default) {
                runCatching { chunks.assemble(pass) }.also { chunks.reset() }
            }
            res.onSuccess { verified ->
                streamState = streamState.copy(
                    status = "Verified ${verified.filename} (${verified.data.size} B)",
                    isError = false,
                    verifying = false,
                    verifiedPayload = verified,
                )
                hapticTick(ctx)
            }.onFailure { err ->
                streamState = streamState.copy(
                    status = err.message ?: "Passphrase required or verification failed",
                    isError = true,
                    verifying = false,
                    verifiedPayload = null,
                )
            }
        }
    }

    fun recordInStream(decoded: DecodedBarcode) {
        if (!QrStreamCodec.isQrStreamFrame(decoded.text)) return
        runCatching { streamAssembler.addFrame(decoded.text) }
            .onSuccess { res ->
                // The sender keeps looping: do not verify again, or hide the result, on every repeat.
                if (res.complete && res.status == FrameAddStatus.DUPLICATE) return@onSuccess
                if (res.status == FrameAddStatus.ACCEPTED) hapticTick(ctx)
                val base = QrStreamRecvState(
                    transferId = res.transferId,
                    received = res.received,
                    total = res.total,
                    missing = streamAssembler.missingIndices,
                    status = if (res.complete) "All chunks received. Verifying…" else "Chunk ${res.received}/${res.total} (${res.status.name.lowercase()})",
                    isError = false,
                    complete = res.complete,
                    verifiedPayload = streamState.verifiedPayload,
                )
                streamState = base
                if (res.complete && streamState.verifiedPayload == null) tryAssembleStream()
            }
            .onFailure { err ->
                streamState = streamState.copy(
                    status = err.message ?: "Rejected invalid KQR1 frame",
                    isError = true,
                )
            }
    }

    fun resetStream() {
        streamJob?.cancel()
        streamJob = null
        streamAssembler.reset()
        streamPassphrase = ""
        streamState = QrStreamRecvState()
    }

    fun recordScan(decoded: DecodedBarcode, notify: Boolean = true) {
        val parsed = QrPayloadParser.parse(decoded.text, decoded.formatLabel)
        activeDecoded = parsed to decoded
        if (notify) {
            hapticTick(ctx)
            KaeruSuite.sendGlyphCue(ctx, "frog")
        }
        if (!ephemeralMode && parsed.kind != QrPayloadKind.RECOVERY && parsed.kind != QrPayloadKind.AIRGAP) {
            val entry = QrHistoryEntry(
                id = "${System.currentTimeMillis()}-${decoded.text.hashCode()}",
                timestampMs = System.currentTimeMillis(),
                formatLabel = decoded.formatLabel,
                kindName = parsed.kind.label,
                title = parsed.title,
                raw = decoded.text,
            )
            val dedup = listOf(entry) + history.filterNot { it.raw == decoded.text && it.formatLabel == decoded.formatLabel }
            saveHistory(dedup.take(QrHistoryCodec.MAX_ITEMS))
        }
    }

    LaunchedEffect(incomingImage.value) {
        val ev = incomingImage.value ?: return@LaunchedEffect
        incomingImage.value = null
        tab = QrTab.SCAN
        val res = QrCodec.decodeFromUri(ctx, ev.second)
        res.onSuccess { decoded ->
            if (decoded != null) recordScan(decoded)
            else Toast.makeText(ctx, "No QR or barcode found in image", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(ctx, err.message ?: "Image decode failed", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(incomingText.value) {
        val ev = incomingText.value ?: return@LaunchedEffect
        incomingText.value = null
        genPrefill = ev.second
        tab = QrTab.GENERATE
    }

    Scaffold(
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.heading),
                subtitle = stringResource(R.string.subtitle),
                icon = Icons.Filled.QrCodeScanner,
                accent = KaeruTokens.Emerald,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
            )
        },
        bottomBar = {
            val navColors = NavigationBarItemDefaults.colors(
                selectedIconColor = KaeruTokens.Emerald,
                selectedTextColor = KaeruTokens.Emerald,
                indicatorColor = Color(0xFF0F3524),
                unselectedIconColor = KaeruTokens.SlateMuted,
                unselectedTextColor = KaeruTokens.SlateMuted,
            )
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                NavigationBar(containerColor = Color(0xFF0D0D11), tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = tab == QrTab.SCAN,
                        onClick = { tab = QrTab.SCAN },
                        colors = navColors,
                        icon = { Icon(Icons.Filled.QrCodeScanner, null) },
                        label = { Text(stringResource(R.string.tab_scan)) },
                    )
                    NavigationBarItem(
                        selected = tab == QrTab.GENERATE,
                        onClick = { tab = QrTab.GENERATE },
                        colors = navColors,
                        icon = { Icon(Icons.Filled.QrCode2, null) },
                        label = { Text(stringResource(R.string.tab_generate)) },
                    )
                    NavigationBarItem(
                        selected = tab == QrTab.HISTORY,
                        onClick = { tab = QrTab.HISTORY },
                        colors = navColors,
                        icon = { Icon(Icons.Filled.History, null) },
                        label = { Text("${stringResource(R.string.tab_history)} (${history.size})") },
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
                QrTab.SCAN -> ScanTab(
                    activeDecoded = activeDecoded,
                    onClearDecoded = { activeDecoded = null },
                    onDecoded = { decoded ->
                        when {
                            streamActive -> recordInStream(decoded)
                            batch != null -> recordInBatch(decoded)
                            else -> recordScan(decoded)
                        }
                    },
                    batch = batch,
                    onBatchChange = { batch = it; if (it != null) streamActive = false; activeDecoded = null },
                    streamActive = streamActive,
                    streamState = streamState,
                    streamPassphrase = streamPassphrase,
                    onToggleStream = { on ->
                        streamActive = on
                        if (on) {
                            batch = null
                            activeDecoded = null
                        } else {
                            resetStream()
                        }
                    },
                    onStreamPassphraseChange = { streamPassphrase = it },
                    onStreamAssemble = { tryAssembleStream() },
                    onStreamReset = { resetStream() },
                )
                QrTab.GENERATE -> GenerateTab(initialText = genPrefill)
                QrTab.HISTORY -> HistoryTab(
                    entries = history,
                    ephemeralMode = ephemeralMode,
                    onToggleEphemeral = { on ->
                        ephemeralMode = on
                        prefs.edit().putBoolean("ephemeral", on).apply()
                    },
                    onOpenEntry = { entry ->
                        val decoded = DecodedBarcode(entry.raw, entry.formatLabel, null, null)
                        activeDecoded = QrPayloadParser.parse(entry.raw, entry.formatLabel) to decoded
                        tab = QrTab.SCAN
                    },
                    onDeleteEntry = { id -> saveHistory(history.filterNot { it.id == id }) },
                    onWipeAll = { saveHistory(emptyList()) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanTab(
    activeDecoded: Pair<ParsedQrPayload, DecodedBarcode>?,
    onClearDecoded: () -> Unit,
    onDecoded: (DecodedBarcode) -> Unit,
    batch: QrBatch?,
    onBatchChange: (QrBatch?) -> Unit,
    streamActive: Boolean,
    streamState: QrStreamRecvState,
    streamPassphrase: String,
    onToggleStream: (Boolean) -> Unit,
    onStreamPassphraseChange: (String) -> Unit,
    onStreamAssemble: () -> Unit,
    onStreamReset: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasCameraPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var paused by remember { mutableStateOf(false) }
    var askEndBatch by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var zoom2x by remember { mutableStateOf(false) }
    var formatFilter by remember { mutableStateOf(ScanFormatFilter.ALL) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                QrCodec.decodeFromUri(ctx, uri)
                    .onSuccess { decoded ->
                        if (decoded != null) {
                            if (batch == null) paused = true
                            onDecoded(decoded)
                        } else {
                            Toast.makeText(ctx, "No QR or barcode found in image", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Could not read image", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    LaunchedEffect(torchOn, boundCamera) {
        runCatching { boundCamera?.cameraControl?.enableTorch(torchOn) }
    }
    LaunchedEffect(zoom2x, boundCamera) {
        val cam = boundCamera ?: return@LaunchedEffect
        val maxZ = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 2f
        runCatching { cam.cameraControl?.setZoomRatio(if (zoom2x) minOf(2f, maxZ) else 1f) }
    }

    if (askEndBatch && batch != null) {
        KaeruAlertDialog(
            onDismissRequest = { askEndBatch = false },
            title = { Text("Throw this list away?") },
            text = { Text("${batch.items.size} scanned codes are only in memory. Save the list first if you need it.") },
            confirmButton = { TextButton(onClick = { askEndBatch = false; onBatchChange(null) }) { Text("Throw away", color = KaeruTokens.Crimson) } },
            dismissButton = { TextButton(onClick = { askEndBatch = false }) { Text("Keep") } },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Format filter + controls
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = streamActive,
                onClick = {
                    paused = false
                    onToggleStream(!streamActive)
                },
                label = { Text("Air-Gap KQR1", fontSize = 14.sp) },
            )
            FilterChip(
                selected = batch != null,
                onClick = {
                    when {
                        batch == null -> { paused = false; onBatchChange(QrBatch()) }
                        batch.items.isEmpty() -> onBatchChange(null)
                        else -> askEndBatch = true
                    }
                },
                label = { Text("Many in a row", fontSize = 14.sp) },
            )
            ScanFormatFilter.entries.forEach { f ->
                FilterChip(
                    selected = formatFilter == f,
                    onClick = { formatFilter = f },
                    label = { Text(f.label, fontSize = 13.sp) },
                )
            }
            AssistChip(
                onClick = { imagePicker.launch(arrayOf("image/*")) },
                label = { Text("From Image", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(16.dp)) },
            )
        }

        if (!hasCameraPerm) {
            EmptyStateCard(
                icon = Icons.Filled.QrCodeScanner,
                title = "Camera permission needed",
                subtitle = "Kaeru QR has zero network access. Grant Camera permission to scan live codes, or tap From Image above to scan a screenshot.",
                actionLabel = "Grant Camera",
                onAction = { permLauncher.launch(Manifest.permission.CAMERA) },
            )
        } else {
            val isScanningLive = !paused && activeDecoded == null
            val scanAnim = rememberInfiniteTransition(label = "qrScan")
            val scanFrac by scanAnim.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Reverse),
                label = "scanLineY",
            )
            val reticleShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (activeDecoded == null) 348.dp else 196.dp)
                    .clip(reticleShape)
                    .background(Color.Black)
                    .border(
                        1.dp,
                        if (isScanningLive) KaeruTokens.Emerald.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle,
                        reticleShape,
                    ),
            ) {
                LiveQrCameraPreview(
                    paused = paused || activeDecoded != null,
                    continuous = batch != null || streamActive,
                    filter = if (streamActive) ScanFormatFilter.QR_ONLY else formatFilter,
                    onCameraBound = { boundCamera = it },
                    onBarcodeDetected = { decoded ->
                        if (batch == null && !streamActive) paused = true
                        onDecoded(decoded)
                    },
                )
                // Glowing emerald targeting reticle & subtle scan line accent
                Canvas(Modifier.fillMaxSize()) {
                    val side = minOf(size.width, size.height) * 0.58f
                    val left = (size.width - side) / 2f
                    val top = (size.height - side) / 2f
                    val right = left + side
                    val bottom = top + side
                    val arm = side * 0.17f
                    val color = if (activeDecoded != null) KaeruTokens.Cyan else if (paused) KaeruTokens.Amber else KaeruTokens.Emerald
                    val glowStroke = 10.dp.toPx()
                    val stroke = 3.5.dp.toPx()

                    // Soft corner glow
                    drawLine(color.copy(alpha = 0.24f), Offset(left, top), Offset(left + arm, top), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(left, top), Offset(left, top + arm), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(right, top), Offset(right - arm, top), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(right, top), Offset(right, top + arm), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(left, bottom), Offset(left + arm, bottom), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(left, bottom), Offset(left, bottom - arm), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(right, bottom), Offset(right - arm, bottom), glowStroke, StrokeCap.Round)
                    drawLine(color.copy(alpha = 0.24f), Offset(right, bottom), Offset(right, bottom - arm), glowStroke, StrokeCap.Round)

                    // Crisp inner corner brackets
                    drawLine(color, Offset(left, top), Offset(left + arm, top), stroke, StrokeCap.Round)
                    drawLine(color, Offset(left, top), Offset(left, top + arm), stroke, StrokeCap.Round)
                    drawLine(color, Offset(right, top), Offset(right - arm, top), stroke, StrokeCap.Round)
                    drawLine(color, Offset(right, top), Offset(right, top + arm), stroke, StrokeCap.Round)
                    drawLine(color, Offset(left, bottom), Offset(left + arm, bottom), stroke, StrokeCap.Round)
                    drawLine(color, Offset(left, bottom), Offset(left, bottom - arm), stroke, StrokeCap.Round)
                    drawLine(color, Offset(right, bottom), Offset(right - arm, bottom), stroke, StrokeCap.Round)
                    drawLine(color, Offset(right, bottom), Offset(right, bottom - arm), stroke, StrokeCap.Round)

                    if (isScanningLive) {
                        val lineY = top + side * (0.08f + 0.84f * scanFrac)
                        drawLine(
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, KaeruTokens.Emerald, Color.Transparent),
                                startX = left + 8.dp.toPx(),
                                endX = right - 8.dp.toPx(),
                            ),
                            start = Offset(left + 8.dp.toPx(), lineY),
                            end = Offset(right - 8.dp.toPx(), lineY),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
                // Top corner live status pill
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC08080B))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(
                        when {
                            activeDecoded != null -> "DECODED"
                            paused -> "PAUSED"
                            else -> "SCANNING"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = when {
                            activeDecoded != null -> KaeruTokens.Cyan
                            paused -> KaeruTokens.Amber
                            else -> KaeruTokens.Emerald
                        },
                    )
                }
                // Floating viewfinder action pills
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = Color(0xCC08080B),
                        border = androidx.compose.foundation.BorderStroke(1.dp, KaeruTokens.BorderSubtle),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                            IconButton(onClick = { torchOn = !torchOn }) {
                                Icon(
                                    if (torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                                    "Torch",
                                    tint = if (torchOn) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            TextButton(onClick = { zoom2x = !zoom2x }) {
                                Text(
                                    if (zoom2x) "2.0×" else "1.0×",
                                    fontFamily = FontFamily.Monospace,
                                    color = if (zoom2x) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            IconButton(onClick = {
                                if (activeDecoded != null) {
                                    onClearDecoded()
                                    paused = false
                                } else {
                                    paused = !paused
                                }
                            }) {
                                Icon(
                                    if (paused || activeDecoded != null) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    "Pause or Resume",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (streamActive) {
            QrStreamReceiverCard(
                state = streamState,
                passphrase = streamPassphrase,
                onPassphraseChange = onStreamPassphraseChange,
                onAssembleWithPassphrase = onStreamAssemble,
                onReset = onStreamReset,
                onEnd = { onToggleStream(false) },
            )
        } else if (batch != null) {
            BatchCard(batch, onChange = onBatchChange, onEnd = { if (batch.items.isEmpty()) onBatchChange(null) else askEndBatch = true })
        } else if (activeDecoded != null) {
            DecodedPayloadInspector(
                parsed = activeDecoded.first,
                barcode = activeDecoded.second,
                onScanNext = {
                    onClearDecoded()
                    paused = false
                },
            )
        } else {
            HeroPanel(
                eyebrow = "",
                title = "Nothing opens by itself",
                body = "Every code is read on this phone first. Tracking parts are cut from links, suspicious links are marked, and passwords stay hidden until you show them.",
                art = HeroArt.BLADE,
            )
        }
    }
}

@Composable
private fun LiveQrCameraPreview(
    paused: Boolean,
    continuous: Boolean,
    filter: ScanFormatFilter,
    onCameraBound: (Camera?) -> Unit,
    onBarcodeDetected: (DecodedBarcode) -> Unit,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val pausedRef = remember { AtomicBoolean(paused) }
    pausedRef.set(paused)
    val continuousRef = remember { AtomicBoolean(continuous) }
    continuousRef.set(continuous)
    val onHit by rememberUpdatedState(onBarcodeDetected)

    DisposableEffect(lifecycleOwner, filter) {
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        val reader = QrCodec.newReader(filter)
        val listener = Runnable {
            runCatching {
                provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analyzerExecutor) { proxy ->
                    proxy.use { img ->
                        if (pausedRef.get()) return@use
                        val hits = runCatching { reader.read(img).mapNotNull(QrCodec::toDecoded) }.getOrDefault(emptyList())
                        val main = ContextCompat.getMainExecutor(ctx)
                        if (continuousRef.get()) {
                            for (hit in hits) main.execute { onHit(hit) }
                        } else if (hits.isNotEmpty() && pausedRef.compareAndSet(false, true)) {
                            main.execute { onHit(hits.first()) }
                        }
                    }
                }
                provider?.unbindAll()
                val cam = provider?.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                onCameraBound(cam)
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(ctx))
        onDispose {
            runCatching { provider?.unbindAll() }
            onCameraBound(null)
        }
    }
    DisposableEffect(Unit) {
        onDispose { analyzerExecutor.shutdown() }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

private fun payloadStyle(kind: QrPayloadKind): Pair<ImageVector, Color> = when (kind) {
    QrPayloadKind.WIFI -> Icons.Filled.Wifi to KaeruTokens.Cyan
    QrPayloadKind.URL -> Icons.Filled.Language to KaeruTokens.Emerald
    QrPayloadKind.OTP -> Icons.Filled.Key to KaeruTokens.Amber
    QrPayloadKind.CONTACT -> Icons.Filled.Person to KaeruTokens.Violet
    QrPayloadKind.CRYPTO -> Icons.Filled.CurrencyBitcoin to KaeruTokens.Amber
    QrPayloadKind.RECOVERY -> Icons.Filled.Key to KaeruTokens.Crimson
    QrPayloadKind.AIRGAP -> Icons.Filled.QrCode2 to KaeruTokens.Cyan
    QrPayloadKind.EMAIL -> Icons.Filled.Email to KaeruTokens.Cyan
    QrPayloadKind.PHONE -> Icons.Filled.Phone to KaeruTokens.Emerald
    QrPayloadKind.SMS -> Icons.Filled.Sms to KaeruTokens.Emerald
    QrPayloadKind.GEO -> Icons.Filled.LocationOn to KaeruTokens.Crimson
    QrPayloadKind.EVENT -> Icons.Filled.CalendarMonth to KaeruTokens.Violet
    QrPayloadKind.PRODUCT -> Icons.Filled.ShoppingBag to KaeruTokens.Cyan
    QrPayloadKind.TEXT -> Icons.Filled.TextFields to KaeruTokens.SlateMuted
}

private fun payloadStyleByLabel(label: String): Pair<ImageVector, Color> =
    payloadStyle(QrPayloadKind.entries.firstOrNull { it.label == label } ?: QrPayloadKind.TEXT)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DecodedPayloadInspector(
    parsed: ParsedQrPayload,
    barcode: DecodedBarcode,
    onScanNext: () -> Unit,
) {
    val ctx = LocalContext.current
    var revealSecrets by remember(parsed.raw) { mutableStateOf(false) }
    var showRawHex by remember(parsed.raw) { mutableStateOf(false) }

    val (kindIcon, kindAccent) = payloadStyle(parsed.kind)
    val accent = when (parsed.risk) {
        QrRiskLevel.SAFE -> KaeruTokens.Emerald
        QrRiskLevel.CAUTION -> KaeruTokens.Amber
        QrRiskLevel.HIGH -> KaeruTokens.Crimson
    }

    KaeruCard(accent = accent) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(kindAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(kindIcon, contentDescription = null, tint = kindAccent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(parsed.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(parsed.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = onScanNext) { Text("Next", fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusPill(parsed.kind.label, kindAccent)
            StatusPill(parsed.risk.label, accent)
            StatusPill(barcode.formatLabel, KaeruTokens.SlateMuted)
            barcode.ecLevel?.let { StatusPill("ECC $it", KaeruTokens.Violet) }
        }

        if (parsed.warnings.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Warning, null, tint = accent, modifier = Modifier.size(16.dp))
                        Text("Safety flags", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = accent)
                    }
                    parsed.warnings.forEach { w ->
                        Text("• $w", fontSize = 13.sp)
                    }
                }
            }
        }

        if (parsed.fields.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    parsed.fields.forEachIndexed { idx, f ->
                        val shown = if (f.sensitive && !revealSecrets) "••••••••••••" else f.value
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(shown, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                            }
                            if (f.sensitive) {
                                IconButton(onClick = { revealSecrets = !revealSecrets }) {
                                    Icon(
                                        if (revealSecrets) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        "Reveal secret",
                                        tint = KaeruTokens.Amber,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            IconButton(onClick = {
                                copyText(ctx, f.label, f.value)
                                Toast.makeText(ctx, "Copied ${f.label}", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Filled.ContentCopy, "Copy field", tint = KaeruTokens.SlateMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                        if (idx < parsed.fields.lastIndex) {
                            HorizontalDivider(color = KaeruTokens.BorderSubtle)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        // Primary actions & cross-suite pivots
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val openUri: String? = when (parsed.kind) {
                QrPayloadKind.URL -> parsed.cleanUrl ?: parsed.raw
                QrPayloadKind.EMAIL, QrPayloadKind.PHONE, QrPayloadKind.GEO, QrPayloadKind.OTP -> parsed.raw
                else -> null
            }
            if (openUri != null) {
                Button(onClick = {
                    val ok = runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUri)))
                        true
                    }.getOrDefault(false)
                    if (!ok) Toast.makeText(ctx, "No app available to handle this URI", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Filled.OpenInNew, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (parsed.strippedTrackers.isNotEmpty()) "Open Clean URL" else "Open", fontSize = 14.sp)
                }
            }
            AssistChip(
                onClick = {
                    copyText(ctx, "QR Payload", parsed.cleanUrl ?: parsed.raw)
                    Toast.makeText(ctx, "Copied with sensitive flag", Toast.LENGTH_SHORT).show()
                },
                label = { Text("Copy", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null, Modifier.size(15.dp)) },
            )
            SuiteSendChip(text = { parsed.osintTarget?.takeIf { it.isNotBlank() } ?: parsed.raw }, subject = "QR scan")
            AssistChip(
                onClick = {
                    val prompt = "Inspect this decoded ${barcode.formatLabel} payload (${parsed.kind.label}) for security risks or hidden meaning:\n\n${parsed.raw.take(2400)}"
                    if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_ASSISTANT, prompt, subject = "QR inspection", maxChars = 3000)) {
                        Toast.makeText(ctx, "Crybaby not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Ask Crybaby", fontSize = 13.sp) },
            )
            AssistChip(
                onClick = {
                    val report = buildString {
                        appendLine("# KaeruQR Scan Report")
                        appendLine("- Format: ${barcode.formatLabel}")
                        appendLine("- Type: ${parsed.kind.label}")
                        appendLine("- Risk: ${parsed.risk.label}")
                        if (parsed.warnings.isNotEmpty()) appendLine("- Warnings: ${parsed.warnings.joinToString("; ")}")
                        appendLine()
                        appendLine(parsed.raw)
                    }
                    if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_FILES, report, subject = "qr_${parsed.title.take(32)}")) {
                        Toast.makeText(ctx, "KaeruFiles not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Encrypt (.kaeru)", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Lock, null, Modifier.size(15.dp)) },
            )
            AssistChip(
                onClick = { showRawHex = !showRawHex },
                label = { Text(if (showRawHex) "Hide Raw" else "Raw / Hex", fontSize = 13.sp) },
            )
        }

        if (showRawHex) {
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Raw payload:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(parsed.raw, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    barcode.rawBytes?.takeIf { it.isNotEmpty() }?.let { rawB ->
                        Text("Bytes (${rawB.size}):", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(rawB.take(128).joinToString(" ") { "%02X".format(it) }, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenerateTab(initialText: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(GenKind.TEXT_URL) }
    var ecc by remember { mutableStateOf(QrEccLevel.MEDIUM) }
    var textInput by remember(initialText) { mutableStateOf(initialText) }
    var wifiSsid by remember { mutableStateOf("") }
    var wifiPass by remember { mutableStateOf("") }
    var wifiSec by remember { mutableStateOf("WPA2") }
    var wifiHidden by remember { mutableStateOf(false) }
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var contactEmail by remember { mutableStateOf("") }
    var contactOrg by remember { mutableStateOf("") }
    var emailTo by remember { mutableStateOf("") }
    var emailSub by remember { mutableStateOf("") }
    var smsPhone by remember { mutableStateOf("") }
    var smsMsg by remember { mutableStateOf("") }
    var geoLat by remember { mutableStateOf("") }
    var geoLon by remember { mutableStateOf("") }

    val payload = remember(
        kind, textInput, wifiSsid, wifiPass, wifiSec, wifiHidden,
        contactName, contactPhone, contactEmail, contactOrg,
        emailTo, emailSub, smsPhone, smsMsg, geoLat, geoLon,
    ) {
        when (kind) {
            GenKind.TEXT_URL -> textInput.trim()
            GenKind.STREAM -> ""
            GenKind.WIFI -> if (wifiSsid.isBlank()) "" else QrHistoryCodec.buildWifiQr(wifiSsid, wifiPass, wifiSec, wifiHidden)
            GenKind.CONTACT -> if (contactName.isBlank()) "" else QrHistoryCodec.buildVCardQr(contactName, contactPhone, contactEmail, contactOrg)
            GenKind.EMAIL -> if (emailTo.isBlank()) "" else QrHistoryCodec.buildEmailQr(emailTo, emailSub)
            GenKind.SMS -> if (smsPhone.isBlank()) "" else QrHistoryCodec.buildSmsQr(smsPhone, smsMsg)
            GenKind.GEO -> if (geoLat.isBlank() || geoLon.isBlank()) "" else QrHistoryCodec.buildGeoQr(geoLat, geoLon)
        }
    }

    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var genErr by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(payload, ecc) {
        if (payload.isEmpty()) {
            qrBitmap = null
            genErr = null
            return@LaunchedEffect
        }
        QrCodec.generateQrBitmap(payload, sizePx = 720, ecc = ecc)
            .onSuccess { bmp -> qrBitmap = bmp; genErr = null }
            .onFailure { err -> qrBitmap = null; genErr = err.message }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GenKind.entries.forEach { k ->
                FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label, fontSize = 13.sp) })
            }
        }

        if (kind == GenKind.STREAM) {
            QrStreamSenderCard(initialText = textInput)
            return@Column
        }

        KaeruCard(accent = KaeruTokens.Cyan) {
            when (kind) {
                GenKind.STREAM -> Unit
                GenKind.TEXT_URL -> OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    label = { Text("Text or URL") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                GenKind.WIFI -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = wifiSsid, onValueChange = { wifiSsid = it }, label = { Text("Wi-Fi SSID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = wifiPass, onValueChange = { wifiPass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("WPA2", "WEP", "Open").forEach { s ->
                            FilterChip(selected = wifiSec == s, onClick = { wifiSec = s }, label = { Text(s, fontSize = 13.sp) })
                        }
                        Spacer(Modifier.weight(1f))
                        Text("Hidden", fontSize = 13.sp)
                        Switch(checked = wifiHidden, onCheckedChange = { wifiHidden = it })
                    }
                }
                GenKind.CONTACT -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = contactName, onValueChange = { contactName = it }, label = { Text("Full Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = contactOrg, onValueChange = { contactOrg = it }, label = { Text("Organization (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = contactPhone, onValueChange = { contactPhone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = contactEmail, onValueChange = { contactEmail = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                GenKind.EMAIL -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = emailTo, onValueChange = { emailTo = it }, label = { Text("Recipient email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = emailSub, onValueChange = { emailSub = it }, label = { Text("Subject (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                GenKind.SMS -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = smsPhone, onValueChange = { smsPhone = it }, label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = smsMsg, onValueChange = { smsMsg = it }, label = { Text("Message") }, modifier = Modifier.fillMaxWidth())
                }
                GenKind.GEO -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = geoLat, onValueChange = { geoLat = it }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = geoLon, onValueChange = { geoLon = it }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QrEccLevel.entries.forEach { lvl ->
                    FilterChip(selected = ecc == lvl, onClick = { ecc = lvl }, label = { Text("ECC ${lvl.label}", fontSize = 13.sp) })
                }
            }
        }

        genErr?.let { err ->
            Text(err, color = KaeruTokens.Crimson, fontSize = 14.sp)
        }

        qrBitmap?.let { bmp ->
            KaeruCard(accent = KaeruTokens.Emerald) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(kind.label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill("ECC ${ecc.label}", KaeruTokens.Cyan)
                        StatusPill("${payload.length} B", KaeruTokens.Emerald)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Generated QR code",
                        modifier = Modifier
                            .size(232.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(10.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                QrCodec.saveQrPng(ctx, bmp, kind.name)
                                    .onSuccess { Toast.makeText(ctx, "Saved to Pictures/KaeruQR", Toast.LENGTH_SHORT).show() }
                                    .onFailure { Toast.makeText(ctx, "Save failed: ${it.message}", Toast.LENGTH_SHORT).show() }
                            }
                        },
                    ) {
                        Icon(Icons.Filled.Save, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save PNG", fontSize = 14.sp)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            copyText(ctx, "QR Payload", payload)
                            Toast.makeText(ctx, "Payload copied", Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy Payload", fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(
    entries: List<QrHistoryEntry>,
    ephemeralMode: Boolean,
    onToggleEphemeral: (Boolean) -> Unit,
    onOpenEntry: (QrHistoryEntry) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onWipeAll: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    val filtered = remember(entries, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter {
            it.title.lowercase().contains(q) || it.raw.lowercase().contains(q) || it.kindName.lowercase().contains(q)
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KaeruCard(accent = if (ephemeralMode) KaeruTokens.Amber else KaeruTokens.Emerald) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shieldAccent = if (ephemeralMode) KaeruTokens.Amber else KaeruTokens.Emerald
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(shieldAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Shield, null, tint = shieldAccent, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Ephemeral scan mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "When enabled, new scans are never written to local history.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = ephemeralMode, onCheckedChange = onToggleEphemeral)
            }
        }

        if (entries.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter history") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onWipeAll) { Text("Wipe All", fontSize = 13.sp, color = KaeruTokens.Crimson) }
            }
        }

        if (filtered.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Filled.History,
                title = if (entries.isEmpty()) "No scan history" else "No matching scans",
                subtitle = "Decoded QR and barcode scans appear here unless Ephemeral mode is enabled.",
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(filtered, key = { it.id }) { entry ->
                    val (entryIcon, entryAccent) = payloadStyleByLabel(entry.kindName)
                    KaeruCard(onClick = { onOpenEntry(entry) }, flat = true) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(entryAccent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(entryIcon, null, tint = entryAccent, modifier = Modifier.size(19.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(entry.kindName, entryAccent)
                                    StatusPill(entry.formatLabel, KaeruTokens.SlateMuted)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.raw, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(fmt.format(Date(entry.timestampMs)), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = KaeruTokens.SlateMuted)
                            }
                            IconButton(onClick = { onDeleteEntry(entry.id) }) {
                                Icon(Icons.Filled.Delete, "Delete", tint = KaeruTokens.SlateMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
