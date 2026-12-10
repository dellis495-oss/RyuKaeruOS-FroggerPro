// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** Retains local PTYs across panel close/reopen until screen-off, Burn, or an explicit close. */
internal object HomeShell : ShellPool({ ctx, id -> HomeShellClient(ctx, id) })

/** Live Termux bash sessions, bridged through the Termux-side socat helper (see TermuxBridge). */
internal object TermuxShell : ShellPool(TermuxBridge::openInteractive)

internal open class ShellPool(private val factory: (Context, Int) -> HomeShellClient) {
    private val MAX_SESSIONS = 6
    private val openSessions = mutableStateListOf<HomeShellClient>()
    private var nextId = 1
    val sessions: List<HomeShellClient> get() = openSessions
    val canAdd: Boolean get() = openSessions.size < MAX_SESSIONS

    var active by mutableStateOf<HomeShellClient?>(null)
        private set

    fun select(shell: HomeShellClient) { active = shell }

    fun add(context: Context) {
        if (!canAdd) return
        val shell = factory(context.applicationContext, nextId++)
        openSessions.add(shell)
        active = shell
    }

    fun close(shell: HomeShellClient) {
        shell.finish()
        openSessions.remove(shell)
        if (active === shell) active = openSessions.lastOrNull()
    }

    fun clear() {
        openSessions.forEach(HomeShellClient::finish)
        openSessions.clear()
        active = null
        nextId = 1
    }
}

internal class HomeShellClient(
    private val context: Context,
    val id: Int,
    args: Array<String> = arrayOf("sh", "-i"),
    extraEnv: Array<String> = emptyArray(),
    private val closeProcessGroup: Boolean = false,
) : TerminalSessionClient, TerminalViewClient {
    val session = TerminalSession(
        "/system/bin/sh",
        context.filesDir.absolutePath,
        args,
        arrayOf(
            "TERM=xterm-256color",
            "PATH=/product/bin:/system_ext/bin:/system/bin:/vendor/bin",
            "HOME=${context.filesDir.absolutePath}",
            "TMPDIR=${context.cacheDir.absolutePath}",
            "LANG=C.UTF-8",
        ) + extraEnv,
        4000,
        this,
    )

    private var view: TerminalView? = null
    private var ctrl by mutableStateOf(false)
    var exitStatus by mutableStateOf<Int?>(null)
        private set
    val controlActive: Boolean get() = ctrl

    fun finish() {
        val pid = session.pid
        if (pid <= 0) return
        if (closeProcessGroup) {
            try {
                // The Termux PTY starts its subprocess in its own session and process group.
                Os.kill(-pid, OsConstants.SIGKILL)
                return
            } catch (_: ErrnoException) {
                // The group may have ended between reading the PID and sending the signal.
            }
        }
        session.finishIfRunning()
    }

    fun attach(terminalView: TerminalView) {
        view = terminalView
        terminalView.setTerminalViewClient(this)
        terminalView.setTextSize(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics,
        ).toInt())
        terminalView.attachSession(session)
        terminalView.post {
            if (view === terminalView) terminalView.requestFocus()
        }
    }

    fun detach(terminalView: TerminalView) {
        if (view === terminalView) {
            view = null
            ctrl = false
        }
    }

    fun toggleControl() { ctrl = !ctrl }

    fun sendKey(code: Int) {
        val emulator = session.emulator ?: return
        val sequence = KeyHandler.getCode(
            code, 0, emulator.isCursorKeysApplicationMode, emulator.isKeypadApplicationMode,
        )
        if (sequence != null) session.write(sequence)
    }

    fun showKeyboard() {
        val terminalView = view ?: return
        terminalView.requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(terminalView, 0)
    }

    override fun onTextChanged(changedSession: TerminalSession) { view?.onScreenUpdated() }
    override fun onSessionFinished(finishedSession: TerminalSession) {
        exitStatus = finishedSession.exitStatus
        view?.onScreenUpdated()
    }
    override fun onTitleChanged(changedSession: TerminalSession) {}
    override fun onBell(session: TerminalSession) {}
    override fun onColorsChanged(session: TerminalSession) { view?.invalidate() }
    override fun onTerminalCursorStateChange(state: Boolean) { view?.invalidate() }
    override fun getTerminalCursorStyle(): Int? = null

    override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("Terminal", text.orEmpty())
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        clipboard.setPrimaryClip(clip)
    }

    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        session?.emulator?.paste(text)
    }

    override fun onScale(scale: Float) = scale
    override fun onSingleTapUp(event: MotionEvent?) { showKeyboard() }
    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = view?.hasFocus() == true
    override fun copyModeChanged(copyMode: Boolean) {}
    override fun onKeyDown(keyCode: Int, event: KeyEvent?, session: TerminalSession?) = false
    override fun onKeyUp(keyCode: Int, event: KeyEvent?) = false
    override fun onLongPress(event: MotionEvent?) = false
    override fun readControlKey() = ctrl
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
        ctrl = false
        return false
    }
    override fun onEmulatorSet() {}
    override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
    override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
    override fun logInfo(tag: String?, message: String?) {}
    override fun logDebug(tag: String?, message: String?) {}
    override fun logVerbose(tag: String?, message: String?) {}
    override fun logStackTraceWithMessage(tag: String?, message: String?, error: Exception?) {
        Log.e(tag, message.orEmpty(), error)
    }
    override fun logStackTrace(tag: String?, error: Exception?) { Log.e(tag, "", error) }
}
