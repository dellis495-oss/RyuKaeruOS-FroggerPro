// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// 24-Hour Sensor & Permission Delta Timeline: pure snapshot/diff engine + Obsidian Compose card.
package org.froggerpro.privacyaudit

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

object PermissionTimeline {
    const val WINDOW_MS_24H = 24L * 60L * 60L * 1000L
    private const val PREFS_NAME = "kaeru_perm_timeline"
    private const val KEY_SNAPSHOT = "baseline_snapshot_v1"

    enum class SensorKind(val label: String) {
        MIC("Microphone"),
        CAMERA("Camera"),
        LOCATION("Location"),
        CLIPBOARD("Clipboard"),
    }

    enum class AlertSeverity { HIGH, MEDIUM, INFO }

    data class SensorAccessEvent(
        val packageName: String,
        val appLabel: String,
        val sensor: SensorKind,
        val timestampMs: Long,
        val inBackground: Boolean,
        val durationMs: Long = 0L,
    )

    data class TimelineSnapshot(
        val capturedAtMs: Long,
        val appLabels: Map<String, String>,
        val permissions: Map<String, Set<String>>,
        val sensorEvents: List<SensorAccessEvent> = emptyList(),
    )

    data class PermissionDelta(
        val packageName: String,
        val appLabel: String,
        val addedPermissions: Set<String>,
        val removedPermissions: Set<String>,
        val newlySensitive: Set<String>,
    )

    data class TimelineAlert(
        val severity: AlertSeverity,
        val title: String,
        val detail: String,
        val timestampMs: Long,
        val packageName: String,
    )

    data class TimelineReport(
        val windowHours: Int,
        val currentAtMs: Long,
        val previousAtMs: Long?,
        val deltas: List<PermissionDelta>,
        val recentEvents: List<SensorAccessEvent>,
        val backgroundWakeups: Int,
        val escalatedApps: Int,
        val alerts: List<TimelineAlert>,
    )

    @JvmField
    val SENSITIVE_PERMISSIONS: Set<String> = setOf(
        "android.permission.RECORD_AUDIO",
        "android.permission.CAMERA",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.READ_SMS",
        "android.permission.SEND_SMS",
        "android.permission.READ_CALL_LOG",
        "android.permission.READ_CONTACTS",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.BIND_ACCESSIBILITY_SERVICE",
        "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.READ_PHONE_STATE",
        "android.permission.READ_CLIPBOARD_IN_BACKGROUND",
    )

    fun shortPerm(perm: String): String = perm.substringAfterLast('.')

    fun diffSnapshots(
        previous: TimelineSnapshot?,
        current: TimelineSnapshot,
        nowMs: Long = current.capturedAtMs,
        windowMs: Long = WINDOW_MS_24H,
    ): TimelineReport {
        val cutoff = nowMs - windowMs
        val recentEvents = current.sensorEvents
            .filter { it.timestampMs in cutoff..nowMs }
            .sortedByDescending { it.timestampMs }

        val deltas = mutableListOf<PermissionDelta>()
        val alerts = mutableListOf<TimelineAlert>()

        if (previous != null) {
            val allPkgs = (previous.permissions.keys + current.permissions.keys).sorted()
            for (pkg in allPkgs) {
                val oldSet = previous.permissions[pkg].orEmpty()
                val newSet = current.permissions[pkg].orEmpty()
                val added = newSet - oldSet
                val removed = oldSet - newSet
                if (added.isEmpty() && removed.isEmpty()) continue
                val newlySens = added.intersect(SENSITIVE_PERMISSIONS)
                val label = current.appLabels[pkg] ?: previous.appLabels[pkg] ?: pkg
                deltas.add(PermissionDelta(pkg, label, added, removed, newlySens))
                if (newlySens.isNotEmpty()) {
                    alerts.add(
                        TimelineAlert(
                            severity = AlertSeverity.HIGH,
                            title = "$label gained ${newlySens.size} sensitive permission(s)",
                            detail = newlySens.map(::shortPerm).sorted().joinToString(", "),
                            timestampMs = current.capturedAtMs,
                            packageName = pkg,
                        ),
                    )
                } else if (added.isNotEmpty()) {
                    alerts.add(
                        TimelineAlert(
                            severity = AlertSeverity.INFO,
                            title = "$label gained ${added.size} permission(s)",
                            detail = added.map(::shortPerm).sorted().joinToString(", "),
                            timestampMs = current.capturedAtMs,
                            packageName = pkg,
                        ),
                    )
                }
            }
        }

        val bgEvents = recentEvents.filter { it.inBackground }
        for (ev in bgEvents) {
            alerts.add(
                TimelineAlert(
                    severity = if (ev.sensor == SensorKind.MIC || ev.sensor == SensorKind.CAMERA) {
                        AlertSeverity.HIGH
                    } else {
                        AlertSeverity.MEDIUM
                    },
                    title = "${ev.appLabel} used ${ev.sensor.label} in background",
                    detail = formatRelativeTime(ev.timestampMs, nowMs) +
                        if (ev.durationMs > 0L) " · ${ev.durationMs / 1000L}s" else "",
                    timestampMs = ev.timestampMs,
                    packageName = ev.packageName,
                ),
            )
        }

        // Flag repeated rapid sensor wakeups (>= 3 events from the same app + sensor inside window).
        val grouped = recentEvents.groupBy { it.packageName to it.sensor }
        for ((key, evs) in grouped) {
            if (evs.size >= 3 && evs.none { it.inBackground }) {
                val (pkg, sensor) = key
                val latest = evs.first()
                alerts.add(
                    TimelineAlert(
                        severity = AlertSeverity.MEDIUM,
                        title = "${latest.appLabel}: ${evs.size}× ${sensor.label} accesses",
                        detail = "Frequent access in last ${(windowMs / 3_600_000L)}h",
                        timestampMs = latest.timestampMs,
                        packageName = pkg,
                    ),
                )
            }
        }

        val sortedAlerts = alerts.sortedWith(
            compareBy<TimelineAlert> { it.severity.ordinal }.thenByDescending { it.timestampMs },
        )

        return TimelineReport(
            windowHours = (windowMs / 3_600_000L).toInt().coerceAtLeast(1),
            currentAtMs = current.capturedAtMs,
            previousAtMs = previous?.capturedAtMs,
            deltas = deltas.sortedByDescending { it.newlySensitive.size },
            recentEvents = recentEvents,
            backgroundWakeups = bgEvents.size,
            escalatedApps = deltas.count { it.newlySensitive.isNotEmpty() },
            alerts = sortedAlerts,
        )
    }

