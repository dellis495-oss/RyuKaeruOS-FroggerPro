// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.froggerpro.common.ConsoleChoices
import org.froggerpro.common.KaeruSuite

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import org.froggerpro.common.SuiteRoutes

/** Bottom navigation. Each tab holds one or more [Page]s. */
enum class Tab { HOME, LINUX, TOOLS, DEVICES, TERMINAL }

/** Every place in the app. Go there with [AppModel.go]. */
enum class Page(val tab: Tab) {
    HOME(Tab.HOME),
    TAKEOVER(Tab.HOME),
    ACCESS(Tab.HOME),
    ENVIRONMENTS(Tab.LINUX),
    PACKAGES(Tab.LINUX),
    DESKTOP(Tab.LINUX),
    BACKUP(Tab.LINUX),
    WORKSPACE(Tab.TOOLS),
    RECON(Tab.TOOLS),
    ARSENAL(Tab.TOOLS),
    INSTALLED(Tab.TOOLS),
    PHONE(Tab.DEVICES),
    TARGETS(Tab.DEVICES),
    USB(Tab.DEVICES),
    TERMINAL(Tab.TERMINAL);

    companion object {
        fun of(tab: Tab): List<Page> = values().filter { it.tab == tab }
    }
}

/** A tool run held for confirmation because it references an out-of-scope engagement variable. */
data class PendingRun(
    val c: Chroot,
    val title: String,
    val cmd: String,
    val gui: Boolean,
    val vars: List<String>,
    val allowSetupPrompt: Boolean = true,
    val ramOverlay: Boolean = false,
    val requiredExe: String? = null,
    val desktop: Boolean = false,
)

@Volatile
private var activeAppModel: WeakReference<AppModel>? = null

/**
 * Shared Burn/Panic trace wiper called by both [AppModel.burnDarkSession] and
 * [SecuritySettingsActivity] before invoking `kaeru-mode burn`. Closes every open terminal
 * session, wipes persisted Recent history and all saved variables (default + custom), and
 * resets in-memory target/image/dialog state.
 */
/**
 * The one Burn path (RyuHeart button and the launcher bridge): wipe traces, then root → kaeru-mode burn,
 * no root → stop PRoot desktops; reset the role to BLUE. Runs on Main; blocking work hops to IO inside.
 */
suspend fun burnSession(ctx: Context, root: Boolean, model: AppModel? = activeAppModel?.get()): String = withContext(Dispatchers.Main) {
    wipeRyuHeartTraces(ctx, model)
    val text = if (root) {
        val r = withContext(Dispatchers.IO) { KaeruMode.burn() }
        model?.osModeStatus?.value = withContext(Dispatchers.IO) { KaeruMode.readStatus() }
        (r.out + "\n" + r.err).trim().ifBlank { "Burn finished. The phone restarts to complete the factory reset." }
    } else {
        withContext(Dispatchers.IO) {
            for (c in Chroot.values()) {
                if (ProotRuntime.isInstalled(ctx, c)) runCatching { ProotRuntime.runInProot(ctx, c, Gui.vncStopScript(c), 15) }
            }
        }
        "Session burned: terminals closed, engagements, history, variables, shared files, PRoot shell history & clipboard wiped."
    }
    if (model != null) {
        for (c in Chroot.values()) model.refresh(c)
        model.setRole(Role.BLUE)
    } else {
        Store.setLastRole(ctx, Role.BLUE)
    }
    KaeruSuite.sendGlyphCue(ctx, "burn")
    text
}

suspend fun wipeRyuHeartTraces(ctx: Context, model: AppModel? = activeAppModel?.get()) {
    Sessions.closeAll()
    org.froggerpro.ryuheart.red.RedController.wipeAll(ctx)
    Store.wipeTraces(ctx)
    model?.resetVolatileTraces()
    runCatching {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 28) cm?.clearPrimaryClip()
        else cm?.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
    }
    withContext(Dispatchers.IO) {
        ProotRuntime.sharedDir(ctx).listFiles()?.forEach { it.deleteRecursively() }
        ProotRuntime.tmpDir(ctx).listFiles()?.forEach { it.deleteRecursively() }
        File(ctx.cacheDir, "proot-dl").deleteRecursively()
        for (c in Chroot.values()) {
            if (!ProotRuntime.isInstalled(ctx, c)) continue
            val rootfs = ProotRuntime.rootfsDir(ctx, c)
            for (hist in listOf("root/.bash_history", "root/.ash_history", "root/.zsh_history", "root/.python_history")) {
                File(rootfs, hist).delete()
            }
            File(rootfs, "tmp").listFiles()?.forEach { it.deleteRecursively() }
        }
    }
}

class AppModel(app: Application) : AndroidViewModel(app) {
    val page = mutableStateOf(Page.HOME)
    private val lastPage = mutableMapOf<Tab, Page>()

    fun go(target: Page) {
        page.value = target
        lastPage[target.tab] = target
    }

    /** Opens [tab] where the user left it. Tapping the current tab goes to its first page. */
    fun open(tab: Tab) = go(
        if (tab == page.value.tab) Page.of(tab).first() else lastPage[tab] ?: Page.of(tab).first(),
    )

    /** Search text of the tool browser; hoisted here so the launcher bridge can set it. */
    val toolQuery = mutableStateOf("")
    val rootOk = mutableStateOf<Boolean?>(null)
    val toolsDir = mutableStateOf<String?>(null)
    val status = mutableStateMapOf<Chroot, ChrootStatus>()
    val sharedVault = mutableStateOf<SharedVaultStatus?>(null)
    val sharedVaultBusy = mutableStateOf<String?>(null)
    /** Files Linux sent through the vault. Empty while it is locked. */
    val fromLinux = mutableStateOf<List<LinuxInbox.Item>>(emptyList())
    val busy = mutableStateMapOf<Chroot, String>()
    private val statusChecks = mutableStateMapOf<Chroot, Job>()
    fun isCheckingStatus(c: Chroot): Boolean = c in statusChecks
    val tools = mutableStateMapOf<Chroot, List<Tool>>()
    val toolsError = mutableStateMapOf<Chroot, String>()
    val categories = mutableStateMapOf<Chroot, List<String>>()
    val message = mutableStateOf<String?>(null)
    /** Recon tab: selected sub-tab, shared target (domain/IP/URL) and image for EXIF. */
    val reconTab = mutableStateOf(0)
    /** Workspace role (Athena-style "Choose your Role"); RED keeps the favorites workspace. */
    internal val transferRequested = mutableStateOf(false)
    val diagnosticChoice = mutableStateOf("Battery" to 0)
    val role = mutableStateOf(Role.RED)
    val osintTor = mutableStateOf(false)
    val osintSaveOutput = mutableStateOf(false)
    val darkNoTrace = mutableStateOf(true)
    val labAirgap = mutableStateOf(false)
    val webTor = mutableStateOf(false)
    val webSaveOutput = mutableStateOf(false)
    /** System-wide Ryū KaeruOS security posture state (backed by /system_ext/bin/kaeru-mode). */
    val osModeStatus = mutableStateOf(OsModeStatus())
    /** Parrot "our own AnonSurf" Tor state, refreshed by the Parrot privacy card. */
    val anonState = mutableStateOf(AnonState.UNKNOWN)
    val osModeBusy = mutableStateOf(false)
    val reconTarget = mutableStateOf("")
    val reconImage = mutableStateOf<android.net.Uri?>(null)

    private val ctx get() = getApplication<Application>()
    /** Application context for helpers that live outside this ViewModel (e.g. [red.RedController]). */
    internal val appCtx: Context get() = getApplication<Application>()

