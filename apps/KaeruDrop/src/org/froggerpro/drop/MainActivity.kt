// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.drop

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruNavBar
import org.froggerpro.common.KaeruNavItem
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.LanAccessCard
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import org.froggerpro.drop.core.DropCrypto
import org.froggerpro.drop.core.DropSession
import org.froggerpro.drop.core.TransferResult

class MainActivity : ComponentActivity() {
    /** A pairing link or shared content that the screen has not taken over yet. */
    private var incoming by mutableStateOf<Incoming?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        val next = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { Incoming(link = it) }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    stream != null -> Incoming(stream = stream)
                    text == null -> null
                    text.trim().startsWith("kaerudrop://") -> Incoming(link = text.trim())
                    else -> Incoming(text = text)
                }
            }
            else -> null
        }
        if (next != null) incoming = next
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent {
            KaeruTheme {
                KaeruDropApp(incoming = incoming, onIncomingTaken = { incoming = null })
            }
        }
    }
}

private data class Incoming(val link: String = "", val stream: Uri? = null, val text: String = "")

/** A yes/no question asked from a transfer thread. */
private class Question(val title: String, val body: String, val action: String) {
    private val answer = ArrayBlockingQueue<Boolean>(1)
    fun reply(yes: Boolean) { answer.offer(yes) }
    fun waitForReply(): Boolean = answer.poll(110, TimeUnit.SECONDS) ?: false
}

