// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.camera.core.CameraMath
import org.froggerpro.camera.core.ClassifiedLens
import org.froggerpro.camera.core.LensFacing
import org.froggerpro.camera.core.RawLensSpec
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CameraExtMode(val label: String, val cxMode: Int) {
    OFF("Standard", ExtensionMode.NONE),
    AUTO("Auto", ExtensionMode.AUTO),
    HDR("HDR", ExtensionMode.HDR),
    NIGHT("Night", ExtensionMode.NIGHT),
    BOKEH("Bokeh", ExtensionMode.BOKEH),
}

enum class VideoQualityOption(val label: String, val quality: Quality) {
    HD_720("720p", Quality.HD),
    FHD_1080("1080p", Quality.FHD),
    UHD_4K("4K", Quality.UHD),
    ;

    fun selector(): QualitySelector =
        QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))
}

data class DetectedCameraLens(
    val spec: ClassifiedLens,
    val selector: CameraSelector,
    val supportedExtensions: List<CameraExtMode>,
)

data class SavedCapture(
    val uri: Uri,
    val isVideo: Boolean,
    val exifStripped: Boolean,
    val byteSize: Long,
)

object CameraHardware {
    @OptIn(ExperimentalCamera2Interop::class)
    fun discoverLenses(
        provider: ProcessCameraProvider,
        extensions: ExtensionsManager?,
    ): List<DetectedCameraLens> {
        val rawSpecs = mutableListOf<RawLensSpec>()
        val byId = LinkedHashMap<String, CameraSelector>()

        for (info in provider.availableCameraInfos) {
            val c2 = runCatching { Camera2CameraInfo.from(info) }.getOrNull() ?: continue
            val id = c2.cameraId
            val facingInt = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING) ?: continue
            val facing = when (facingInt) {
                CameraCharacteristics.LENS_FACING_BACK -> LensFacing.BACK
                CameraCharacteristics.LENS_FACING_FRONT -> LensFacing.FRONT
                else -> continue
            }
            val focals = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val focalMm = focals?.firstOrNull() ?: 4.0f
            val physSize = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorWidthMm = physSize?.width ?: 0f
            val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            val isLogical = caps?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true

            rawSpecs += RawLensSpec(
                cameraId = id,
                facing = facing,
                focalLengthMm = focalMm,
                sensorWidthMm = sensorWidthMm,
                isLogicalMultiCam = isLogical,
            )
            byId[id] = CameraSelector.Builder()
                .addCameraFilter { infos ->
                    infos.filter { ci ->
                        runCatching { Camera2CameraInfo.from(ci).cameraId == id }.getOrDefault(false)
                    }
                }
                .build()
        }

        val classified = CameraMath.classifyLenses(rawSpecs)
        return classified.mapNotNull { lens ->
            val sel = byId[lens.cameraId] ?: return@mapNotNull null
            val exts = buildList {
                add(CameraExtMode.OFF)
                if (extensions != null) {
                    for (mode in CameraExtMode.entries) {
                        if (mode == CameraExtMode.OFF) continue
                        val ok = runCatching { extensions.isExtensionAvailable(sel, mode.cxMode) }.getOrDefault(false)
                        if (ok) add(mode)
                    }
                }
            }
            DetectedCameraLens(lens, sel, exts)
        }
    }

    fun selectorWithExtension(
        lens: DetectedCameraLens,
        ext: CameraExtMode,
        extensions: ExtensionsManager?,
    ): CameraSelector {
        if (ext == CameraExtMode.OFF || extensions == null) return lens.selector
        return runCatching {
            if (extensions.isExtensionAvailable(lens.selector, ext.cxMode)) {
                extensions.getExtensionEnabledCameraSelector(lens.selector, ext.cxMode)
            } else {
                lens.selector
            }
        }.getOrDefault(lens.selector)
    }

    /**
     * Saves a captured JPEG photo. When [stripExif] is true (default), losslessly removes all
     * APP1 (EXIF/GPS/XMP), APP13 (IPTC), and COM segments first, then writes ONLY the single
     * orientation tag if needed so photos display upright with zero metadata leakage.
     */
    suspend fun saveJpegPhoto(
        ctx: Context,
        rawJpeg: ByteArray,
        rotationDegrees: Int,
        stripExif: Boolean,
        externalOutputUri: Uri? = null,
    ): Result<SavedCapture> = withContext(Dispatchers.IO) {
        runCatching {
            val finalBytes: ByteArray = if (stripExif) {
                val clean = CameraMath.stripJpegMetadata(rawJpeg) ?: rawJpeg
                val orientTag = rotationToExifOrientation(rotationDegrees)
                if (orientTag != ExifInterface.ORIENTATION_NORMAL) {
                    val tmp = File.createTempFile("kaeru_cam_", ".jpg", ctx.cacheDir)
                    try {
                        tmp.writeBytes(clean)
                        val exif = ExifInterface(tmp.absolutePath)
                        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientTag.toString())
                        exif.saveAttributes()
                        tmp.readBytes()
                    } finally {
                        tmp.delete()
                    }
                } else {
                    clean
                }
            } else {
                rawJpeg
            }

            val resolver = ctx.contentResolver
            if (externalOutputUri != null) {
                resolver.openOutputStream(externalOutputUri)?.use { it.write(finalBytes) }
                    ?: error("Could not write to caller output URI")
                return@runCatching SavedCapture(externalOutputUri, isVideo = false, exifStripped = stripExif, byteSize = finalBytes.size.toLong())
            }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val name = "KAERU_${stamp}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/KaeruCamera")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore photo insert failed")
            try {
                resolver.openOutputStream(uri)?.use { it.write(finalBytes) }
                    ?: error("Could not open photo output stream")
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                SavedCapture(uri, isVideo = false, exifStripped = stripExif, byteSize = finalBytes.size.toLong())
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }

    fun buildVideoOutputOptions(ctx: Context): MediaStoreOutputOptions {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "KAERU_VID_${stamp}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KaeruCamera")
            }
        }
        return MediaStoreOutputOptions.Builder(ctx.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()
    }

    private fun rotationToExifOrientation(deg: Int): Int = when (((deg % 360) + 360) % 360) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }
}
