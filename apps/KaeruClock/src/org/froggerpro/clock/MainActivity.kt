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
import android.provider.AlarmClock
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings as SettingsIcon
import androidx.compose.material.icons.outlined.Timer as WatchIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.froggerpro.clock.core.Alarm
import org.froggerpro.clock.core.Run
import org.froggerpro.clock.core.Say
import org.froggerpro.clock.core.Timer
import org.froggerpro.clock.core.Watch
import org.froggerpro.common.KaeruTheme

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
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { App(this) } } }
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
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when (a.tab) { Tab.ALARMS -> "Alarms"; Tab.WORLD -> "World clock"; Tab.TIMERS -> "Timers"; Tab.WATCH -> "Stopwatch" }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            IconButton({ a.settings = true }) { Icon(Icons.Outlined.SettingsIcon, "Settings") }
        }
        if (!a.mayShow) Warning("Alarms can't show on the screen yet. Tap to allow it.") { a.allow() }
        Box(Modifier.weight(1f)) { when (a.tab) { Tab.ALARMS -> Alarms(a); Tab.WORLD -> World(a); Tab.TIMERS -> Timers(a); Tab.WATCH -> WatchScreen() } }
        NavigationBar(windowInsets = WindowInsets(0)) {
            @Composable fun tab(t: Tab, icon: ImageVector, name: String) = NavigationBarItem(a.tab == t, { a.tab = t }, { Icon(icon, null) }, label = { Text(name, maxLines = 1) })
            tab(Tab.ALARMS, Icons.Outlined.Alarm, "Alarms"); tab(Tab.WORLD, Icons.Outlined.Language, "World"); tab(Tab.TIMERS, Icons.Outlined.HourglassEmpty, "Timers"); tab(Tab.WATCH, Icons.Outlined.WatchIcon, "Stopwatch")
        }
    }
}

@Composable
private fun Warning(text: String, onClick: () -> Unit) = Text(text, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).clickable(onClick = onClick).padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.onErrorContainer)

/** The time now, renewed when it changes: every second, or more often for running hundredths. */
@Composable
private fun now(every: Long = 1000): Long = produceState(System.currentTimeMillis(), every) { while (true) { value = System.currentTimeMillis(); delay(every - value % every) } }.value

// ---- alarms ----

private val week: List<DayOfWeek> get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek.let { f -> List(7) { f.plus(it.toLong()) } }
private fun bit(d: DayOfWeek) = 1 shl (d.value - 1)
private fun short(d: DayOfWeek) = d.getDisplayName(TextStyle.SHORT, Locale.getDefault())
private fun daysText(days: Int) = when (days) { 127 -> "Every day"; 31 -> "Monday to Friday"; 96 -> "Weekend"; else -> week.filter { days and bit(it) != 0 }.joinToString(" ", transform = ::short) }