    /**
     * Route chroot I/O (enter / run / GUI / status / index / bootstrap) through the rootless PRoot
     * backend instead of root `chroot` images. True when there is no root, OR on a sideloaded
     * **standalone** build (package `org.froggerpro.ryuheart.standalone*`) that bundles the PRoot
     * binary: there root is temporary (re-exploited per boot) and the distros live only as rootless
     * PRoot in app data, so routing chroot I/O through the root `.img` backend would strand them the
     * moment temp root goes away. The ROM build (package `org.froggerpro.ryuheart`, persistent root +
     * real `.img` chroots) is unaffected — there this stays equal to `rootOk != true`. Root-only host
     * features (duress/Burn, Tor kill-switch, OS modes, Parrot privacy) stay gated on [rootOk] and
     * keep using root.
     */
    internal val useProot: Boolean
        get() = rootOk.value != true ||
            (ctx.packageName.startsWith("org.froggerpro.ryuheart.standalone") && ProotRuntime.hasBinary(ctx))
    /** Red-team board state and actions, built on this engine. */
    val red = org.froggerpro.ryuheart.red.RedController(this)
    /** ADB to other devices, and the computers allowed to debug this one. */
    val adb = AdbController(this)
    val favorites = mutableStateListOf<Fav>()
    val customTools = mutableStateListOf<CustomTool>()
    val recent = mutableStateListOf<Recent>()
    val vars = mutableStateMapOf<String, String>()
    val targetProfiles = mutableStateListOf<TargetProfile>()
    val activeProfileId = mutableStateOf<String?>(null)
    /** A URL/host shared from another app, waiting for the user to pick a tool. */
    val shared = mutableStateOf<SharedTarget?>(null)
    /** Untrusted ACTION_SHELL intent (e.g. static launcher shortcut or external app) awaiting user confirmation. */
    val pendingShell = mutableStateOf<Chroot?>(null)
    /** Chroot whose display needs setup (base XFCE or distro ISO desktop profile). */
    val guiSetup = mutableStateOf<Chroot?>(null)
    /** True when startxfce4 already exists and only the distro ISO profile is missing (allows skipping). */
    val guiSetupCanSkip = mutableStateOf(false)
    /** Display log dialog payload: chroot and collected log output. */
    val guiLogOutput = mutableStateOf<Pair<Chroot, String>?>(null)
    /** GUI tool that is not installed: chroot and package to offer. */
    val guiMissing = mutableStateOf<Pair<Chroot, String>?>(null)
    /** Termux:X11 when installed, else VNC, unless the user picked one. */
    val guiBackend = mutableStateOf(GuiBackend.EMBEDDED)
    val guiTouchMode = mutableStateOf(GuiTouchMode.TRACKPAD)
    val guiScale = mutableStateOf(GuiScalePreset.AUTO)
    val guiOrientation = mutableStateOf(GuiOrientation.AUTO)
    val guiShowExtraKeys = mutableStateOf(true)
    val guiClipboardSync = mutableStateOf(true)
    val guiExternalMonitor = mutableStateOf(false)
    internal val displayBackend: GuiBackend
        get() = if (useProot) {
            if (guiBackend.value == GuiBackend.VNC) GuiBackend.VNC else GuiBackend.EMBEDDED
        } else {
            guiBackend.value
        }
    fun currentGuiPrefs(): GuiDisplayPrefs = GuiDisplayPrefs(
        touchMode = guiTouchMode.value,
        scale = guiScale.value,
        orientation = guiOrientation.value,
        showExtraKeys = guiShowExtraKeys.value,
        clipboardSync = guiClipboardSync.value,
        externalMonitor1080p = guiExternalMonitor.value,
    )

    init {
        activeAppModel = WeakReference(this)
        for (c in Chroot.values()) loadToolCache(c)?.let { tools[c] = it }
        favorites.addAll(Store.favorites(ctx))
        customTools.addAll(Store.customTools(ctx))
        recent.addAll(Store.recent(ctx))
        vars.putAll(Vars.DEFAULTS.keys.associateWith { "" })
        vars.putAll(Store.vars(ctx))
        targetProfiles.addAll(TargetProfileStore.load(ctx))
        activeProfileId.value = TargetProfileStore.activeId(ctx)
            ?.takeIf { id -> targetProfiles.any { it.id == id } }
        role.value = Store.lastRole(ctx)
        osintTor.value = Store.osintTor(ctx)
        osintSaveOutput.value = Store.osintSaveOutput(ctx)
        darkNoTrace.value = Store.darkNoTrace(ctx)
        labAirgap.value = Store.labAirgap(ctx)
        webTor.value = Store.webTor(ctx)
        webSaveOutput.value = Store.webSaveOutput(ctx)
        guiBackend.value = Store.guiBackend(ctx) ?: if (Gui.x11Installed(ctx)) GuiBackend.X11 else GuiBackend.EMBEDDED
        guiTouchMode.value = Store.guiTouchMode(ctx)
        guiScale.value = Store.guiScale(ctx)
        guiOrientation.value = Store.guiOrientation(ctx)
        guiShowExtraKeys.value = Store.guiShowExtraKeys(ctx)
        guiClipboardSync.value = Store.guiClipboardSync(ctx)
        guiExternalMonitor.value = Store.guiExternalMonitor(ctx)
        refreshAll()
    }

    override fun onCleared() {
        if (varsSave?.isActive == true) {
            varsSave?.cancel()
            Store.saveVars(ctx, vars.toMap())
        }
        if (activeAppModel?.get() === this) activeAppModel = null
        super.onCleared()
    }

    internal fun resetVolatileTraces() {
        varsSave?.cancel()
        adb.reset()
        recent.clear()
        vars.clear()
        vars.putAll(Vars.DEFAULTS.keys.associateWith { "" })
        targetProfiles.clear()
        activeProfileId.value = null
        reconTarget.value = ""
        reconImage.value = null
        shared.value = null
        pendingShell.value = null
    }

    fun setRole(r: Role) { role.value = r; Store.setLastRole(ctx, r) }
    fun setOsintTor(on: Boolean) { osintTor.value = on; Store.setOsintTor(ctx, on) }
    fun setOsintSaveOutput(on: Boolean) { osintSaveOutput.value = on; Store.setOsintSaveOutput(ctx, on) }
    fun setDarkNoTrace(on: Boolean) { darkNoTrace.value = on; Store.setDarkNoTrace(ctx, on) }
    fun setLabAirgap(on: Boolean) { labAirgap.value = on; Store.setLabAirgap(ctx, on) }
    fun setWebTor(on: Boolean) { webTor.value = on; Store.setWebTor(ctx, on) }
    fun setWebSaveOutput(on: Boolean) { webSaveOutput.value = on; Store.setWebSaveOutput(ctx, on) }

    private val isNoTraceActive: Boolean
        get() = osModeStatus.value.mode == OsMode.DARK || (role.value == Role.DARK && darkNoTrace.value)

    /** Red-team board's view of No-Trace (keep engagement data in memory only). */
    internal val noTraceNow: Boolean get() = isNoTraceActive

    /** A run awaiting confirmation because it targets outside the active engagement's scope. */
    val pendingScopeRun = mutableStateOf<PendingRun?>(null)

    /** Returns true (and stores a [pendingScopeRun]) when [cmd]'s vars fall outside the active scope. */
    private fun gatedByScope(
        c: Chroot,
        title: String,
        cmd: String,
        gui: Boolean,
        allowSetupPrompt: Boolean = true,
        ramOverlay: Boolean = false,
        requiredExe: String? = null,
        desktop: Boolean = false,
    ): Boolean {
        val e = red.active() ?: return false
        val out = org.froggerpro.ryuheart.red.Scope.varsOutOfScope(cmd, vars, e.scope)
        if (out.isEmpty()) return false
        pendingScopeRun.value = PendingRun(c, title, cmd, gui, out, allowSetupPrompt, ramOverlay, requiredExe, desktop)
        return true
    }

    fun confirmScopeRun() {
        val p = pendingScopeRun.value ?: return
        pendingScopeRun.value = null
        if (p.gui) {
            launchGui(
                c = p.c,
                title = p.title,
                cmd = p.cmd,
                allowSetupPrompt = p.allowSetupPrompt,
                ramOverlay = p.ramOverlay,
                requiredExe = p.requiredExe,
                scopeChecked = true,
                desktop = p.desktop,
            )
        } else {
            run(p.c, p.title, p.cmd, scopeChecked = true)
        }
    }

    fun cancelScopeRun() { pendingScopeRun.value = null }

    fun refreshOsMode() = viewModelScope.launch {
        if (rootOk.value != true) return@launch
        osModeBusy.value = true
        osModeStatus.value = KaeruMode.readStatus()
        osModeBusy.value = false
    }

    fun runKaeruAction(label: String, action: suspend () -> Root.Result) = viewModelScope.launch {
        if (rootOk.value != true) {
            message.value = "OS Security Posture ($label) requires root (KernelSU-Next / Magisk / Ryū KaeruOS). PRoot Linux shells, App access, Recon, and USB OTG work without root!"
            return@launch
        }
        osModeBusy.value = true
        val r = action()
        osModeStatus.value = KaeruMode.readStatus()
        osModeBusy.value = false
        val txt = (r.out + "\n" + r.err).trim()
        if (!r.ok) message.value = txt.ifBlank { "$label failed (${r.code})" }
        else if (txt.isNotBlank()) message.value = txt.lines().takeLast(4).joinToString("\n")
    }

