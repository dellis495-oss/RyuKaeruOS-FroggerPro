// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Native Multi-Lens Privacy Camera UI (zero INTERNET / zero LOCATION).
package org.froggerpro.camera

import androidx.activity.result.PickVisualMediaRequest
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileDescriptorOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import org.froggerpro.camera.core.CameraCaseBundle
import org.froggerpro.camera.core.CameraMath
import org.froggerpro.camera.core.ForensicCustody
import org.froggerpro.camera.core.LensFacing
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import org.froggerpro.common.SuiteApp

private enum class CaptureMode { PHOTO, VIDEO }
private enum class FlashOption(val label: String) { OFF("Off"), AUTO("Auto"), ON("On"), TORCH("Torch") }
private enum class GridOverlay(val label: String) { OFF("Off"), THIRDS("3×3"), GOLDEN("Phi"), CROSS("Cross") }
private enum class TimerOption(val label: String, val seconds: Int) { OFF("Off", 0), S3("3s", 3), S10("10s", 10) }

/** Longest edge of the in-app preview of the last photo. */
private const val PREVIEW_MAX_EDGE = 1024
/** Longest edge of the bitmap returned in an intent result; must stay well below the 1 MB binder limit. */
private const val RESULT_MAX_EDGE = 320

/** Limits another app asked for through ACTION_VIDEO_CAPTURE (0 = none). */
private data class ExternalVideoRequest(val durationLimitMs: Long, val sizeLimitBytes: Long, val lowQuality: Boolean)

