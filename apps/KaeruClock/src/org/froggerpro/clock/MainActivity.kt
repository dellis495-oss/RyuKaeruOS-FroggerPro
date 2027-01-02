// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.clock

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings as SettingsIcon
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Timer as WatchIcon
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle as ChronoTextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.froggerpro.clock.core.Alarm
import org.froggerpro.clock.core.Run
import org.froggerpro.clock.core.Say
import org.froggerpro.clock.core.Watch
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruColors
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.SectionCard
import org.froggerpro.common.StatusPill

enum class Tab { ALARMS, WORLD, TIMERS, WATCH }

class MainActivity : ComponentActivity() {
    internal var tab by mutableStateOf(Tab.ALARMS)
    internal var editing by mutableStateOf<Alarm?>(null)
    internal var settings by mutableStateOf(false)
    internal var mayShow by mutableStateOf(true)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        check()
        // After a second "no" Android stops asking.
        if (!ok && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }
    private val askPower = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var onSound: ((String) -> Unit)? = null
    private val pick = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            val uri = r.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            onSound?.invoke(if (uri == null) "-" else if (RingtoneManager.isDefault(uri)) "" else uri.toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Clock.load(this)
        if (savedInstanceState == null) take(intent) else tab = Tab.entries[savedInstanceState.getInt("tab")]
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize(), color = KaeruTokens.Obsidian) { App(this) } } }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab.ordinal) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    override fun onStart() { super.onStart(); check() }

    private fun take(i: Intent) {
        when (i.action) { "alarms" -> tab = Tab.ALARMS; "timers" -> tab = Tab.TIMERS; "watch" -> tab = Tab.WATCH; "new" -> { tab = Tab.ALARMS; editing = fresh() } }
        setIntent(Intent(Intent.ACTION_MAIN))
    }

    private fun check() {
        val n = getSystemService(NotificationManager::class.java)
        mayShow = n.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 34 || n.canUseFullScreenIntent())
    }

    internal fun allow() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (Build.VERSION.SDK_INT >= 34) go(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", packageName, null)))
    }

    internal fun fresh(): Alarm = LocalTime.now().plusHours(1).let { Alarm(0, it.hour, 0) }

    internal fun save(a: Alarm) {
        val n = Clock.set(if (a.id == 0) a.copy(id = Clock.newId()) else a)
        editing = null
        say("Rings in ${Say.until(n.next - System.currentTimeMillis())}")
        if (!mayShow) allow()
        else if (runCatching { packageManager.getPackageInfo("com.qualcomm.qti.poweroffalarm", 0) }.isSuccess && checkSelfPermission(POWER) != PackageManager.PERMISSION_GRANTED && Clock.first("askedPower")) askPower.launch(POWER)
    }

    internal fun chooseSound(now: String, then: (String) -> Unit) {
        onSound = then
        val usual = Settings.System.DEFAULT_ALARM_ALERT_URI
        runCatching {
            pick.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, usual).putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, when (now) { "-" -> null; "" -> usual; else -> Uri.parse(now) }))
        }.onFailure { say("No app can do this") }
    }

    internal fun go(i: Intent) { runCatching { startActivity(i) }.onFailure { say("No app can do this") } }
    internal fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private companion object { const val POWER = "org.codeaurora.permission.POWER_OFF_ALARM" }
}

@Composable
private fun App(a: MainActivity) {
    a.editing?.let { EditScreen(a, it); return }
    if (a.settings) { SettingsScreen(a); return }

    val activeAlarms = Clock.alarms.count { it.on }
    val activeTimers = Clock.timers.count { it.run == Run.RUNNING || it.run == Run.RINGING }
    val watchRunning = Clock.watch.run
    val navItems = remember(activeTimers, watchRunning) {
        listOf(
            KaeruNavItem("Alarms", Icons.Outlined.Alarm, Icons.Filled.Alarm),
            KaeruNavItem("World", Icons.Outlined.Language, Icons.Filled.Language),
            KaeruNavItem("Timers", Icons.Outlined.HourglassEmpty, Icons.Filled.HourglassEmpty, badgeCount = activeTimers),
            KaeruNavItem("Stopwatch", Icons.Outlined.WatchIcon, Icons.Filled.Timer, badgeCount = if (watchRunning) 1 else 0),
        )
    }
    val title = when (a.tab) {
        Tab.ALARMS -> "Alarms"
        Tab.WORLD -> "World Clock"
        Tab.TIMERS -> "Timers"
        Tab.WATCH -> "Stopwatch"
    }
    val subtitle = when (a.tab) {
        Tab.ALARMS -> if (activeAlarms == 0) "No active alarms" else "$activeAlarms active ${if (activeAlarms == 1) "alarm" else "alarms"}"
        Tab.WORLD -> ZoneId.systemDefault().id.replace('_', ' ')
        Tab.TIMERS -> if (activeTimers == 0) "Countdown & presets" else "$activeTimers running"
        Tab.WATCH -> if (watchRunning) "Chronograph running" else if (Clock.watch.before > 0) "Paused" else "Precision chronograph"
    }
    val icon = when (a.tab) {
        Tab.ALARMS -> Icons.Outlined.Alarm
        Tab.WORLD -> Icons.Outlined.Language
        Tab.TIMERS -> Icons.Outlined.HourglassEmpty
        Tab.WATCH -> Icons.Outlined.WatchIcon
    }

    Column(Modifier.fillMaxSize().background(KaeruTokens.Obsidian)) {
        KaeruTopBar(
            title = title,
            subtitle = subtitle,
            icon = icon,
            liveDot = activeTimers > 0 || watchRunning || Ring.now.isNotEmpty(),
            actions = {
                IconButton(onClick = { a.settings = true }) {
                    Icon(Icons.Outlined.SettingsIcon, contentDescription = "Settings", tint = KaeruTokens.TextSecondary)
                }
            },
        )
        if (!a.mayShow) {
            Warning("Alarms can't show on the screen yet. Tap to allow it.") { a.allow() }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (a.tab) {
                Tab.ALARMS -> Alarms(a)
                Tab.WORLD -> World(a)
                Tab.TIMERS -> Timers(a)
                Tab.WATCH -> WatchScreen()
            }
        }
        KaeruNavBar(
            items = navItems,
            selectedIndex = a.tab.ordinal,
            onSelect = { a.tab = Tab.entries[it] },
        )
    }
}

