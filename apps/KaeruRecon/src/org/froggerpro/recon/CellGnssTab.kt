// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cellular IMSI-Catcher / Anomaly Monitor, Cell Type Filter, GNSS Constellation Filter,
// and GNSS Spoofing & Signal Integrity Analyzer UI.
package org.froggerpro.recon

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.PolarRadarPlot
import org.froggerpro.common.RadarBlip
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.SignalBars
import org.froggerpro.common.StatusPill
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("MissingPermission")
@Composable
internal fun CellGnssTab(
    ctx: Context,
    lifecycle: Lifecycle,
    permVersion: Int,
    glyphAlerts: Boolean = true,
    onRequestPerms: () -> Unit,
) {
    var cells by remember { mutableStateOf<List<ReconEngine.CellTower>>(emptyList()) }
    var cellErr by remember { mutableStateOf<String?>(null) }
    var cellFilter by remember { mutableStateOf(ReconAnalyzers.CellFilter.ALL) }
    var cellBaseline by remember { mutableStateOf<ReconAnalyzers.CellBaseline?>(null) }
    var cellAnomalies by remember { mutableStateOf<List<ReconAnalyzers.CellAnomaly>>(emptyList()) }
    var cellAlertPulsed by remember { mutableStateOf(false) }
    val hasHighCellAnomaly = cellAnomalies.any { it.severity == ReconAnalyzers.Severity.HIGH }
    LaunchedEffect(hasHighCellAnomaly, glyphAlerts) {
        if (glyphAlerts && hasHighCellAnomaly && !cellAlertPulsed) {
            cellAlertPulsed = true
            KaeruSuite.sendGlyphCue(ctx, "warn")
        }
    }

    var gnssFilter by remember { mutableStateOf(ReconAnalyzers.GnssFilter.ALL) }
    var gnssSats by remember { mutableStateOf<List<ReconAnalyzers.GnssSat>>(emptyList()) }
    var gnssFix by remember { mutableStateOf<ReconAnalyzers.GnssFixInfo?>(null) }
    var gnssHint by remember { mutableStateOf("Tap Refresh or enable Location for live GNSS satellite counts") }

    val canRead = hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION) &&
        hasPerm(ctx, Manifest.permission.READ_PHONE_STATE)

    fun applyCells(list: List<ReconEngine.CellTower>) {
        cells = list
        val (anoms, nextBase) = ReconAnalyzers.analyzeCellAnomalies(list, cellBaseline)
        cellAnomalies = anoms
        cellBaseline = nextBase
    }

    fun refreshCells() {
        val r = ReconEngine.inspectCells(ctx)
        val initial = r.getOrDefault(emptyList())
        applyCells(initial)
        cellErr = r.exceptionOrNull()?.message
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
                tm.requestCellInfoUpdate(ctx.mainExecutor, object : android.telephony.TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cellInfo: MutableList<android.telephony.CellInfo>) {
                        val fresh = ReconEngine.inspectCells(ctx)
                        fresh.getOrNull()?.let { applyCells(it) }
                    }
                })
            }
        }
    }

    LaunchedEffect(permVersion) {
        if (canRead) refreshCells()
    }

    DisposableEffect(lifecycle, permVersion) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        var registered = false
        val cb = if (hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION) && lm != null) {
            object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    val total = status.satelliteCount
                    val sats = ArrayList<ReconAnalyzers.GnssSat>(total)
                    for (i in 0 until total) {
                        val constType = status.getConstellationType(i)
                        val c = when (constType) {
                            GnssStatus.CONSTELLATION_GPS -> "GPS"
                            GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
                            GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
                            GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
                            GnssStatus.CONSTELLATION_QZSS -> "QZSS"
                            GnssStatus.CONSTELLATION_IRNSS -> "NavIC"
                            else -> "Other"
                        }
                        val freq = if (status.hasCarrierFrequencyHz(i)) status.getCarrierFrequencyHz(i) else null
                        sats.add(
                            ReconAnalyzers.GnssSat(
                                constellation = c,
                                svid = status.getSvid(i),
                                cn0DbHz = status.getCn0DbHz(i),
                                elevationDeg = status.getElevationDegrees(i).coerceIn(0f, 90f),
                                azimuthDeg = status.getAzimuthDegrees(i),
                                usedInFix = status.usedInFix(i),
                                carrierFreqHz = freq,
                            )
                        )
                    }
                    gnssSats = sats
                }
            }
        } else null

        val fixListener = LocationListener { loc ->
            gnssFix = ReconAnalyzers.GnssFixInfo(
                accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
                altitudeM = if (loc.hasAltitude()) loc.altitude else null,
                speedMps = if (loc.hasSpeed()) loc.speed else null,
                timestampMs = loc.time,
            )
        }

        fun registerGnss() {
            if (cb != null && lm != null && !registered) {
                if (runCatching { lm.registerGnssStatusCallback(ctx.mainExecutor, cb) }.getOrDefault(false)) {
                    registered = true
                    runCatching {
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixListener, android.os.Looper.getMainLooper())
                    }
                    if (Build.VERSION.SDK_INT >= 28 && !lm.isLocationEnabled) {
                        gnssHint = "Location is off — turn it on to see GNSS satellites."
                    } else if (gnssSats.isEmpty()) {
                        gnssHint = "Waiting for the GNSS engine… (first satellites can take 5–30 s, faster outdoors)"
                    }
                }
            }
        }

        fun unregisterGnss() {
            if (cb != null && lm != null && registered) {
                runCatching { lm.unregisterGnssStatusCallback(cb) }
                runCatching { lm.removeUpdates(fixListener) }
                registered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> registerGnss()
                Lifecycle.Event.ON_STOP -> unregisterGnss()
                else -> Unit
            }
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            registerGnss()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            unregisterGnss()
        }
    }

    val gnssReport = remember(gnssSats, gnssFix) { ReconAnalyzers.analyzeGnssIntegrity(gnssSats, gnssFix) }
    val filteredGnssSats = remember(gnssSats, gnssFilter) {
        gnssSats.filter { ReconAnalyzers.matchesGnssFilter(it.constellation, gnssFilter) }
    }
    val gnssBlips = remember(filteredGnssSats) {
        filteredGnssSats.map { sat ->
            val color = when (sat.constellation) {
                "GPS" -> KaeruTokens.Emerald
                "GLONASS" -> KaeruTokens.Cyan
                "Galileo" -> KaeruTokens.Violet
                "BeiDou" -> KaeruTokens.Amber
                else -> KaeruTokens.SlateMuted
            }
            RadarBlip(
                id = "${sat.constellation}_${sat.svid}_${sat.carrierFreqHz?.toInt() ?: 0}",
                angleDeg = sat.azimuthDeg,
                radiusFraction = ((90f - sat.elevationDeg) / 90f).coerceIn(0.06f, 0.96f),
                color = color,
                emphasized = sat.usedInFix,
            )
        }
    }

    val filteredCells = remember(cells, cellFilter) {
        cells.filter { ReconAnalyzers.matchesCellFilter(it.tech, cellFilter) }
    }
    val serving = cells.firstOrNull { it.registered }
    val hasCellHigh = cellAnomalies.any { it.severity == ReconAnalyzers.Severity.HIGH }
    val gnssAccent = when (gnssReport.status) {
        "SPOOF RISK" -> KaeruTokens.Crimson
        "CAUTION" -> KaeruTokens.Amber
        "VERIFIED" -> KaeruTokens.Emerald
        else -> KaeruTokens.Cyan
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = { if (!canRead) onRequestPerms() else refreshCells() }) { Text(stringResource(R.string.refresh_cells)) }
        if (cellBaseline != null) {
            OutlinedButton(onClick = {
                cellBaseline = null
                if (cells.isNotEmpty()) applyCells(cells) else cellAnomalies = emptyList()
            }) { Text("Reset Baseline", fontSize = 11.sp) }
        }
        if (cells.isNotEmpty()) {
            OutlinedButton(onClick = {
                val csv = buildString {
                    appendLine("Tech,Registered,PLMN,CellId,TacLac,PciPsc,Arfcn,dBm,Warning")
                    cells.forEach { c ->
                        appendLine("${c.tech},${c.registered},${c.plmn},${c.cellId},${c.tacLac},${c.pciPsc},${c.arfcn},${c.dbm},\"${c.warning ?: ""}\"")
                    }
                }
                copyText(ctx, "Cell CSV", csv)
            }) { Text("CSV", fontSize = 11.sp) }
        }
    }
    cellErr?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        MetricTile("Serving", serving?.tech ?: "—", if (hasCellHigh) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Filled.CellTower, modifier = Modifier.weight(1f))
        MetricTile("Signal", serving?.let { "${it.dbm}" } ?: "—", KaeruTokens.Cyan, Icons.Filled.SignalCellularAlt, modifier = Modifier.weight(1f))
        MetricTile("Cell Flags", "${cellAnomalies.size}", if (cellAnomalies.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Filled.Warning, modifier = Modifier.weight(1f))
        MetricTile("GNSS", gnssReport.status, gnssAccent, Icons.Filled.GpsFixed, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))

    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            // IMSI-Catcher / Cell Anomaly Monitor Card
            if (cells.isNotEmpty() || cellAnomalies.isNotEmpty()) {
                item(key = "cell_anomaly_monitor") {
                    CellAnomalyMonitorCard(baseline = cellBaseline, anomalies = cellAnomalies)
                }
            }

            // GNSS Constellations + Filter + Spoofing Integrity Analyzer Card
            item(key = "gnss_integrity_card") {
                GnssIntegrityCard(
                    gnssFilter = gnssFilter,
                    onSelectFilter = { gnssFilter = it },
                    allSats = gnssSats,
                    filteredSats = filteredGnssSats,
                    blips = gnssBlips,
                    report = gnssReport,
                    fix = gnssFix,
                    fallbackHint = gnssHint,
                )
            }

            // Selectable Cell Type Filter Row
            item(key = "cell_filter_row") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.s_1_s_towers, filteredCells.size), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    ReconAnalyzers.CellFilter.entries.forEach { f ->
                        FilterChip(
                            selected = cellFilter == f,
                            onClick = { cellFilter = f },
                            label = { Text(f.label, fontSize = 11.sp) },
                        )
                    }
                }
            }

            if (cells.isEmpty()) {
                item(key = "cell_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.CellTower,
                        title = "No cellular towers read",
                        subtitle = "Grant Location and Phone State permissions, then tap Refresh Cells to inspect serving/neighbor towers and monitor IMSI-catcher / 2G downgrade anomalies.",
                        actionLabel = stringResource(R.string.refresh_cells),
                        onAction = { if (!canRead) onRequestPerms() else refreshCells() },
                    )
                }
            } else if (filteredCells.isEmpty()) {
                item(key = "cell_filter_empty") {
                    EmptyStateCard(
                        icon = Icons.Filled.CellTower,
                        title = "No towers match ${cellFilter.label}",
                        subtitle = "Switch back to All to inspect all ${cells.size} detected cell towers.",
                        actionLabel = "Show all",
                        onAction = { cellFilter = ReconAnalyzers.CellFilter.ALL },
                    )
                }
            }

            items(filteredCells) { c ->
                val towerAccent = when {
                    c.warning != null -> KaeruTokens.Crimson
                    c.registered -> KaeruTokens.Emerald
                    else -> KaeruTokens.Cyan
                }
                KaeruCard(accent = if (c.warning != null) KaeruTokens.Crimson else if (c.registered) KaeruTokens.Emerald else null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(towerAccent.copy(alpha = 0.14f))
                                .border(1.dp, towerAccent.copy(alpha = 0.30f), RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.CellTower, null, tint = towerAccent, modifier = Modifier.size(17.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(c.tech, if (c.warning != null) KaeruTokens.Crimson else KaeruTokens.Cyan)
                        Spacer(Modifier.width(6.dp))
                        StatusPill(if (c.registered) "SERVING" else "NEIGHBOR", if (c.registered) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                        Spacer(Modifier.weight(1f))
                        SignalBars(rssiDbm = c.dbm)
                        Spacer(Modifier.width(6.dp))
                        Text("${c.dbm} dBm", fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF161F2A))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        KvRow("PLMN / Cell ID", "${c.plmn} · ${c.cellId}", KaeruTokens.Cyan)
                        KvRow("TAC/LAC · PCI/PSC · ARFCN", "${c.tacLac} · ${c.pciPsc} · ${c.arfcn}")
                    }
                    c.warning?.let {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(KaeruTokens.Crimson.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.Warning, null, tint = KaeruTokens.Crimson, modifier = Modifier.size(13.dp))
                            Text(it, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.Crimson)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CellAnomalyMonitorCard(
    baseline: ReconAnalyzers.CellBaseline?,
    anomalies: List<ReconAnalyzers.CellAnomaly>,
) {
    val hasHigh = anomalies.any { it.severity == ReconAnalyzers.Severity.HIGH }
    val accent = when {
        hasHigh -> KaeruTokens.Crimson
        anomalies.isNotEmpty() -> KaeruTokens.Amber
        else -> KaeruTokens.Emerald
    }
    KaeruCard(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (anomalies.isNotEmpty()) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                if (anomalies.isNotEmpty()) "IMSI-CATCHER / CELL ANOMALY MONITOR (${anomalies.size})"
                else "IMSI-CATCHER / CELL MONITOR · BASELINE OK",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 11.sp,
                color = accent,
            )
        }
        if (baseline != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                "Baseline: PLMN ${baseline.plmn ?: "?"} · Peak ${baseline.lastTech ?: "?"} · TACs seen: ${baseline.observedTacs.size} · Checks: ${baseline.samples}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (anomalies.isEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(
                "No TAC/LAC jumps, forced 2G/3G downgrades, empty neighbor lists, or invalid MCC-MNC detected.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        } else {
            anomalies.forEach { a ->
                val col = when (a.severity) {
                    ReconAnalyzers.Severity.HIGH -> KaeruTokens.Crimson
                    ReconAnalyzers.Severity.MEDIUM -> KaeruTokens.Amber
                    ReconAnalyzers.Severity.LOW -> KaeruTokens.Cyan
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    StatusPill(a.severity.name, col)
                    StatusPill(a.title, col)
                }
                Text(a.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GnssIntegrityCard(
    gnssFilter: ReconAnalyzers.GnssFilter,
    onSelectFilter: (ReconAnalyzers.GnssFilter) -> Unit,
    allSats: List<ReconAnalyzers.GnssSat>,
    filteredSats: List<ReconAnalyzers.GnssSat>,
    blips: List<RadarBlip>,
    report: ReconAnalyzers.GnssIntegrityReport,
    fix: ReconAnalyzers.GnssFixInfo?,
    fallbackHint: String,
) {
    val accent = when (report.status) {
        "SPOOF RISK" -> KaeruTokens.Crimson
        "CAUTION" -> KaeruTokens.Amber
        "VERIFIED" -> KaeruTokens.Emerald
        else -> KaeruTokens.Cyan
    }
    KaeruCard(accent = accent) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.gnss_constellations), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (report.dualFreqDetected) {
                    StatusPill("DUAL-FREQ L1+L5", KaeruTokens.Emerald)
                }
                StatusPill(report.status, accent)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReconAnalyzers.GnssFilter.entries.forEach { f ->
                FilterChip(
                    selected = gnssFilter == f,
                    onClick = { onSelectFilter(f) },
                    label = { Text(f.label, fontSize = 11.sp) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PolarRadarPlot(
                blips = blips,
                sweepAngleDeg = null,
                rings = 3,
                sweepColor = KaeruTokens.Cyan,
                modifier = Modifier.size(136.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (allSats.isEmpty()) {
                    Text(fallbackHint, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                } else {
                    val byConst = allSats.groupingBy { it.constellation }.eachCount()
                    Text(
                        "Visible: ${filteredSats.size}/${allSats.size} · Fix: ${report.usedCount}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        String.format(
                            Locale.US,
                            "C/N0 μ=%.1f σ=%.2f dB-Hz\nElev span: %.0f° · L1:%d L5:%d",
                            report.cn0Mean, report.cn0StdDev, report.elevationSpanDeg, report.l1Count, report.l5Count,
                        ),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (fix != null) {
                        val accStr = fix.accuracyM?.let { String.format(Locale.US, "±%.1fm", it) } ?: "—"
                        val altStr = fix.altitudeM?.let { String.format(Locale.US, "%.0fm", it) } ?: "—"
                        Text(
                            "Fix acc: $accStr · Alt: $altStr",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = KaeruTokens.Cyan,
                        )
                    }
                    Text(
                        byConst.entries.joinToString(" · ") { "${it.key}:${it.value}" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("GPS=Green · GLO=Cyan · GAL=Violet · BDS=Amber", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (allSats.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val byConst = allSats.groupingBy { it.constellation }.eachCount()
            SegmentedBar(
                segments = listOf(
                    BarSegment("GPS", (byConst["GPS"] ?: 0).toFloat(), KaeruTokens.Emerald, "${byConst["GPS"] ?: 0}"),
                    BarSegment("GLO", (byConst["GLONASS"] ?: 0).toFloat(), KaeruTokens.Cyan, "${byConst["GLONASS"] ?: 0}"),
                    BarSegment("GAL", (byConst["Galileo"] ?: 0).toFloat(), KaeruTokens.Violet, "${byConst["Galileo"] ?: 0}"),
                    BarSegment("BDS", (byConst["BeiDou"] ?: 0).toFloat(), KaeruTokens.Amber, "${byConst["BeiDou"] ?: 0}"),
                    BarSegment("Other", allSats.count { it.constellation !in setOf("GPS", "GLONASS", "Galileo", "BeiDou") }.toFloat(), KaeruTokens.SlateMuted),
                ),
            )
        }
        if (report.anomalies.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            report.anomalies.forEach { a ->
                val col = when (a.severity) {
                    ReconAnalyzers.Severity.HIGH -> KaeruTokens.Crimson
                    ReconAnalyzers.Severity.MEDIUM -> KaeruTokens.Amber
                    ReconAnalyzers.Severity.LOW -> KaeruTokens.Cyan
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    StatusPill(a.severity.name, col)
                    StatusPill(a.title, col)
                }
                Text(a.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