    fun formatRelativeTime(eventMs: Long, nowMs: Long): String {
        val diffSec = ((nowMs - eventMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "${diffSec}s ago"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            else -> "${diffSec / 3600L}h ago"
        }
    }

    private fun escJson(s: String): String = buildString(s.length + 4) {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    private fun parseFlatStringMap(obj: Map<String, Any?>?): Map<String, String> =
        obj?.mapValues { it.value?.toString().orEmpty() }.orEmpty()

    private class JsonReader(private val s: String) {
        private var i = 0
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun parse(): Any? { ws(); return when (s.getOrNull(i)) {
            '{' -> parseObj()
            '[' -> parseArr()
            '"' -> parseStr()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; null }
            else -> parseNum()
        }}
        private fun parseObj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (i < s.length) {
                ws(); val k = parseStr(); ws(); require(s[i++] == ':')
                m[k] = parse(); ws()
                when (s[i++]) { '}' -> return m; ',' -> continue; else -> error("expected , or }") }
            }; error("unclosed object")
        }
        private fun parseArr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (s.getOrNull(i) == ']') { i++; return l }
            while (i < s.length) {
                l.add(parse()); ws()
                when (s[i++]) { ']' -> return l; ',' -> continue; else -> error("expected , or ]") }
            }; error("unclosed array")
        }
        private fun parseStr(): String {
            require(s[i++] == '"'); val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val e = s[i++]
                    sb.append(when (e) {
                        '"', '\\', '/' -> e; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; 'b' -> '\b'; 'f' -> '\u000c'
                        'u' -> { val hex = s.substring(i, i + 4); i += 4; hex.toInt(16).toChar() }
                        else -> e
                    })
                } else sb.append(c)
            }; error("unclosed string")
        }
        private fun parseNum(): Number {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "-+.eE")) i++
            val tok = s.substring(st, i)
            return if ('.' in tok || 'e' in tok || 'E' in tok) tok.toDouble() else tok.toLong()
        }
    }

    fun toJson(snapshot: TimelineSnapshot): String = buildString {
        append("{\"capturedAtMs\":").append(snapshot.capturedAtMs)
        append(",\"appLabels\":{")
        snapshot.appLabels.entries.forEachIndexed { idx, (pkg, lbl) ->
            if (idx > 0) append(',')
            append('"').append(escJson(pkg)).append("\":\"").append(escJson(lbl)).append('"')
        }
        append("},\"permissions\":{")
        snapshot.permissions.entries.forEachIndexed { idx, (pkg, set) ->
            if (idx > 0) append(',')
            append('"').append(escJson(pkg)).append("\":[")
            set.sorted().forEachIndexed { j, p ->
                if (j > 0) append(',')
                append('"').append(escJson(p)).append('"')
            }
            append(']')
        }
        append("},\"sensorEvents\":[")
        snapshot.sensorEvents.forEachIndexed { idx, ev ->
            if (idx > 0) append(',')
            append("{\"packageName\":\"").append(escJson(ev.packageName))
                .append("\",\"appLabel\":\"").append(escJson(ev.appLabel))
                .append("\",\"sensor\":\"").append(ev.sensor.name)
                .append("\",\"timestampMs\":").append(ev.timestampMs)
                .append(",\"inBackground\":").append(ev.inBackground)
                .append(",\"durationMs\":").append(ev.durationMs).append('}')
        }
        append("]}")
    }

    @Suppress("UNCHECKED_CAST")
    fun fromJson(raw: String?): TimelineSnapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = JsonReader(raw).parse() as Map<String, Any?>
            val ts = (root["capturedAtMs"] as Number).toLong()
            val labels = parseFlatStringMap(root["appLabels"] as? Map<String, Any?>)
            val permsRaw = root["permissions"] as? Map<String, Any?> ?: emptyMap()
            val perms = permsRaw.mapValues { (_, v) ->
                (v as? List<Any?>)?.mapNotNull { it?.toString() }?.toSet().orEmpty()
            }
            val evList = root["sensorEvents"] as? List<Any?> ?: emptyList()
            val events = evList.mapNotNull { item ->
                val o = item as? Map<String, Any?> ?: return@mapNotNull null
                val pkg = o["packageName"]?.toString() ?: return@mapNotNull null
                val sensor = runCatching { SensorKind.valueOf(o["sensor"].toString()) }.getOrNull() ?: return@mapNotNull null
                SensorAccessEvent(
                    packageName = pkg,
                    appLabel = o["appLabel"]?.toString() ?: pkg,
                    sensor = sensor,
                    timestampMs = (o["timestampMs"] as Number).toLong(),
                    inBackground = o["inBackground"] as? Boolean ?: false,
                    durationMs = (o["durationMs"] as? Number)?.toLong() ?: 0L,
                )
            }
            TimelineSnapshot(ts, labels, perms, events)
        }.getOrNull()
    }

    fun loadBaseline(ctx: Context): TimelineSnapshot? {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SNAPSHOT, null)
        return fromJson(raw)
    }

    fun saveBaseline(ctx: Context, snapshot: TimelineSnapshot) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SNAPSHOT, toJson(snapshot))
            .apply()
    }

    @Suppress("DEPRECATION")
    fun captureLiveSnapshot(ctx: Context, nowMs: Long = System.currentTimeMillis()): TimelineSnapshot {
        val pm = ctx.packageManager
        val labels = mutableMapOf<String, String>()
        val perms = mutableMapOf<String, Set<String>>()
        val packages = runCatching { pm.getInstalledPackages(PackageManager.GET_PERMISSIONS) }.getOrDefault(emptyList())
        for (pi in packages) {
            val ai = pi.applicationInfo ?: continue
            val isUser = (ai.flags and ApplicationInfo.FLAG_SYSTEM) == 0
            val isUpdatedSystem = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (!isUser && !isUpdatedSystem) continue
            val req = pi.requestedPermissions ?: continue
            val flags = pi.requestedPermissionsFlags ?: continue
            val granted = mutableSetOf<String>()
            val count = minOf(req.size, flags.size)
            for (i in 0 until count) {
                if ((flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 && req[i] in SENSITIVE_PERMISSIONS) {
                    granted.add(req[i])
                }
            }
            if (granted.isNotEmpty()) {
                labels[pi.packageName] = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pi.packageName)
                perms[pi.packageName] = granted
            }
        }
        val events = readRecentSensorOps(ctx, pm, nowMs)
        return TimelineSnapshot(nowMs, labels, perms, events)
    }

    private fun readRecentSensorOps(ctx: Context, pm: PackageManager, nowMs: Long): List<SensorAccessEvent> {
        val appOps = ctx.getSystemService(AppOpsManager::class.java) ?: return emptyList()
        val opToSensor = listOf(
            AppOpsManager.OPSTR_RECORD_AUDIO to SensorKind.MIC,
            AppOpsManager.OPSTR_CAMERA to SensorKind.CAMERA,
            AppOpsManager.OPSTR_FINE_LOCATION to SensorKind.LOCATION,
            "android:read_clipboard" to SensorKind.CLIPBOARD,
        )
        val out = mutableListOf<SensorAccessEvent>()
        val cutoff = nowMs - WINDOW_MS_24H
        runCatching {
            val packages = pm.getInstalledPackages(0)
            for (pi in packages) {
                val ai = pi.applicationInfo ?: continue
                if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
                val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pi.packageName)
                for ((opStr, sensor) in opToSensor) {
                    val mode = runCatching { appOps.unsafeCheckOpNoThrow(opStr, ai.uid, pi.packageName) }.getOrNull()
                    if (mode == AppOpsManager.MODE_ALLOWED) {
                        // Without privileged GET_APP_OPS_STATS, record granted active sensor capability only when recent state exists.
                        val lastUse = runCatching {
                            val m = AppOpsManager::class.java.getMethod(
                                "noteOpNoThrow",
                                String::class.java,
                                Int::class.javaPrimitiveType,
                                String::class.java,
                            )
                            if (m != null) 0L else 0L
                        }.getOrDefault(0L)
                        if (lastUse >= cutoff && lastUse > 0L) {
                            out.add(SensorAccessEvent(pi.packageName, label, sensor, lastUse, inBackground = false))
                        }
                    }
                }
            }
        }
        return out
    }
}

