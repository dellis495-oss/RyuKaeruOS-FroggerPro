// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// KaeruSDR: Tactical RF Spectrum & Waterfall Viewer (Obsidian + Emerald/Cyan/Amber Compose UI).
package org.froggerpro.sdr

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.LanAccess
import org.froggerpro.common.LanAccessCard
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill
import org.froggerpro.sdr.core.BandCategory
import org.froggerpro.sdr.core.BandPreset
import org.froggerpro.sdr.core.Bookmark
import org.froggerpro.sdr.core.BookmarkText
import org.froggerpro.sdr.core.Peak
import org.froggerpro.sdr.core.RadioAddress
import org.froggerpro.sdr.core.RfAnomalyDetector
import org.froggerpro.sdr.core.ReplaySummary
import org.froggerpro.sdr.core.RfAnomalySummary
import org.froggerpro.sdr.core.RtlTcpSource
import org.froggerpro.sdr.core.ScannerProfile
import org.froggerpro.sdr.core.SdrDsp
import org.froggerpro.sdr.core.SdrKcaseBundle
import org.froggerpro.sdr.core.SdrPresets
import org.froggerpro.sdr.core.WaterfallBuffer

/** Where the RTL2832U driver app is asked to serve the stick. Only this phone can reach it. */
private val DRIVER_ADDRESS = RadioAddress("127.0.0.1", RadioAddress.DEFAULT_PORT)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            KaeruTheme {
                SdrApp()
            }
        }
    }
}

