// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Long-press launcher shortcuts that open one tab of an app. Published from code, because a static
// shortcuts.xml needs a fixed target package and the standalone builds use a different one.
package org.froggerpro.common

import android.app.Activity
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread

object KaeruShortcuts {
    /** [tab] comes back through [requestedTab]; use the enum name of the tab. */
    data class Entry(val tab: String, val label: String, val longLabel: String = label)

    private val TAB = Regex("[A-Z][A-Z0-9_]{0,31}")

    /** Publish up to the launcher's limit. Safe to call on every start; runs off the main thread. */
    fun publish(activity: Activity, entries: List<Entry>) {
        val app = activity.applicationContext
        val component = activity.componentName
        val icon = activity.applicationInfo.icon
        thread(name = "kaeru-shortcuts") {
            runCatching {
                // Only the app's own launcher screen may publish. A Kaeru screen hosted inside another
                // app (Recon in RyuHeart) would otherwise replace that app's shortcuts.
                val home = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component
                if (home != component) return@runCatching
                val manager = app.getSystemService(ShortcutManager::class.java) ?: return@runCatching
                val infos = entries.take(manager.maxShortcutCountPerActivity.coerceAtMost(4)).mapIndexed { rank, e ->
                    ShortcutInfo.Builder(app, "tab_${e.tab}")
                        .setActivity(component)
                        .setShortLabel(e.label)
                        .setLongLabel(e.longLabel)
                        .setRank(rank)
                        .setIcon(Icon.createWithResource(app, icon))
                        .setIntent(
                            Intent(Intent.ACTION_MAIN)
                                .setComponent(component)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(KaeruSuite.EXTRA_TAB, e.tab),
                        )
                        .build()
                }
                manager.dynamicShortcuts = infos
            }
        }
    }

    /** The tab a shortcut asked for, or null. The caller still matches it against its own tabs. */
    fun requestedTab(intent: Intent?): String? =
        runCatching { intent?.getStringExtra(KaeruSuite.EXTRA_TAB) }.getOrNull()?.takeIf { TAB.matches(it) }
}

/** Holds the tab a shortcut asked for until the UI has switched to it. */
class TabRequest {
    private var pending by mutableStateOf<String?>(null)

    fun read(intent: Intent?) {
        KaeruShortcuts.requestedTab(intent)?.let { pending = it }
    }

    /** Calls [open] once per request with the tab's enum name. Ignore names you do not know. */
    @Composable
    fun Handle(open: (String) -> Unit) {
        LaunchedEffect(pending) {
            pending?.let {
                pending = null
                open(it)
            }
        }
    }
}
