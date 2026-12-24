// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Built-in full-screen Linux desktop viewer inside RyuHeart (loopback RFB 3.8):
// lets Kali / BlackArch / Parrot / Alpine GUI sessions work on ANY rooted or standalone phone
// with zero external Termux:X11 or AVNC viewer app required.
package org.froggerpro.ryuheart

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import kotlin.math.min
import kotlin.math.roundToInt

class EmbeddedVncActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PORT = "port"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PASSWORD = "password"

        fun launch(ctx: Context, port: Int, title: String, password: String) {
            val i = Intent(ctx, EmbeddedVncActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_PASSWORD, password)
            }
            ctx.startActivity(i)
        }
    }

    private var activeClient: EmbeddedVncClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val port = intent.getIntExtra(EXTRA_PORT, 5901)
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Linux Desktop"
        val password = intent.getStringExtra(EXTRA_PASSWORD) ?: ""

        setContent {
            ChrootsTheme {
                EmbeddedVncScreen(
                    port = port,
                    title = title,
                    initialPassword = password,
                    onClientReady = { activeClient = it },
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val sym = androidKeyToX11Keysym(keyCode, event)
        if (sym != 0) {
            activeClient?.sendKey(sym, true)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val sym = androidKeyToX11Keysym(keyCode, event)
        if (sym != 0) {
            activeClient?.sendKey(sym, false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun androidKeyToX11Keysym(keyCode: Int, event: KeyEvent): Int = when (keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xFF0D
        KeyEvent.KEYCODE_DEL -> 0xFF08
        KeyEvent.KEYCODE_FORWARD_DEL -> 0xFFFF
        KeyEvent.KEYCODE_TAB -> 0xFF09
        KeyEvent.KEYCODE_ESCAPE -> 0xFF1B
        KeyEvent.KEYCODE_DPAD_LEFT -> 0xFF51
        KeyEvent.KEYCODE_DPAD_UP -> 0xFF52
        KeyEvent.KEYCODE_DPAD_RIGHT -> 0xFF53
        KeyEvent.KEYCODE_DPAD_DOWN -> 0xFF54
        KeyEvent.KEYCODE_MOVE_HOME -> 0xFF50
        KeyEvent.KEYCODE_MOVE_END -> 0xFF57
        KeyEvent.KEYCODE_PAGE_UP -> 0xFF55
        KeyEvent.KEYCODE_PAGE_DOWN -> 0xFF56
        KeyEvent.KEYCODE_CTRL_LEFT -> 0xFFE3
        KeyEvent.KEYCODE_CTRL_RIGHT -> 0xFFE4
        KeyEvent.KEYCODE_ALT_LEFT -> 0xFFE9
        KeyEvent.KEYCODE_ALT_RIGHT -> 0xFFEA
        KeyEvent.KEYCODE_SHIFT_LEFT -> 0xFFE1
        KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xFFE2
        else -> {
            val ch = event.unicodeChar
            if (ch in 0x20..0x7E) ch else 0
        }
    }
}

@Composable
private fun EmbeddedVncScreen(
    port: Int,
    title: String,
    initialPassword: String,
    onClientReady: (EmbeddedVncClient?) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    var password by remember { mutableStateOf(initialPassword) }
    var connectGen by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("Starting built-in viewer…") }
    var connected by remember { mutableStateOf(false) }
    var frameBmp by remember { mutableStateOf<Bitmap?>(null) }
    var frameTick by remember { mutableIntStateOf(0) }
    var directTouch by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showExtraKeys by remember { mutableStateOf(true) }
    var typeInput by remember { mutableStateOf("") }
    var ctrlHeld by remember { mutableStateOf(false) }
    var altHeld by remember { mutableStateOf(false) }
    var cursorX by remember { mutableFloatStateOf(400f) }
    var cursorY by remember { mutableFloatStateOf(300f) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    var client by remember { mutableStateOf<EmbeddedVncClient?>(null) }

    DisposableEffect(port, connectGen) {
        val c = EmbeddedVncClient(
            port = port,
            password = password,
            onState = { msg, ok ->
                status = msg
                connected = ok
            },
            onFrame = { bmp ->
                frameBmp = bmp
                frameTick++
            },
            onRemoteClipboard = { text ->
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("RyuHeart GUI", text))
            },
        )
        client = c
        onClientReady(c)
        c.start()
        onDispose {
            c.stop()
            onClientReady(null)
        }
    }

    fun sendCharWithMods(ch: Char) {
        val c = client ?: return
        if (ctrlHeld) c.sendKey(0xFFE3, true)
        if (altHeld) c.sendKey(0xFFE9, true)
        val sym = when (ch) {
            '\n' -> 0xFF0D
            '\t' -> 0xFF09
            else -> ch.code
        }
        c.tapKey(sym)
        if (altHeld) { c.sendKey(0xFFE9, false); altHeld = false }
        if (ctrlHeld) { c.sendKey(0xFFE3, false); ctrlHeld = false }
    }

    fun mapOffsetToFb(off: Offset, bmp: Bitmap): Pair<Float, Float> {
        val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
        val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)
        val scale = min(cw / bw, ch / bh)
        val drawW = bw * scale
        val drawH = bh * scale
        val left = (cw - drawW) / 2f
        val top = (ch - drawH) / 2f
        val fx = ((off.x - left) / scale).coerceIn(0f, bw - 1f)
        val fy = ((off.y - top) / scale).coerceIn(0f, bh - 1f)
        return fx to fy
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Compact Floating Top HUD
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.93f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        status,
                        color = if (connected) KaeruTokens.Emerald else KaeruTokens.Amber,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { directTouch = !directTouch }) {
                    Icon(
                        if (directTouch) Icons.Filled.TouchApp else Icons.Filled.Mouse,
                        contentDescription = if (directTouch) "Direct touch, switch to trackpad" else "Trackpad, switch to direct touch",
                        tint = KaeruTokens.Cyan,
                    )
                }
                IconButton(onClick = {
                    val c = client ?: return@IconButton
                    c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 4) // right-click
                    c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 0)
                }) {
                    Text(
                        "R", color = KaeruTokens.Violet, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = "Right click" },
                    )
                }
                IconButton(onClick = { showKeyboardBar = !showKeyboardBar }) {
                    Icon(Icons.Filled.Keyboard, "Keyboard", tint = if (showKeyboardBar) KaeruTokens.Emerald else Color.White)
                }
                IconButton(onClick = {
                    val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (!clip.isNullOrEmpty()) {
                        client?.sendClipboard(clip)
                        Toast.makeText(ctx, "Sent clipboard to desktop", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Icon(Icons.Filled.ContentPaste, "Paste clipboard", tint = Color.White)
                }
                IconButton(onClick = { connectGen++ }) {
                    Icon(Icons.Filled.Refresh, "Reconnect", tint = Color.White)
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, "Close viewer", tint = KaeruTokens.Crimson)
                }
            }
        }

        // Desktop Framebuffer Surface
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { canvasSize = it }
                .pointerInput(directTouch, frameBmp) {
                    detectTapGestures(
                        onTap = { off ->
                            val bmp = frameBmp ?: return@detectTapGestures
                            val c = client ?: return@detectTapGestures
                            if (directTouch) {
                                val (fx, fy) = mapOffsetToFb(off, bmp)
                                cursorX = fx; cursorY = fy
                            }
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 1)
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 0)
                        },
                        onDoubleTap = { off ->
                            val bmp = frameBmp ?: return@detectTapGestures
                            val c = client ?: return@detectTapGestures
                            if (directTouch) {
                                val (fx, fy) = mapOffsetToFb(off, bmp)
                                cursorX = fx; cursorY = fy
                            }
                            repeat(2) {
                                c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 1)
                                c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 0)
                            }
                        },
                        onLongPress = { off ->
                            val bmp = frameBmp ?: return@detectTapGestures
                            val c = client ?: return@detectTapGestures
                            if (directTouch) {
                                val (fx, fy) = mapOffsetToFb(off, bmp)
                                cursorX = fx; cursorY = fy
                            }
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 4)
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 0)
                        },
                    )
                }
                .pointerInput(directTouch, frameBmp) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val bmp = frameBmp ?: return@detectDragGestures
                        val c = client ?: return@detectDragGestures
                        if (directTouch) {
                            val (fx, fy) = mapOffsetToFb(change.position, bmp)
                            cursorX = fx; cursorY = fy
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 1)
                        } else {
                            cursorX = (cursorX + dragAmount.x * 1.4f).coerceIn(0f, bmp.width - 1f)
                            cursorY = (cursorY + dragAmount.y * 1.4f).coerceIn(0f, bmp.height - 1f)
                            c.sendPointer(cursorX.roundToInt(), cursorY.roundToInt(), 0)
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val bmp = frameBmp
            val tick = frameTick // observe redraw ticks
            if (bmp != null && tick >= 0) {
                Canvas(Modifier.fillMaxSize()) {
                    val scale = min(size.width / bmp.width.toFloat(), size.height / bmp.height.toFloat())
                    val dstW = (bmp.width * scale).roundToInt().coerceAtLeast(1)
                    val dstH = (bmp.height * scale).roundToInt().coerceAtLeast(1)
                    val left = ((size.width - dstW) / 2f).roundToInt()
                    val top = ((size.height - dstH) / 2f).roundToInt()
                    drawImage(
                        image = bmp.asImageBitmap(),
                        dstOffset = IntOffset(left, top),
                        dstSize = IntSize(dstW, dstH),
                    )
                    // Draw subtle cursor indicator in Trackpad mode
                    if (!directTouch) {
                        val cx = left + cursorX * scale
                        val cy = top + cursorY * scale
                        drawCircle(Color.Black, radius = 8f, center = Offset(cx, cy))
                        drawCircle(KaeruTokens.Emerald, radius = 5.5f, center = Offset(cx, cy))
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(status, color = Color.White, fontSize = 14.sp)
                    if (!connected && status.contains("auth", ignoreCase = true)) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("VNC Password") },
                            singleLine = true,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { connectGen++ }) { Text("Connect") }
                    }
                }
            }
        }

        // Optional Keyboard Text Input Bar
        if (showKeyboardBar) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = typeInput,
                        onValueChange = { next ->
                            if (next.length > typeInput.length) {
                                next.substring(typeInput.length).forEach(::sendCharWithMods)
                            } else if (next.length < typeInput.length) {
                                repeat(typeInput.length - next.length) { client?.tapKey(0xFF08) }
                            }
                            typeInput = next
                        },
                        placeholder = { Text("Type to send to desktop…", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        client?.tapKey(0xFF0D)
                        typeInput = ""
                    }) { Text("Enter") }
                }
            }
        }

        // Extra Terminal/Desktop Keys Bar
        if (showExtraKeys) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.93f), modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(selected = ctrlHeld, onClick = { ctrlHeld = !ctrlHeld }, label = { Text("Ctrl", fontSize = 13.sp) })
                    FilterChip(selected = altHeld, onClick = { altHeld = !altHeld }, label = { Text("Alt", fontSize = 13.sp) })
                    val keys = listOf(
                        "Esc" to 0xFF1B, "Tab" to 0xFF09, "Super" to 0xFFEB,
                        "←" to 0xFF51, "↑" to 0xFF52, "↓" to 0xFF54, "→" to 0xFF53,
                        "Bksp" to 0xFF08, "Del" to 0xFFFF, "Enter" to 0xFF0D,
                    )
                    for ((label, sym) in keys) {
                        AssistChip(
                            onClick = {
                                val c = client ?: return@AssistChip
                                if (ctrlHeld) c.sendKey(0xFFE3, true)
                                if (altHeld) c.sendKey(0xFFE9, true)
                                c.tapKey(sym)
                                if (altHeld) { c.sendKey(0xFFE9, false); altHeld = false }
                                if (ctrlHeld) { c.sendKey(0xFFE3, false); ctrlHeld = false }
                            },
                            label = { Text(label, fontSize = 13.sp) },
                            shape = RoundedCornerShape(8.dp),
                        )
                    }
                }
            }
        }
    }
}