    fun switchOsMode(mode: OsMode, unmountChroots: Boolean = false, quickRole: Role? = null) =
        runKaeruAction("Switch to ${mode.label}") {
            val previousRole = role.value
            KaeruMode.setMode(mode, unmountChroots).also { result ->
                if (result.ok && quickRole != null && role.value == previousRole) setRole(quickRole)
                BridgeScope.launch { StatusWidget.refresh(ctx) }
            }
        }

    fun setTorGuard(on: Boolean) = runKaeruAction("Tor kill-switch") { KaeruMode.torGuard(on) }
    fun setLabOsAirgap(on: Boolean) = runKaeruAction("OS Airgap") { KaeruMode.airgap(on) }

    fun wipeSessionTraces() {
        clearRecent()
        // Clear all default sensitive variables AND any user-added custom variables, plus Recon target/image.
        varsSave?.cancel()
        adb.reset()
        val sensitiveDefaults = setOf(
            "ADB_TARGET", "ONION", "TARGET", "URL", "DOMAIN", "USERNAME", "EMAIL", "PHONE",
            "TOKEN", "APK", "PKG", "FILE", "HASHFILE", "LHOST", "PROXY",
        )
        val toRemove = vars.keys.filter { it !in Vars.DEFAULTS }
        for (k in toRemove) vars.remove(k)
        for (k in sensitiveDefaults) {
            if (k in vars) vars[k] = ""
        }
        reconTarget.value = ""
        reconImage.value = null
        Store.saveVars(ctx, vars.toMap())
        message.value = "Cleared Recent history, custom variables, Recon target/image, and sensitive target variables."
    }

    fun burnDarkSession() = viewModelScope.launch {
        osModeBusy.value = true
        val text = burnSession(ctx, rootOk.value == true, this@AppModel)
        osModeBusy.value = false
        message.value = text
    }

    /** "Clear sessions" on a phone without root. Never the full Burn, even if root has just appeared. */
    fun clearSession() = viewModelScope.launch {
        osModeBusy.value = true
        val text = burnSession(ctx, root = false, this@AppModel)
        osModeBusy.value = false
        message.value = text
    }

    /** Work that must finish even if its page is closed. */
    fun background(block: suspend () -> Unit) = viewModelScope.launch { block() }

    fun refreshAll() = viewModelScope.launch {
        val previousBackend = useProot
        rootOk.value = Root.available()
        if (previousBackend != useProot) {
            statusChecks.values.toList().forEach { it.cancel() }
            statusChecks.clear()
            status.clear()
        }
        if (rootOk.value == true) {
            StandaloneBootstrap.ensureScriptsInstalled(ctx)
            toolsDir.value = ChrootTools.dir()
            osModeStatus.value = KaeruMode.readStatus()
            refreshSharedVault()
        } else {
            toolsDir.value = if (ProotRuntime.hasBinary(ctx)) "PRoot (rootless)" else null
            sharedVault.value = null
        }
        for (c in Chroot.values()) refresh(c)
    }

    fun refreshSharedVault() = viewModelScope.launch {
        if (useProot) {
            sharedVault.value = null
            return@launch
        }
        sharedVault.value = ChrootTools.sharedStatus()
        refreshFromLinux()
    }

    private suspend fun refreshFromLinux() {
        fromLinux.value = if (sharedVault.value?.unlocked != true) emptyList()
        else try { LinuxInbox.list() } catch (e: java.io.IOException) { emptyList() }
    }

    fun saveFromLinux(items: List<LinuxInbox.Item>) = viewModelScope.launch {
        var saved = 0
        val problem = try {
            for (item in items) {
                sharedVaultBusy.value = "Saving ${item.name}…"
                LinuxInbox.receive(ctx, item)
                saved++
            }
            null
        } catch (e: java.io.IOException) {
            e.message
        } finally {
            sharedVaultBusy.value = null
        }
        refreshFromLinux()
        message.value = if (problem == null) "Saved to Downloads: $saved file${if (saved == 1) "" else "s"}."
        else "Saved $saved of ${items.size}. $problem"
    }

    fun deleteFromLinux(item: LinuxInbox.Item) = viewModelScope.launch {
        try { LinuxInbox.drop(item) } catch (e: java.io.IOException) { message.value = e.message }
        refreshFromLinux()
    }

    fun initSharedVault(passphrase: String) = viewModelScope.launch {
        if (useProot) return@launch
        sharedVaultBusy.value = "Formatting encrypted shared vault…"
        val r = ChrootTools.sharedInit(passphrase)
        sharedVaultBusy.value = null
        sharedVault.value = ChrootTools.sharedStatus()
        message.value = if (r.ok) "Shared vault (25 GB, LUKS2) initialized and unlocked."
        else (r.err + "\n" + r.out).trim().ifBlank { "Shared vault init failed (${r.code})" }
        for (c in Chroot.values()) refresh(c)
    }

    fun unlockSharedVault(passphrase: String) = viewModelScope.launch {
        if (useProot) return@launch
        sharedVaultBusy.value = "Unlocking shared vault…"
        val r = ChrootTools.sharedUnlock(passphrase)
        sharedVaultBusy.value = null
        sharedVault.value = ChrootTools.sharedStatus()
        refreshFromLinux()
        message.value = if (r.ok) "Shared vault unlocked."
        else (r.err + "\n" + r.out).trim().ifBlank { "Shared vault unlock failed (${r.code})" }
        for (c in Chroot.values()) refresh(c)
    }

    fun lockSharedVault(force: Boolean = false) = viewModelScope.launch {
        if (useProot) return@launch
        sharedVaultBusy.value = "Locking shared vault…"
        val r = ChrootTools.sharedLock(force)
        sharedVaultBusy.value = null
        sharedVault.value = ChrootTools.sharedStatus()
        refreshFromLinux()
        message.value = if (r.ok) "Shared vault locked."
        else (r.err + "\n" + r.out).trim().ifBlank { "Shared vault lock failed (${r.code})" }
        for (c in Chroot.values()) refresh(c)
    }

    fun migrateToSharedVault(c: Chroot, keepLocal: Boolean = false) = viewModelScope.launch {
        if (useProot) return@launch
        busy[c] = "Moving ${c.label} to Shared Vault…"
        sharedVaultBusy.value = "Moving ${c.label}…"
        val r = ChrootTools.sharedMigrate(c, keepLocal)
        busy.remove(c)
        sharedVaultBusy.value = null
        sharedVault.value = ChrootTools.sharedStatus()
        refresh(c)
        message.value = if (r.ok) "${c.label} moved to Shared Vault (available on both Android and Linux)."
        else (r.err + "\n" + r.out).trim().ifBlank { "Migration failed (${r.code})" }
    }

    fun bootstrapChroot(c: Chroot) = viewModelScope.launch {
        if (useProot) {
            busy[c] = "Preparing ${c.label} (rootless PRoot)…"
            val res = ProotRuntime.bootstrapAndPrepareCmd(ctx, c) { step -> busy[c] = step }
            busy.remove(c)
            res.onSuccess { cmd ->
                val session = Sessions.openLocal("Bootstrap ${c.label}", cmd)
                go(Page.TERMINAL)
                viewModelScope.launch {
                    session.awaitFinished()
                    if (session.exitCode.value == 0) {
                        KaeruSuite.sendGlyphCue(ctx, "ops")
                        refresh(c)
                    }
                }
            }.onFailure { err ->
                message.value = "Rootless ${c.label} bootstrap failed: ${err.message}"
            }
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        busy[c] = "Preparing ${c.label}…"
        val res = StandaloneBootstrap.downloadAndPrepareCmd(ctx, c, d) { step ->
            busy[c] = step
        }
        busy.remove(c)
        res.onSuccess { cmd ->
            val session = Sessions.open("Bootstrap ${c.label}", cmd)
            go(Page.TERMINAL)
            viewModelScope.launch {
                session.awaitFinished()
                if (session.exitCode.value == 0) {
                    KaeruSuite.sendGlyphCue(ctx, "ops")
                    refresh(c)
                }
            }
        }.onFailure { err ->
            message.value = "${c.label} bootstrap failed: ${err.message}"
        }
    }

    fun deleteProotChroot(c: Chroot) = viewModelScope.launch {
        busy[c] = "Removing ${c.label}…"
        val ok = ProotRuntime.delete(ctx, c)
        busy.remove(c)
        message.value = if (ok) "Removed rootless ${c.label}." else "Could not remove ${c.label}."
        refresh(c)
    }

    fun expandChroot(c: Chroot, sizeGb: Int) = viewModelScope.launch {
        if (useProot) {
            message.value = "PRoot environments grow automatically."
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        val cmd = StandaloneBootstrap.expandCmd(ctx, c, d, sizeGb)
        Sessions.open("Expand ${c.label} → ${sizeGb}G", cmd)
        go(Page.TERMINAL)
    }

    fun refresh(c: Chroot) {
        val proot = useProot
        val previous = statusChecks[c]
        val check = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = if (proot) ProotRuntime.status(ctx, c) else ChrootTools.status(c)
                if (statusChecks[c] === coroutineContext.job && proot == useProot) status[c] = result
            } finally {
                if (statusChecks[c] === coroutineContext.job) statusChecks.remove(c)
            }
        }
        statusChecks[c] = check
        previous?.cancel()
        check.start()
    }

