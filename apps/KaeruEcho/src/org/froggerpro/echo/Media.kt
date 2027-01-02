// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.util.LruCache
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import zxingcpp.BarcodeReader

internal object Pictures {
    private val shown = object : LruCache<String, Bitmap>(32 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    private fun decode(source: ImageDecoder.Source, longest: Int): Bitmap = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        val big = max(info.size.width, info.size.height)
        if (big > longest) d.setTargetSize(max(1, info.size.width * longest / big), max(1, info.size.height * longest / big))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    /** Only the pixels are sent, so place, time and camera of the original stay here. */
    fun take(c: Context, uri: Uri): ByteArray {
        require(uri.scheme == "content" && !uri.authority.orEmpty().substringAfterLast('@').startsWith(c.packageName)) { "This photo can't be sent" }
        return ByteArrayOutputStream().also { decode(ImageDecoder.createSource(c.contentResolver, uri), 2048).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    fun show(e: Echo, n: Note, longest: Int): Bitmap? = shown.get("${n.who} ${n.id} $longest") ?: runCatching {
        decode(ImageDecoder.createSource(ByteBuffer.wrap(e.store.file(n.who, n.id).all())), longest)
    }.getOrNull()?.also { shown.put("${n.who} ${n.id} $longest", it) }

    fun forget() = shown.evictAll()

    fun code(text: String): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 800, 800, mapOf(EncodeHintType.MARGIN to 2))
        return Bitmap.createBitmap(IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}

/** Records a voice note. The open recording lies in the cache only until it is locked away. */
internal class Recorder(private val c: Context) {
    private val file = File(c.cacheDir, "voice")
    private var recorder: MediaRecorder? = null

    fun start() {
        file.delete()
        val r = MediaRecorder(c)
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(32_000); r.setAudioEncodingBitRate(40_000); r.setMaxDuration(10 * 60_000)
            r.setOutputFile(file); r.prepare(); r.start()
            recorder = r
        } catch (e: Exception) { r.release(); file.delete(); throw IllegalStateException("The microphone is not available") }
    }

    /** Null when it was too short. */
    fun stop(): ByteArray? {
        val r = recorder ?: return null
        recorder = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        return try { if (ok) file.readBytes() else null } finally { file.delete() }
    }
}

internal class Player(private val onEnd: () -> Unit) {
    private var player: MediaPlayer? = null
    fun play(data: ByteArray) {
        stop()
        player = MediaPlayer().apply {
            setDataSource(object : MediaDataSource() {
                override fun getSize() = data.size.toLong()
                override fun readAt(at: Long, to: ByteArray, offset: Int, size: Int): Int {
                    if (at >= data.size) return -1
                    val n = minOf(size, data.size - at.toInt())
                    data.copyInto(to, offset, at.toInt(), at.toInt() + n)
                    return n
                }
                override fun close() = Unit
            })
            setOnCompletionListener { stop(); onEnd() }
            setOnErrorListener { _, _, _ -> stop(); onEnd(); true }
            prepare(); start()
        }
    }
    fun stop() { player?.release(); player = null }
}

/** Looks for a code with the camera and reports the first one. */
@Composable
internal fun Scanner(modifier: Modifier, onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val found by rememberUpdatedState(onCode)
    val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(ctx)
        val done = AtomicBoolean()
        val reader = BarcodeReader().apply { options.formats = setOf(BarcodeReader.Format.QR_CODE); options.tryInvert = true; options.tryDownscale = true }
        val future = ProcessCameraProvider.getInstance(ctx)
        var camera: ProcessCameraProvider? = null
        future.addListener({
            if (done.get()) return@addListener
            runCatching {
                camera = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val look = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                look.setAnalyzer(worker) { p -> p.use { i ->
                    if (done.get()) return@use
                    val text = runCatching { reader.read(i).firstNotNullOfOrNull { it.text } }.getOrNull() ?: return@use
                    if (done.compareAndSet(false, true)) main.execute { found(text) }
                } }
                camera?.unbindAll()
                camera?.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, look)
            }
        }, main)
        onDispose { done.set(true); runCatching { camera?.unbindAll() }; worker.shutdown() }
    }
    AndroidView({ view }, modifier)
}