@Composable
private fun KaeruDropApp(incoming: Incoming?, onIncomingTaken: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var tab by remember { mutableIntStateOf(0) }
    val history = remember { mutableStateListOf<Pair<String, TransferResult>>() }

    var pickedFile by remember { mutableStateOf<File?>(null) }
    var uriText by remember { mutableStateOf("") }
    var hostText by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf(DropCrypto.DEFAULT_PORT.toString()) }
    var sendSas by remember { mutableStateOf("—") }
    var sendProgress by remember { mutableFloatStateOf(0f) }
    var sendStatus by remember { mutableStateOf("Ready for encrypted KDRP1 transfer.") }

    var recvUri by remember { mutableStateOf("Start receiver to generate kaerudrop:// URI.") }
    var recvSas by remember { mutableStateOf("—") }
    var recvProgress by remember { mutableFloatStateOf(0f) }
    var recvStatus by remember { mutableStateOf("Idle.") }
    var recvStop by remember { mutableStateOf<AtomicBoolean?>(null) }

    var question by remember { mutableStateOf<Question?>(null) }
    var sending by remember { mutableStateOf(false) }

    /** Blocks the transfer thread until the person answers. */
    fun ask(q: Question): Boolean {
        question = q
        return try { q.waitForReply() } finally { question = null }
    }

    fun setLink(text: String) {
        uriText = text
        runCatching { DropCrypto.parseDropUri(text) }.onSuccess {
            hostText = it.host
            portText = it.port.toString()
        }
    }

    suspend fun pick(copy: () -> File?) {
        val file = withContext(Dispatchers.IO) { runCatching(copy).getOrNull() }
        pickedFile = file
        sendStatus = file?.let { "Selected: ${it.name} (${it.length()} bytes)" } ?: "Could not read this file"
    }

    LaunchedEffect(incoming) {
        val got = incoming ?: return@LaunchedEffect
        tab = 0
        when {
            got.link.isNotEmpty() -> {
                setLink(got.link)
                sendStatus = "Pairing link read. Pick a file, then send."
            }
            got.stream != null -> pick { copyUriToCache(ctx, got.stream) }
            else -> pick { outbox(ctx).resolve("shared-text.txt").apply { writeText(got.text) } }
        }
        onIncomingTaken()
    }

    question?.let { q ->
        AlertDialog(
            onDismissRequest = { q.reply(false) },
            containerColor = KaeruTokens.Surface,
            title = { Text(q.title, color = KaeruTokens.TextPrimary) },
            text = { Text(q.body, color = KaeruTokens.TextSecondary) },
            confirmButton = { Button(onClick = { q.reply(true) }) { Text(q.action) } },
            dismissButton = { TextButton(onClick = { q.reply(false) }) { Text("No") } },
        )
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch { pick { copyUriToCache(ctx, uri) } }
        }
    }

    val navItems = remember {
        listOf(
            KaeruNavItem("Send", Icons.Default.Upload),
            KaeruNavItem("Receive", Icons.Default.Download),
            KaeruNavItem("Air-Gap", Icons.Default.QrCode2),
            KaeruNavItem("History", Icons.Default.History),
        )
    }

    Scaffold(
        containerColor = KaeruTokens.Obsidian,
        topBar = {
            KaeruTopBar(
                title = "KaeruDrop",
                subtitle = "Offline P2P encrypted share · KDRP1",
                icon = Icons.Default.CloudOff,
                liveDot = recvStop != null,
            )
        },
        bottomBar = {
            KaeruNavBar(items = navItems, selectedIndex = tab, onSelect = { tab = it }, modifier = Modifier.navigationBarsPadding())
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().background(KaeruTokens.Obsidian).padding(pad)) {
            when (tab) {
                0 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LanAccessCard("KaeruDrop sends files straight to a device on your own network.")
                    HeroPanel(
                        eyebrow = "ZERO CLOUD · X25519 + AES-256-GCM",
                        title = "Encrypted P2P Drop",
                        body = "Stream files directly over LAN or USB-NCM TCP with per-chunk GCM tags and SHA-256 verification.",
                    ) {
                        Button(
                            onClick = { filePicker.launch("*/*") },
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(pickedFile?.name ?: "Pick file to send") }
                    }
                    KaeruCard {
                        OutlinedTextField(value = uriText, onValueChange = { setLink(it) }, label = { Text("kaerudrop:// URI (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = hostText, onValueChange = { hostText = it }, label = { Text("Peer IP") }, modifier = Modifier.weight(1.4f), singleLine = true)
                            OutlinedTextField(value = portText, onValueChange = { portText = it }, label = { Text("Port") }, modifier = Modifier.weight(0.6f), singleLine = true)
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val f = pickedFile ?: return@Button
                                sending = true
                                scope.launch {
                                    sendStatus = "Connecting…"
                                    sendProgress = 0f
                                    try {
                                        val res = withContext(Dispatchers.IO) {
                                            val parsed = if (uriText.startsWith("kaerudrop://")) DropCrypto.parseDropUri(uriText) else null
                                            DropSession.sendFile(
                                                host = parsed?.host ?: hostText.trim(),
                                                port = parsed?.port ?: (portText.toIntOrNull() ?: DropCrypto.DEFAULT_PORT),
                                                file = f,
                                                expectedReceiverPub = parsed?.pubRaw,
                                                sessionId = parsed?.sessionId,
                                                onSas = { s -> mainHandler.post { sendSas = s } },
                                                confirmSas = { code ->
                                                    ask(Question("Compare the code", "Does the receiving device show $code? If not, someone else is on the line.", "Same code"))
                                                },
                                                onProgress = { a, b ->
                                                    val p = if (b > 0) a.toFloat() / b.toFloat() else 1f
                                                    mainHandler.post { sendProgress = p }
                                                },
                                            )
                                        }
                                        sendProgress = 1f
                                        sendStatus = "Verified: ${res.name} (${res.size} B) · ${res.sha256.take(12)}…"
                                        history.add(0, "Sent" to res)
                                        f.delete()
                                        pickedFile = null
                                    } catch (e: Exception) {
                                        sendStatus = "Error: ${e.message ?: e.javaClass.simpleName}"
                                    } finally {
                                        sending = false
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                            enabled = pickedFile != null && !sending,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (sending) "Sending…" else "Send encrypted") }
                    }
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SAS CODE", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            StatusPill(sendSas, KaeruTokens.EmeraldGlow)
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { sendProgress }, modifier = Modifier.fillMaxWidth(), color = KaeruTokens.EmeraldGlow, trackColor = KaeruTokens.SurfaceHighest)
                        Spacer(Modifier.height(6.dp))
                        Text(sendStatus, color = KaeruTokens.TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LanAccessCard("KaeruDrop listens for a device on your own network.")
                    KaeruCard {
                        Text("RECEIVER CONTROL", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (recvStop != null) return@Button
                                    val ip = localLanIp()
                                    if (ip == null) {
                                        recvStatus = "No local network. Connect to Wi-Fi or by USB, then start again."
                                        return@Button
                                    }
                                    val stop = AtomicBoolean(false)
                                    recvStop = stop
                                    recvStatus = "Starting listener…"
                                    recvProgress = 0f
                                    scope.launch {
                                        try {
                                            val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "KaeruDrop")
                                            val sid = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                                            val res = withContext(Dispatchers.IO) {
                                                DropSession.receiveOne(
                                                    destDir = if ((dest.isDirectory || dest.mkdirs()) && dest.canWrite()) dest
                                                        else File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "KaeruDrop"),
                                                    stopFlag = stop,
                                                    onListening = { p, pub ->
                                                        val uri = DropCrypto.formatDropUri(ip, p, pub, sid)
                                                        mainHandler.post {
                                                            recvUri = uri
                                                            recvStatus = "Listening on $ip:$p"
                                                        }
                                                    },
                                                    onSas = { s -> mainHandler.post { recvSas = s } },
                                                    onProgress = { a, b ->
                                                        val p = if (b > 0) a.toFloat() / b.toFloat() else 1f
                                                        mainHandler.post { recvProgress = p }
                                                    },
                                                    accept = { offer ->
                                                        ask(Question("Receive this file?", "${offer.name}\n${offer.size} bytes\n\nCode: ${offer.sasCode}. It must match the sender's screen.", "Receive"))
                                                    },
                                                )
                                            }
                                            recvProgress = 1f
                                            recvStatus = "Saved: ${res.file.absolutePath} (${res.size} B) · ${res.sha256.take(12)}…"
                                            history.add(0, "Received" to res)
                                        } catch (e: Exception) {
                                            recvStatus = e.message ?: "Stopped"
                                        } finally {
                                            recvStop = null
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                                modifier = Modifier.weight(1f),
                            ) { Text("Start") }
                            Button(
                                onClick = { recvStop?.set(true) },
                                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson, contentColor = KaeruTokens.TextPrimary),
                                modifier = Modifier.weight(1f),
                            ) { Text("Stop") }
                        }
                    }
                    KaeruCard {
                        Text("PAIRING LINK", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(recvUri, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = KaeruTokens.Cyan)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                copyText(ctx, "KaeruDrop URI", recvUri)
                                Toast.makeText(ctx, "URI copied (sensitive)", Toast.LENGTH_SHORT).show()
                            },
                            enabled = recvUri.startsWith("kaerudrop://"),
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.SurfaceHighest, contentColor = KaeruTokens.TextPrimary),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Copy URI") }
                    }
                    KaeruCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SAS CODE", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            StatusPill(recvSas, KaeruTokens.EmeraldGlow)
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { recvProgress }, modifier = Modifier.fillMaxWidth(), color = KaeruTokens.EmeraldGlow, trackColor = KaeruTokens.SurfaceHighest)
                        Spacer(Modifier.height(6.dp))
                        Text(recvStatus, color = KaeruTokens.TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                2 -> AirGapTab()
                else -> LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (history.isEmpty()) {
                        item {
                            KaeruCard {
                                Text("No transfers yet", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                Text("Session history stays in memory only.", color = KaeruTokens.TextSecondary, fontSize = 12.sp)
                            }
                        }
                    } else {
                        items(history) { (dir, res) ->
                            KaeruCard {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text("$dir: ${res.name}", color = KaeruTokens.TextPrimary, fontWeight = FontWeight.Bold)
                                        Text("${res.size} B · SHA-256 ${res.sha256.take(12)}…", color = KaeruTokens.TextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    StatusPill("SAS ${res.sasCode}", KaeruTokens.Cyan)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun localLanIp(): String? = runCatching {
    DropCrypto.pickLanAddress(
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { nic ->
            nic.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { a -> a.hostAddress?.let { nic.name to it } }
        },
    )
}.getOrNull()

/** Files waiting to be sent. Emptied first, so a private copy never stays behind. */
private fun outbox(ctx: Context): File = File(ctx.cacheDir, "outbox").apply {
    deleteRecursively()
    mkdirs()
}

private fun copyUriToCache(ctx: Context, uri: Uri): File? {
    // Only other apps' content: a file:// link could point at this app's own private files.
    if (uri.scheme != "content" || uri.authority?.startsWith(ctx.packageName) == true) return null
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
    val out = File(outbox(ctx), DropCrypto.sanitizeFilename(name ?: "share.bin"))
    val input = ctx.contentResolver.openInputStream(uri) ?: return null
    input.use { inp -> FileOutputStream(out).use { inp.copyTo(it) } }
    return out
}