    private fun withDir(block: (String) -> Unit) {
        if (useProot) {
            message.value = "PRoot environments do not use native mounts."
            return
        }
        val d = toolsDir.value
        if (d == null) message.value = "Chroot tools not found. Is root granted to RyuHeart in KernelSU-Next?"
        else block(d)
    }

    /** Open a terminal tab in [c], optionally running [inner] first. */
    fun terminal(c: Chroot, title: String, inner: String? = null): TermSession? {
        if (stoppingSessions.value) return null
        if (useProot) {
            if (!ProotRuntime.isInstalled(ctx, c)) {
                message.value = "${c.label} is not bootstrapped yet. Install it under Linux."
                return null
            }
            val s = Sessions.openLocal(title, ProotRuntime.enterCmd(ctx, c, inner, keepShellOpen = !inner.isNullOrBlank()))
            go(Page.TERMINAL)
            return s
        }
        val d = toolsDir.value
        if (d == null) {
            message.value = "Chroot tools not found. Is root granted to RyuHeart in KernelSU-Next?"
            return null
        }
        val s = Sessions.open(title, ChrootTools.interactive(d, c, inner))
        go(Page.TERMINAL)
        return s
    }

    /** The scripts directory, looked up now if the first refresh has not finished yet. */
    private suspend fun ensureDir(): String? =
        toolsDir.value ?: ChrootTools.dir()?.also { toolsDir.value = it }

    private val NO_DIR = "Chroot tools not found. Is root granted to RyuHeart in KernelSU-Next?"

