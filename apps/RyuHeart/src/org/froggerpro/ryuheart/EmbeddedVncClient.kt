// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Zero-dependency pure-Kotlin RFB 3.8 (VNC) client strictly scoped to loopback (127.0.0.1)
// so RyuHeart can render chroot XFCE/GUI desktops natively without any external X11 or VNC app.
package org.froggerpro.ryuheart

import android.graphics.Bitmap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal class EmbeddedVncClient(
    private val port: Int,
    private val password: String,
    private val onState: (String, Boolean) -> Unit,
    private val onFrame: (Bitmap) -> Unit,
    private val onRemoteClipboard: (String) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var socket: Socket? = null
    private var out: DataOutputStream? = null
    private val writeLock = Any()

    @Volatile var fbWidth: Int = 0
        private set
    @Volatile var fbHeight: Int = 0
        private set
    @Volatile var desktopName: String = ""
        private set

    private var pixels: IntArray = IntArray(0)
    private var bitmap: Bitmap? = null
    private val inflater = Inflater()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        Thread(::runLoop, "ryu-vnc-$port").start()
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        runCatching { inflater.end() }
    }

    fun sendPointer(x: Int, y: Int, buttonMask: Int) {
        if (!running.get() || fbWidth <= 0 || fbHeight <= 0) return
        val cx = x.coerceIn(0, fbWidth - 1)
        val cy = y.coerceIn(0, fbHeight - 1)
        writeAsync { dos ->
            dos.writeByte(5) // PointerEvent
            dos.writeByte(buttonMask and 0xFF)
            dos.writeShort(cx)
            dos.writeShort(cy)
            dos.flush()
        }
    }

    fun sendKey(keysym: Int, down: Boolean) {
        if (!running.get()) return
        writeAsync { dos ->
            dos.writeByte(4) // KeyEvent
            dos.writeByte(if (down) 1 else 0)
            dos.writeShort(0) // padding
            dos.writeInt(keysym)
            dos.flush()
        }
    }

    fun tapKey(keysym: Int) {
        sendKey(keysym, true)
        sendKey(keysym, false)
    }

    fun sendClipboard(text: String) {
        if (!running.get() || text.isEmpty()) return
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        writeAsync { dos ->
            dos.writeByte(6) // ClientCutText
            dos.writeByte(0); dos.writeByte(0); dos.writeByte(0)
            dos.writeInt(bytes.size)
            dos.write(bytes)
            dos.flush()
        }
    }

    private fun writeAsync(block: (DataOutputStream) -> Unit) {
        val dos = out ?: return
        Thread {
            synchronized(writeLock) {
                runCatching { block(dos) }
            }
        }.start()
    }

    private fun runLoop() {
        try {
            onState("Connecting to 127.0.0.1:$port…", false)
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 5000)
            s.soTimeout = 0
            socket = s

            val dis = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
            val dos = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 16384))
            out = dos

            // 1. RFB Protocol Version Handshake
            val verBuf = ByteArray(12)
            dis.readFully(verBuf)
            val serverVer = String(verBuf, Charsets.US_ASCII)
            if (!serverVer.startsWith("RFB ")) throw IOException("Not an RFB server: $serverVer")
            val minor = serverVer.substring(8, 11).toIntOrNull() ?: 8
            val useVer = if (minor >= 8) "RFB 003.008\n" else "RFB 003.003\n"
            synchronized(writeLock) {
                dos.write(useVer.toByteArray(Charsets.US_ASCII))
                dos.flush()
            }

            // 2. Security Handshake
            if (minor >= 7) {
                val count = dis.readUnsignedByte()
                if (count == 0) {
                    val reasonLen = dis.readInt().coerceIn(0, 4096)
                    val reason = ByteArray(reasonLen).also { dis.readFully(it) }
                    throw IOException("Server rejected connection: ${String(reason)}")
                }
                val types = ByteArray(count).also { dis.readFully(it) }
                val chosen = when {
                    types.contains(1.toByte()) -> 1 // None
                    types.contains(2.toByte()) -> 2 // VNC Auth
                    else -> throw IOException("Unsupported VNC security types: ${types.joinToString()}")
                }
                synchronized(writeLock) {
                    dos.writeByte(chosen)
                    dos.flush()
                }
                if (chosen == 2) performVncAuth(dis, dos)
                val secResult = dis.readInt()
                if (secResult != 0) {
                    val msg = if (minor >= 8) {
                        val len = dis.readInt().coerceIn(0, 4096)
                        String(ByteArray(len).also { dis.readFully(it) })
                    } else "Authentication failed"
                    throw IOException("VNC auth failed: $msg")
                }
            } else {
                when (val secType = dis.readInt()) {
                    1 -> Unit // None
                    2 -> {
                        performVncAuth(dis, dos)
                        if (dis.readInt() != 0) throw IOException("VNC auth failed")
                    }
                    else -> throw IOException("Unsupported RFB 3.3 security type: $secType")
                }
            }

            // 3. ClientInit (shared = 1) & ServerInit
            synchronized(writeLock) {
                dos.writeByte(1)
                dos.flush()
            }
            val w = dis.readUnsignedShort()
            val h = dis.readUnsignedShort()
            dis.skipBytes(16) // server default pixel format
            val nameLen = dis.readInt().coerceIn(0, 4096)
            val nameBytes = ByteArray(nameLen).also { dis.readFully(it) }
            desktopName = String(nameBytes, Charsets.UTF_8)
            resizeFramebuffer(w, h)

            // 4. Request 32-bit BGRA/ARGB_8888 little-endian pixel format & encodings
            synchronized(writeLock) {
                // SetPixelFormat (msg 0)
                dos.writeByte(0)
                dos.writeByte(0); dos.writeByte(0); dos.writeByte(0)
                dos.writeByte(32) // bits-per-pixel
                dos.writeByte(24) // depth
                dos.writeByte(0)  // big-endian = false
                dos.writeByte(1)  // true-color = true
                dos.writeShort(255) // red-max
                dos.writeShort(255) // green-max
                dos.writeShort(255) // blue-max
                dos.writeByte(16) // red-shift
                dos.writeByte(8)  // green-shift
                dos.writeByte(0)  // blue-shift
                dos.writeByte(0); dos.writeByte(0); dos.writeByte(0)

                // SetEncodings (msg 2): Zlib(6), CopyRect(1), Raw(0), DesktopSize(-223)
                dos.writeByte(2)
                dos.writeByte(0)
                dos.writeShort(4)
                dos.writeInt(6)
                dos.writeInt(1)
                dos.writeInt(0)
                dos.writeInt(-223)
                dos.flush()
            }

            onState("Connected · ${fbWidth}×${fbHeight}", true)
            requestUpdate(dos, incremental = false)

            // 5. Server-to-Client Message Loop
            while (running.get()) {
                val msgType = dis.readUnsignedByte()
                when (msgType) {
                    0 -> { // FramebufferUpdate
                        dis.readUnsignedByte() // padding
                        val numRects = dis.readUnsignedShort()
                        var dirty = false
                        for (i in 0 until numRects) {
                            val rx = dis.readUnsignedShort()
                            val ry = dis.readUnsignedShort()
                            val rw = dis.readUnsignedShort()
                            val rh = dis.readUnsignedShort()
                            val enc = dis.readInt()
                            when (enc) {
                                0 -> { // Raw
                                    val raw = ByteArray(rw * rh * 4)
                                    dis.readFully(raw)
                                    blitRaw(rx, ry, rw, rh, raw)
                                    dirty = true
                                }
                                1 -> { // CopyRect
                                    val sx = dis.readUnsignedShort()
                                    val sy = dis.readUnsignedShort()
                                    copyRect(sx, sy, rx, ry, rw, rh)
                                    dirty = true
                                }
                                6 -> { // Zlib
                                    val zLen = dis.readInt()
                                    val zData = ByteArray(zLen).also { dis.readFully(it) }
                                    val raw = inflateZlib(zData, rw * rh * 4)
                                    blitRaw(rx, ry, rw, rh, raw)
                                    dirty = true
                                }
                                -223 -> { // DesktopSize pseudo-encoding
                                    resizeFramebuffer(rw, rh)
                                    onState("Connected · ${fbWidth}×${fbHeight}", true)
                                }
                                else -> throw IOException("Unsupported RFB encoding: $enc")
                            }
                        }
                        if (dirty) {
                            bitmap?.let { bmp ->
                                bmp.setPixels(pixels, 0, fbWidth, 0, 0, fbWidth, fbHeight)
                                onFrame(bmp)
                            }
                        }
                        requestUpdate(dos, incremental = true)
                    }
                    1 -> { // SetColourMapEntries (skip)
                        dis.readUnsignedByte()
                        dis.readUnsignedShort()
                        val numColors = dis.readUnsignedShort()
                        dis.skipBytes(numColors * 6)
                    }
                    2 -> Unit // Bell
                    3 -> { // ServerCutText
                        dis.skipBytes(3)
                        val len = dis.readInt().coerceIn(0, 128 * 1024)
                        val txt = ByteArray(len).also { dis.readFully(it) }
                        onRemoteClipboard(String(txt, Charsets.ISO_8859_1))
                    }
                    else -> throw IOException("Unknown RFB message type: $msgType")
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                onState(e.message ?: "Disconnected", false)
            }
        } finally {
            running.set(false)
            runCatching { socket?.close() }
        }
    }

    private fun performVncAuth(dis: DataInputStream, dos: DataOutputStream) {
        val challenge = ByteArray(16).also { dis.readFully(it) }
        val keyBytes = ByteArray(8)
        val pwBytes = password.toByteArray(Charsets.ISO_8859_1)
        for (i in 0 until minOf(8, pwBytes.size)) {
            keyBytes[i] = reverseBits(pwBytes[i])
        }
        val cipher = Cipher.getInstance("DES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "DES"))
        val response = cipher.doFinal(challenge)
        synchronized(writeLock) {
            dos.write(response)
            dos.flush()
        }
    }

    private fun reverseBits(b: Byte): Byte {
        var v = b.toInt() and 0xFF
        var r = 0
        for (i in 0 until 8) {
            r = (r shl 1) or (v and 1)
            v = v ushr 1
        }
        return r.toByte()
    }

    private fun resizeFramebuffer(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192) throw IOException("Invalid desktop size ${w}x${h}")
        fbWidth = w
        fbHeight = h
        pixels = IntArray(w * h)
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun requestUpdate(dos: DataOutputStream, incremental: Boolean) {
        synchronized(writeLock) {
            dos.writeByte(3) // FramebufferUpdateRequest
            dos.writeByte(if (incremental) 1 else 0)
            dos.writeShort(0)
            dos.writeShort(0)
            dos.writeShort(fbWidth)
            dos.writeShort(fbHeight)
            dos.flush()
        }
    }

    private fun inflateZlib(compressed: ByteArray, expectedSize: Int): ByteArray {
        val outBuf = ByteArray(expectedSize)
        inflater.setInput(compressed)
        var off = 0
        while (off < expectedSize) {
            val n = inflater.inflate(outBuf, off, expectedSize - off)
            if (n <= 0) {
                if (inflater.needsInput() || inflater.finished()) break
                throw IOException("Zlib inflate stalled")
            }
            off += n
        }
        return outBuf
    }

    private fun blitRaw(rx: Int, ry: Int, rw: Int, rh: Int, raw: ByteArray) {
        val w = fbWidth
        val h = fbHeight
        var src = 0
        for (row in 0 until rh) {
            val dy = ry + row
            if (dy !in 0 until h) {
                src += rw * 4
                continue
            }
            val rowOff = dy * w
            for (col in 0 until rw) {
                val dx = rx + col
                val b = raw[src].toInt() and 0xFF
                val g = raw[src + 1].toInt() and 0xFF
                val r = raw[src + 2].toInt() and 0xFF
                src += 4
                if (dx in 0 until w) {
                    pixels[rowOff + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    private fun copyRect(sx: Int, sy: Int, dx: Int, dy: Int, rw: Int, rh: Int) {
        val w = fbWidth
        val h = fbHeight
        val tmp = IntArray(rw * rh)
        for (row in 0 until rh) {
            val y = sy + row
            if (y !in 0 until h) continue
            for (col in 0 until rw) {
                val x = sx + col
                if (x in 0 until w) tmp[row * rw + col] = pixels[y * w + x]
            }
        }
        for (row in 0 until rh) {
            val y = dy + row
            if (y !in 0 until h) continue
            for (col in 0 until rw) {
                val x = dx + col
                if (x in 0 until w) pixels[y * w + x] = tmp[row * rw + col]
            }
        }
    }
}
