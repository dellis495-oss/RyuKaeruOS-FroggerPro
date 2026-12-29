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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import org.froggerpro.common.StatusPill
import org.froggerpro.drop.core.DropCrypto
import org.froggerpro.drop.core.DropSession
import org.froggerpro.drop.core.TransferResult
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialUri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString.orEmpty()
        setContent {
            KaeruTheme {
                KaeruDropApp(initialUri = initialUri)
            }
        }
    }
}

@Composable
private fun KaeruDropApp(initialUri: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    val history = remember { mutableStateListOf<Pair<String, TransferResult>>() }

    var pickedFile by remember { mutableStateOf<File?>(null) }
    var uriText by remember { mutableStateOf(initialUri) }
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

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val tmp = withContext(Dispatchers.IO) { copyUriToCache(ctx, uri) }
                pickedFile = tmp
                sendStatus = tmp?.let { "Selected: ${it.name} (${it.length()} bytes)" } ?: "Failed to read file"
            }
        }
    }

    val navItems = remember {
        listOf(
            KaeruNavItem("Send", Icons.Default.Upload),
            KaeruNavItem("Receive", Icons.Default.Download),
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
                0 -> Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        OutlinedTextField(value = uriText, onValueChange = {
                            uriText = it
                            if (it.startsWith("kaerudrop://")) {
                                try {
                                    val p = DropCrypto.parseDropUri(it)
                                    hostText = p.host
                                    portText = p.port.toString()
                                } catch (_: Exception) {}
                            }
                        }, label = { Text("kaerudrop:// URI (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = hostText, onValueChange = { hostText = it }, label = { Text("Peer IP") }, modifier = Modifier.weight(1.4f), singleLine = true)
                            OutlinedTextField(value = portText, onValueChange = { portText = it }, label = { Text("Port") }, modifier = Modifier.weight(0.6f), singleLine = true)
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val f = pickedFile ?: return@Button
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
                                                onSas = { s -> sendSas = s },
                                                onProgress = { a, b -> sendProgress = if (b > 0) a.toFloat() / b.toFloat() else 1f },
                                            )
                                        }
                                        sendProgress = 1f
                                        sendStatus = "Verified: ${res.name} (${res.size} B) · ${res.sha256.take(12)}…"
                                        history.add(0, "Sent" to res)
                                    } catch (e: Exception) {
                                        sendStatus = "Error: ${e.message}"
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = KaeruTokens.Obsidian),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Send encrypted") }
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
                1 -> Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KaeruCard {
                        Text("RECEIVER CONTROL", color = KaeruTokens.EmeraldGlow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (recvStop != null) return@Button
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
                                                    destDir = if (dest.exists() || dest.mkdirs()) dest else File(ctx.filesDir, "KaeruDrop"),
                                                    stopFlag = stop,
                                                    onListening = { p, pub ->
                                                        val ip = localLanIp()
                                                        recvUri = DropCrypto.formatDropUri(ip, p, pub, sid)
                                                        recvStatus = "Listening on $ip:$p"
                                                    },
                                                    onSas = { s -> recvSas = s },
                                                    onProgress = { a, b -> recvProgress = if (b > 0) a.toFloat() / b.toFloat() else 1f },
                                                )
                                            }
                                            recvProgress = 1f
                                            recvStatus = "Saved: ${res.file.name} (${res.size} B) · ${res.sha256.take(12)}…"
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
                        Text("QR PAIR URI", color = KaeruTokens.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(recvUri, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = KaeruTokens.Cyan)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("KaeruDrop URI", recvUri))
                                Toast.makeText(ctx, "URI copied", Toast.LENGTH_SHORT).show()
                            },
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

private fun localLanIp(): String {
    return try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress ?: "127.0.0.1"
    } catch (_: Exception) {
        "127.0.0.1"
    }
}

private fun copyUriToCache(ctx: Context, uri: Uri): File? {
    return try {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "share.bin"
        val out = File(ctx.cacheDir, DropCrypto.sanitizeFilename(name))
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(out).use { fos -> inp.copyTo(fos) }
        }
        out
    } catch (_: Exception) {
        null
    }
}