    /** Root (or rootless PRoot) shell in [c] (shortcut, tile or the Shell button). */
    fun shell(c: Chroot) = viewModelScope.launch {
        if (stoppingSessions.value) return@launch
        if (useProot) {
            if (!ProotRuntime.isInstalled(ctx, c)) {
                message.value = "${c.label} is not installed yet. Install it under Linux."
                go(Page.ENVIRONMENTS)
                return@launch
            }
            Store.setLastChroot(ctx, c)
            Sessions.openLocal("${c.label} PRoot", ProotRuntime.enterCmd(ctx, c, null))
            go(Page.TERMINAL)
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        if (stoppingSessions.value) return@launch
        Store.setLastChroot(ctx, c)
        Sessions.open("${c.label} shell", ChrootTools.interactive(d, c, null))
        go(Page.TERMINAL)
    }

    /**
     * Run a user command in a terminal tab, with the saved variables exported; adds it to Recent
     * (unless No-Trace). [airgap]: the whole session gets a network namespace with only loopback.
     */
    fun run(c: Chroot, title: String, cmd: String, scopeChecked: Boolean = false, airgap: Boolean = false) = viewModelScope.launch {
        if (!scopeChecked && gatedByScope(c, title, cmd, gui = false)) return@launch
        val noTrace = isNoTraceActive
        if (!noTrace) remember(c, cmd, gui = false)
        val prefix = if (noTrace) "export HISTFILE=/dev/null HISTSIZE=0; " else ""
        if (useProot) {
            if (!ProotRuntime.isInstalled(ctx, c)) {
                message.value = "${c.label} is not installed yet. Install it under Linux."
                go(Page.ENVIRONMENTS)
                return@launch
            }
            // PRoot has no root to make a namespace from outside: try unshare inside, never run online.
            val body = if (airgap) prootAirgap(Vars.wrap(cmd, vars)) else Vars.wrap(cmd, vars)
            Sessions.openLocal(title, ProotRuntime.enterCmd(ctx, c, prefix + body, keepShellOpen = true))
            go(Page.TERMINAL)
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        val note = if (airgap) "echo '[airgap] own network namespace: loopback only'; " else ""
        Sessions.open(title, ChrootTools.interactive(d, c, note + prefix + Vars.wrap(cmd, vars), airgap))
        go(Page.TERMINAL)
    }

    private fun prootAirgap(cmd: String) = "if command -v unshare >/dev/null 2>&1; then " +
        "echo '[airgap] isolated network namespace (unshare -n)'; " +
        "shbin=/bin/sh; [ -x /bin/bash ] && shbin=/bin/bash; " +
        "unshare -n \"\$shbin\" -c ${Root.q(cmd)}; " +
        "else echo '[airgap] ERROR: unshare not found; refusing to run online'; exit 127; fi"

    /** Start/stop the Parrot chroot's own Tor routing ("our AnonSurf") via kaeru-mode. */
    fun parrotTor(start: Boolean) = viewModelScope.launch {
        if (rootOk.value != true) { message.value = "Parrot privacy needs root."; return@launch }
        if (start && PrivacyGate.startBlockedReason(osModeStatus.value.mode, anonState.value) != null) {
            message.value = "Parrot Tor can't start in the current mode."; return@launch
        }
        val r = KaeruMode.parrotTor(start)
        message.value = if (r.ok) (if (start) "Parrot Tor started. Use Check Tor IP once it bootstraps." else "Parrot Tor stopped.")
                        else "Parrot Tor ${if (start) "start" else "stop"} failed: ${(r.err.ifBlank { r.out }).trim().take(200)}"
        osModeStatus.value = KaeruMode.readStatus()
        refreshAnonState()
    }

    /** Re-read the Parrot Tor state without showing a message. */
    suspend fun refreshAnonState() {
        if (rootOk.value != true) { anonState.value = AnonState.UNKNOWN; return }
        val r = KaeruMode.anonsurfStatus()
        anonState.value = PrivacyGate.parseStatus(r.out, r.code)
    }

    /** Check Parrot AnonSurf status on the Android host via kaeru-mode. */
    fun parrotTorStatus() = viewModelScope.launch {
        if (rootOk.value != true) { message.value = "Parrot privacy needs root."; return@launch }
        val r = KaeruMode.anonsurfStatus()
        val state = PrivacyGate.parseStatus(r.out, r.code)
        anonState.value = state
        val detail = (r.out + "\n" + r.err).trim().take(200)
        message.value = if (detail.isNotBlank()) "Parrot AnonSurf: ${state.name.lowercase()} ($detail)"
                        else "Parrot AnonSurf: ${state.name.lowercase()}"
    }

    private fun remember(c: Chroot, cmd: String, gui: Boolean) {
        val t = cmd.trim()
        if (t.isEmpty()) return
        Store.setLastChroot(ctx, c)
        recent.removeAll { it.chroot == c && it.command == t && it.gui == gui }
        recent.add(0, Recent(c, t, System.currentTimeMillis(), gui))
        while (recent.size > Store.MAX_RECENT) recent.removeAt(recent.lastIndex)
        Store.saveRecent(ctx, recent.toList())
    }

    fun clearRecent() { recent.clear(); Store.saveRecent(ctx, emptyList()) }

    // ---------------------------------------------------------------- favorites

    fun addFavorite(c: Chroot, title: String, cmd: String, gui: Boolean) {
        val t = cmd.trim()
        if (t.isEmpty()) return
        if (favorites.any { it.chroot == c && it.command == t && it.gui == gui }) {
            message.value = "Already in favorites."; return
        }
        favorites.add(Fav(Store.newId(), c, title.trim().ifEmpty { t.substringBefore(' ') }, t, gui))
        saveFavorites()
        message.value = "Saved to favorites."
    }

    /** Adds [t], or replaces the saved tool with the same id. */
    fun saveCustomTool(t: CustomTool) {
        val i = customTools.indexOfFirst { it.id == t.id }
        if (i >= 0) customTools[i] = t else customTools.add(t.copy(id = Store.newId()))
        Store.saveCustomTools(ctx, customTools.toList())
    }

    fun deleteCustomTool(t: CustomTool) {
        customTools.removeAll { it.id == t.id }
        Store.saveCustomTools(ctx, customTools.toList())
    }

    fun deleteFavorite(f: Fav) {
        favorites.remove(f)
        saveFavorites(listOf(f.id))
    }

    fun moveFavorite(f: Fav, up: Boolean) {
        val i = favorites.indexOf(f)
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in favorites.indices) return
        favorites[i] = favorites[j]; favorites[j] = f
        saveFavorites()
    }

    private fun saveFavorites(removed: List<String> = emptyList()) {
        Store.saveFavorites(ctx, favorites.toList())
        Launch.sync(ctx, favorites.toList(), removed)
    }

    fun runFavorite(f: Fav) = if (f.gui) launchGui(f.chroot, f.title, f.command) else run(f.chroot, f.title, f.command)

    fun pin(f: Fav) {
        if (!Launch.pin(ctx, f)) message.value = "This launcher cannot pin shortcuts. Long-press the RyuHeart icon instead."
    }

    // ---------------------------------------------------------------- variables

    fun setVar(name: String, value: String) {
        if (!Vars.NAME.matches(name)) return
        if (vars[name] == value) return
        vars[name] = value
        // Every variable is stored as one JSON string, so wait for a pause in typing.
        varsSave?.cancel()
        varsSave = viewModelScope.launch {
            delay(400)
            Store.saveVars(ctx, vars.toMap())
        }
    }

    private var varsSave: Job? = null

    fun removeVar(name: String) {
        varsSave?.cancel()
        if (name in Vars.DEFAULTS) vars[name] = "" else vars.remove(name)
        Store.saveVars(ctx, vars.toMap())
    }

    // ---------------------------------------------------------------- target variable profiles

    fun saveTargetProfile(rawName: String, keys: Collection<String> = TargetProfileStore.PROFILE_VAR_KEYS) {
        val name = rawName.trim().take(36)
        if (name.isEmpty()) return
        val snapshot = linkedMapOf<String, String>()
        for (k in keys) {
            val v = vars[k]?.trim().orEmpty()
            if (Vars.NAME.matches(k) && v.isNotEmpty()) snapshot[k] = v
        }
        // Also capture any other non-empty target vars currently set so switching restores full context.
        for ((k, v) in vars) {
            if (Vars.NAME.matches(k) && v.isNotBlank() && k !in snapshot) snapshot[k] = v.trim()
        }
        val existingIdx = targetProfiles.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        val profile = if (existingIdx >= 0) {
            TargetProfile(targetProfiles[existingIdx].id, name, snapshot).also { targetProfiles[existingIdx] = it }
        } else {
            TargetProfile(Store.newId(), name, snapshot).also { targetProfiles.add(it) }
        }
        activeProfileId.value = profile.id
        TargetProfileStore.save(ctx, targetProfiles.toList())
        TargetProfileStore.setActiveId(ctx, profile.id)
        message.value = "Saved target profile \"${profile.name}\" (${snapshot.size} vars)."
    }

    fun applyTargetProfile(profile: TargetProfile) {
        for (k in TargetProfileStore.PROFILE_VAR_KEYS) {
            if (k in vars) vars[k] = ""
        }
        for ((k, v) in profile.vars) {
            if (Vars.NAME.matches(k)) vars[k] = v
        }
        Store.saveVars(ctx, vars.toMap())
        activeProfileId.value = profile.id
        TargetProfileStore.setActiveId(ctx, profile.id)
        val reconSeed = profile.vars["DOMAIN"]?.takeIf { it.isNotBlank() }
            ?: profile.vars["TARGET"]?.takeIf { it.isNotBlank() }
            ?: profile.vars["URL"]?.takeIf { it.isNotBlank() }
        if (reconSeed != null) reconTarget.value = reconSeed
        message.value = "Switched to profile \"${profile.name}\"."
    }

    fun deleteTargetProfile(profile: TargetProfile) {
        targetProfiles.removeAll { it.id == profile.id }
        if (activeProfileId.value == profile.id) {
            activeProfileId.value = null
            TargetProfileStore.setActiveId(ctx, null)
        }
        TargetProfileStore.save(ctx, targetProfiles.toList())
        message.value = "Deleted profile \"${profile.name}\"."
    }

    /** Seeds $TARGET/$DOMAIN/$URL from Recon and adds the target (plus optional note) to Red Board. */
    fun sendTargetToRedBoard(rawTarget: String, findingTitle: String? = null, findingNote: String? = null) {
        val clean = rawTarget.trim()
        if (clean.isEmpty()) return
        val host = Recon.host(clean)
        setVar("TARGET", host)
        if (clean.startsWith("http://") || clean.startsWith("https://")) setVar("URL", clean)
        if (host.any { it.isLetter() } && host.contains('.')) setVar("DOMAIN", host)
        val active = red.active()
        if (active != null) {
            val err = red.addTarget(clean)
            val added = red.active()?.targets?.firstOrNull {
                it.value.equals(clean, ignoreCase = true) || it.value.equals(host, ignoreCase = true)
            }
            if (added != null && !findingTitle.isNullOrBlank() && !findingNote.isNullOrBlank()) {
                red.addFinding(added.id, org.froggerpro.ryuheart.red.Severity.INFO, findingTitle, findingNote, null)
            }
            if (added != null) red.openTargetId.value = added.id
            setRole(Role.RED)
            go(Page.WORKSPACE)
            message.value = if (err == null) {
                "Added $clean to Red Board (${active.name}) & set \$TARGET."
            } else {
                "Set \$TARGET=$host and opened Red Board ($err)."
            }
        } else {
            setRole(Role.RED)
            go(Page.WORKSPACE)
            message.value = "Set \$TARGET=$host. Create an engagement on Red Board to track findings."
        }
    }

    // ---------------------------------------------------------------- GUI display

    fun setGuiBackend(b: GuiBackend) { guiBackend.value = b; Store.setGuiBackend(ctx, b) }
    fun setGuiTouchMode(m: GuiTouchMode) { guiTouchMode.value = m; Store.setGuiTouchMode(ctx, m) }
    fun setGuiScale(s: GuiScalePreset) { guiScale.value = s; Store.setGuiScale(ctx, s) }
    fun setGuiOrientation(o: GuiOrientation) { guiOrientation.value = o; Store.setGuiOrientation(ctx, o) }
    fun setGuiShowExtraKeys(show: Boolean) { guiShowExtraKeys.value = show; Store.setGuiShowExtraKeys(ctx, show) }
    fun setGuiClipboardSync(enable: Boolean) { guiClipboardSync.value = enable; Store.setGuiClipboardSync(ctx, enable) }
    fun setGuiExternalMonitor(enable: Boolean) { guiExternalMonitor.value = enable; Store.setGuiExternalMonitor(ctx, enable) }

    /** Clears the ISO desktop stamp/scale markers and cleanly restarts the GUI with the full ISO look. */
    fun reapplyIsoDesktop(c: Chroot) = viewModelScope.launch {
        if (stoppingSessions.value) return@launch
        busy[c] = "Re-applying ${c.label} ISO desktop"
        try {
            if (useProot) {
                if (!ProotRuntime.isInstalled(ctx, c)) {
                    message.value = "${c.label} is not installed yet."
                    return@launch
                }
                ProotRuntime.runInProot(ctx, c, Gui.vncStopScript(c) + "\n" + Gui.reapplyIsoMarkerScript(), 30)
            } else {
                val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
                Root.run(Gui.x11StopScript(d, c), 30)
                Root.run(ChrootTools.enter(d, c, Gui.vncStopScript(c) + "\n" + Gui.reapplyIsoMarkerScript()), 30)
            }
        } finally {
            busy.remove(c)
        }
        startGuiX11(c, allowSetupPrompt = true)
    }

    /** Loads the latest Termux:X11 & XFCE desktop logs into a dialog for quick troubleshooting. */
    fun readGuiLog(c: Chroot) = viewModelScope.launch {
        busy[c] = "Reading GUI logs"
        try {
            val text = if (useProot) {
                val r = ProotRuntime.runInProot(
                    ctx,
                    c,
                    "echo '=== ${c.label} PRoot Desktop Log ==='; [ -f /root/.vnc/gui-last.log ] && tail -n 50 /root/.vnc/gui-last.log || echo '(no log)'; echo; echo '=== Xvnc Log ==='; [ -f /root/.vnc/xvnc${Gui.display(c)}.log ] && tail -n 25 /root/.vnc/xvnc${Gui.display(c)}.log || echo '(no log)'",
                    20,
                )
                (r.out + "\n" + r.err).trim()
            } else {
                val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
                val r = Root.run(Gui.guiLogScript(d, c), 20)
                (r.out + "\n" + r.err).trim()
            }
            guiLogOutput.value = c to text.ifBlank { "(no display logs yet)" }
        } finally {
            busy.remove(c)
        }
    }

    /** Reads the auto-seeded VNC password file inside [c] and shows/reports it. */
    fun readVncPassword(c: Chroot) = viewModelScope.launch {
        val r = if (useProot) {
            ProotRuntime.runInProot(ctx, c, Gui.vncPasswordReadScript(), 15)
        } else {
            val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
            Root.run(ChrootTools.enter(d, c, Gui.vncPasswordReadScript()), 15)
        }
        val pw = r.out.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        message.value = if (pw.isEmpty() || pw == "NO_SAVED_PASSWORD") {
            "${c.label} has no auto-saved VNC password. Tap Setup → Password only to set one."
        } else {
            "${c.label} VNC (127.0.0.1:${Gui.port(c)}) password: $pw"
        }
    }

    /** Launches the pending GUI desktop skipping ISO profile setup (used by "Launch Basic XFCE"). */
    fun launchPendingGuiWithoutSetup() {
        val p = pendingGui ?: return
        pendingGui = null
        guiSetup.value = null
        guiSetupCanSkip.value = false
        launchGui(p.chroot, p.title, p.cmd, allowSetupPrompt = false, ramOverlay = p.ramOverlay, requiredExe = p.requiredExe, desktop = p.desktop)
    }

    private data class PendingGui(
        val chroot: Chroot,
        val title: String,
        val cmd: String,
        val ramOverlay: Boolean = false,
        val requiredExe: String? = null,
        val desktop: Boolean = false,
    )

    private var pendingGui: PendingGui? = null

    /**
     * Install the display setup packages for [c] in a visible terminal, then automatically
     * start the display and connect to Termux:X11 (or VNC) once installation succeeds.
     */
    fun setupGuiAndConnect(c: Chroot) {
        if (stoppingSessions.value) return
        val backend = displayBackend
        val installCmd = Gui.setupCommand(c, backend)
        if (useProot) {
            if (!ProotRuntime.isInstalled(ctx, c)) {
                message.value = "${c.label} is not bootstrapped yet. Install it under Linux."
                return
            }
            val cmd = "$installCmd && echo && echo 'Display setup complete — connecting to ${backend.label}…'"
            val session = Sessions.openLocal("display setup", ProotRuntime.enterCmd(ctx, c, cmd, keepShellOpen = false))
            go(Page.TERMINAL)
            viewModelScope.launch {
                session.awaitFinished()
                if (session.exitCode.value == 0) {
                    KaeruSuite.sendGlyphCue(ctx, "ops")
                    refresh(c)
                    val p = pendingGui?.takeIf { it.chroot == c }
                    pendingGui = null
                    if (p != null) launchGui(p.chroot, p.title, p.cmd, allowSetupPrompt = false, ramOverlay = p.ramOverlay, requiredExe = p.requiredExe, desktop = p.desktop)
                    else startGuiX11(c, allowSetupPrompt = false)
                }
            }
            return
        }
        val d = toolsDir.value ?: run {
            message.value = NO_DIR
            return
        }
        // Use ChrootTools.enter (non-interactive) so the session finishes cleanly with exit code 0
        // when apk/apt/pacman completes, triggering automatic display startup & Termux:X11 launch.
        val cmd = "$installCmd && echo && echo 'Display setup complete — connecting to ${backend.label}…'"
        val session = Sessions.open("display setup", ChrootTools.enter(d, c, cmd))
        go(Page.TERMINAL)
        viewModelScope.launch {
            session.awaitFinished()
            if (session.exitCode.value == 0) {
                KaeruSuite.sendGlyphCue(ctx, "ops")
                refresh(c)
                val p = pendingGui?.takeIf { it.chroot == c }
                pendingGui = null
                if (p != null) launchGui(p.chroot, p.title, p.cmd, allowSetupPrompt = false, ramOverlay = p.ramOverlay, requiredExe = p.requiredExe, desktop = p.desktop)
                else startGuiX11(c, allowSetupPrompt = false)
            }
        }
    }

    /** Start a full GUI desktop (XFCE if installed, else openbox + xterm) and auto-open Termux:X11 (root) or VNC (rootless). */
    fun startGuiX11(c: Chroot, allowSetupPrompt: Boolean = true) {
        val desktopCmd =
            "unset SESSION_MANAGER DBUS_SESSION_BUS_ADDRESS; " +
            "if command -v startxfce4 >/dev/null 2>&1; then " +
                "if command -v dbus-run-session >/dev/null 2>&1; then exec dbus-run-session -- startxfce4; else exec startxfce4; fi; " +
                "elif command -v xterm >/dev/null 2>&1; then " +
                "exec xterm; else echo 'No XFCE desktop or xterm installed'; exit 4; fi"
        launchGui(c, "${c.label} GUI", desktopCmd, allowSetupPrompt, desktop = true)
    }

    private fun tail(r: Root.Result, fallback: String) = (r.out + "\n" + r.err).lines().map { it.trim() }
        .filter { it.isNotEmpty() && it != "STARTED" && it != "RUNNING" }.takeLast(6).joinToString("\n").ifBlank { fallback }

    /**
     * Start [cmd] on [c]'s display (starting the display if needed), then show it: the
     * Termux:X11 window for [GuiBackend.X11], a vnc:// viewer for [GuiBackend.VNC].
     * When [ramOverlay] is true (Dark mode GUI tools), runs inside `kaeru-mode dark-overlay-enter`
     * so all writes stay in noswap RAM tmpfs with no `/mnt/sdcard` mount.
     */
    fun launchGui(
        c: Chroot,
        title: String,
        cmd: String,
        allowSetupPrompt: Boolean = true,
        ramOverlay: Boolean = false,
        requiredExe: String? = null,
        scopeChecked: Boolean = false,
        desktop: Boolean = false,
    ) = viewModelScope.launch {
        if (stoppingSessions.value) return@launch
        // A desktop request verifies BOTH startxfce4 AND the distro's authentic ISO desktop profile
        // (themes, icons, wallpaper, menus). If only stock XFCE is present, reports NEED_ISO_PROFILE
        // so the user can install the full ISO look in one tap or skip straight into basic XFCE.
        val desktopCheck = if (desktop && allowSetupPrompt) {
            "command -v startxfce4 >/dev/null 2>&1 || { echo NEED_SETUP; exit 4; }\n" +
                "(${Gui.isoProfileCheckScript(c)}) || { echo NEED_ISO_PROFILE; exit 4; }\n"
        } else ""
        val prefs = currentGuiPrefs()
        if (!scopeChecked && gatedByScope(c, title, cmd, gui = true, allowSetupPrompt, ramOverlay, requiredExe, desktop)) return@launch
        val start = coroutineContext.job
        displayStarts.add(start)
        start.invokeOnCompletion { viewModelScope.launch { displayStarts.remove(start) } }
        if (useProot) {
            if (ramOverlay) {
                message.value = "Amnesic RAM overlay GUI ($title) requires root (Ryū KaeruOS)."
                return@launch
            }
            if (!ProotRuntime.isInstalled(ctx, c)) {
                message.value = "${c.label} is not installed yet. Install it under Linux."
                go(Page.ENVIRONMENTS)
                return@launch
            }
            if (cmd.isNotBlank() && !isNoTraceActive) remember(c, cmd, gui = true)
            busy[c] = if (cmd.isBlank()) "Starting VNC display" else "Starting $title"
            try {
                val server = Gui.vncServerScript(c, Gui.size(ctx).first, Gui.size(ctx).second) + "\n"
                val r = ProotRuntime.runInProot(ctx, c, Vars.exports(vars) + server + desktopCheck + Gui.clientScript(c, cmd, desktop, Gui.screen(ctx), prefs), 90)
                if (stoppingSessions.value) return@launch
                val out = r.out.lines().map { it.trim() }
                when {
                    "STARTED" in out -> showDisplay(c)
                    "NEED_ISO_PROFILE" in out -> {
                        if (allowSetupPrompt) {
                            pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                            guiSetupCanSkip.value = true
                            guiSetup.value = c
                        } else {
                            message.value = "${c.label} ISO desktop profile is still missing; check the terminal tab."
                        }
                    }
                    "NEED_SETUP" in out || "NEED_PASSWORD" in out -> {
                        if (allowSetupPrompt) {
                            pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                            guiSetupCanSkip.value = false
                            guiSetup.value = c
                        } else message.value = "${c.label} display packages still missing after setup; check the terminal tab."
                    }
                    "NEED_TOOL" in out -> guiMissing.value = c to (requiredExe ?: cmd.trim().substringBefore(' '))
                    else -> message.value = tail(r, "Rootless VNC display failed to start (${r.code}).")
                }
            } finally {
                busy.remove(c)
            }
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        if (stoppingSessions.value) return@launch
        if (cmd.isNotBlank() && !isNoTraceActive && !ramOverlay) remember(c, cmd, gui = true)
        val backend = guiBackend.value
        busy[c] = if (cmd.isBlank()) "Starting display" else "Starting $title"
        try {
            if (backend == GuiBackend.X11) {
                val x11Err = Gui.verifyX11App(ctx)
                if (x11Err != null) {
                    message.value = x11Err
                    return@launch
                }
                val s = Root.run(Gui.x11ServerScript(d, c, desktop, prefs), 60)
                if (stoppingSessions.value) return@launch
                val so = s.out.lines().map { it.trim() }
                when {
                    "NO_X11_APP" in so -> { message.value = Gui.NO_X11; return@launch }
                    "X11_UNTRUSTED" in so -> {
                        message.value = "Refusing to start Termux:X11 as root: APK failed system-partition / integrity check."
                        return@launch
                    }
                    "NEED_SETUP" in so -> {
                        if (allowSetupPrompt) {
                            pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                            guiSetupCanSkip.value = false
                            guiSetup.value = c
                        } else message.value = "${c.label} XKB/WM files not found after setup; check the terminal tab."
                        return@launch
                    }
                    "STARTED" !in so && "RUNNING" !in so -> { message.value = tail(s, "Termux:X11 failed to start (${s.code})."); return@launch }
                }
            }
            val exeCheck = desktopCheck + when (requiredExe) {
                null -> ""
                "firefox-esr" -> "command -v firefox-esr >/dev/null || command -v firefox >/dev/null || { echo NEED_TOOL; exit 6; }\n"
                else -> "command -v ${Root.q(requiredExe)} >/dev/null || { echo NEED_TOOL; exit 6; }\n"
            }
            val r = if (ramOverlay) {
                if (backend.usesVncServer) {
                    val vncRes = Root.run(ChrootTools.enter(d, c, Gui.vncServerScript(c, Gui.size(ctx).first, Gui.size(ctx).second)), 60)
                    if (stoppingSessions.value) return@launch
                    val vo = vncRes.out.lines().map { it.trim() }
                    if ("NEED_SETUP" in vo || "NEED_PASSWORD" in vo) {
                        if (allowSetupPrompt) {
                            pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                            guiSetupCanSkip.value = false
                            guiSetup.value = c
                        } else message.value = "${c.label} display setup incomplete; check the terminal tab."
                        return@launch
                    } else if (!vncRes.ok) {
                        message.value = tail(vncRes, "VNC display failed to start (${vncRes.code}).")
                        return@launch
                    }
                }
                Root.run(KaeruMode.darkOverlayGuiCmd(d, c, Vars.exports(vars) + exeCheck + Gui.clientScript(c, cmd, desktop, Gui.screen(ctx), prefs)), 90)
            } else {
                val server = if (backend.usesVncServer) Gui.vncServerScript(c, Gui.size(ctx).first, Gui.size(ctx).second) + "\n" else ""
                Root.run(ChrootTools.enter(d, c, Vars.exports(vars) + server + exeCheck + Gui.clientScript(c, cmd, desktop, Gui.screen(ctx), prefs)), 90)
            }
            if (stoppingSessions.value) return@launch
            val out = r.out.lines().map { it.trim() }
            when {
                "STARTED" in out -> showDisplay(c)
                "NEED_ISO_PROFILE" in out -> {
                    if (allowSetupPrompt) {
                        pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                        guiSetupCanSkip.value = true
                        guiSetup.value = c
                    } else message.value = "${c.label} ISO desktop profile still incomplete; check the terminal tab."
                }
                "NEED_SETUP" in out || "NEED_PASSWORD" in out -> {
                    if (allowSetupPrompt) {
                        pendingGui = PendingGui(c, title, cmd, ramOverlay, requiredExe, desktop)
                        guiSetupCanSkip.value = false
                        guiSetup.value = c
                    } else message.value = "${c.label} display setup incomplete; check the terminal tab."
                }
                "NEED_TOOL" in out -> guiMissing.value = c to (requiredExe ?: cmd.trim().substringBefore(' '))
                else -> message.value = tail(r, "Display failed to start (${r.code}).")
            }
        } finally {
            busy.remove(c)
        }
    }

    fun stopGui(c: Chroot) = viewModelScope.launch {
        if (useProot) {
            val r = ProotRuntime.runInProot(ctx, c, Gui.vncStopScript(c), 30)
            message.value = if ("STOPPED" in r.out) "${c.label} VNC display stopped." else "Stop failed: ${r.err.take(200)}"
            return@launch
        }
        val d = ensureDir() ?: run { message.value = NO_DIR; return@launch }
        val r = if (guiBackend.value == GuiBackend.X11) Root.run(Gui.x11StopScript(d, c), 30)
            else Root.run(ChrootTools.enter(d, c, Gui.vncStopScript(c)), 30)
        message.value = if ("STOPPED" in r.out) "${c.label} display stopped." else "Stop failed: ${r.err.take(200)}"
    }

    val stoppingSessions = mutableStateOf(false)
    private val displayStarts = mutableSetOf<Job>()

    fun stopAllSessions() = viewModelScope.launch {
        if (stoppingSessions.value) return@launch
        stoppingSessions.value = true
        try {
            pendingGui = null
            guiSetup.value = null
            val terminalCount = Sessions.sessions.size
            Sessions.closeAll()
            // Let any command already starting a display settle before removing its sockets.
            displayStarts.toList().joinAll()
            val failures = mutableListOf<String>()
            val nativeDir = if (rootOk.value == true) ChrootTools.dir() else null
            for (c in Chroot.values()) {
                if (ProotRuntime.isInstalled(ctx, c)) {
                    val result = ProotRuntime.runInProot(ctx, c, Gui.vncStopScript(c), 15)
                    if (!result.ok) failures += "${c.label} PRoot display"
                }
                if (nativeDir != null && !Root.run(Gui.managedNativeStopScript(nativeDir, c), 15).ok) {
                    failures += "${c.label} native display"
                }
            }
            // Leave the screen clear: dismiss the Termux:X11 viewer after the servers are gone.
            if (nativeDir != null) Root.run(Gui.x11ViewerStopScript(), 10)
            message.value = if (failures.isEmpty()) {
                "Closed $terminalCount terminal tab(s) and cleaned up display sessions."
            } else {
                "Closed $terminalCount terminal tab(s). Could not clean up ${failures.joinToString()}."
            }
        } finally {
            stoppingSessions.value = false
        }
    }

    /** Show [c]'s display in the current backend's viewer (Built-in RFB viewer, Termux:X11, or external VNC). */
    fun showDisplay(c: Chroot) {
        if (stoppingSessions.value) return
        when (displayBackend) {
            GuiBackend.X11 -> if (!Gui.openX11(ctx, c)) message.value = Gui.NO_X11
            GuiBackend.VNC -> if (!Gui.openVnc(ctx, c)) message.value = Gui.NO_VIEWER.format(Gui.port(c))
            GuiBackend.EMBEDDED -> {
                viewModelScope.launch {
                    val pw = runCatching {
                        val res = if (useProot) {
                            ProotRuntime.runInProot(ctx, c, Gui.vncPasswordReadScript(), 10)
                        } else {
                            val d = ensureDir()
                            if (d != null) Root.run(ChrootTools.enter(d, c, Gui.vncPasswordReadScript()), 10)
                            else Root.Result(1, "", "")
                        }
                        res.out.trim().takeIf { it.isNotBlank() && it != "NO_SAVED_PASSWORD" } ?: ""
                    }.getOrDefault("")
                    EmbeddedVncActivity.launch(ctx, Gui.port(c), "${c.label} Desktop", pw)
                }
            }
        }
    }

    // ---------------------------------------------------------------- intents

    /**
     * Shortcut, tile and share intents. Shared text only becomes a target the user still has to
     * confirm; role, OS-mode, favorite, and direct shell intents run only when carrying this
     * install's secret token (untrusted shell intents such as static launcher shortcuts switch
     * to Linux > Environments and ask the user to confirm first).
     */
    fun handleIntent(i: Intent) {
        // Our own notification. Another app can at most open this page.
        if (i.getStringExtra(MainActivity.EXTRA_PAGE) == Page.ACCESS.name) return go(Page.ACCESS)
        // The Red Team launcher alias opens straight into the board for this launch only
        // (no persisted last-role, no OS-mode change).
        if (i.component?.className?.endsWith(".RedTeamLauncher") == true) {
            role.value = Role.RED
            go(Page.WORKSPACE)
            return
        }
        if (i.component?.className?.endsWith(".BlueTeamLauncher") == true) {
            role.value = Role.BLUE
            go(Page.WORKSPACE)
            return
        }
        if (i.component?.className?.endsWith(".DarkTorLauncher") == true) {
            role.value = Role.DARK
            go(Page.WORKSPACE)
            return
        }
        if (i.component?.className?.endsWith(".RfLauncher") == true) {
            role.value = Role.WIRELESS
            go(Page.WORKSPACE)
            return
        }
        if (i.component?.className?.endsWith(".LabLauncher") == true) {
            role.value = Role.LAB
            go(Page.WORKSPACE)
            return
        }
        if (i.component?.className?.endsWith(".MobileLauncher") == true ||
            i.hasExtra(ConsoleChoices.PACKAGE_SCREEN) || i.hasExtra(ConsoleChoices.PRESET)
        ) {
            // External navigation may preselect labels only. It cannot supply a target or execute.
            transferRequested.value = i.getBooleanExtra(ConsoleChoices.PACKAGE_SCREEN, false)
            val choice = i.getStringExtra(ConsoleChoices.PRESET)
            val interval = i.getIntExtra(ConsoleChoices.PERIOD, 0)
            if (choice != null && choice in ConsoleChoices.diagnostics && interval in ConsoleChoices.intervals) {
                diagnosticChoice.value = choice to interval
            }
            role.value = Role.MOBILE
            go(Page.TARGETS)
            return
        }
        when (i.action) {
            Launch.ACTION_MOBILE_ADB -> {
                role.value = Role.MOBILE
                go(Page.TARGETS)
            }
            Launch.ACTION_SHELL -> {
                val c = Store.chroot(i.getStringExtra(Launch.EXTRA_CHROOT)) ?: return
                if (Launch.trusted(ctx, i)) {
                    shell(c)
                } else {
                    go(Page.ENVIRONMENTS)
                    pendingShell.value = c
                }
            }
            Launch.ACTION_ROLE -> {
                if (!Launch.trusted(ctx, i)) {
                    message.value = "Ignored a role intent that did not come from this app."
                    return
                }
                Role.values().firstOrNull { it.name == i.getStringExtra(Launch.EXTRA_ROLE) }?.let {
                    setRole(it)
                    go(Page.WORKSPACE)
                }
            }
            Launch.ACTION_OS_MODE -> {
                if (!Launch.trusted(ctx, i)) {
                    message.value = "Ignored an OS security mode intent that did not come from this app."
                    return
                }
                val m = OsMode.fromId(i.getStringExtra(Launch.EXTRA_OS_MODE))
                go(Page.HOME)
                when (m) {
                    OsMode.DARK -> setRole(Role.DARK)
                    OsMode.HARDENED -> setRole(Role.BLUE)
                    OsMode.RF -> setRole(Role.WIRELESS)
                    else -> {}
                }
                switchOsMode(m)
            }
            Launch.ACTION_FAVORITE -> {
                if (!Launch.trusted(ctx, i)) { message.value = "Ignored a favorite shortcut that did not come from this app."; return }
                val f = favorites.firstOrNull { it.id == i.getStringExtra(Launch.EXTRA_ID) }
                if (f == null) message.value = "That favorite was deleted." else runFavorite(f)
            }
            Launch.ACTION_TOOL -> {
                if (!Launch.trusted(ctx, i)) { message.value = "Ignored a tool intent that did not come from this app."; return }
                toolQuery.value = i.getStringExtra(Launch.EXTRA_ID).orEmpty().take(100)
                go(Page.INSTALLED)
            }
            Intent.ACTION_SEND -> {
                if (i.type?.startsWith("image/") == true) {
                    val uri = if (android.os.Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                    else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
                    if (uri == null) message.value = "No image in the share."
                    else { reconImage.value = uri; reconTab.value = RECON_EXIF; go(Page.RECON) }
                    return
                }
                val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4096)?.toString()?.trim()
                val t = ShareParse.parse(text)
                if (t == null) message.value = "No URL, hostname or IP address found in the shared text."
                else if (i.getStringExtra(KaeruSuite.EXTRA_TAB) == SuiteRoutes.TAB_PORTS) {
                    shared.value = t; reconTarget.value = text.orEmpty(); reconTab.value = RECON_PORTS; go(Page.RECON)
                }
                else { shared.value = t; reconTarget.value = text.orEmpty(); go(Page.WORKSPACE) }
            }
        }
    }

    fun mount(c: Chroot) = withDir { d -> runAction(c, "Mounting", ChrootTools.mount(d, c)) }

    /** Termux:X11 runs outside the chroot, so stop it first or /tmp would only lazily unmount. */
    fun unmount(c: Chroot, force: Boolean) = withDir { d ->
        runAction(c, "Unmounting", Gui.x11StopScript(d, c) + " >/dev/null\n" + ChrootTools.unmount(d, c, force))
    }

    private fun runAction(c: Chroot, label: String, cmd: String) = viewModelScope.launch {
        busy[c] = label
        val r = Root.run(cmd, 300)
        busy.remove(c)
        message.value = (r.out + "\n" + r.err).lines().map { it.trim() }.filter { it.isNotEmpty() }
            .takeLast(4).joinToString("\n").ifBlank { if (r.ok) "$label: done" else "$label failed (${r.code})" }
        refresh(c)
    }

    fun indexTools(c: Chroot) = viewModelScope.launch {
        busy[c] = "Indexing tools"
        toolsError.remove(c)
        val exec: (suspend (String) -> Root.Result)? =
            if (useProot) { script -> ProotRuntime.runInProot(ctx, c, script, 600) } else null
        ChrootTools.indexTools(c, exec)
            .onSuccess { tools[c] = it; saveToolCache(c, it) }
            .onFailure { toolsError[c] = it.message ?: it.toString() }
        busy.remove(c)
        refresh(c)
    }

    fun loadCategories(c: Chroot) = viewModelScope.launch {
        busy[c] = "Loading categories"
        val exec: (suspend (String) -> Root.Result)? =
            if (useProot) { cmd -> ProotRuntime.runInProot(ctx, c, cmd, 300) } else null
        categories[c] = ChrootTools.installableCategories(c, exec)
        busy.remove(c)
    }

    // Tool index cache: one tab-separated line per tool (pkg, description, categories, commands).
    // v2: index gained the "standard" category. v3: apt index is prefix-aware (Parrot gets
    // parrot-tools-* categories) and emits E records; older caches are ignored so they rebuild.
    private fun cacheFile(c: Chroot) = File(getApplication<Application>().filesDir, "tools-v3-${c.id}.tsv")

    private fun saveToolCache(c: Chroot, list: List<Tool>) = viewModelScope.launch(Dispatchers.IO) {
        cacheFile(c).writeText(list.joinToString("\n") { t ->
            listOf(t.pkg, t.description.replace('\t', ' '), t.categories.joinToString(","), t.commands.joinToString(","))
                .joinToString("\t")
        })
    }

    private fun loadToolCache(c: Chroot): List<Tool>? = try {
        cacheFile(c).takeIf { it.exists() }?.readLines()?.mapNotNull { l ->
            val f = l.split('\t')
            if (f.size < 4) null
            else Tool(f[0], f[1], f[3].split(',').filter { it.isNotEmpty() }, f[2].split(',').filter { it.isNotEmpty() }.toSet())
        }
    } catch (e: Exception) { null }

    suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}