class MainActivity : ComponentActivity() {
    private val hardwareShutterSeq: MutableState<Long> = mutableLongStateOf(0L)
    private val startInVideo = mutableStateOf(false)
    private val launchSeq = mutableIntStateOf(0)
    private val captureEpoch = mutableIntStateOf(0)
    private val vaultEpoch = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)

        val action = intent?.action.orEmpty()
        val isExternalImageCapture = action == MediaStore.ACTION_IMAGE_CAPTURE ||
            action == MediaStore.ACTION_IMAGE_CAPTURE_SECURE
        val externalVideo = if (action == MediaStore.ACTION_VIDEO_CAPTURE) {
            ExternalVideoRequest(
                durationLimitMs = intent.getIntExtra(MediaStore.EXTRA_DURATION_LIMIT, 0).coerceAtLeast(0) * 1000L,
                sizeLimitBytes = intent.getLongExtra(MediaStore.EXTRA_SIZE_LIMIT, 0L).coerceAtLeast(0L),
                lowQuality = intent.getIntExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1) == 0,
            )
        } else null
        startInVideo.value = isVideoLaunch(action)
        applyLockScreenPolicy(action)
        val externalOutputUri: Uri? = if (isExternalImageCapture || externalVideo != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
            }.getOrNull()
        } else null

        setContent {
            KaeruTheme {
                Surface(Modifier.fillMaxSize(), color = Color.Black) {
                    KaeruCameraApp(
                        startInVideo = startInVideo.value,
                        launchSeq = launchSeq.intValue,
                        captureEpoch = captureEpoch.intValue,
                        vaultEpoch = vaultEpoch.intValue,
                        isExternalImageCapture = isExternalImageCapture,
                        externalVideo = externalVideo,
                        externalOutputUri = externalOutputUri,
                        hardwareShutterSeq = hardwareShutterSeq.value,
                        onExternalCaptureDone = { result ->
                            setResult(Activity.RESULT_OK, result)
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        forgetCapturesIfLocked()
    }

    override fun onStop() {
        super.onStop()
        vaultEpoch.intValue++ // the vault is never still open when the camera comes back
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val current = this.intent?.action
        // A capture started for another app keeps its own request until it returns a result.
        if (current == MediaStore.ACTION_IMAGE_CAPTURE || current == MediaStore.ACTION_IMAGE_CAPTURE_SECURE ||
            current == MediaStore.ACTION_VIDEO_CAPTURE
        ) return
        setIntent(intent)
        val action = intent.action.orEmpty()
        applyLockScreenPolicy(action)
        forgetCapturesIfLocked()
        if (action != Intent.ACTION_MAIN) {
            startInVideo.value = isVideoLaunch(action)
            launchSeq.intValue++
        }
    }

    private fun isVideoLaunch(action: String): Boolean =
        action == MediaStore.INTENT_ACTION_VIDEO_CAMERA || action == MediaStore.ACTION_VIDEO_CAPTURE

    /** Only the *_SECURE actions may draw over the lock screen; the manifest flag alone allows every launch. */
    private fun applyLockScreenPolicy(action: String) {
        if (Build.VERSION.SDK_INT < 27) return
        setShowWhenLocked(
            action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE || action == MediaStore.ACTION_IMAGE_CAPTURE_SECURE,
        )
    }

    /** Drops the last-capture preview so photos taken while unlocked are not reachable from the lock screen. */
    private fun forgetCapturesIfLocked() {
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) captureEpoch.intValue++
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_CAMERA) {
            hardwareShutterSeq.value = System.currentTimeMillis()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

private fun pulseShutterHaptic(ctx: Context) {
    runCatching {
        val vib = if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        }
        vib?.vibrate(VibrationEffect.createOneShot(24L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

/** Decodes a captured JPEG downsampled to [maxEdge] and turned upright. Call off the main thread. */
private fun decodeUpright(jpeg: ByteArray, captureRotation: Int, maxEdge: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    val opts = BitmapFactory.Options().apply {
        inSampleSize = CameraMath.sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
    }
    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return@runCatching null
    val orientation = runCatching {
        ExifInterface(ByteArrayInputStream(jpeg))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
    }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)
    val t = CameraMath.uprightTransform(orientation, captureRotation)
    if (t.rotationDegrees == 0 && !t.mirror) return@runCatching bmp
    val matrix = Matrix().apply {
        if (t.mirror) postScale(-1f, 1f)
        postRotate(t.rotationDegrees.toFloat())
    }
    Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}.getOrNull()

@SuppressLint("MissingPermission")
@Composable
private fun KaeruCameraApp(
    startInVideo: Boolean,
    launchSeq: Int,
    captureEpoch: Int,
    vaultEpoch: Int,
    isExternalImageCapture: Boolean,
    externalVideo: ExternalVideoRequest?,
    externalOutputUri: Uri?,
    hardwareShutterSeq: Long,
    onExternalCaptureDone: (Intent) -> Unit,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("kaeru_camera", Context.MODE_PRIVATE) }
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { captureExecutor.shutdown() } }

    var hasCameraPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var hasAudioPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
        hasCameraPerm = map[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        hasAudioPerm = map[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    // Persistent settings
    var stripExif by remember { mutableStateOf(prefs.getBoolean("strip_exif", true)) }
    var directToVault by remember { mutableStateOf(prefs.getBoolean("direct_to_vault", false)) }
    var forensicMode by remember { mutableStateOf(prefs.getBoolean("forensic_mode", false)) }
    var glyphCue by remember { mutableStateOf(prefs.getBoolean("glyph_cue", true)) }
    var showLevel by remember { mutableStateOf(prefs.getBoolean("show_level", true)) }
    var highResPhoto by remember { mutableStateOf(prefs.getBoolean("high_res_photo", false)) }
    var recordAudio by remember { mutableStateOf(prefs.getBoolean("record_audio", true)) }
    var gridOverlay by remember {
        mutableStateOf(GridOverlay.entries.firstOrNull { it.name == prefs.getString("grid", null) } ?: GridOverlay.THIRDS)
    }
    var videoQuality by remember {
        mutableStateOf(
            if (externalVideo?.lowQuality == true) VideoQualityOption.HD_720
            else VideoQualityOption.entries.firstOrNull { it.name == prefs.getString("vid_q", null) } ?: VideoQualityOption.FHD_1080,
        )
    }

    // Live camera state
    var mode by remember { mutableStateOf(if (startInVideo) CaptureMode.VIDEO else CaptureMode.PHOTO) }
    var flash by remember { mutableStateOf(FlashOption.OFF) }
    var timer by remember { mutableStateOf(TimerOption.OFF) }
    var extMode by remember { mutableStateOf(CameraExtMode.OFF) }
    var showEvBar by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var lenses by remember { mutableStateOf<List<DetectedCameraLens>>(emptyList()) }
    var activeLensId by remember { mutableStateOf<String?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var extensionsManager by remember { mutableStateOf<ExtensionsManager?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var recordingSeconds by remember { mutableLongStateOf(0L) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }
    var evIndex by remember { mutableIntStateOf(0) }
    var evMin by remember { mutableIntStateOf(-6) }
    var evMax by remember { mutableIntStateOf(6) }
    var evStep by remember { mutableFloatStateOf(1f / 3f) }
    var capturing by remember { mutableStateOf(false) }
    var shutterFlashAlpha by remember { mutableFloatStateOf(0f) }
    var countdownLeft by remember { mutableIntStateOf(0) }
    var countdownJob by remember { mutableStateOf<Job?>(null) }
    var focusRing by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var lastCapture by remember(captureEpoch) { mutableStateOf<SavedCapture?>(null) }
    var lastThumb by remember(captureEpoch) { mutableStateOf<Bitmap?>(null) }
    var reviewCapture by remember(captureEpoch) { mutableStateOf<SavedCapture?>(null) }
    var rollDeg by remember { mutableFloatStateOf(0f) }
    var hideIn by remember(captureEpoch) { mutableStateOf<Uri?>(null) }
    var showVault by remember(vaultEpoch) { mutableStateOf(false) }
    var showReviewKcasePrompt by remember { mutableStateOf(false) }
    var pendingReviewKcasePass by remember { mutableStateOf<CharArray?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) hideIn = uri
    }
    val reviewKcaseLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val pw = pendingReviewKcasePass
        pendingReviewKcasePass = null
        val cap = reviewCapture
        val cr = cap?.custodyReceipt
        if (uri == null || pw == null || cap == null || cr == null) {
            pw?.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val res = try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val photoBytes = ctx.contentResolver.openInputStream(cap.uri)?.use { it.readBytes() }
                            ?: error("Could not read captured photo")
                        try {
                            val verifiedReceipt = ForensicCustody.generateReceipt(
                                captureBytes = photoBytes,
                                mediaType = cr.mediaType,
                                timestampUtc = cr.timestampUtc,
                                lens = cr.lens,
                                note = cr.note,
                            )
                            val blob = CameraCaseBundle.packCapture(
                                caseId = "case-cam-${verifiedReceipt.captureSha256.take(12)}",
                                photoBytes = photoBytes,
                                receipt = verifiedReceipt,
                                passphrase = pw,
                            )
                            ctx.contentResolver.openOutputStream(uri)?.use { it.write(blob) }
                                ?: error("Could not write .kcase destination")
                        } finally {
                            photoBytes.fill(0)
                        }
                    }
                }
            } finally {
                pw.fill('\u0000')
            }
            res.onSuccess {
                Toast.makeText(ctx, "Encrypted .kcase exported", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(ctx, "Export failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // A camera intent delivered to the running activity selects its mode, unless a recording is in progress
    LaunchedEffect(launchSeq) {
        if (launchSeq > 0 && activeRecording == null) {
            mode = if (startInVideo) CaptureMode.VIDEO else CaptureMode.PHOTO
        }
    }

    // Horizon accelerometer sensor
    DisposableEffect(showLevel) {
        if (!showLevel) return@DisposableEffect onDispose {}
        val sm = ctx.getSystemService(SensorManager::class.java)
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || accel == null) return@DisposableEffect onDispose {}
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val ax = event.values[0]
                val ay = event.values[1]
                rollDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    // Initialize CameraProvider + ExtensionsManager + discover all physical/logical lenses
    LaunchedEffect(hasCameraPerm) {
        if (!hasCameraPerm) return@LaunchedEffect
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
            cameraProvider = provider
            val extFuture = ExtensionsManager.getInstanceAsync(ctx, provider)
            extFuture.addListener({
                val extMgr = runCatching { extFuture.get() }.getOrNull()
                extensionsManager = extMgr
                val found = CameraHardware.discoverLenses(provider, extMgr)
                lenses = found
                if (activeLensId == null || found.none { it.spec.cameraId == activeLensId }) {
                    activeLensId = found.firstOrNull { it.spec.isDefaultMain }?.spec?.cameraId
                        ?: found.firstOrNull()?.spec?.cameraId
                }
            }, ContextCompat.getMainExecutor(ctx))
        }, ContextCompat.getMainExecutor(ctx))
    }

    val activeLens = remember(lenses, activeLensId) {
        lenses.firstOrNull { it.spec.cameraId == activeLensId } ?: lenses.firstOrNull()
    }
    val backLenses = remember(lenses) { lenses.filter { it.spec.facing == LensFacing.BACK } }
    val frontLens = remember(lenses) { lenses.firstOrNull { it.spec.facing == LensFacing.FRONT } }

    // Keep extMode valid when switching lenses or switching to VIDEO
    LaunchedEffect(activeLens, mode) {
        if (mode == CaptureMode.VIDEO) {
            extMode = CameraExtMode.OFF
        } else if (activeLens != null && extMode !in activeLens.supportedExtensions) {
            extMode = CameraExtMode.OFF
        }
    }

    val previewView = remember {
        PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    // Bind CameraX use-cases whenever lens, mode, extension, high-res toggle, or video quality changes
    DisposableEffect(lifecycleOwner, cameraProvider, activeLens, mode, extMode, highResPhoto, videoQuality, hasCameraPerm) {
        val provider = cameraProvider
        val lens = activeLens
        if (!hasCameraPerm || provider == null || lens == null) return@DisposableEffect onDispose {}

        runCatching {
            activeRecording?.stop()
            activeRecording = null
            provider.unbindAll()

            val previewResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val preview = Preview.Builder()
                .setResolutionSelector(previewResSelector)
                .build()
                .also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
            val effectiveExt = if (mode == CaptureMode.PHOTO) extMode else CameraExtMode.OFF
            val selector = CameraHardware.selectorWithExtension(lens, effectiveExt, extensionsManager)

            val cam = if (mode == CaptureMode.PHOTO) {
                val photoResSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .setAllowedResolutionMode(
                        if (highResPhoto) ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                        else ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION,
                    )
                    .build()
                val ic = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(photoResSelector)
                    .setFlashMode(
                        when (flash) {
                            FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
                            FlashOption.ON -> ImageCapture.FLASH_MODE_ON
                            else -> ImageCapture.FLASH_MODE_OFF
                        },
                    )
                    .build()
                imageCapture = ic
                videoCapture = null
                provider.bindToLifecycle(lifecycleOwner, selector, preview, ic)
            } else {
                val recorder = Recorder.Builder()
                    .setQualitySelector(videoQuality.selector())
                    .build()
                val vc = VideoCapture.withOutput(recorder)
                videoCapture = vc
                imageCapture = null
                provider.bindToLifecycle(lifecycleOwner, selector, preview, vc)
            }
            boundCamera = cam
            CameraHardware.applyQualityCaptureOptions(
                camera = cam,
                isPhotoMode = mode == CaptureMode.PHOTO,
                extensionActive = effectiveExt != CameraExtMode.OFF,
            )
            zoomRatio = 1.0f
            val expState = cam.cameraInfo.exposureState
            if (expState.isExposureCompensationSupported) {
                evMin = expState.exposureCompensationRange.lower
                evMax = expState.exposureCompensationRange.upper
                evStep = expState.exposureCompensationStep.toFloat()
                evIndex = 0
            }
            cam.cameraControl.enableTorch(flash == FlashOption.TORCH)
        }.onFailure { err ->
            Toast.makeText(ctx, "Camera bind failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
        onDispose {
            runCatching { activeRecording?.stop() }
        }
    }

    // Sync flash / torch without rebinding
    LaunchedEffect(flash, boundCamera, imageCapture) {
        runCatching {
            boundCamera?.cameraControl?.enableTorch(flash == FlashOption.TORCH)
            imageCapture?.flashMode = when (flash) {
                FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
                FlashOption.ON -> ImageCapture.FLASH_MODE_ON
                else -> ImageCapture.FLASH_MODE_OFF
            }
        }
    }

    // Sync EV compensation
    LaunchedEffect(evIndex, boundCamera) {
        val cam = boundCamera ?: return@LaunchedEffect
        if (cam.cameraInfo.exposureState.isExposureCompensationSupported) {
            runCatching { cam.cameraControl.setExposureCompensationIndex(evIndex.coerceIn(evMin, evMax)) }
        }
    }

    // Clear focus ring automatically
    LaunchedEffect(focusRing) {
        if (focusRing != null) {
            delay(1000)
            focusRing = null
        }
    }

    // Fade shutter flash
    LaunchedEffect(shutterFlashAlpha) {
        if (shutterFlashAlpha > 0f) {
            delay(110)
            shutterFlashAlpha = 0f
        }
    }

    fun takePhotoNow() {
        val ic = imageCapture ?: return
        if (capturing) return
        capturing = true
        shutterFlashAlpha = 0.72f
        if (glyphCue) KaeruSuite.sendGlyphCue(ctx, "frog")

        ic.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val rot = image.imageInfo.rotationDegrees
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    image.close()

                    scope.launch {
                        // Vibrate only after exposure finishes so the motor cannot shake the lens.
                        pulseShutterHaptic(ctx)
                        // Without EXTRA_OUTPUT the caller expects a small bitmap in "data" and no saved file.
                        if (isExternalImageCapture && externalOutputUri == null) {
                            val small = withContext(Dispatchers.Default) { decodeUpright(bytes, rot, RESULT_MAX_EDGE) }
                            capturing = false
                            if (small != null) {
                                onExternalCaptureDone(Intent("inline-data").putExtra("data", small))
                            } else {
                                Toast.makeText(ctx, "Capture error: could not decode photo", Toast.LENGTH_SHORT).show()
                            }
                            return@launch
                        }
                        if (directToVault && !isExternalImageCapture) {
                            val vaultResult = withContext(Dispatchers.IO) {
                                runCatching {
                                    VaultStore.save(
                                        ctx = ctx,
                                        rawJpeg = bytes,
                                        rotationDegrees = rot,
                                        stripExif = stripExif,
                                        forensicMode = forensicMode,
                                        lensLabel = activeLens?.spec?.label,
                                    )
                                }
                            }
                            capturing = false
                            vaultResult.onSuccess { (_, custody) ->
                                val msg = if (custody != null) {
                                    val exifTag = if (custody.exifScrubbed) "EXIF OK" else "EXIF PRESENT"
                                    "Vaulted · $exifTag · ${custody.captureSha256.take(10)}…"
                                } else {
                                    "Photo is in the vault"
                                }
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(ctx, "Not saved: ${err.message}", Toast.LENGTH_LONG).show()
                            }
                            return@launch
                        }
                        val saved = CameraHardware.saveJpegPhoto(
                            ctx = ctx,
                            rawJpeg = bytes,
                            rotationDegrees = rot,
                            stripExif = stripExif,
                            externalOutputUri = externalOutputUri,
                            forensicMode = forensicMode,
                            lensLabel = activeLens?.spec?.label,
                        )
                        capturing = false
                        saved.onSuccess { cap ->
                            if (isExternalImageCapture) {
                                onExternalCaptureDone(Intent().setData(cap.uri))
                                return@onSuccess
                            }
                            val thumb = withContext(Dispatchers.Default) { decodeUpright(bytes, rot, PREVIEW_MAX_EDGE) }
                            lastCapture = cap
                            lastThumb = thumb
                        }.onFailure { err ->
                            Toast.makeText(ctx, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    scope.launch {
                        capturing = false
                        Toast.makeText(ctx, "Capture error: ${exception.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    fun toggleVideoRecording() {
        if (capturing) return
        val current = activeRecording
        if (current != null) {
            // The caller's result is sent on Finalize; do not start a second recording before that.
            if (externalVideo != null) capturing = true
            current.stop()
            activeRecording = null
            recordingSeconds = 0L
            return
        }
        val vc = videoCapture ?: return
        val outputOpts = CameraHardware.buildVideoOutputOptions(ctx)
        val callerFd = if (externalVideo != null && externalOutputUri != null) {
            runCatching { ctx.contentResolver.openFileDescriptor(externalOutputUri, "rwt") }.getOrNull() ?: run {
                Toast.makeText(ctx, "Save failed: could not write to caller output URI", Toast.LENGTH_SHORT).show()
                return
            }
        } else null
        var pending = when {
            callerFd != null && externalVideo != null -> vc.output.prepareRecording(
                ctx,
                FileDescriptorOutputOptions.Builder(callerFd).apply {
                    setDurationLimitMillis(externalVideo.durationLimitMs)
                    setFileSizeLimit(externalVideo.sizeLimitBytes)
                }.build(),
            )
            externalVideo != null -> vc.output.prepareRecording(
                ctx,
                MediaStoreOutputOptions.Builder(outputOpts.contentResolver, outputOpts.collectionUri).apply {
                    setContentValues(outputOpts.contentValues)
                    setDurationLimitMillis(externalVideo.durationLimitMs)
                    setFileSizeLimit(externalVideo.sizeLimitBytes)
                }.build(),
            )
            else -> vc.output.prepareRecording(ctx, outputOpts)
        }
        if (recordAudio && hasAudioPerm) {
            pending = pending.withAudioEnabled()
        }
        pulseShutterHaptic(ctx)
        if (glyphCue) KaeruSuite.sendGlyphCue(ctx, "ops")
        activeRecording = pending.start(ContextCompat.getMainExecutor(ctx)) { ev ->
            when (ev) {
                is VideoRecordEvent.Status -> {
                    recordingSeconds = ev.recordingStats.recordedDurationNanos / 1_000_000_000L
                }
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    recordingSeconds = 0L
                    runCatching { callerFd?.close() }
                    // Reaching a limit the caller asked for still leaves a complete file.
                    val limitReached = ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED ||
                        ev.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    if (externalVideo != null && (!ev.hasError() || limitReached)) {
                        onExternalCaptureDone(
                            if (externalOutputUri != null) {
                                Intent().setData(externalOutputUri)
                            } else {
                                Intent().setData(ev.outputResults.outputUri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            },
                        )
                    } else if (!ev.hasError()) {
                        val uri = ev.outputResults.outputUri
                        lastThumb = null
                        lastCapture = SavedCapture(uri, isVideo = true, exifStripped = false, byteSize = 0L)
                        Toast.makeText(ctx, "Video saved to Movies/KaeruCamera", Toast.LENGTH_SHORT).show()
                    } else {
                        if (externalVideo != null) capturing = false
                        Toast.makeText(ctx, "Recording failed (${ev.error})", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun triggerShutter() {
        if (mode == CaptureMode.VIDEO) {
            toggleVideoRecording()
            return
        }
        if (capturing || countdownLeft > 0) return
        if (timer.seconds > 0) {
            countdownJob = scope.launch {
                for (sec in timer.seconds downTo 1) {
                    countdownLeft = sec
                    if (glyphCue) KaeruSuite.sendGlyphCue(ctx, "frog")
                    delay(1000)
                }
                countdownLeft = 0
                takePhotoNow()
            }
        } else {
            takePhotoNow()
        }
    }

    // Back cancels a timer, stops a recording or closes the exposure bar before it leaves the camera.
    // A recording made for another app is left alone: there, back means cancel.
    val stopsRecording = activeRecording != null && externalVideo == null
    BackHandler(enabled = countdownLeft > 0 || stopsRecording || showEvBar) {
        when {
            countdownLeft > 0 -> {
                countdownJob?.cancel()
                countdownLeft = 0
            }
            stopsRecording -> toggleVideoRecording()
            else -> showEvBar = false
        }
    }

    LaunchedEffect(hardwareShutterSeq) {
        if (hardwareShutterSeq > 0L && hasCameraPerm && reviewCapture == null) {
            triggerShutter()
        }
    }

    if (!hasCameraPerm) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp), contentAlignment = Alignment.Center) {
            EmptyStateCard(
                icon = Icons.Filled.PhotoCamera,
                title = "Kaeru Camera",
                subtitle = "Zero network access · Zero location access · Lossless EXIF/GPS scrub on by default. Grant Camera (and optional Microphone for video) to begin.",
                actionLabel = "Grant Camera",
                onAction = {
                    permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                },
            )
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Live viewfinder with pinch-to-zoom & tap-to-focus
        AndroidView(
            factory = {
                var wasScaling = false
                val scaleDetector = ScaleGestureDetector(
                    ctx,
                    object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                            wasScaling = true
                            return true
                        }

                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val cam = boundCamera ?: return false
                            val zs = cam.cameraInfo.zoomState.value ?: return false
                            val next = (zs.zoomRatio * detector.scaleFactor).coerceIn(zs.minZoomRatio, zs.maxZoomRatio)
                            cam.cameraControl.setZoomRatio(next)
                            zoomRatio = next
                            return true
                        }
                    },
                )
                previewView.setOnTouchListener { v, ev ->
                    scaleDetector.onTouchEvent(ev)
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            if (ev.pointerCount == 1) wasScaling = false
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            wasScaling = true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!wasScaling && !scaleDetector.isInProgress) {
                                val cam = boundCamera
                                if (cam != null) {
                                    val pt = previewView.meteringPointFactory.createPoint(ev.x, ev.y)
                                    val act = FocusMeteringAction.Builder(pt)
                                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                        .build()
                                    runCatching { cam.cameraControl.startFocusAndMetering(act) }
                                    focusRing = ev.x to ev.y
                                }
                                v.performClick()
                            }
                            wasScaling = false
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            wasScaling = false
                        }
                    }
                    true
                }
                previewView
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Grid + horizon level + focus ring overlay
        Canvas(Modifier.fillMaxSize()) {
            val gridColor = Color.White.copy(alpha = 0.28f)
            val stroke = 1.dp.toPx()
            when (gridOverlay) {
                GridOverlay.THIRDS -> {
                    for (i in 1..2) {
                        val x = size.width * i / 3f
                        val y = size.height * i / 3f
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), stroke)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), stroke)
                    }
                }
                GridOverlay.GOLDEN -> {
                    val ratios = listOf(0.382f, 0.618f)
                    for (r in ratios) {
                        drawLine(gridColor, Offset(size.width * r, 0f), Offset(size.width * r, size.height), stroke)
                        drawLine(gridColor, Offset(0f, size.height * r), Offset(size.width, size.height * r), stroke)
                    }
                }
                GridOverlay.CROSS -> {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val arm = 22.dp.toPx()
                    drawLine(gridColor, Offset(cx - arm, cy), Offset(cx + arm, cy), stroke * 1.5f)
                    drawLine(gridColor, Offset(cx, cy - arm), Offset(cx, cy + arm), stroke * 1.5f)
                }
                GridOverlay.OFF -> {}
            }

            if (showLevel) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val level = CameraMath.isLevelAngle(rollDeg)
                val levelColor = if (level) KaeruTokens.Emerald else Color.White.copy(alpha = 0.55f)
                val half = 42.dp.toPx()
                val rad = Math.toRadians(rollDeg.toDouble())
                val dx = (kotlin.math.cos(rad) * half).toFloat()
                val dy = (kotlin.math.sin(rad) * half).toFloat()
                drawLine(levelColor, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), 2.dp.toPx())
            }

            focusRing?.let { (fx, fy) ->
                drawCircle(
                    color = KaeruTokens.Emerald,
                    radius = 30.dp.toPx(),
                    center = Offset(fx, fy),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        // Shutter flash animation
        if (shutterFlashAlpha > 0f) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = shutterFlashAlpha)))
        }

        // Timer countdown banner
        if (countdownLeft > 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "$countdownLeft",
                    fontSize = 84.sp,
                    fontWeight = FontWeight.Black,
                    color = KaeruTokens.Emerald,
                )
            }
        }

        // Top HUD bar (translucent Ryu Obsidian overlay)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0xCC08080B))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // EXIF privacy badge toggle
                val exifAccent = if (stripExif) KaeruTokens.Emerald else KaeruTokens.Amber
                Surface(
                    color = exifAccent.copy(alpha = 0.16f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, exifAccent.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.minimumInteractiveComponentSize().toggleable(
                        value = stripExif,
                        role = Role.Switch,
                    ) {
                        stripExif = it
                        prefs.edit().putBoolean("strip_exif", it).apply()
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            Icons.Filled.Shield,
                            null,
                            tint = exifAccent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            if (stripExif) "EXIF SCRUB" else "EXIF KEPT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = exifAccent,
                        )
                    }
                }

                // Direct-to-Vault encrypted capture toggle (zero MediaStore/DCIM writes)
                val vaultAccent = if (!directToVault) KaeruTokens.SlateMuted else if (mode == CaptureMode.VIDEO) KaeruTokens.Amber else KaeruTokens.Cyan
                Surface(
                    color = vaultAccent.copy(alpha = 0.16f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, vaultAccent.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.minimumInteractiveComponentSize().toggleable(
                        value = directToVault,
                        role = Role.Switch,
                    ) {
                        directToVault = it
                        prefs.edit().putBoolean("direct_to_vault", it).apply()
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Filled.Lock,
                            null,
                            tint = vaultAccent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            if (!directToVault) "DCIM" else if (mode == CaptureMode.VIDEO) "VIDEO NOT IN VAULT" else "VAULT",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = vaultAccent,
                        )
                    }
                }

                if (activeRecording != null) {
                    StatusPill("REC ${CameraMath.formatDurationSec(recordingSeconds)}", KaeruTokens.Crimson)
                }

                // Grouped circular HUD controls
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x9916161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        val all = FlashOption.entries
                        flash = all[(flash.ordinal + 1) % all.size]
                    }) {
                        Icon(
                            when (flash) {
                                FlashOption.OFF -> Icons.Filled.FlashOff
                                FlashOption.AUTO -> Icons.Filled.FlashAuto
                                FlashOption.ON, FlashOption.TORCH -> Icons.Filled.FlashOn
                            },
                            "Flash",
                            tint = if (flash == FlashOption.OFF) MaterialTheme.colorScheme.onSurface else KaeruTokens.Amber,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (mode == CaptureMode.PHOTO) {
                        IconButton(onClick = {
                            val all = TimerOption.entries
                            timer = all[(timer.ordinal + 1) % all.size]
                        }) {
                            Icon(
                                Icons.Filled.Timer,
                                "Timer",
                                tint = if (timer == TimerOption.OFF) MaterialTheme.colorScheme.onSurface else KaeruTokens.Cyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    IconButton(onClick = { showEvBar = !showEvBar }) {
                        Icon(
                            Icons.Filled.Exposure,
                            "Exposure",
                            tint = if (showEvBar || evIndex != 0) KaeruTokens.Emerald else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Settings, "Camera Settings", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    }
                }
            }

            // Extensions / Video Quality strip
            val camChipColors = FilterChipDefaults.filterChipColors(
                containerColor = Color(0x9916161C),
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = Color(0xFF0F3524),
                selectedLabelColor = KaeruTokens.Emerald,
            )
            if (mode == CaptureMode.PHOTO) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = forensicMode,
                        onClick = {
                            val next = !forensicMode
                            forensicMode = next
                            prefs.edit().putBoolean("forensic_mode", next).apply()
                            if (next && !stripExif) {
                                stripExif = true
                                prefs.edit().putBoolean("strip_exif", true).apply()
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0x9916161C),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = Color(0xFF0E2F3A),
                            selectedLabelColor = KaeruTokens.Cyan,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = forensicMode,
                            borderColor = KaeruTokens.BorderSubtle,
                            selectedBorderColor = KaeruTokens.Cyan.copy(alpha = 0.60f),
                        ),
                        label = {
                            Text(
                                if (forensicMode) "FORENSIC ON" else "Forensic",
                                fontSize = 12.sp,
                                fontWeight = if (forensicMode) FontWeight.Bold else FontWeight.Medium,
                            )
                        },
                    )
                    if ((activeLens?.supportedExtensions?.size ?: 0) > 1) {
                        activeLens?.supportedExtensions?.forEach { m ->
                            val isSel = extMode == m
                            FilterChip(
                                selected = isSel,
                                onClick = { extMode = m },
                                colors = camChipColors,
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSel,
                                    borderColor = KaeruTokens.BorderSubtle,
                                    selectedBorderColor = KaeruTokens.Emerald.copy(alpha = 0.55f),
                                ),
                                label = { Text(m.label, fontSize = 13.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium) },
                            )
                        }
                    }
                }
            } else if (mode == CaptureMode.VIDEO && activeRecording == null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VideoQualityOption.entries.forEach { q ->
                        val isSel = videoQuality == q
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                videoQuality = q
                                prefs.edit().putString("vid_q", q.name).apply()
                            },
                            colors = camChipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSel,
                                borderColor = KaeruTokens.BorderSubtle,
                                selectedBorderColor = KaeruTokens.Emerald.copy(alpha = 0.55f),
                            ),
                            label = { Text(q.label, fontSize = 13.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium) },
                        )
                    }
                    val micOn = recordAudio && hasAudioPerm
                    FilterChip(
                        selected = micOn,
                        onClick = {
                            if (!hasAudioPerm) {
                                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else {
                                recordAudio = !recordAudio
                                prefs.edit().putBoolean("record_audio", recordAudio).apply()
                            }
                        },
                        colors = camChipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = micOn,
                            borderColor = KaeruTokens.BorderSubtle,
                            selectedBorderColor = KaeruTokens.Emerald.copy(alpha = 0.55f),
                        ),
                        label = { Text(if (micOn) "Mic ON" else "Mic OFF", fontSize = 13.sp) },
                    )
                }
            }

            // Optional Pro EV exposure slider
            if (showEvBar) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCC16161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        CameraMath.formatEv(evIndex, evStep),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = KaeruTokens.Emerald,
                        fontWeight = FontWeight.Bold,
                    )
                    Slider(
                        value = evIndex.toFloat(),
                        onValueChange = { evIndex = it.toInt() },
                        valueRange = evMin.toFloat()..evMax.toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { evIndex = 0 }) { Text("Reset", fontSize = 13.sp, color = KaeruTokens.Cyan) }
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle.copy(alpha = 0.8f)))
        }

        // Bottom control deck (translucent Ryu Obsidian overlay)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xCC08080B))
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle.copy(alpha = 0.8f)))

            // Multi-lens selector pill dock (0.6x / 1x / 3.5x on FroggerPro) + live zoom readout
            if (activeLens?.spec?.facing == LensFacing.BACK && backLenses.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xCC16161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, CircleShape)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    backLenses.forEach { lens ->
                        val selected = lens.spec.cameraId == activeLens.spec.cameraId
                        val label = if (selected && zoomRatio > 1.08f) {
                            String.format(Locale.US, "%.1f×", lens.spec.relativeZoom * zoomRatio)
                        } else {
                            lens.spec.label
                        }
                        Surface(
                            color = if (selected) KaeruTokens.Emerald else Color.Transparent,
                            shape = CircleShape,
                            modifier = Modifier.minimumInteractiveComponentSize()
                                .selectable(selected = selected, role = Role.RadioButton) { activeLensId = lens.spec.cameraId }
                                .semantics { contentDescription = "$label lens" },
                        ) {
                            Text(
                                label,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) Color(0xFF040E09) else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Mode switcher pill bar: PHOTO | VIDEO | QR
            if (!isExternalImageCapture && externalVideo == null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC16161C))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(CaptureMode.PHOTO to "PHOTO", CaptureMode.VIDEO to "VIDEO").forEach { (m, label) ->
                        val isSel = mode == m
                        val modeAccent = if (m == CaptureMode.VIDEO && isSel) KaeruTokens.Crimson else KaeruTokens.Emerald
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (isSel) modeAccent.copy(alpha = 0.20f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSel) modeAccent.copy(alpha = 0.50f) else Color.Transparent,
                                    RoundedCornerShape(999.dp),
                                )
                                .selectable(
                                    selected = isSel,
                                    enabled = activeRecording == null,
                                    role = Role.Tab,
                                ) { mode = m }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 0.6.sp,
                                color = if (isSel) modeAccent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(
                                enabled = activeRecording == null,
                                onClickLabel = "Open Kaeru QR",
                                role = Role.Button,
                            ) {
                                if (!KaeruSuite.launch(ctx, SuiteApp.QR)) {
                                    Toast.makeText(ctx, "Kaeru QR not installed", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Icon(Icons.Filled.QrCodeScanner, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(14.dp))
                        Text("QR", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = KaeruTokens.Cyan)
                    }
                }
            }

            // Capture row: Thumbnail | Shutter | Flip
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Last capture preview button
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC1C1C23))
                        .border(1.5.dp, if (lastCapture != null) KaeruTokens.Emerald.copy(alpha = 0.8f) else KaeruTokens.BorderSubtle, CircleShape)
                        .clickable(
                            enabled = lastCapture != null,
                            onClickLabel = "Review the last capture",
                            role = Role.Button,
                        ) { reviewCapture = lastCapture },
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = lastThumb
                    if (bmp != null) {
                        Image(bmp.asImageBitmap(), "Last photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(
                            if (lastCapture?.isVideo == true) Icons.Filled.Videocam else Icons.Filled.PhotoCamera,
                            if (lastCapture == null) "No capture yet" else "Last capture",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // Main Shutter / Record button with crisp multi-ring bezel
                val isRec = activeRecording != null
                val shutterAccent = when {
                    isRec || mode == CaptureMode.VIDEO -> KaeruTokens.Crimson
                    else -> KaeruTokens.Emerald
                }
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA08080B))
                        .border(3.5.dp, if (isRec) KaeruTokens.Crimson else Color.White.copy(alpha = 0.92f), CircleShape)
                        .padding(7.dp)
                        .clip(if (isRec) RoundedCornerShape(14.dp) else CircleShape)
                        .background(shutterAccent)
                        .border(
                            1.5.dp,
                            Color.White.copy(alpha = 0.25f),
                            if (isRec) RoundedCornerShape(14.dp) else CircleShape,
                        )
                        .clickable(enabled = !capturing, role = Role.Button) { triggerShutter() }
                        .semantics {
                            contentDescription = when {
                                isRec -> "Stop recording"
                                mode == CaptureMode.VIDEO -> "Start recording"
                                else -> "Take photo"
                            }
                        },
                )

                // Front / Back camera switch
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC1C1C23))
                        .border(1.5.dp, KaeruTokens.BorderSubtle, CircleShape)
                        .clickable(
                            enabled = activeRecording == null && frontLens != null && backLenses.isNotEmpty(),
                            role = Role.Button,
                        ) {
                            activeLensId = if (activeLens?.spec?.facing == LensFacing.FRONT) {
                                backLenses.firstOrNull { it.spec.isDefaultMain }?.spec?.cameraId ?: backLenses.first().spec.cameraId
                            } else {
                                frontLens!!.spec.cameraId
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Cameraswitch, "Switch between front and back camera", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
                }
            }
        }
    }

    // Settings dialog (Obsidian styled)
    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Settings, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
                    }
                    Text("Kaeru Camera Settings", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Lossless EXIF/GPS scrub", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Strips GPS, device model, timestamps & comments before saving.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = stripExif, onCheckedChange = {
                            stripExif = it
                            prefs.edit().putBoolean("strip_exif", it).apply()
                        })
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Forensic chain-of-custody", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Verifies zero APP1/APP13/COM metadata, emits SHA-256 receipt JSON & enables encrypted .kcase export.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = forensicMode, onCheckedChange = {
                            forensicMode = it
                            prefs.edit().putBoolean("forensic_mode", it).apply()
                            if (it && !stripExif) {
                                stripExif = true
                                prefs.edit().putBoolean("strip_exif", true).apply()
                            }
                        })
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Glyph shutter & timer cue", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Pulse Nothing Glyph Matrix on capture & countdown.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = glyphCue, onCheckedChange = {
                            glyphCue = it
                            prefs.edit().putBoolean("glyph_cue", it).apply()
                        })
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Horizon spirit level", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Turns emerald when phone is level within ±1.5°.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = showLevel, onCheckedChange = {
                            showLevel = it
                            prefs.edit().putBoolean("show_level", it).apply()
                        })
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("High-resolution sensor (50 MP)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text("Capture full sensor resolution when available (slower, larger files).", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = highResPhoto, onCheckedChange = {
                            highResPhoto = it
                            prefs.edit().putBoolean("high_res_photo", it).apply()
                        })
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Text("Composition grid", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Emerald)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        GridOverlay.entries.forEach { g ->
                            val isSel = gridOverlay == g
                            FilterChip(
                                selected = isSel,
                                onClick = {
                                    gridOverlay = g
                                    prefs.edit().putString("grid", g.name).apply()
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    selectedContainerColor = Color(0xFF0F3524),
                                    selectedLabelColor = KaeruTokens.Emerald,
                                ),
                                label = { Text(g.label, fontSize = 13.sp) },
                            )
                        }
                    }
                    // The picker shows old photos, so it stays closed while the phone is locked.
                    if (Build.VERSION.SDK_INT >= 29 && ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true) {
                        HorizontalDivider(color = KaeruTokens.BorderSubtle)
                        OutlinedButton(
                            onClick = {
                                showSettings = false
                                runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Hide faces or text in a photo") }
                    }
                    if (ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true) {
                        OutlinedButton(
                            onClick = {
                                showSettings = false
                                showVault = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Open the photo vault") }
                    }
                    KvRow(
                        "Detected lenses",
                        lenses.joinToString(" · ") { "${it.spec.label} (id ${it.spec.cameraId})" }.ifBlank { "Scanning…" },
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done", color = KaeruTokens.Emerald) } },
        )
    }

    hideIn?.let { uri -> RedactScreen(uri, onClose = { hideIn = null }) }
    if (showVault) VaultScreen(decode = { decodeUpright(it, 0, 2048) }, onClose = { showVault = false })

    // Quick capture review dialog (Obsidian styled)
    reviewCapture?.let { cap ->
        var fullReviewBmp by remember(cap.uri) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(cap.uri, cap.isVideo) {
            if (cap.isVideo) return@LaunchedEffect
            fullReviewBmp = withContext(Dispatchers.IO) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 28) {
                        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, cap.uri)) { decoder, info, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            val maxDim = maxOf(info.size.width, info.size.height)
                            if (maxDim > 4096) {
                                val scale = 4096f / maxDim
                                decoder.setTargetSize(
                                    (info.size.width * scale).toInt().coerceAtLeast(1),
                                    (info.size.height * scale).toInt().coerceAtLeast(1),
                                )
                            }
                        }
                    } else {
                        ctx.contentResolver.openInputStream(cap.uri)?.use { it.readBytes() }
                            ?.let { decodeUpright(it, 0, 4096) }
                    }
                }.getOrNull()
            }
        }
        Dialog(
            onDismissRequest = { reviewCapture = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(color = Color(0xFF08080B), modifier = Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0D0D11))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(if (cap.isVideo) "VIDEO" else "PHOTO", KaeruTokens.Cyan)
                            if (!cap.isVideo) {
                                val exifOk = cap.exifVerified ?: cap.exifStripped
                                StatusPill(
                                    when {
                                        cap.custodyReceipt != null && exifOk -> "EXIF VERIFIED"
                                        cap.exifStripped -> "EXIF SCRUBBED"
                                        else -> "EXIF PRESENT"
                                    },
                                    if (exifOk) KaeruTokens.Emerald else KaeruTokens.Amber,
                                )
                                if (cap.custodyReceipt != null) {
                                    StatusPill("CUSTODY", KaeruTokens.Cyan)
                                }
                            }
                        }
                        IconButton(onClick = { reviewCapture = null }) { Icon(Icons.Filled.Close, "Close") }
                    }
                    cap.custodyReceipt?.let { cr ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0B141A))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "SHA-256 ${cr.captureSha256.take(18)}… · ${cr.byteLength} B · ${cr.timestampUtc}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = KaeruTokens.Cyan,
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                    Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        val bmp = fullReviewBmp ?: lastThumb
                        if (!cap.isVideo && bmp != null) {
                            Image(bmp.asImageBitmap(), "Captured photo", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        } else {
                            Text("Saved to gallery (${cap.uri})", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(KaeruTokens.BorderSubtle))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0D0D11))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val i = Intent(Intent.ACTION_VIEW).setDataAndType(cap.uri, if (cap.isVideo) "video/*" else "image/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                runCatching { ctx.startActivity(i) }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Gallery", fontSize = 14.sp) }
                        if (!cap.isVideo) {
                            if (cap.custodyReceipt != null) {
                                OutlinedButton(
                                    onClick = { showReviewKcasePrompt = true },
                                    modifier = Modifier.weight(1f),
                                ) { Text(".kcase", fontSize = 14.sp, color = KaeruTokens.Cyan) }
                            }
                            if (Build.VERSION.SDK_INT >= 29) Button(onClick = { hideIn = cap.uri; reviewCapture = null }, modifier = Modifier.weight(1f)) { Text("Hide parts", fontSize = 14.sp) }
                            OutlinedButton(
                                onClick = {
                                    val i = Intent(Intent.ACTION_SEND).setType("image/jpeg")
                                        .setPackage(KaeruSuite.resolvePackage(ctx, KaeruSuite.PKG_FILES) ?: KaeruSuite.PKG_FILES)
                                        .putExtra(Intent.EXTRA_STREAM, cap.uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    val ok = runCatching { ctx.startActivity(i); true }.getOrDefault(false)
                                    if (!ok) Toast.makeText(ctx, "KaeruFiles not installed", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Inspect EXIF", fontSize = 14.sp) }
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching { ctx.contentResolver.delete(cap.uri, null, null) }
                                if (lastCapture?.uri == cap.uri) {
                                    lastCapture = null
                                    lastThumb = null
                                }
                                reviewCapture = null
                                Toast.makeText(ctx, "Deleted", Toast.LENGTH_SHORT).show()
                            },
                        ) { Icon(Icons.Filled.Delete, "Delete", tint = KaeruTokens.Crimson) }
                    }
                }
            }
        }
    }
    if (showReviewKcasePrompt && reviewCapture?.custodyReceipt != null) {
        KcasePassphraseDialog(
            onDismiss = { showReviewKcasePrompt = false },
            onConfirm = { chars ->
                showReviewKcasePrompt = false
                pendingReviewKcasePass?.fill('\u0000')
                pendingReviewKcasePass = chars
                val shortSha = reviewCapture?.custodyReceipt?.captureSha256?.take(10) ?: "capture"
                reviewKcaseLauncher.launch("kaeru-$shortSha.kcase")
            },
        )
    }
}
