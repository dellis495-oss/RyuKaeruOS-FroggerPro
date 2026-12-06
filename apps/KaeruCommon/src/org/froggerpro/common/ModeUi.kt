// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Shared frame for the mode apps: a three-tab scaffold, a timestamped event log, and a helper
// that starts another Ryū KaeruOS app by package name.
package org.froggerpro.common

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One tab of a mode app. */
class ModeTab(val label: String, val icon: ImageVector, val content: @Composable () -> Unit)

/** Starts another app by package name. Returns false if it is not installed. */
fun openApp(ctx: Context, pkg: String): Boolean {
    val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
    ctx.startActivity(intent)
    return true
}

/** Append-only, capped event log stored in the app's private preferences. */
class EventLog(private val prefs: SharedPreferences, private val key: String = "log") {
    fun all(): List<String> = (prefs.getString(key, "") ?: "").lines().filter { it.isNotBlank() }

    fun add(message: String) {
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val lines = (all() + "$stamp  $message").takeLast(500)
        prefs.edit().putString(key, lines.joinToString("\n")).apply()
    }

    fun clear() {
        prefs.edit().remove(key).apply()
    }
}

/** A title, a body for the selected tab, and a bottom bar to switch between tabs. */
@Composable
fun ModeScaffold(title: String, tabs: List<ModeTab>) {
    var selected by remember { mutableStateOf(0) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = { androidx.compose.material3.Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            tabs[selected].content()
        }
    }
}

/**
 * Copies text to the clipboard so a report or scope can be pasted elsewhere. The clip is marked
 * sensitive (Android 13+), so the system clipboard preview and keyboard suggestions do not show
 * it: these reports hold targets, logs and device data.
 */
fun copyText(ctx: Context, label: String, text: String) {
    val clip = android.content.ClipData.newPlainText(label, text)
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
}