@Composable
private fun Alarms(a: MainActivity) = Box(Modifier.fillMaxSize()) {
    val list = Clock.alarms
    val t = now()
    if (list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No alarms") }
    Column {
        // An alarm nobody can hear is worse than none.
        val quiet = remember(t / 2000) { a.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) == 0 }
        if (quiet && list.any { it.on }) Warning("The alarm volume is off. Tap to change it.") { a.go(Intent(Settings.Panel.ACTION_VOLUME)) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, { it.id }) { x ->
                Row(Modifier.fillMaxWidth().clickable { a.editing = x }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val color = if (x.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(Modifier.weight(1f)) {
                        Text(clockText(a, x.hour, x.minute), fontSize = 40.sp, color = color)
                        val which = if (x.days != 0) daysText(x.days) else if (!x.on) "" else if (java.time.Instant.ofEpochMilli(x.next).atZone(ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()) "Today" else "Tomorrow"
                        Text(listOf(x.label, which).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (x.on) Text(
                            if (x.id in Ring.ringing("alarm")) "Ringing now" else
                                (if (x.snooze > 0) "Snoozed, rings in " else "Rings in ") + Say.until(x.due - t) + if (x.skip > t) ", next time left out" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                        )
                        if (x.on && x.days != 0 && x.snooze == 0L) TextButton({ Clock.skip(x) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(if (x.skip > t) "Don't leave out" else "Leave out next time") }
                    }
                    Switch(x.on, { on -> if (on) { val n = Clock.set(x); a.say("Rings in ${Say.until(n.next - System.currentTimeMillis())}"); if (!a.mayShow) a.allow() } else Clock.off(x) })
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    FloatingActionButton({ a.editing = a.fresh() }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.Add, "New alarm") }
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
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ a.editing = null }) { Icon(Icons.Outlined.Close, "Cancel") }
            Text(if (old.id == 0) "New alarm" else "Alarm", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ a.save(x.copy(hour = time.hour, minute = time.minute)) }) { Text("Save") }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (typing) TimeInput(time, Modifier.padding(top = 12.dp)) else TimePicker(time, Modifier.padding(top = 12.dp))
            TextButton({ typing = !typing }) { Text(if (typing) "Show the dial" else "Type the time") }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween) {
                for (d in week) {
                    val on = x.days and bit(d) != 0
                    Box(Modifier.size(44.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable(onClickLabel = d.getDisplayName(TextStyle.FULL, Locale.getDefault())) { x = x.copy(days = x.days xor bit(d)) }, Alignment.Center) {
                        Text(short(d).take(3), style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            OutlinedTextField(x.label, { x = x.copy(label = it.replace('\n', ' ').take(200)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            Line("Sound", soundName(a, x.sound)) { a.chooseSound(x.sound) { x = x.copy(sound = it) } }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text("Vibrate", Modifier.weight(1f)); Switch(x.vibrate, { x = x.copy(vibrate = it) }) }
            if (old.id != 0) TextButton({ Clock.delete(old); a.editing = null }, Modifier.padding(vertical = 12.dp)) { Text("Delete alarm", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Line(title: String, below: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
    Text(title); Text(below, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- cities ----

private class City(val id: String, val name: String, val region: String)

private fun cities(): List<City> {
    val names = android.icu.text.TimeZoneNames.getInstance(Locale.getDefault())
    return ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") && !it.startsWith("US/") }.map { id ->
        City(id, names.getExemplarLocationName(id) ?: id.substringAfterLast('/').replace('_', ' '), id.substringBefore('/'))
    }.distinctBy { it.name to it.region }.sortedBy { it.name }
}

private fun difference(zone: ZonedDateTime, here: ZonedDateTime): String {
    val m = (zone.offset.totalSeconds - here.offset.totalSeconds) / 60
    val day = when (zone.toLocalDate().compareTo(here.toLocalDate()).coerceIn(-1, 1)) { 1 -> "Tomorrow"; -1 -> "Yesterday"; else -> "Today" }
    return if (m == 0) "$day, same time" else "$day, ${if (m > 0) "+" else "-"}${kotlin.math.abs(m) / 60}${if (m % 60 == 0) "" else ":%02d".format(kotlin.math.abs(m) % 60)} h"
}

@Composable
private fun World(a: MainActivity) {
    var adding by remember { mutableStateOf(false) }
    val all by produceState(emptyList<City>()) { value = withContext(Dispatchers.IO) { runCatching { cities() }.getOrDefault(emptyList()) } }
    val t = java.time.Instant.ofEpochMilli(now())
    val here = t.atZone(ZoneId.systemDefault())
    if (adding) {
        var words by remember { mutableStateOf("") }
        BackHandler { adding = false }
        Column {
            OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp), label = { Text("City") }, singleLine = true)
            LazyColumn(Modifier.fillMaxSize()) {
                items(all.filter { words.isBlank() || it.name.contains(words.trim(), true) || it.id.replace('_', ' ').contains(words.trim(), true) }, { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { if (c.id !in Clock.zones) Clock.keepZones(Clock.zones + c.id); adding = false }.padding(16.dp, 12.dp)) { Text(c.name, Modifier.weight(1f)); Text(c.region, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(here.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(a)) "HH:mm:ss" else "h:mm:ss a")), fontSize = 54.sp)
                    Text(here.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(Clock.zones, { it }) { id ->
                val there = runCatching { t.atZone(ZoneId.of(id)) }.getOrNull() ?: return@items
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(all.firstOrNull { it.id == id }?.name ?: id.substringAfterLast('/').replace('_', ' '), style = MaterialTheme.typography.titleMedium); Text(difference(there, here), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(clockText(a, there.hour, there.minute), fontSize = 30.sp)
                    IconButton({ Clock.keepZones(Clock.zones - id) }) { Icon(Icons.Outlined.Close, "Remove") }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
        FloatingActionButton({ adding = true }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.Add, "Add a city") }
    }
}

// ---- timers ----

@Composable
private fun Timers(a: MainActivity) {
    var adding by remember { mutableStateOf(false) }
    val list = Clock.timers
    if (adding || list.isEmpty()) { NewTimer(list.isNotEmpty(), { adding = false }) { ms, label -> Clock.addTimer(ms, label); adding = false; if (!a.mayShow) a.allow() }; return }
    now(200)
    val times = Clock.times()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, { it.id }) { t ->
                val left = t.left(times)
                Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.label.ifBlank { "Timer for ${Say.left(t.total)}" }, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Say.left(left), fontSize = 46.sp, color = if (t.run == Run.RINGING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton({ Clock.change(t.id) { null } }) { Icon(Icons.Outlined.Close, "Delete timer") }
                    }
                    LinearProgressIndicator({ (left.toFloat() / maxOf(t.total, left, 1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                        when (t.run) {
                            Run.RINGING -> Button({ Clock.stopTimer(t.id) }) { Text("Stop") }
                            Run.RUNNING -> FilledTonalButton({ Clock.change(t.id) { it.pause(Clock.times()) } }) { Text("Pause") }
                            else -> Button({ Clock.change(t.id) { it.start(Clock.times()) } }) { Text(if (t.run == Run.PAUSED) "Go on" else "Start") }
                        }
                        TextButton({ Clock.change(t.id) { it.more(Clock.times()) } }) { Text("+1 min") }
                        if (t.run == Run.PAUSED || t.run == Run.RUNNING) TextButton({ Clock.change(t.id) { it.reset() } }) { Text("Reset") }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
        FloatingActionButton({ adding = true }, Modifier.align(Alignment.BottomEnd).padding(20.dp)) { Icon(Icons.Outlined.Add, "New timer") }
    }
}

/** Digits come in from the right, as on a microwave: 1, 3, 0 is a minute and a half. */
@Composable
private fun NewTimer(canLeave: Boolean, onCancel: () -> Unit, onStart: (Long, String) -> Unit) {
    var d by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    BackHandler(canLeave) { onCancel() }
    val p = d.padStart(6, '0')
    val ms = (p.substring(0, 2).toLong() * 3600 + p.substring(2, 4).toLong() * 60 + p.substring(4).toLong()) * 1000
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${p.substring(0, 2)}h ${p.substring(2, 4)}m ${p.substring(4)}s", fontSize = 40.sp, color = if (d.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            IconButton({ d = d.dropLast(1) }, enabled = d.isNotEmpty()) { Icon(Icons.AutoMirrored.Outlined.Backspace, "Delete") }
        }
        for (row in listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "00", "0", "").chunked(3)) Row(Modifier.fillMaxWidth()) {
            for (k in row) Box(Modifier.weight(1f).height(72.dp).clip(CircleShape).then(if (k.isEmpty()) Modifier else Modifier.clickable { d = (d + k).trimStart('0').take(6) }), Alignment.Center) { Text(k, style = MaterialTheme.typography.headlineMedium) }
        }
        OutlinedTextField(label, { label = it.replace('\n', ' ').take(100) }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Name") }, singleLine = true)
        Row(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
            if (canLeave) TextButton(onCancel) { Text("Cancel") }
            Button({ onStart(ms, label.trim()) }, enabled = ms > 0) { Text("Start") }
        }
    }
}

// ---- stopwatch ----

@Composable
private fun WatchScreen() {
    val w = Clock.watch
    if (w.run) now(40)
    val shown = w.shown(Clock.times())
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Say.watch(shown), Modifier.padding(top = 40.dp, bottom = 24.dp), fontSize = 64.sp, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
        Row(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            if (w.run) { FilledTonalButton({ Clock.keepWatch(Clock.watch.lap(Clock.times())) }) { Text("Lap") }; Button({ Clock.keepWatch(Clock.watch.stop(Clock.times())) }) { Text("Stop") } }
            else { if (w.before > 0) FilledTonalButton({ Clock.keepWatch(Watch()) }) { Text("Reset") }; Button({ Clock.keepWatch(Clock.watch.start(Clock.times())) }) { Text(if (w.before > 0) "Go on" else "Start") } }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            val n = w.laps.size
            if (n > 0) item { Lap(n + 1, shown - w.laps.last(), shown) }
            itemsIndexed(w.laps.reversed()) { i, at -> Lap(n - i, at - (w.laps.getOrNull(n - i - 2) ?: 0), at) }
        }
    }
}

@Composable
private fun Lap(n: Int, took: Long, total: Long) = Row(Modifier.fillMaxWidth().padding(24.dp, 10.dp)) {
    Text("$n", Modifier.width(48.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(Say.watch(took), Modifier.weight(1f)); Text(Say.watch(total), textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- settings ----

@Composable
private fun SettingsScreen(a: MainActivity) {
    var turn by remember { mutableStateOf(0) }
    var choosing by remember { mutableStateOf<Pair<List<Int>, (Int) -> Unit>?>(null) }
    BackHandler { a.settings = false }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton({ a.settings = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }; Text("Settings", style = MaterialTheme.typography.titleLarge) }
        androidx.compose.runtime.key(turn) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Line("Snooze", "${Clock.snooze} min") { choosing = listOf(1, 3, 5, 8, 10, 15, 20, 30) to { Clock.snooze = it } }
                Line("Fall silent when nobody stops it", "after ${Clock.silence} min") { choosing = listOf(5, 10, 15, 20, 30, 60) to { Clock.silence = it } }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text("Get louder slowly", Modifier.weight(1f)); Switch(Clock.rise, { Clock.rise = it; turn++ }) }
                Line("Timer sound", soundName(a, Clock.timerSound)) { a.chooseSound(Clock.timerSound) { Clock.timerSound = it; turn++ } }
                Line("Date, time and time zone", "Android's settings") { a.go(Intent(Settings.ACTION_DATE_SETTINGS)) }
            }
        }
    }
    choosing?.let { (list, set) -> AlertDialog({ choosing = null }, { TextButton({ choosing = null }) { Text("Cancel") } }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { for (n in list) Text("$n min", Modifier.fillMaxWidth().clickable { set(n); choosing = null; turn++ }.padding(vertical = 13.dp)) } }) }
}