@Composable
private fun Warning(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        KaeruCard(accent = KaeruTokens.Amber, onClick = onClick) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = KaeruTokens.Amber, modifier = Modifier.size(20.dp))
                Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = KaeruTokens.TextPrimary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The time now, renewed when it changes: every second, or more often for running hundredths. */
@Composable
private fun now(every: Long = 1000): Long = produceState(System.currentTimeMillis(), every) {
    while (true) {
        value = System.currentTimeMillis()
        delay(every - value % every)
    }
}.value

// ---- alarms ----

private val week: List<DayOfWeek> get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek.let { f -> List(7) { f.plus(it.toLong()) } }
private fun bit(d: DayOfWeek) = 1 shl (d.value - 1)
private fun short(d: DayOfWeek) = d.getDisplayName(ChronoTextStyle.SHORT, Locale.getDefault())
private fun narrow(d: DayOfWeek) = d.getDisplayName(ChronoTextStyle.NARROW, Locale.getDefault())

@Composable
private fun Alarms(a: MainActivity) = Box(Modifier.fillMaxSize()) {
    val list = Clock.alarms
    val t = now()
    val ringingIds = Ring.ringing("alarm")
    Column(Modifier.fillMaxSize()) {
        // An alarm nobody can hear is worse than none.
        val quiet = remember(t / 2000) { a.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) == 0 }
        if (quiet && list.any { it.on }) {
            Warning("The alarm volume is off. Tap to change it.") { a.go(Intent(Settings.Panel.ACTION_VOLUME)) }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(20.dp), Alignment.Center) {
                EmptyStateCard(
                    icon = Icons.Outlined.Alarm,
                    title = "No Alarms Set",
                    subtitle = "Schedule repeating or one-time alarms that ring even above the lock screen.",
                    actionLabel = "New alarm",
                    onAction = { a.editing = a.fresh() },
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, { it.id }) { x ->
                    val isRinging = x.id in ringingIds
                    val cardAccent = when {
                        isRinging -> KaeruTokens.Crimson
                        x.on && x.snooze > 0 -> KaeruTokens.Amber
                        x.on -> KaeruTokens.Emerald
                        else -> null
                    }
                    KaeruCard(accent = cardAccent, onClick = { a.editing = x }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = clockText(a, x.hour, x.minute),
                                        fontSize = 40.sp,
                                        lineHeight = 44.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (x.on) KaeruTokens.TextPrimary else KaeruTokens.TextMuted,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    when {
                                        isRinging -> StatusPill("RINGING NOW", KaeruTokens.Crimson)
                                        x.on && x.snooze > 0 -> StatusPill("SNOOZED · ${Say.until(x.due - t)}", KaeruTokens.Amber)
                                        x.on -> StatusPill("IN ${Say.until(x.due - t)}", KaeruTokens.Emerald)
                                        else -> StatusPill("OFF", KaeruTokens.TextMuted)
                                    }
                                    if (x.on && x.skip > t) {
                                        StatusPill("SKIPPED NEXT", KaeruTokens.Amber)
                                    }
                                    if (x.days == 0 && x.on) {
                                        val whenDay = if (Instant.ofEpochMilli(x.next).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()) "Today" else "Tomorrow"
                                        StatusPill(whenDay, KaeruTokens.SlateMuted)
                                    }
                                }
                                if (x.label.isNotBlank()) {
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        text = x.label,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (x.on) KaeruTokens.TextSecondary else KaeruTokens.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Switch(
                                checked = x.on,
                                onCheckedChange = { on ->
                                    if (on) {
                                        val n = Clock.set(x)
                                        a.say("Rings in ${Say.until(n.next - System.currentTimeMillis())}")
                                        if (!a.mayShow) a.allow()
                                    } else {
                                        Clock.off(x)
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = KaeruColors.onPrimary,
                                    checkedTrackColor = KaeruTokens.Emerald,
                                    uncheckedThumbColor = KaeruTokens.TextSecondary,
                                    uncheckedTrackColor = KaeruTokens.SurfaceHighest,
                                    uncheckedBorderColor = KaeruTokens.BorderSubtle,
                                ),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                for (d in week) {
                                    val dayActive = x.days and bit(d) != 0
                                    val chipBg = when {
                                        dayActive && x.on -> KaeruTokens.ActivePill
                                        dayActive -> KaeruTokens.SurfaceElevated
                                        else -> KaeruTokens.Obsidian
                                    }
                                    val chipBorder = when {
                                        dayActive && x.on -> KaeruTokens.Emerald.copy(alpha = 0.65f)
                                        dayActive -> KaeruTokens.BorderSubtle
                                        else -> KaeruTokens.BorderSubtle.copy(alpha = 0.55f)
                                    }
                                    val chipText = when {
                                        dayActive && x.on -> KaeruTokens.EmeraldGlow
                                        dayActive -> KaeruTokens.TextSecondary
                                        else -> KaeruTokens.TextMuted.copy(alpha = 0.65f)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(chipBg)
                                            .border(1.dp, chipBorder, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = narrow(d),
                                            fontSize = 11.sp,
                                            fontWeight = if (dayActive) FontWeight.Bold else FontWeight.Medium,
                                            color = chipText,
                                        )
                                    }
                                }
                            }
                            if (x.on && x.days != 0 && x.snooze == 0L) {
                                TextButton(
                                    onClick = { Clock.skip(x) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        if (x.skip > t) "Restore next" else "Skip next",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (x.skip > t) KaeruTokens.Amber else KaeruTokens.TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (list.isNotEmpty()) {
        FloatingActionButton(
            onClick = { a.editing = a.fresh() },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = CircleShape,
            containerColor = KaeruTokens.Emerald,
            contentColor = KaeruColors.onPrimary,
        ) {
            Icon(Icons.Outlined.Add, contentDescription = "New alarm")
        }
    }
}

private fun clockText(a: MainActivity, hour: Int, minute: Int): String = LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(a)) "HH:mm" else "h:mm a"))

@Composable
private fun soundName(a: MainActivity, sound: String): String = produceState("", sound) {
    value = if (sound == "-") "Silent" else withContext(Dispatchers.IO) { runCatching { RingtoneManager.getRingtone(a, if (sound.isEmpty()) Settings.System.DEFAULT_ALARM_ALERT_URI else Uri.parse(sound))?.getTitle(a) }.getOrNull() } ?: "Alarm sound"
}.value

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditScreen(a: MainActivity, old: Alarm) {
    var x by remember(old) { mutableStateOf(old) }
    val time = rememberTimePickerState(old.hour, old.minute, DateFormat.is24HourFormat(a))
    var typing by remember { mutableStateOf(false) }
    BackHandler { a.editing = null }
    Column(Modifier.fillMaxSize().background(KaeruTokens.Obsidian).safeDrawingPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ a.editing = null }) { Icon(Icons.Outlined.Close, "Cancel", tint = KaeruTokens.TextSecondary) }
            Text(if (old.id == 0) "New alarm" else "Edit alarm", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = KaeruTokens.TextPrimary)
            Button(
                onClick = { a.save(x.copy(hour = time.hour, minute = time.minute)) },
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruColors.onPrimary),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KaeruCard(accent = KaeruTokens.Emerald) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (typing) TimeInput(time, Modifier.padding(top = 6.dp)) else TimePicker(time, Modifier.padding(top = 6.dp))
                    TextButton({ typing = !typing }) {
                        Text(if (typing) "Switch to dial" else "Type the time", color = KaeruTokens.EmeraldGlow)
                    }
                }
            }
            SectionCard(title = "Repeat") {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    for (d in week) {
                        val on = x.days and bit(d) != 0
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (on) KaeruTokens.Emerald else KaeruTokens.Obsidian)
                                .border(1.dp, if (on) KaeruTokens.EmeraldGlow else KaeruTokens.BorderSubtle, CircleShape)
                                .clickable(onClickLabel = d.getDisplayName(ChronoTextStyle.FULL, Locale.getDefault())) { x = x.copy(days = x.days xor bit(d)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                short(d).take(2),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (on) KaeruColors.onPrimary else KaeruTokens.TextSecondary,
                            )
                        }
                    }
                }
            }
            KaeruCard {
                OutlinedTextField(x.label, { x = x.copy(label = it.replace('\n', ' ').take(200)) }, Modifier.fillMaxWidth(), label = { Text("Label") }, singleLine = true)
                Spacer(Modifier.height(6.dp))
                Line("Alarm sound", soundName(a, x.sound)) { a.chooseSound(x.sound) { x = x.copy(sound = it) } }
                Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Vibrate", Modifier.weight(1f), fontWeight = FontWeight.Medium, color = KaeruTokens.TextPrimary)
                    Switch(
                        checked = x.vibrate,
                        onCheckedChange = { x = x.copy(vibrate = it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = KaeruColors.onPrimary, checkedTrackColor = KaeruTokens.Emerald),
                    )
                }
            }
            if (old.id != 0) {
                TextButton({ Clock.delete(old); a.editing = null }, Modifier.padding(vertical = 4.dp)) {
                    Text("Delete alarm", color = KaeruTokens.Crimson, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun Line(title: String, below: String, onClick: () -> Unit) = Column(
    modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .clickable(onClick = onClick)
        .padding(vertical = 10.dp),
) {
    Text(title, fontWeight = FontWeight.Medium, color = KaeruTokens.TextPrimary)
    Spacer(Modifier.height(2.dp))
    Text(below, fontSize = 12.5.sp, color = KaeruTokens.TextSecondary)
}

// ---- cities ----

private class City(val id: String, val name: String, val region: String)

private fun cities(): List<City> {
    val names = android.icu.text.TimeZoneNames.getInstance(Locale.getDefault())
    return ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") && !it.startsWith("US/") }.map { id ->
        City(id, names.getExemplarLocationName(id) ?: id.substringAfterLast('/').replace('_', ' '), id.substringBefore('/'))
    }.distinctBy { it.name to it.region }.sortedBy { it.name }
}

private fun dayRelation(zone: ZonedDateTime, here: ZonedDateTime): String = when (zone.toLocalDate().compareTo(here.toLocalDate()).coerceIn(-1, 1)) {
    1 -> "Tomorrow"
    -1 -> "Yesterday"
    else -> "Today"
}

private fun offsetBadge(zone: ZonedDateTime, here: ZonedDateTime): Pair<String, Color> {
    val m = (zone.offset.totalSeconds - here.offset.totalSeconds) / 60
    if (m == 0) return "SAME TIME" to KaeruTokens.SlateMuted
    val sign = if (m > 0) "+" else "-"
    val hours = abs(m) / 60
    val mins = abs(m) % 60
    val text = if (mins == 0) "${sign}${hours} h" else "${sign}${hours}:%02d h".format(mins)
    return text to (if (m > 0) KaeruTokens.Emerald else KaeruTokens.Cyan)
}

@Composable
private fun World(a: MainActivity) {
    var adding by remember { mutableStateOf(false) }
    val all by produceState(emptyList<City>()) { value = withContext(Dispatchers.IO) { runCatching { cities() }.getOrDefault(emptyList()) } }
    val t = Instant.ofEpochMilli(now())
    val here = t.atZone(ZoneId.systemDefault())
    if (adding) {
        var words by remember { mutableStateOf("") }
        BackHandler { adding = false }
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = { adding = false }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = KaeruTokens.TextSecondary)
                }
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Search city or timezone") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = KaeruTokens.TextSecondary) },
                    singleLine = true,
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(all.filter { words.isBlank() || it.name.contains(words.trim(), true) || it.id.replace('_', ' ').contains(words.trim(), true) }, { it.id }) { c ->
                    KaeruCard(onClick = { if (c.id !in Clock.zones) Clock.keepZones(Clock.zones + c.id); adding = false }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary)
                            StatusPill(c.region, KaeruTokens.SlateMuted)
                        }
                    }
                }
            }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                KaeruCard(accent = KaeruTokens.Emerald) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithCache {
                                val glow = Brush.radialGradient(
                                    colors = listOf(KaeruTokens.Emerald.copy(alpha = 0.14f), Color.Transparent),
                                    center = Offset(size.width * 0.5f, size.height * 0.35f),
                                    radius = size.maxDimension * 0.7f,
                                )
                                onDrawBehind { drawRect(glow) }
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            StatusPill("LOCAL · ${here.format(DateTimeFormatter.ofPattern("zzz · XXX"))}", KaeruTokens.Emerald)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = here.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(a)) "HH:mm:ss" else "h:mm:ss a")),
                                fontSize = 48.sp,
                                lineHeight = 52.sp,
                                fontWeight = FontWeight.Bold,
                                color = KaeruTokens.TextPrimary,
                                maxLines = 1,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = here.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)),
                                fontSize = 13.5.sp,
                                color = KaeruTokens.TextSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            if (Clock.zones.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Outlined.Language,
                        title = "No World Cities Added",
                        subtitle = "Track time zones around the globe with instant offset badges.",
                        actionLabel = "Add a city",
                        onAction = { adding = true },
                    )
                }
            } else {
                items(Clock.zones, { it }) { id ->
                    val there = runCatching { t.atZone(ZoneId.of(id)) }.getOrNull() ?: return@items
                    val cityName = all.firstOrNull { it.id == id }?.name ?: id.substringAfterLast('/').replace('_', ' ')
                    val (offsetText, offsetColor) = offsetBadge(there, here)
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(cityName, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = KaeruTokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(5.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(dayRelation(there, here), fontSize = 12.5.sp, color = KaeruTokens.TextSecondary)
                                    StatusPill(offsetText, offsetColor)
                                }
                            }
                            Text(
                                text = clockText(a, there.hour, there.minute),
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = KaeruTokens.TextPrimary,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(4.dp))
                            IconButton(onClick = { Clock.keepZones(Clock.zones - id) }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Remove", tint = KaeruTokens.TextMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { adding = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = CircleShape,
            containerColor = KaeruTokens.Emerald,
            contentColor = KaeruColors.onPrimary,
        ) {
            Icon(Icons.Outlined.Add, contentDescription = "Add a city")
        }
    }
}

