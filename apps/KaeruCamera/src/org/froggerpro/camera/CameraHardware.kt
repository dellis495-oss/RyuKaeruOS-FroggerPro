// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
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
import org.froggerpro.camera.core.CustodyReceipt
import org.froggerpro.camera.core.ForensicCustody
import org.froggerpro.camera.core.LensFacing
import org.froggerpro.camera.core.RawLensSpec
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
    val custodyReceipt: CustodyReceipt? = null,
    val exifVerified: Boolean? = null,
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
     * Requests hardware OIS and high-quality Camera2 ISP modes (edge enhancement,
     * MFNR/HQ noise reduction, shading, chromatic aberration, hot pixel, distortion)
     * when supported by the bound camera. Failures are ignored so vendor extension
     * sessions or lenses that reject specific keys never break binding.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun applyQualityCaptureOptions(
        camera: Camera,
        isPhotoMode: Boolean,
        extensionActive: Boolean,
    ) {
        runCatching {
            val c2Info = Camera2CameraInfo.from(camera.cameraInfo)
            val builder = CaptureRequestOptions.Builder()
            var hasAny = false

            val oisModes = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            if (oisModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
                builder.setCaptureRequestOption(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,
                )
                hasAny = true
            }

            if (isPhotoMode) {
                // Disable EIS cropping/softness for still captures.
                builder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                )
                hasAny = true

                // Let OEM extensions manage their own multi-frame ISP pipeline when active;
                // on standard Camera2 sessions, request full HQ / MFNR modes explicitly.
                if (!extensionActive) {
                    val edgeModes = c2Info.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
                    if (edgeModes?.contains(CaptureRequest.EDGE_MODE_HIGH_QUALITY) == true) {
                        builder.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                    }
                    val nrModes = c2Info.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                    if (nrModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true) {
                        builder.setCaptureRequestOption(
                            CaptureRequest.NOISE_REDUCTION_MODE,
                            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY,
                        )
                    }
                    val shadingModes = c2Info.getCameraCharacteristic(CameraCharacteristics.SHADING_AVAILABLE_MODES)
                    if (shadingModes?.contains(CaptureRequest.SHADING_MODE_HIGH_QUALITY) == true) {
                        builder.setCaptureRequestOption(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_HIGH_QUALITY)
                    }
                    val aberrationModes = c2Info.getCameraCharacteristic(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)
                    if (aberrationModes?.contains(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY) == true) {
                        builder.setCaptureRequestOption(
                            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY,
                        )
                    }
                    val hotPixelModes = c2Info.getCameraCharacteristic(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES)
                    if (hotPixelModes?.contains(CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY) == true) {
                        builder.setCaptureRequestOption(
                            CaptureRequest.HOT_PIXEL_MODE,
                            CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY,
                        )
                    }
                    if (Build.VERSION.SDK_INT >= 28) {
                        val distortionModes = c2Info.getCameraCharacteristic(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)
                        if (distortionModes?.contains(CaptureRequest.DISTORTION_CORRECTION_MODE_HIGH_QUALITY) == true) {
                            builder.setCaptureRequestOption(
                                CaptureRequest.DISTORTION_CORRECTION_MODE,
                                CaptureRequest.DISTORTION_CORRECTION_MODE_HIGH_QUALITY,
                            )
                        }
                    }
                }
            }

            if (hasAny) {
                Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(builder.build())
            }
        }
    }

    /** The photo as it is stored, in memory only. Fails instead of keeping metadata that should be gone. */
    fun prepareJpeg(
        rawJpeg: ByteArray,
        rotationDegrees: Int,
        stripExif: Boolean,
        strictMetadataScrub: Boolean = false,
    ): ByteArray {
        if (!stripExif) return rawJpeg
        if (strictMetadataScrub) {
            return ForensicCustody.stripAndVerifyJpeg(rawJpeg)
                ?: error("Could not verify strict metadata removal")
        }
        val clean = CameraMath.stripJpegMetadata(rawJpeg) ?: error("Could not remove the photo's metadata")
        val orientation = rotationToExifOrientation(rotationDegrees)
        return if (orientation == ExifInterface.ORIENTATION_NORMAL) clean else CameraMath.withOrientation(clean, orientation)
    }

    /**
     * Saves a captured JPEG photo. When [stripExif] is true (default), losslessly removes all
     * APP1 (EXIF/GPS/XMP), APP13 (IPTC), and COM segments first, then writes ONLY the single
     * orientation tag if needed (unless [forensicMode] is true, in which case zero APP1/APP13/COM
     * segments remain and a canonical [CustodyReceipt] is generated and attached).
     */
    suspend fun saveJpegPhoto(
        ctx: Context,
        rawJpeg: ByteArray,
        rotationDegrees: Int,
        stripExif: Boolean,
        externalOutputUri: Uri? = null,
        forensicMode: Boolean = false,
        lensLabel: String? = null,
    ): Result<SavedCapture> = withContext(Dispatchers.IO) {
        runCatching {
            val finalBytes = prepareJpeg(
                rawJpeg = rawJpeg,
                rotationDegrees = rotationDegrees,
                stripExif = stripExif,
                strictMetadataScrub = forensicMode && stripExif,
            )
            val audit = if (forensicMode) ForensicCustody.inspectJpegMetadata(finalBytes) else null
            val privacyDiff = if (forensicMode) ForensicCustody.privacyScrubDiff(rawJpeg, finalBytes) else null
            val receipt = if (forensicMode) {
                ForensicCustody.generateReceipt(
                    captureBytes = finalBytes,
                    mediaType = "image/jpeg",
                    lens = lensLabel,
                    note = privacyDiff?.let {
                        when {
                            it.gpsTagRemoved -> "EXIF+GPS stripped"
                            it.verdict == "CLEAN" -> "privacy clean"
                            else -> "sensitive meta remaining"
                        }
                    },
                )
            } else null
            val exifOk = audit?.let { it.isValidJpeg && it.exifScrubbed }

            val resolver = ctx.contentResolver
            if (externalOutputUri != null) {
                resolver.openOutputStream(externalOutputUri)?.use { it.write(finalBytes) }
                    ?: error("Could not write to caller output URI")
                return@runCatching SavedCapture(
                    uri = externalOutputUri,
                    isVideo = false,
                    exifStripped = stripExif,
                    byteSize = finalBytes.size.toLong(),
                    custodyReceipt = receipt,
                    exifVerified = exifOk,
                )
            }

            SavedCapture(
                uri = insertPhoto(ctx, finalBytes),
                isVideo = false,
                exifStripped = stripExif,
                byteSize = finalBytes.size.toLong(),
                custodyReceipt = receipt,
                exifVerified = exifOk,
            )
        }
    }

    /** Writes a new photo to DCIM/KaeruCamera. */
    fun insertPhoto(ctx: Context, finalBytes: ByteArray): Uri {
        val resolver = ctx.contentResolver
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
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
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
