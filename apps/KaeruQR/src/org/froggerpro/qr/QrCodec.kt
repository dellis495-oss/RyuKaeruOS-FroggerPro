// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zxingcpp.BarcodeReader

enum class QrEccLevel(val label: String, val zxing: ErrorCorrectionLevel) {
    LOW("L · 7%", ErrorCorrectionLevel.L),
    MEDIUM("M · 15%", ErrorCorrectionLevel.M),
    QUARTILE("Q · 25%", ErrorCorrectionLevel.Q),
    HIGH("H · 30%", ErrorCorrectionLevel.H),
}

enum class ScanFormatFilter(val label: String) {
    ALL("All"),
    QR_ONLY("QR Only"),
    LINEAR_1D("1D Barcodes"),
    ;

    fun formats(): Set<BarcodeReader.Format> = when (this) {
        ALL -> emptySet()
        QR_ONLY -> setOf(BarcodeReader.Format.QR_CODE, BarcodeReader.Format.MICRO_QR_CODE, BarcodeReader.Format.RMQR_CODE)
        LINEAR_1D -> setOf(
            BarcodeReader.Format.EAN_8,
            BarcodeReader.Format.EAN_13,
            BarcodeReader.Format.UPC_A,
            BarcodeReader.Format.UPC_E,
            BarcodeReader.Format.CODE_39,
            BarcodeReader.Format.CODE_93,
            BarcodeReader.Format.CODE_128,
            BarcodeReader.Format.ITF,
            BarcodeReader.Format.CODABAR,
        )
    }
}

data class DecodedBarcode(
    val text: String,
    val formatLabel: String,
    val ecLevel: String?,
    val rawBytes: ByteArray?,
)

object QrCodec {
    fun newReader(filter: ScanFormatFilter = ScanFormatFilter.ALL): BarcodeReader =
        BarcodeReader().apply {
            options.tryHarder = true
            options.tryRotate = true
            options.tryInvert = true
            options.tryDownscale = true
            val fmts = filter.formats()
            if (fmts.isNotEmpty()) options.formats = fmts
        }

    fun toDecoded(result: BarcodeReader.Result): DecodedBarcode? {
        val text = result.text?.takeIf { it.isNotEmpty() }
            ?: result.bytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
                bytes.joinToString(" ") { "%02X".format(it) }
            }
            ?: return null
        return DecodedBarcode(
            text = text,
            formatLabel = result.format.name,
            ecLevel = result.ecLevel?.takeIf { it.isNotBlank() },
            rawBytes = result.bytes,
        )
    }

    /** Decodes the first QR/barcode from an image content URI offline, downscaling safely to <=1920px. */
    suspend fun decodeFromUri(ctx: Context, uri: Uri): Result<DecodedBarcode?> = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image file" }
            var sample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 1920) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: error("Could not decode image")
            try {
                val reader = newReader(ScanFormatFilter.ALL)
                reader.read(bmp).firstNotNullOfOrNull(::toDecoded)
            } finally {
                bmp.recycle()
            }
        }
    }

    /** Generates a high-contrast offline QR code bitmap with quiet zone. */
    suspend fun generateQrBitmap(
        content: String,
        sizePx: Int = 720,
        ecc: QrEccLevel = QrEccLevel.MEDIUM,
    ): Result<Bitmap> = withContext(Dispatchers.Default) {
        runCatching {
            val clean = content.trim()
            require(clean.isNotEmpty()) { "Enter text to encode" }
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ecc.zxing,
                EncodeHintType.MARGIN to 2,
            )
            val matrix = QRCodeWriter().encode(clean, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val offset = y * w
                for (x in 0 until w) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }

    /** Saves a generated QR bitmap as PNG into Pictures/KaeruQR via MediaStore (zero storage permission needed). */
    suspend fun saveQrPng(ctx: Context, bitmap: Bitmap, label: String): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val safe = label.lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_').ifBlank { "qr" }.take(32)
            val name = "kaeru_qr_${safe}_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/KaeruQR")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encode failed" }
                } ?: error("Could not open output stream")
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }
}