// ---- timers ----

private val QUICK_TIMER_PRESETS = listOf(1, 3, 5, 10, 15, 30)

@Composable
private fun QuickPresetRow(onPickMinutes: (Int) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(QUICK_TIMER_PRESETS) { mins ->
            val shape = remember { RoundedCornerShape(999.dp) }
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(KaeruTokens.CardSheenBrush)
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.36f), shape)
                    .clickable(role = Role.Button) { onPickMinutes(mins) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${mins}m",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = KaeruTokens.EmeraldGlow,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun TimerCountdownRing(
    progress: Float,
    timeText: String,
    accent: Color,
    modifier: Modifier = Modifier.size(116.dp),
) {
    val clamped = progress.coerceIn(0f, 1f)
    val trackColor = KaeruTokens.SurfaceHighest
    val tickOff = KaeruTokens.BorderSubtle.copy(alpha = 0.65f)
    val brightTip = lerp(accent, Color.White, 0.35f)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(4.dp)) {
            val strokeW = 7.dp.toPx()
            val cx = size.width / 2f
            val cy = size.height / 2f
            val center = Offset(cx, cy)
            val radius = (size.minDimension - strokeW) / 2f
            val topLeft = Offset(cx - radius, cy - radius)
            val arcSize = Size(radius * 2f, radius * 2f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.14f), Color.Transparent),
                    center = center,
                    radius = size.minDimension / 2f,
                ),
                radius = size.minDimension / 2f,
                center = center,
            )

            // Subtle dial ticks inside the ring
            val tickOuter = radius - strokeW * 0.72f
            val tickInner = tickOuter - 3.5.dp.toPx()
            for (i in 0 until 24) {
                val deg = i * 15f - 90f
                val rad = deg * PI / 180.0
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                val lit = (i.toFloat() / 24f) <= clamped
                drawLine(
                    color = if (lit) accent.copy(alpha = 0.48f) else tickOff,
                    start = Offset(cx + tickInner * c, cy + tickInner * s),
                    end = Offset(cx + tickOuter * c, cy + tickOuter * s),
                    strokeWidth = if (i % 6 == 0) 1.4.dp.toPx() else 0.9.dp.toPx(),
                )
            }

            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            if (clamped > 0.002f) {
                val sweep = 360f * clamped
                drawArc(
                    color = accent.copy(alpha = 0.22f),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW + 6.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
                val tipRad = (-90f + sweep) * PI / 180.0
                val tip = Offset(cx + radius * cos(tipRad).toFloat(), cy + radius * sin(tipRad).toFloat())
                drawCircle(brightTip, radius = 3.2.dp.toPx(), center = tip)
            }
        }
        Text(
            text = timeText,
            fontSize = if (timeText.length > 5) 16.sp else 21.sp,
            fontWeight = FontWeight.Bold,
            color = if (accent == KaeruTokens.Crimson) KaeruTokens.Crimson else KaeruTokens.TextPrimary,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun Timers(a: MainActivity) {
    var adding by remember { mutableStateOf(false) }
    val list = Clock.timers
    val startQuick: (Int) -> Unit = { mins ->
        Clock.addTimer(mins * 60_000L, "$mins min")
        adding = false
        if (!a.mayShow) a.allow()
    }
    if (adding || list.isEmpty()) {
        NewTimer(
            canLeave = list.isNotEmpty(),
            onCancel = { adding = false },
            onQuickPreset = startQuick,
        ) { ms, label ->
            Clock.addTimer(ms, label)
            adding = false
            if (!a.mayShow) a.allow()
        }
        return
    }
    now(200)
    val times = Clock.times()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("QUICK LAUNCH", fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = KaeruTokens.TextMuted)
                    QuickPresetRow(onPickMinutes = startQuick)
                }
            }
            items(list, { it.id }) { t ->
                val left = t.left(times)
                val progress = (left.toFloat() / maxOf(t.total, left, 1L)).coerceIn(0f, 1f)
                val accent = when (t.run) {
                    Run.RINGING -> KaeruTokens.Crimson
                    Run.RUNNING -> KaeruTokens.Emerald
                    Run.PAUSED -> KaeruTokens.Amber
                    Run.STOPPED -> KaeruTokens.SlateMuted
                }
                val stateLabel = when (t.run) {
                    Run.RINGING -> "RINGING"
                    Run.RUNNING -> "RUNNING"
                    Run.PAUSED -> "PAUSED"
                    Run.STOPPED -> "READY"
                }
                KaeruCard(accent = if (t.run == Run.STOPPED) null else accent) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TimerCountdownRing(
                            progress = if (t.run == Run.RINGING) 1f else progress,
                            timeText = Say.left(left),
                            accent = accent,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = t.label.ifBlank { "Timer · ${Say.left(t.total)}" },
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = KaeruTokens.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    StatusPill(stateLabel, accent)
                                }
                                IconButton(
                                    onClick = { Clock.change(t.id) { null } },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Delete timer", tint = KaeruTokens.TextMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                when (t.run) {
                                    Run.RINGING -> TimerActionPill("Stop", Icons.Outlined.Stop, KaeruTokens.Crimson, solid = true) { Clock.stopTimer(t.id) }
                                    Run.RUNNING -> TimerActionPill("Pause", Icons.Outlined.Pause, KaeruTokens.Amber, solid = false) { Clock.change(t.id) { it.pause(Clock.times()) } }
                                    else -> TimerActionPill(if (t.run == Run.PAUSED) "Resume" else "Start", Icons.Outlined.PlayArrow, KaeruTokens.Emerald, solid = true) { Clock.change(t.id) { it.start(Clock.times()) } }
                                }
                                TimerActionPill("+1m", null, KaeruTokens.TextSecondary, solid = false) { Clock.change(t.id) { it.more(Clock.times()) } }
                                if (t.run == Run.PAUSED || t.run == Run.RUNNING) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(KaeruTokens.SurfaceElevated)
                                            .border(1.dp, KaeruTokens.BorderSubtle, CircleShape)
                                            .clickable(role = Role.Button, onClickLabel = "Reset") { Clock.change(t.id) { it.reset() } },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = "Reset", tint = KaeruTokens.TextSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { adding = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = CircleShape,
            containerColor = KaeruTokens.Emerald,
            contentColor = KaeruColors.onPrimary,
        ) {
            Icon(Icons.Outlined.Add, contentDescription = "New timer")
        }
    }
}