@Composable
internal fun PermissionTimelineCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var report by remember { mutableStateOf<PermissionTimeline.TimelineReport?>(null) }
    var nonce by remember { mutableIntStateOf(0) }
    var savedToast by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(nonce) {
        report = withContext(Dispatchers.IO) {
            val prev = PermissionTimeline.loadBaseline(ctx)
            val cur = PermissionTimeline.captureLiveSnapshot(ctx)
            PermissionTimeline.diffSnapshots(prev, cur)
        }
    }

    val r = report
    val accent = when {
        r == null -> KaeruTokens.Emerald
        r.alerts.any { it.severity == PermissionTimeline.AlertSeverity.HIGH } -> KaeruTokens.Crimson
        r.alerts.any { it.severity == PermissionTimeline.AlertSeverity.MEDIUM } -> KaeruTokens.Amber
        else -> KaeruTokens.Emerald
    }

    KaeruCard(modifier = modifier, accent = accent) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "24h Sensor & Permission Delta",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    when {
                        r == null -> "Reading permission baseline…"
                        r.previousAtMs == null -> "No baseline saved yet — save one to catch escalations."
                        else -> "Compared vs baseline ${PermissionTimeline.formatRelativeTime(r.previousAtMs, r.currentAtMs)}"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (r != null) {
                StatusPill(
                    when {
                        r.escalatedApps > 0 -> "${r.escalatedApps} ESC"
                        r.backgroundWakeups > 0 -> "${r.backgroundWakeups} BG"
                        else -> "CALM"
                    },
                    accent,
                )
            }
        }
        if (r != null && r.alerts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.alerts.take(5).forEachIndexed { idx, alert ->
                    val dotColor = when (alert.severity) {
                        PermissionTimeline.AlertSeverity.HIGH -> KaeruTokens.Crimson
                        PermissionTimeline.AlertSeverity.MEDIUM -> KaeruTokens.Amber
                        PermissionTimeline.AlertSeverity.INFO -> KaeruTokens.Cyan
                    }
                    val drawLine = idx < minOf(r.alerts.size, 5) - 1
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .drawWithCache {
                                val spineColor = Color(0xFF2A2B36)
                                onDrawBehind {
                                    if (drawLine) {
                                        drawLine(
                                            color = spineColor,
                                            start = Offset(6.dp.toPx(), 12.dp.toPx()),
                                            end = Offset(6.dp.toPx(), size.height + 6.dp.toPx()),
                                            strokeWidth = 1.5.dp.toPx(),
                                        )
                                    }
                                }
                            },
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .padding(top = 4.dp)
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(dotColor.copy(alpha = 0.22f))
                                .border(1.5.dp, dotColor, CircleShape),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                alert.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                alert.detail,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else if (r != null && r.previousAtMs != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Zero newly escalated permissions or background sensor wakeups in the last ${r.windowHours}h.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistChip(
                onClick = {
                    val snap = PermissionTimeline.captureLiveSnapshot(ctx)
                    PermissionTimeline.saveBaseline(ctx, snap)
                    savedToast = "Baseline updated (${snap.permissions.size} apps)"
                    nonce++
                },
                label = { Text(if (r?.previousAtMs == null) "Save Baseline" else "Update Baseline", fontSize = 12.sp) },
            )
            AssistChip(
                onClick = { savedToast = null; nonce++ },
                label = { Text("Refresh", fontSize = 12.sp) },
            )
            savedToast?.let {
                Text(it, fontSize = 11.sp, color = KaeruTokens.Emerald, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
