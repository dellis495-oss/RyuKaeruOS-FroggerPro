// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.api

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import org.froggerpro.launcher.core.AppEntry
import java.util.concurrent.CopyOnWriteArrayList

/** [AppCatalog] on Android's public LauncherApps API (Kaeru-owned; no Launcher3 code). Primary user only. */
class SystemAppCatalog(private val context: Context) : AppCatalog {
    private val la = context.getSystemService(LauncherApps::class.java)
    private val user: UserHandle = Process.myUserHandle()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) = notifyChanged()
        override fun onPackageAdded(p: String, u: UserHandle) = notifyChanged()
        override fun onPackageChanged(p: String, u: UserHandle) = notifyChanged()
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = notifyChanged()
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = notifyChanged()
    }

    override fun apps(): List<AppEntry> =
        la.getActivityList(null, user)
            .filter { it.componentName.packageName != context.packageName }
            .map { AppEntry(it.label.toString(), it.componentName.flattenToString()) }

    override fun launch(key: String): Boolean {
        val cn = ComponentName.unflattenFromString(key) ?: return false
        return runCatching { la.startMainActivity(cn, user, null, null); true }.getOrDefault(false)
    }

    override fun icon(key: String): Drawable? {
        val cn = ComponentName.unflattenFromString(key) ?: return null
        return la.getActivityList(cn.packageName, user).firstOrNull { it.componentName == cn }?.getIcon(0)
    }

    override fun addListener(l: () -> Unit) {
        if (listeners.isEmpty()) la.registerCallback(callback)
        listeners.add(l)
    }

    override fun removeListener(l: () -> Unit) {
        listeners.remove(l)
        if (listeners.isEmpty()) la.unregisterCallback(callback)
    }

    private fun notifyChanged() = listeners.forEach { it() }
}
