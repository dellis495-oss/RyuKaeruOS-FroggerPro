// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.calculator.core.CalcEngine
import org.froggerpro.calculator.core.CodeGate
import org.froggerpro.calculator.core.Vault
import org.froggerpro.common.CovertPanic
import org.froggerpro.common.KaeruTheme

private const val PICKER_LIMIT_MS = 120_000L

class CalculatorActivity : ComponentActivity() {
    internal val calc = CalcState()
    internal var vault by mutableStateOf<Vault?>(null)
        private set

    /** Files shared to the vault; they wait until it is opened. */
    internal val incoming = mutableStateListOf<Uri>()

    /** Everything that touches the vault runs here, one job after another. */
    internal val vaultThread = Dispatchers.IO.limitedParallelism(1)

    /** Set while Android's file picker is in front, so choosing a file does not lock the vault. */
    internal var picking = false
    private var openJob: Job? = null
    private var leftLock: Job? = null
    private var leftAt = 0L

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = lockVault()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        if (savedInstanceState == null) take(intent)
        setContent {
            val open = vault
            if (open == null) CalculatorTheme { CalculatorScreen(calc, ::equalsPressed) }
            else KaeruTheme { VaultScreen(this, open) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onStart() {
        super.onStart()
        leftLock?.cancel()
        // The timer does not run while Android has the app frozen, so the clock is checked as well.
        if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt > PICKER_LIMIT_MS) lockVault()
        leftAt = 0
    }

    override fun onStop() {
        super.onStop()
        if (!picking) return lockVault()
        // The file picker may have been left behind with the home button.
        leftAt = SystemClock.elapsedRealtime()
        leftLock = lifecycleScope.launch { delay(PICKER_LIMIT_MS); lockVault() }
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        lockVault()
        super.onDestroy()
    }

    private fun take(intent: Intent?) {
        incoming.clear()
        when (intent?.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { incoming += it }
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { incoming += it }
        }
        // Never read our own private files through a crafted file:// link.
        incoming.removeAll { it.scheme != "content" }
    }

    private fun equalsPressed() {
        val typed = calc.expression
        calc.showResult()
        if (CodeGate.isCandidate(typed)) tryCode(typed)
    }

    /** Quiet on purpose: a wrong code looks like any other number. */
    private fun tryCode(code: String) {
        openJob?.cancel()
        openJob = lifecycleScope.launch {
            val shown = calc.expression
            val opened = withContext(vaultThread) {
                val store = vaultStore(this@CalculatorActivity)
                if (!store.exists()) return@withContext null
                val tries = Tries(this@CalculatorActivity)
                delay(CodeGate.waitMs(tries.count))
                // Counted first, so killing the app during the check does not give a free try.
                withContext(NonCancellable) {
                    tries.count = minOf(tries.count + 1, 1_000)
                    val v = runCatching { store.open(code) }.getOrNull()
                    if (v != null) {
                        tries.count = 0
                        store.removeUnfinished()
                    }
                    v
                }
            } ?: return@launch
            if (calc.expression != shown || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                opened.lock()
                return@launch
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setRecentsScreenshotEnabled(false)
            calc.clear()
            if (opened.isDecoy) CovertPanic.trigger(this@CalculatorActivity)
            vault = opened
        }
    }

    internal fun lockVault() {
        openJob?.cancel()
        picking = false
        val open = vault ?: return
        vault = null
        incoming.clear()
        calc.clear()
        // After a running import has finished or failed, so it cannot be cut off with a cleared key.
        kotlinx.coroutines.CoroutineScope(vaultThread).launch { open.lock() }
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(true)
    }
}

/** What is on the calculator's display. Plain numbers are never kept in the history. */
internal class CalcState {
    var expression by mutableStateOf("")
        private set
    var result by mutableStateOf("")
        private set
    val history = mutableStateListOf<Pair<String, String>>()
    var memory by mutableStateOf<String?>(null)
        private set
    private var finished = false

    fun type(key: String) {
        val operator = key in listOf("+", "−", "×", "÷", "%")
        if (finished && !operator) expression = ""
        finished = false
        if (operator && key != "−" && (expression.isEmpty() || expression.endsWith("("))) return
        if (operator && key != "%" && expression.lastOrNull()?.let { it in "+−×÷" } == true) {
            expression = expression.dropLast(1)
        }
        if (expression.length < CalcEngine.MAX_LENGTH) expression += key
        preview()
    }

    fun bracket() {
        val open = expression.count { it == '(' } - expression.count { it == ')' }
        val last = expression.lastOrNull()
        type(if (open > 0 && last != null && (last.isDigit() || last in ".)%")) ")" else "(")
    }

    fun back() {
        finished = false
        expression = expression.dropLast(1)
        preview()
    }

    fun clear() {
        expression = ""
        result = ""
        finished = false
    }

    fun put(value: String) {
        expression = value.replace('-', '−')
        finished = false
        preview()
    }

    private fun preview() {
        result = if (expression.any { it in "+−×÷%(" }) CalcEngine.evaluate(expression).orEmpty() else ""
    }

    fun showResult() {
        if (expression.isEmpty()) return
        val value = CalcEngine.evaluate(expression)
        if (value == null) {
            result = "Error"
            return
        }
        if (expression.any { it in "+−×÷%(" }) {
            history.add(0, expression to value)
            if (history.size > 50) history.removeAt(history.lastIndex)
            // Scientific notation cannot be typed on, so it stays a result only.
            if ('E' !in value) expression = value.replace('-', '−')
        }
        result = if ('E' in value) value else ""
        finished = true
    }

    fun memoryAdd(sign: String) {
        val now = CalcEngine.evaluate(expression) ?: return
        memory = CalcEngine.evaluate("${memory ?: "0"}$sign($now)")?.takeIf { 'E' !in it } ?: memory
    }

    fun memoryClear() { memory = null }
}