private fun wfColor(norm: Float): Color {
    val t = norm.coerceIn(0f, 1f)
    return when {
        t < 0.25f -> {
            val u = t / 0.25f
            Color(0.03f + 0.02f * u, 0.03f + 0.14f * u, 0.04f + 0.09f * u)
        }
        t < 0.55f -> {
            val u = (t - 0.25f) / 0.30f
            Color(0.05f + 0.04f * u, 0.17f + 0.55f * u, 0.13f + 0.31f * u)
        }
        t < 0.82f -> {
            val u = (t - 0.55f) / 0.27f
            Color(0.09f + 0.09f * u, 0.72f + 0.20f * u, 0.44f + 0.16f * u)
        }
        else -> {
            val u = (t - 0.82f) / 0.18f
            Color(0.18f + 0.78f * u, 0.92f - 0.30f * u, 0.60f - 0.55f * u)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SdrApp() {
    var tab by remember { mutableIntStateOf(0) }
    var preset by remember { mutableStateOf(SdrPresets.ALL.first()) }
    var activeProfile by remember { mutableStateOf<ScannerProfile?>(null) }
    var autoScan by remember { mutableStateOf(false) }
    var bandCategoryFilter by remember { mutableStateOf<BandCategory?>(null) }
    var running by remember { mutableStateOf(true) }
    var frameIdx by remember { mutableIntStateOf(0) }
    // null: the demo signal. Everything drawn starts empty when this changes, so the demo and
    // received signals never share a picture.
    var radio by remember { mutableStateOf<RtlTcpSource?>(null) }
    val wf = remember(preset, radio) { WaterfallBuffer(512, rows = 48) }
    var psd by remember(preset, radio) { mutableStateOf(FloatArray(512) { -120f }) }
    var wfRows by remember(preset, radio) { mutableStateOf(emptyList<FloatArray>()) }
    var peaks by remember(preset, radio) { mutableStateOf(emptyList<Peak>()) }
    var spikeThresholdDb by remember { mutableFloatStateOf(RfAnomalyDetector.DEFAULT_SPIKE_THRESHOLD_DB) }
    val anomalyDetector = remember { RfAnomalyDetector(spikeThresholdDb = RfAnomalyDetector.DEFAULT_SPIKE_THRESHOLD_DB) }
    var anomalySummary by remember { mutableStateOf(anomalyDetector.summary()) }
    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences("bookmarks", Context.MODE_PRIVATE)
    val radioPrefs = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE)
    var addressText by remember { mutableStateOf(radioPrefs.getString("address", null) ?: "127.0.0.1:${RadioAddress.DEFAULT_PORT}") }
    val address = RadioAddress.parse(addressText)
    var radioNote by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            exportPassphrase = ""
            exportError = null
            pendingExportUri = uri
        }
    }

    var replayStatus by remember { mutableStateOf<String?>(null) }
    // Kept apart from the live or demo bins, so an export can never label a replayed file as either.
    var replay by remember(preset, radio) { mutableStateOf<ReplaySummary?>(null) }
    val replayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val stream = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open replay file")
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        stream.use { inp ->
                            while (true) {
                                val n = inp.read(buf)
                                if (n <= 0) break
                                total += n
                                require(total <= RfAnomalyDetector.MAX_REPLAY_BYTES) { "Replay file exceeds 8 MiB limit" }
                                out.write(buf, 0, n)
                            }
                        }
                        RfAnomalyDetector.replaySpectrum(out.toString(Charsets.UTF_8.name()), spikeThresholdDb = spikeThresholdDb)
                    }
                }
                res.onSuccess { summary ->
                    replayStatus = "Replay: ${summary.frameCount} frames · peak ${summary.maxPeakDb} dBFS · " +
                        "busiest ${SdrPresets.formatFreqMhz(summary.busiestFreqHz)} (${summary.maxOccupancyPct}%) · " +
                        "${summary.anomalies.size}${if (summary.anomalies.size >= RfAnomalyDetector.DEFAULT_MAX_EVENTS) "+" else ""} burst(s)"
                    replay = summary
                    running = false
                }.onFailure { err ->
                    replayStatus = "Replay error: ${err.message ?: "invalid capture"}"
                }
            }
        }
    }

    fun disconnect(note: String) {
        connecting?.cancel()
        connecting = null
        radio?.close()
        radio = null
        radioNote = note
    }

    fun connect(to: RadioAddress) {
        disconnect("")
        radioPrefs.edit().putString("address", to.toString()).apply()
        connecting = scope.launch {
            var opened: RtlTcpSource? = null
            try {
                withContext(Dispatchers.IO) { opened = RtlTcpSource.connect(to, preset.centerHz, preset.sampleRateHz) }
                radio = opened
                running = true
                connecting = null
            } catch (e: CancellationException) {
                opened?.close()
                throw e
            } catch (e: Exception) {
                connecting = null
                radioNote = when {
                    !to.onThisPhone && !LanAccess.granted(ctx) -> "Android blocked the connection. Allow local network access first."
                    e is java.net.UnknownHostException -> "No device is called ${to.host}."
                    e is java.net.ConnectException -> "No radio server is running at $to."
                    e is java.net.SocketTimeoutException -> "$to did not answer."
                    else -> e.message ?: "Could not connect to $to."
                }
            }
        }
    }

    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            addressText = DRIVER_ADDRESS.toString()
            connect(DRIVER_ADDRESS)
        } else {
            radioNote = result.data?.getStringExtra("detailed_exception_message")?.take(200)
                ?: "The driver app did not start the stick. Is it plugged in?"
        }
    }

    // Leaving the app frees the radio for other apps and saves the battery.
    val activity = ctx as ComponentActivity
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && (radio != null || connecting != null)) {
                disconnect("Disconnected when you left the app.")
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            disconnect("")
        }
    }
    var bookmarks by remember { mutableStateOf(BookmarkText.read(prefs.getString("list", null).orEmpty())) }
    fun keep(list: List<Bookmark>) {
        bookmarks = list
        prefs.edit().putString("list", BookmarkText.write(list)).apply()
    }
    var bmLabel by remember { mutableStateOf("") }

    LaunchedEffect(spikeThresholdDb) {
        anomalyDetector.setThreshold(spikeThresholdDb)
    }

    LaunchedEffect(autoScan, activeProfile, running) {
        val prof = activeProfile
        if (!autoScan || prof == null || !running) return@LaunchedEffect
        val list = SdrPresets.presetsForProfile(prof)
        if (list.isEmpty()) return@LaunchedEffect
        var idx = list.indexOfFirst { it.id == preset.id }.coerceAtLeast(0)
        while (autoScan && running) {
            delay(prof.dwellMs)
            idx = (idx + 1) % list.size
            preset = list[idx]
        }
    }

    LaunchedEffect(radio, preset) {
        val src = radio ?: return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) { src.tune(preset.centerHz, preset.sampleRateHz) }
        } catch (_: IOException) {
            // The reader below reports the lost connection.
        }
    }

    LaunchedEffect(preset, running, radio) {
        while (running || radio != null) {
            val src = radio
            if (src != null && src.error.isNotEmpty()) {
                disconnect(src.error)
                break
            }
            if (!running) {
                delay(180)
                continue
            }
            val next = withContext(Dispatchers.Default) {
                if (src != null) {
                    src.latest()?.let { (re, im) -> SdrDsp.averagePsdDb(re, im) }
                } else {
                    val (re, im) = SdrDsp.generateSyntheticIq(512, preset.sampleRateHz.toDouble(), frameIdx)
                    SdrDsp.computePsdDb(re, im, 512)
                }
            }
            if (next == null) {
                delay(30)
                continue
            }
            wf.push(next)
            psd = next
            wfRows = wf.matrix()
            peaks = SdrDsp.detectPeaks(next, preset.centerHz.toDouble(), preset.sampleRateHz.toDouble(), 10f)
            anomalyDetector.analyze(
                binsDb = next,
                centerHz = preset.centerHz.toDouble(),
                sampleRateHz = preset.sampleRateHz.toDouble(),
                timestampMs = System.currentTimeMillis(),
                bandId = preset.id,
            )
            anomalySummary = anomalyDetector.summary()
            frameIdx += 1
            delay(180)
        }
    }

    val exportUri = pendingExportUri
    if (exportUri != null) {
        AlertDialog(
            onDismissRequest = {
                if (!exporting) {
                    exportPassphrase = ""
                    exportError = null
                    pendingExportUri = null
                }
            },
            title = { Text("Export RF Capture (.kcase)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Encrypts current ${preset.name} spectrum and ${anomalySummary.burstCount} burst event(s) into a KCASE1 bundle (AES-256-GCM, PBKDF2-HMAC-SHA256 210k).",
                        fontSize = 12.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    OutlinedTextField(
                        value = exportPassphrase,
                        onValueChange = {
                            exportPassphrase = it
                            exportError = null
                        },
                        label = { Text("Bundle passphrase") },
                        singleLine = true,
                        enabled = !exporting,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    exportError?.let {
                        Text(it, color = KaeruTokens.Crimson, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !exporting,
                    onClick = {
                        val pwChars = exportPassphrase.toCharArray()
                        exportPassphrase = ""
                        if (pwChars.isEmpty()) {
                            pwChars.fill('\u0000')
                            exportError = "Passphrase must not be empty"
                            return@Button
                        }
                        exporting = true
                        exportError = null
                        val binsSnapshot = psd.clone()
                        val presetSnap = preset
                        val isLive = radio != null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                try {
                                    val json = anomalyDetector.exportCaptureJson(
                                        bandId = presetSnap.id,
                                        bandName = presetSnap.name,
                                        centerHz = presetSnap.centerHz,
                                        sampleRateHz = presetSnap.sampleRateHz,
                                        modulation = presetSnap.modulation,
                                        liveRadio = isLive,
                                        binsDb = binsSnapshot,
                                        capturedAtUtc = SdrKcaseBundle.utcIsoNow(),
                                    )
                                    val blob = SdrKcaseBundle.packCapture(
                                        captureJson = json,
                                        passphrase = pwChars,
                                        caseId = "sdr-${presetSnap.id}-${System.currentTimeMillis() / 1000}",
                                    )
                                    val os = ctx.contentResolver.openOutputStream(exportUri, "wt")
                                        ?: error("Could not open destination file")
                                    os.use { it.write(blob) }
                                    Result.success(blob.size)
                                } catch (e: Exception) {
                                    Result.failure(e)
                                } finally {
                                    pwChars.fill('\u0000')
                                }
                            }
                            exporting = false
                            res.onSuccess { size ->
                                pendingExportUri = null
                                Toast.makeText(ctx, "Exported .kcase ($size B)", Toast.LENGTH_SHORT).show()
                            }.onFailure { e ->
                                exportError = e.message ?: "Export failed"
                            }
                        }
                    },
                ) { Text(if (exporting) "Encrypting…" else "Encrypt & Save") }
            },
            dismissButton = {
                TextButton(
                    enabled = !exporting,
                    onClick = {
                        exportPassphrase = ""
                        exportError = null
                        pendingExportUri = null
                    },
                ) { Text("Cancel") }
            },
        )
    }

    val navItems = remember {
        listOf(
            KaeruNavItem("Spectrum", Icons.Rounded.GraphicEq),
            KaeruNavItem("Bands", Icons.Rounded.Tune),
            KaeruNavItem("Bookmarks", Icons.Rounded.Bookmark),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                KaeruTopBar(
                    title = "Kaeru SDR",
                    subtitle = "${preset.name} · ${SdrPresets.formatFreqMhz(preset.centerHz.toDouble())}",
                    icon = Icons.Rounded.Sensors,
                    accent = KaeruTokens.Emerald,
                    liveDot = radio != null && running,
                )
            }
        },
        bottomBar = {
            KaeruNavBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> {
                    val topPeak = peaks.firstOrNull()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("Center", String.format("%.2f", (replay?.centerHz ?: preset.centerHz.toDouble()) / 1e6), KaeruTokens.EmeraldGlow, modifier = Modifier.weight(1f))
                        MetricTile(if (radio != null) "Peak" else "Demo peak", if (topPeak != null) "+${topPeak.snrDb.toInt()} dB" else "--", KaeruTokens.Amber, modifier = Modifier.weight(1f))
                        MetricTile("Mode", preset.modulation, KaeruTokens.Cyan, modifier = Modifier.weight(1f))
                    }
                    RadioCard(
                        connected = radio != null,
                        connecting = connecting != null,
                        note = radioNote,
                        addressText = addressText,
                        address = address,
                        onAddress = { addressText = it },
                        onConnect = { address?.let { connect(it) } },
                        onDisconnect = { disconnect("") },
                        onStartDriver = {
                            disconnect("")
                            val uri = Uri.parse(
                                "iqsrc://-a ${DRIVER_ADDRESS.host} -p ${DRIVER_ADDRESS.port} -s ${preset.sampleRateHz}",
                            )
                            try {
                                driver.launch(Intent(Intent.ACTION_VIEW, uri))
                            } catch (_: ActivityNotFoundException) {
                                radioNote = "No radio driver app is installed. Install \"RTL2832U driver\" (marto.rtl_tcp_andro), then try again."
                            }
                        },
                    )
                    SectionCard(
                        "Spectrum & Waterfall",
                        Icons.Rounded.GraphicEq,
                        trailing = {
                            when {
                                replay != null -> StatusPill("REPLAY", KaeruTokens.Cyan)
                                !running -> StatusPill("PAUSED", KaeruTokens.Amber)
                                radio != null -> StatusPill("LIVE", KaeruTokens.EmeraldGlow)
                                else -> StatusPill("DEMO", KaeruTokens.Amber)
                            }
                        },
                    ) {
                        SpectrumWaterfallCanvas(
                            binsDb = replay?.peakHoldDb ?: psd,
                            waterfall = if (replay != null) emptyList() else wfRows,
                            peaks = if (replay != null) emptyList() else peaks,
                            modifier = Modifier.fillMaxWidth().height(260.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { replay = null; running = !running }, modifier = Modifier.weight(1f)) {
                                Text(if (running) "Pause" else "Resume")
                            }
                            Button(
                                onClick = { keep(bookmarks + Bookmark(preset.name, preset.centerHz, preset.modulation)) },
                                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Bookmark")
                            }
                        }
                    }
                    SectionCard(if (radio != null) "Received peaks" else "Peaks in the demo signal", Icons.Rounded.Sensors, trailing = { StatusPill("${peaks.size}", KaeruTokens.Amber) }) {
                        if (peaks.isEmpty()) {
                            Text("No peaks above threshold.", color = KaeruTokens.TextSecondary)
                        } else {
                            for (pk in peaks.take(5)) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(SdrPresets.formatFreqMhz(pk.freqHz), fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                    Text("${pk.powerDb} dBFS  (+${pk.snrDb} dB)", fontSize = 12.sp, color = KaeruTokens.Cyan)
                                }
                            }
                        }
                    }
                    AnomalyWatchCard(
                        summary = anomalySummary,
                        thresholdDb = spikeThresholdDb,
                        activeProfile = activeProfile,
                        autoScan = autoScan,
                        replayStatus = replayStatus,
                        canExport = replay == null,
                        onThresholdChange = { spikeThresholdDb = it },
                        onToggleAutoScan = { autoScan = !autoScan },
                        onClear = {
                            anomalyDetector.clear()
                            anomalySummary = anomalyDetector.summary()
                            replayStatus = null
                            replay = null
                        },
                        onReplay = {
                            replayLauncher.launch(arrayOf("text/*", "application/json", "*/*"))
                        },
                        onExportKcase = {
                            exportLauncher.launch("sdr-capture-${preset.id}.kcase")
                        },
                    )
                }
                1 -> {
                    SectionCard("Scanner Profiles", Icons.Rounded.Tune, trailing = {
                        if (autoScan && activeProfile != null) StatusPill("SCANNING", KaeruTokens.EmeraldGlow)
                    }) {
                        Text(
                            "Select a tactical sweep profile covering ISM, Sub-GHz, Aviation, or Emergency guard bands.",
                            fontSize = 12.sp,
                            color = KaeruTokens.TextSecondary,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (prof in SdrPresets.SCANNER_PROFILES) {
                                FilterChip(
                                    selected = activeProfile?.id == prof.id,
                                    onClick = {
                                        activeProfile = prof
                                        bandCategoryFilter = prof.category
                                        SdrPresets.presetsForProfile(prof).firstOrNull()?.let { preset = it }
                                    },
                                    label = { Text(prof.name) },
                                )
                            }
                        }
                        activeProfile?.let { prof ->
                            Spacer(Modifier.height(6.dp))
                            Text(prof.description, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        autoScan = !autoScan
                                        if (autoScan) tab = 0
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (autoScan) KaeruTokens.Amber else KaeruTokens.Emerald,
                                        contentColor = Color(0xFF040E09),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (autoScan) "Stop Sweep" else "Start Sweep")
                                }
                                OutlinedButton(
                                    onClick = {
                                        autoScan = false
                                        activeProfile = null
                                        bandCategoryFilter = null
                                    },
                                ) { Text("All Bands") }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = bandCategoryFilter == null,
                            onClick = { bandCategoryFilter = null },
                            label = { Text("All") },
                        )
                        for (cat in BandCategory.entries) {
                            FilterChip(
                                selected = bandCategoryFilter == cat,
                                onClick = { bandCategoryFilter = cat },
                                label = { Text(cat.label) },
                            )
                        }
                    }
                    val visiblePresets = bandCategoryFilter?.let { SdrPresets.presetsByCategory(it) } ?: SdrPresets.ALL
                    for (p in visiblePresets) {
                        KaeruCard(
                            accent = if (p.id == preset.id) KaeruTokens.EmeraldGlow else null,
                            onClick = {
                                autoScan = false
                                preset = p
                                tab = 0
                            },
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(p.name, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(p.category.label, KaeruTokens.Cyan)
                                    StatusPill(p.modulation, KaeruTokens.EmeraldGlow)
                                }
                            }
                            Text(
                                "${SdrPresets.formatFreqMhz(p.centerHz.toDouble())} · ${p.description}",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                        }
                    }
                }
                else -> {
                    SectionCard("Add Bookmark", Icons.Rounded.Bookmark) {
                        OutlinedTextField(
                            value = bmLabel,
                            onValueChange = { bmLabel = it },
                            label = { Text("Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                keep(bookmarks + Bookmark(bmLabel.ifBlank { preset.name }, preset.centerHz, preset.modulation))
                                bmLabel = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save ${SdrPresets.formatFreqMhz(preset.centerHz.toDouble())}")
                        }
                    }
                    for (b in bookmarks) {
                        KaeruCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(b.label, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                                StatusPill(b.modulation, KaeruTokens.Cyan)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(SdrPresets.formatFreqMhz(b.freqHz.toDouble()), fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        preset = SdrPresets.forBookmark(b)
                                        tab = 0
                                    }) { Text("Tune") }
                                    OutlinedButton(onClick = { keep(bookmarks.filter { it !== b }) }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioCard(
    connected: Boolean,
    connecting: Boolean,
    note: String,
    addressText: String,
    address: RadioAddress?,
    onAddress: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onStartDriver: () -> Unit,
) {
    val accent = if (connected) KaeruTokens.EmeraldGlow else KaeruTokens.Amber
    KaeruCard(accent = accent) {
        Text(
            when {
                connected -> "Receiving from $addressText"
                connecting -> "Connecting to $addressText…"
                else -> "Demo signal"
            },
            fontWeight = FontWeight.Bold,
            color = accent,
        )
        Text(
            if (connected) {
                "Everything below comes from your radio. A steady line exactly in the middle is made by the stick itself."
            } else {
                "Nothing shown here was received. Plug in an RTL-SDR stick and start its driver app, " +
                    "or connect to a computer or chroot that runs rtl_tcp."
            },
            fontSize = 12.sp,
            color = KaeruTokens.TextSecondary,
        )
        if (note.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(note, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.Amber)
        }
        Spacer(Modifier.height(8.dp))
        if (connected || connecting) {
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text(if (connected) "Disconnect" else "Cancel")
            }
            return@KaeruCard
        }
        Button(
            onClick = onStartDriver,
            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Use the stick on this phone")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = addressText,
            onValueChange = onAddress,
            label = { Text("rtl_tcp address") },
            isError = address == null,
            supportingText = if (address == null) ({ Text("Write it like 192.168.1.20:1234") }) else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onConnect, enabled = address != null, modifier = Modifier.fillMaxWidth()) {
            Text("Connect to address")
        }
    }
    if (!connected && address != null && !address.onThisPhone) {
        LanAccessCard("Kaeru SDR needs this to reach a radio on another device in your network.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnomalyWatchCard(
    summary: RfAnomalySummary,
    thresholdDb: Float,
    activeProfile: ScannerProfile?,
    autoScan: Boolean,
    replayStatus: String?,
    canExport: Boolean,
    onThresholdChange: (Float) -> Unit,
    onToggleAutoScan: () -> Unit,
    onClear: () -> Unit,
    onReplay: () -> Unit,
    onExportKcase: () -> Unit,
) {
    val hasBursts = summary.burstCount > 0
    val accent = if (hasBursts) KaeruTokens.Crimson else KaeruTokens.EmeraldGlow
    val timeFmt = remember {
        SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
    SectionCard(
        "RF Anomaly Watch",
        Icons.Rounded.Warning,
        trailing = {
            StatusPill(
                if (hasBursts) "${summary.burstCount} BURSTS" else "CLEAN",
                accent,
            )
        },
    ) {
        Text(
            "Median noise floor: ${summary.noiseFloorDb} dBFS · Threshold: +${thresholdDb.toInt()} dB" +
                if (hasBursts) " · Max SNR: +${summary.maxSnrDb} dB" else "",
            fontSize = 12.sp,
            color = KaeruTokens.TextSecondary,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (thr in listOf(12f, 15f, 20f, 25f)) {
                FilterChip(
                    selected = thresholdDb == thr,
                    onClick = { onThresholdChange(thr) },
                    label = { Text("+${thr.toInt()} dB", fontSize = 12.sp) },
                )
            }
            if (activeProfile != null) {
                FilterChip(
                    selected = autoScan,
                    onClick = onToggleAutoScan,
                    label = { Text(if (autoScan) "Sweep ON" else "Sweep OFF", fontSize = 12.sp) },
                )
            }
        }
        if (summary.events.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            for (ev in summary.events.take(5)) {
                val ts = timeFmt.format(Date(ev.timestampMs))
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "$ts · ${SdrPresets.formatFreqMhz(ev.freqHz)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.TextPrimary,
                    )
                    Text(
                        "${ev.powerDb} dBFS (+${ev.snrDb} dB)",
                        fontSize = 12.sp,
                        color = KaeruTokens.Crimson,
                    )
                }
            }
        }
        if (replayStatus != null) {
            Spacer(Modifier.height(6.dp))
            Text(replayStatus, fontSize = 12.sp, color = KaeruTokens.Cyan)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onExportKcase,
                enabled = canExport,
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = Color(0xFF040E09)),
                modifier = Modifier.weight(1f),
            ) {
                Text("Export .kcase")
            }
            OutlinedButton(onClick = onReplay) {
                Text("Replay")
            }
            OutlinedButton(onClick = onClear, enabled = hasBursts || replayStatus != null) {
                Text("Clear")
            }
        }
    }
}

@Composable
private fun SpectrumWaterfallCanvas(
    binsDb: FloatArray,
    waterfall: List<FloatArray>,
    peaks: List<Peak>,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier
            .background(KaeruTokens.CodeSurface, MaterialTheme.shapes.medium)
            .drawWithCache {
                val specH = size.height * 0.46f
                val wfY = specH + 6f
                val wfH = size.height - wfY
                val fillBrush = Brush.verticalGradient(
                    listOf(KaeruTokens.EmeraldGlow.copy(alpha = 0.28f), KaeruTokens.Emerald.copy(alpha = 0.02f)),
                    startY = 0f,
                    endY = specH,
                )
                val linePath = Path()
                val fillPath = Path()
                if (binsDb.size > 1) {
                    fun toY(db: Float): Float = specH - ((db + 95f) / 95f).coerceIn(0f, 1f) * (specH - 10f) - 4f
                    val step = size.width / (binsDb.size - 1)
                    fillPath.moveTo(0f, specH)
                    linePath.moveTo(0f, toY(binsDb[0]))
                    for (i in binsDb.indices) {
                        val x = i * step
                        val y = toY(binsDb[i])
                        fillPath.lineTo(x, y)
                        if (i > 0) linePath.lineTo(x, y)
                    }
                    fillPath.lineTo(size.width, specH)
                    fillPath.close()
                }
                onDrawBehind {
                    for (f in listOf(0.25f, 0.5f, 0.75f)) {
                        drawLine(KaeruTokens.BorderSubtle, Offset(0f, specH * f), Offset(size.width, specH * f), 1f)
                        drawLine(KaeruTokens.BorderSubtle, Offset(size.width * f, 0f), Offset(size.width * f, specH), 1f)
                    }
                    if (binsDb.size > 1) {
                        drawPath(fillPath, fillBrush)
                        drawPath(linePath, KaeruTokens.EmeraldGlow, style = Stroke(width = 2.2f))
                        for (pk in peaks.take(5)) {
                            val px = pk.binIndex.toFloat() * size.width / (binsDb.size - 1)
                            val py = specH - ((pk.powerDb + 95f) / 95f).coerceIn(0f, 1f) * (specH - 10f) - 4f
                            drawCircle(KaeruTokens.Amber, radius = 5f, center = Offset(px, py))
                        }
                    }
                    if (waterfall.isNotEmpty()) {
                        val rows = waterfall.size
                        val rowH = (wfH / rows.coerceAtLeast(24)).coerceAtLeast(2f)
                        val cols = 96
                        val colW = size.width / cols
                        for (r in waterfall.indices) {
                            val y = wfY + r * rowH
                            if (y > size.height) break
                            val row = waterfall[r]
                            val binStep = (row.size / cols).coerceAtLeast(1)
                            for (c in 0 until cols) {
                                var peak = -120f
                                val start = c * binStep
                                val end = (start + binStep).coerceAtMost(row.size)
                                for (k in start until end) if (row[k] > peak) peak = row[k]
                                drawRect(wfColor((peak + 85f) / 70f), Offset(c * colW, y), Size(colW + 0.6f, rowH + 0.6f))
                            }
                        }
                    }
                }
            },
    )
}
