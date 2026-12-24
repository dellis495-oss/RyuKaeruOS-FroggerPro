// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.adapters

import android.app.Activity
import android.content.Context
import com.android.launcher3.LauncherState
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.util.ActivityLifecycleCallbacksAdapter
import org.froggerpro.launcher.core.HomePanel
import com.android.launcher3.Launcher
import com.android.launcher3.settings.KaeruLauncherBackup
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SystemAppCatalog
import org.froggerpro.launcher.core.PrefsCodec
import org.froggerpro.launcher.home.PanelHostImpl
import org.froggerpro.launcher.panel.KaeruPanelRegistration
import org.froggerpro.launcher.settings.Prefs
import org.froggerpro.launcher.terminal.TerminalEdgeHandle
import org.froggerpro.launcher.terminal.TerminalRegistration

/** Wires [KaeruLauncherHost] to its implementations; called from Launcher.onCreate / onDestroy. */
object KaeruHostInstaller {
    private var panels: PanelHostImpl? = null

    @JvmStatic
    fun install(launcher: Launcher) {
        val app: Context = launcher.applicationContext
        KaeruLauncherHost.apps = SystemAppCatalog(app)
        KaeruLauncherHost.layout = L3HomeLayoutStore(app)
        KaeruLauncherHost.icons = L3IconProvider(app)
        Prefs.Applier.apply = { ctx, old, next ->
            KaeruGrid.apply(ctx, old, next)
            val changed = PrefsCodec.changed(old, next)
            if ("edge_handle_enabled" in changed || "edge_handle_side" in changed) {
                TerminalEdgeHandle.ensure(ctx)
            }
        }
        Prefs.Backup.exportToUri = { ctx, uri -> KaeruLauncherBackup.exportToUri(ctx, uri) }
        Prefs.Backup.prepareImport = { ctx, uri -> KaeruLauncherBackup.prepareImport(ctx, uri) }
        Prefs.seedIfEmpty(app, KaeruGrid.current(app))
        if (Prefs.servedLockedDefaults) {
            // The device profile was built before unlock with default settings; rebuild it with the real ones.
            Prefs.servedLockedDefaults = false
            com.android.launcher3.InvariantDeviceProfile.INSTANCE.get(app).kaeruReload()
        }
        panels?.destroy()
        val host = PanelHostImpl(launcher, homeView = { launcher.rootView }) {
            launcher.updateDisallowBack()
        }
        panels = host
        KaeruLauncherHost.panels = host
        launcher.registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacksAdapter {
            override fun onActivityStopped(activity: Activity) { host.close() }
            // Re-check the drop-down terminal's edge handle (permission may have just been granted).
            override fun onActivityResumed(activity: Activity) { TerminalEdgeHandle.ensure(app) }
        })
        launcher.addBackAnimationCallback(KaeruBackHandler(host))
        KaeruPanelRegistration.register()
        TerminalRegistration.register(host)
        TerminalEdgeHandle.ensure(app)
    }

    /** Called from Launcher.onCreate once its StateManager exists: panels close when home leaves NORMAL. */
    @JvmStatic
    fun watchState(launcher: Launcher) {
        val host = panels ?: return
        launcher.stateManager.addStateListener(object : StateManager.StateListener<LauncherState> {
            override fun onStateTransitionStart(toState: LauncherState) {
                if (toState != LauncherState.NORMAL) host.close()
            }
        })
    }

    @JvmStatic
    fun panelOpen(): Boolean = panels?.current?.let { it != HomePanel.NONE } ?: false

    @JvmStatic
    fun closePanels() { panels?.close() }

    @JvmStatic
    fun uninstall() {
        panels?.destroy()
        panels = null
    }
}
