// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// One encrypted file, unlocked in memory: shared by KaeruPass and KaeruNotes.
package org.froggerpro.common

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object VaultFiles {
    const val MIN_PASSPHRASE = 12

    /** The old file stays complete until the new one is on the disk, so a crash never loses both. */
    fun writeAtomic(file: File, bytes: ByteArray) {
        val dir = file.absoluteFile.parentFile ?: throw IOException("No folder for ${file.name}")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.name}")
        val tmp = File.createTempFile(".${file.name}.", ".tmp", dir)
        try {
            FileOutputStream(tmp).use {
                it.write(bytes)
                it.fd.sync()
            }
            if (!tmp.renameTo(file)) throw IOException("Could not replace ${file.name}")
        } finally {
            tmp.delete()
        }
    }

    /** Why this passphrase cannot protect a new file, or null when it can. */
    fun newPassphraseProblem(pass: String, repeat: String): String? = when {
        pass.length < MIN_PASSPHRASE -> "Use at least $MIN_PASSPHRASE characters. Nobody can reset this passphrase."
        pass != repeat -> "The two passphrases are not the same."
        else -> null
    }
}

/** Call from the main thread. Saves run one after another and finish even when the screen closes. */
class VaultSession<T : Any>(
    val file: File,
    private val seal: (T, String) -> ByteArray,
    private val unseal: (ByteArray, String) -> T,
    private val fresh: () -> T,
) {
    /** The unlocked content, or null while locked. */
    var value: T? by mutableStateOf(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    var exists by mutableStateOf(file.isFile)
        private set

    private var passphrase = ""
    private var lockGen = 0L
    private var writeSeq = 0L
    private var committedSeq = 0L

    fun unlock(pass: String, repeat: String, onOpen: (T) -> Unit = {}) {
        if (busy) return
        val creating = !file.isFile
        error = (if (creating) VaultFiles.newPassphraseProblem(pass, repeat) else null).orEmpty()
        if (error.isNotEmpty()) return
        val gen = lockGen
        busy = true
        SCOPE.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (creating) fresh().also { VaultFiles.writeAtomic(file, seal(it, pass)) } else unseal(file.readBytes(), pass)
                }
            }
            busy = false
            exists = file.isFile
            // Ignore completion if lock() was called while unlock() was in flight.
            if (gen != lockGen) return@launch
            result.onSuccess {
                passphrase = pass
                value = it
                onOpen(it)
            }.onFailure { error = it.message ?: "Could not open the file" }
        }
    }

    /** Applies [change] at once, then saves. [done] gets null, or why the save failed. */
    fun update(change: (T) -> T, done: (String?) -> Unit = {}) {
        val next = change(value ?: return)
        val pass = passphrase
        val seq = ++writeSeq
        value = next
        SCOPE.launch {
            val failure = WRITES.withLock {
                // Skip if a newer snapshot was already persisted to disk.
                if (seq < committedSeq) return@withLock null
                withContext(Dispatchers.IO) {
                    runCatching { VaultFiles.writeAtomic(file, seal(next, pass)) }.exceptionOrNull()
                }.also { err ->
                    if (err == null && seq > committedSeq) committedSeq = seq
                }
            }
            done(failure?.let { "Not saved: ${it.message ?: it.javaClass.simpleName}" })
        }
    }

    fun lock() {
        lockGen++
        value = null
        passphrase = ""
        error = ""
    }

    private companion object {
        val SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val WRITES = Mutex()
    }
}

/** Locks when the app has been off the screen for [afterMs]. */
@Composable
fun AutoLock(active: Boolean, afterMs: Long = 60_000L, onLock: () -> Unit) {
    val activity = LocalContext.current as? ComponentActivity ?: return
    val lock by rememberUpdatedState(onLock)
    DisposableEffect(active) {
        if (!active) return@DisposableEffect onDispose {}
        val handler = Handler(Looper.getMainLooper())
        var hiddenAt = 0L
        val timer = Runnable { lock() }
        val watcher = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    hiddenAt = SystemClock.elapsedRealtime()
                    handler.postDelayed(timer, afterMs)
                }
                // Android pauses timers of hidden apps, so check the clock again on return.
                Lifecycle.Event.ON_START -> {
                    handler.removeCallbacks(timer)
                    if (hiddenAt > 0L && SystemClock.elapsedRealtime() - hiddenAt >= afterMs) lock()
                    hiddenAt = 0L
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(watcher)
        onDispose {
            handler.removeCallbacks(timer)
            activity.lifecycle.removeObserver(watcher)
        }
    }
}

/** Passphrase entry; asks twice when the file does not exist yet. */
@Composable
fun <T : Any> VaultUnlockCard(session: VaultSession<T>, title: String, createLabel: String, onOpen: (T) -> Unit = {}) {
    var pass by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    KaeruCard {
        Text(title, color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it; session.error = "" },
            label = { Text("Passphrase") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!session.exists) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = repeat,
                onValueChange = { repeat = it; session.error = "" },
                label = { Text("Repeat passphrase") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "At least ${VaultFiles.MIN_PASSPHRASE} characters. If you forget it, nobody can open this file.",
                color = KaeruTokens.TextSecondary,
                fontSize = 12.sp,
            )
        }
        if (session.error.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(session.error, color = KaeruTokens.Crimson, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Button(
            enabled = !session.busy && pass.isNotEmpty(),
            onClick = { session.unlock(pass, repeat, onOpen) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (session.busy) "Working…" else if (session.exists) "Unlock" else createLabel) }
    }
}