@Composable
private fun TimerActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    accent: Color,
    solid: Boolean,
    onClick: () -> Unit,
) {
    val shape = remember { RoundedCornerShape(999.dp) }
    val bg = if (solid) accent else accent.copy(alpha = 0.14f)
    val fg = if (solid && accent == KaeruTokens.Emerald) KaeruColors.onPrimary else if (solid) Color.White else accent
    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, accent.copy(alpha = if (solid) 0.7f else 0.36f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}

/** Digits come in from the right, as on a microwave: 1, 3, 0 is a minute and a half. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewTimer(
    canLeave: Boolean,
    onCancel: () -> Unit,
    onQuickPreset: (Int) -> Unit,
    onStart: (Long, String) -> Unit,
) {
    var d by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    BackHandler(canLeave) { onCancel() }
    val p = d.padStart(6, '0')
    val ms = (p.substring(0, 2).toLong() * 3600 + p.substring(2, 4).toLong() * 60 + p.substring(4).toLong()) * 1000
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("QUICK PRESETS", fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = KaeruTokens.TextMuted)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (mins in QUICK_TIMER_PRESETS) {
                    val shape = remember { RoundedCornerShape(999.dp) }
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(KaeruTokens.CardSheenBrush)
                            .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), shape)
                            .clickable(role = Role.Button) { onQuickPreset(mins) }
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${mins}m",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = KaeruTokens.EmeraldGlow,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }

        KaeruCard(accent = if (ms > 0) KaeruTokens.Emerald else null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Spacer(Modifier.width(40.dp))
                Text(
                    text = "${p.substring(0, 2)}h ${p.substring(2, 4)}m ${p.substring(4)}s",
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (d.isEmpty()) KaeruTokens.TextMuted else KaeruTokens.TextPrimary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (d.isNotEmpty()) KaeruTokens.SurfaceElevated else Color.Transparent)
                        .border(1.dp, if (d.isNotEmpty()) KaeruTokens.BorderSubtle else Color.Transparent, CircleShape)
                        .clickable(enabled = d.isNotEmpty()) { d = d.dropLast(1) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = "Delete",
                        tint = if (d.isNotEmpty()) KaeruTokens.TextSecondary else KaeruTokens.TextMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "00", "0", "C").chunked(3)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    for (k in row) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            val isClear = k == "C"
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(KaeruTokens.CardSheenBrush)
                                    .border(1.dp, KaeruTokens.DefaultSpecularBorderBrush, CircleShape)
                                    .clickable(enabled = !isClear || d.isNotEmpty()) {
                                        if (isClear) d = "" else d = (d + k).trimStart('0').take(6)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = k,
                                    fontSize = if (k.length > 1) 20.sp else 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isClear) KaeruTokens.TextSecondary else KaeruTokens.TextPrimary,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = label,
            onValueChange = { label = it.replace('\n', ' ').take(100) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Timer label (optional)") },
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canLeave) {
                TextButton(onCancel) { Text("Cancel", color = KaeruTokens.TextSecondary) }
            }
            Button(
                onClick = { onStart(ms, label.trim()) },
                enabled = ms > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KaeruTokens.Emerald,
                    contentColor = KaeruColors.onPrimary,
                    disabledContainerColor = KaeruTokens.SurfaceElevated,
                    disabledContentColor = KaeruTokens.TextMuted,
                ),
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Start Timer", fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---- stopwatch ----

@Composable
private fun StopwatchRing(
    elapsedMs: Long,
    running: Boolean,
    currentLapMs: Long?,
) {
    val accent = when {
        running -> KaeruTokens.Emerald
        elapsedMs > 0 -> KaeruTokens.Amber
        else -> KaeruTokens.SlateMuted
    }
    val statusText = when {
        running -> "RUNNING"
        elapsedMs > 0 -> "PAUSED"
        else -> "READY"
    }
    val secFraction = ((elapsedMs % 60_000L).toFloat() / 60_000f).coerceIn(0f, 1f)
    val trackColor = KaeruTokens.SurfaceHighest
    val tickOff = KaeruTokens.BorderSubtle
    val brightTip = lerp(accent, Color.White, 0.35f)
    val formatted = Say.watch(elapsedMs)

    Box(modifier = Modifier.size(242.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val strokeW = 8.dp.toPx()
            val cx = size.width / 2f
            val cy = size.height / 2f
            val center = Offset(cx, cy)
            val outerR = size.minDimension / 2f
            val ringR = outerR - strokeW / 2f - 8.dp.toPx()
            val topLeft = Offset(cx - ringR, cy - ringR)
            val arcSize = Size(ringR * 2f, ringR * 2f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = if (running) 0.16f else 0.08f), Color.Transparent),
                    center = center,
                    radius = outerR,
                ),
                radius = outerR,
                center = center,
            )

            // 60 precision chronograph perimeter ticks
            for (i in 0 until 60) {
                val deg = i * 6f - 90f
                val rad = deg * PI / 180.0
                val major = i % 5 == 0
                val rOut = outerR
                val rIn = rOut - (if (major) 6.dp.toPx() else 3.dp.toPx())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                val passed = (i / 60f) <= secFraction && elapsedMs > 0
                drawLine(
                    color = when {
                        passed -> accent.copy(alpha = if (major) 0.85f else 0.50f)
                        major -> tickOff.copy(alpha = 0.95f)
                        else -> tickOff.copy(alpha = 0.50f)
                    },
                    start = Offset(cx + rIn * c, cy + rIn * s),
                    end = Offset(cx + rOut * c, cy + rOut * s),
                    strokeWidth = if (major) 1.6.dp.toPx() else 1.dp.toPx(),
                )
            }

            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            if (elapsedMs > 0) {
                val sweep = (360f * secFraction).coerceAtLeast(3f)
                drawArc(
                    color = accent.copy(alpha = 0.24f),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW + 7.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
                val tipRad = (-90f + sweep) * PI / 180.0
                val tip = Offset(cx + ringR * cos(tipRad).toFloat(), cy + ringR * sin(tipRad).toFloat())
                drawCircle(brightTip, radius = 3.8.dp.toPx(), center = tip)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            StatusPill(statusText, accent)
            Spacer(Modifier.height(10.dp))
            Text(
                text = formatted,
                fontSize = if (formatted.length > 8) 32.sp else 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            if (currentLapMs != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Lap ${Say.watch(currentLapMs)}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = KaeruTokens.TextSecondary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun WatchScreen() {
    val w = Clock.watch
    if (w.run) now(40)
    val shown = w.shown(Clock.times())
    val lapDurations = remember(w.laps) {
        w.laps.indices.map { idx -> w.laps[idx] - (w.laps.getOrNull(idx - 1) ?: 0L) }
    }
    val fastestLapIdx: Int?
    val slowestLapIdx: Int?
    if (lapDurations.size >= 2) {
        val minVal = lapDurations.min()
        val maxVal = lapDurations.max()
        if (minVal != maxVal) {
            fastestLapIdx = lapDurations.indexOfFirst { it == minVal }
            slowestLapIdx = lapDurations.indexOfFirst { it == maxVal }
        } else {
            fastestLapIdx = null
            slowestLapIdx = null
        }
    } else {
        fastestLapIdx = null
        slowestLapIdx = null
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(14.dp))
        StopwatchRing(
            elapsedMs = shown,
            running = w.run,
            currentLapMs = if (w.laps.isNotEmpty()) shown - w.laps.last() else null,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (w.run) {
                Button(
                    onClick = { Clock.keepWatch(Clock.watch.lap(Clock.times())) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceElevated, contentColor = KaeruTokens.TextPrimary),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.Flag, contentDescription = null, modifier = Modifier.size(18.dp), tint = KaeruTokens.EmeraldGlow)
                    Spacer(Modifier.width(6.dp))
                    Text("Lap", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { Clock.keepWatch(Clock.watch.stop(Clock.times())) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson, contentColor = Color.White),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop", fontWeight = FontWeight.Bold)
                }
            } else {
                if (w.before > 0) {
                    Button(
                        onClick = { Clock.keepWatch(Watch()) },
                        colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceElevated, contentColor = KaeruTokens.TextPrimary),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = KaeruTokens.TextSecondary)
                        Spacer(Modifier.width(6.dp))
                        Text("Reset", fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = { Clock.keepWatch(Clock.watch.start(Clock.times())) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruColors.onPrimary),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (w.before > 0) "Resume" else "Start", fontWeight = FontWeight.Bold)
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            val n = w.laps.size
            if (n > 0) {
                item(key = "live-lap") {
                    LapRow(
                        n = n + 1,
                        took = shown - w.laps.last(),
                        total = shown,
                        badge = "LIVE",
                        badgeColor = KaeruTokens.Cyan,
                        accent = null,
                    )
                }
            }
            itemsIndexed(w.laps.reversed(), key = { i, _ -> "lap-${n - i}" }) { i, at ->
                val origIdx = n - i - 1
                val took = lapDurations[origIdx]
                val isFastest = origIdx == fastestLapIdx
                val isSlowest = origIdx == slowestLapIdx
                LapRow(
                    n = n - i,
                    took = took,
                    total = at,
                    badge = when {
                        isFastest -> "FASTEST"
                        isSlowest -> "SLOWEST"
                        else -> null
                    },
                    badgeColor = when {
                        isFastest -> KaeruTokens.Emerald
                        isSlowest -> KaeruTokens.Crimson
                        else -> KaeruTokens.SlateMuted
                    },
                    accent = when {
                        isFastest -> KaeruTokens.Emerald
                        isSlowest -> KaeruTokens.Crimson
                        else -> null
                    },
                )
            }
        }
    }
}

@Composable
private fun LapRow(
    n: Int,
    took: Long,
    total: Long,
    badge: String?,
    badgeColor: Color,
    accent: Color?,
) {
    KaeruCard(accent = accent) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "#%02d".format(n),
                modifier = Modifier.width(42.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = accent ?: KaeruTokens.TextMuted,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = Say.watch(took),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent ?: KaeruTokens.TextPrimary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            if (badge != null) {
                StatusPill(badge, badgeColor)
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = Say.watch(total),
                fontSize = 13.5.sp,
                color = KaeruTokens.TextSecondary,
                textAlign = TextAlign.End,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

// ---- settings ----

@Composable
private fun SettingsScreen(a: MainActivity) {
    var turn by remember { mutableStateOf(0) }
    var choosing by remember { mutableStateOf<Pair<List<Int>, (Int) -> Unit>?>(null) }
    BackHandler { a.settings = false }
    Column(Modifier.fillMaxSize().background(KaeruTokens.Obsidian).safeDrawingPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ a.settings = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = KaeruTokens.TextSecondary) }
            Text("Clock Settings", style = MaterialTheme.typography.titleLarge, color = KaeruTokens.TextPrimary)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
        key(turn) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionCard(title = "Alarms") {
                    Line("Snooze duration", "${Clock.snooze} min") { choosing = listOf(1, 3, 5, 8, 10, 15, 20, 30) to { Clock.snooze = it } }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                    Line("Auto-silence", "After ${Clock.silence} min") { choosing = listOf(5, 10, 15, 20, 30, 60) to { Clock.silence = it } }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Gradually increase volume", fontWeight = FontWeight.Medium, color = KaeruTokens.TextPrimary)
                            Text("Ramps alarm volume smoothly over 30 seconds", fontSize = 12.sp, color = KaeruTokens.TextSecondary)
                        }
                        Switch(
                            checked = Clock.rise,
                            onCheckedChange = { Clock.rise = it; turn++ },
                            colors = SwitchDefaults.colors(checkedThumbColor = KaeruColors.onPrimary, checkedTrackColor = KaeruTokens.Emerald),
                        )
                    }
                }
                SectionCard(title = "Timers & System") {
                    Line("Timer sound", soundName(a, Clock.timerSound)) { a.chooseSound(Clock.timerSound) { Clock.timerSound = it; turn++ } }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                    Line("Date, time & time zone", "Open Android system settings") { a.go(Intent(Settings.ACTION_DATE_SETTINGS)) }
                }
            }
        }
    }
    choosing?.let { (list, set) ->
        KaeruAlertDialog(
            onDismissRequest = { choosing = null },
            confirmButton = { TextButton({ choosing = null }) { Text("Cancel") } },
            title = { Text("Choose duration") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (n in list) {
                        Text(
                            "$n min",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { set(n); choosing = null; turn++ }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            },
        )
    }
}
