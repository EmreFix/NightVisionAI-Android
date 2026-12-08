package com.emrefix.nightvisionai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.YuvImage
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.os.Build
import android.os.SystemClock
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class NVGFilter(val label: String) {
    GREEN("YEŞİL"),
    WHITE("BEYAZ"),
    RED("KIRMIZI"),
    NORMAL("NORMAL")
}

enum class AndroidLens(val label: String) {
    ULTRA_WIDE("0.5x"),
    WIDE("1x"),
    TELEPHOTO("2x")
}

enum class PerformanceMode(val label: String) {
    AUTO("OTO"),
    NIGHT("GECE"),
    TURBO("60FPS"),
    ECO("EKO")
}

class CameraController(private val context: Context) {
    private val prefs = context.getSharedPreferences("nvg_android_prefs", Context.MODE_PRIVATE)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val systemCamManager = context.getSystemService(Context.SYSTEM_SERVICE) as SystemCameraManager

    private var cameraProvider: ProcessCameraProvider? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var boundCamera: Camera? = null
    private var isProcessingVision = false
    private var lastVisionMs = 0L

    private var smoothedLuma = 0.20
    private var lastTorchToggleMs = 0L
    private var lastTorchAdjustMs = 0L

    private val objectDetector: ObjectDetector by lazy {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .build()
        ObjectDetection.getClient(options)
    }

    var selectedFilter by mutableStateOf(NVGFilter.GREEN)
        private set
    var selectedLens by mutableStateOf(AndroidLens.WIDE)
        private set
    var performanceMode by mutableStateOf(PerformanceMode.AUTO)
        private set
    var enableVisionAI by mutableStateOf(true)
    var autoExposure by mutableStateOf(true)
    var infinityFocusLocked by mutableStateOf(false)
    var autoTorchEnabled by mutableStateOf(true)
    var torchEnabled by mutableStateOf(false)
        private set
    var torchLevel by mutableFloatStateOf(0.02f)
    var stealthDim by mutableFloatStateOf(0.0f)
    var autoStealthDim by mutableStateOf(true)
    var shadowLift by mutableFloatStateOf(0.0f)
    var digitalBoost by mutableFloatStateOf(0.0f)
    var denoiseStrength by mutableFloatStateOf(0.0f)
    var detectedHumanCount by mutableIntStateOf(0)
        private set
    var detectedBoxes by mutableStateOf<List<RectF>>(emptyList())
        private set
    var processedBitmap by mutableStateOf<Bitmap?>(null)
        private set

    init {
        loadPrefs()
    }

    private fun loadPrefs() {
        if (!prefs.getBoolean("init_v1", false)) {
            savePrefs()
            return
        }
        selectedFilter = prefs.getString("filter", NVGFilter.GREEN.name)
            ?.let { runCatching { NVGFilter.valueOf(it) }.getOrNull() } ?: NVGFilter.GREEN
        selectedLens = prefs.getString("lens", AndroidLens.WIDE.name)
            ?.let { runCatching { AndroidLens.valueOf(it) }.getOrNull() } ?: AndroidLens.WIDE
        performanceMode = prefs.getString("perf", PerformanceMode.AUTO.name)
            ?.let { runCatching { PerformanceMode.valueOf(it) }.getOrNull() } ?: PerformanceMode.AUTO
        enableVisionAI = prefs.getBoolean("vision_ai", true)
        autoExposure = prefs.getBoolean("auto_exp", true)
        infinityFocusLocked = prefs.getBoolean("focus_lock", false)
        autoTorchEnabled = prefs.getBoolean("auto_torch", true)
        stealthDim = prefs.getFloat("stealth_dim", 0.0f).coerceIn(0.0f, 0.88f)
        autoStealthDim = prefs.getBoolean("auto_stealth", true)
    }

    fun savePrefs() {
        prefs.edit()
            .putBoolean("init_v1", true)
            .putString("filter", selectedFilter.name)
            .putString("lens", selectedLens.name)
            .putString("perf", performanceMode.name)
            .putBoolean("vision_ai", enableVisionAI)
            .putBoolean("auto_exp", autoExposure)
            .putBoolean("focus_lock", infinityFocusLocked)
            .putBoolean("auto_torch", autoTorchEnabled)
            .putFloat("stealth_dim", stealthDim.coerceIn(0.0f, 0.88f))
            .putBoolean("auto_stealth", autoStealthDim)
            .apply()
    }

    fun selectFilter(filter: NVGFilter) {
        selectedFilter = filter
        savePrefs()
    }

    fun switchLens(lens: AndroidLens) {
        if (selectedLens == lens) return
        selectedLens = lens
        savePrefs()
        lifecycleOwner?.let { bindUseCases(it) }
    }

    fun cyclePerformanceMode() {
        val all = PerformanceMode.entries
        performanceMode = all[(all.indexOf(performanceMode) + 1) % all.size]
        savePrefs()
    }

    fun toggleAutoTorch() {
        autoTorchEnabled = !autoTorchEnabled
        if (!autoTorchEnabled) {
            setTorchState(false, torchLevel)
        }
        savePrefs()
    }

    fun setManualTorchLevel(level: Float) {
        torchLevel = level.coerceIn(0.01f, 1.0f)
        if (torchEnabled) {
            setTorchState(true, torchLevel)
        }
    }

    private fun setTorchState(enabled: Boolean, level: Float) {
        val cam = boundCamera
        if (cam != null && cam.cameraInfo.hasFlashUnit()) {
            cam.cameraControl.enableTorch(enabled)
        }
        val targetId = findCameraIdForLens(selectedLens) ?: return
        runCatching {
            val chars = systemCamManager.getCameraCharacteristics(targetId)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (hasFlash) {
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val maxStr = chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                    val strength = max(1, min(maxStr, (level * maxStr).toInt()))
                    systemCamManager.turnOnTorchWithStrengthLevel(targetId, strength)
                } else {
                    systemCamManager.setTorchMode(targetId, enabled)
                }
            }
        }
        torchEnabled = enabled
    }

    private fun findCameraIdForLens(lens: AndroidLens): String? {
        val ids = systemCamManager.cameraIdList
        for (id in ids) {
            val chars = systemCamManager.getCameraCharacteristics(id)
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing != CameraCharacteristics.LENS_FACING_BACK) continue
            val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: continue
            val f = focals.firstOrNull() ?: continue
            when (lens) {
                AndroidLens.ULTRA_WIDE -> if (f < 2.5f) return id
                AndroidLens.WIDE -> if (f in 2.5f..5.5f) return id
                AndroidLens.TELEPHOTO -> if (f > 5.5f) return id
            }
        }
        return ids.firstOrNull()
    }

    fun startCamera(owner: LifecycleOwner) {
        lifecycleOwner = owner
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            bindUseCases(owner)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bindUseCases(owner: LifecycleOwner) {
        val provider = cameraProvider ?: return
        provider.unbindAll()

        val selector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .build()

        val preview = Preview.Builder().build()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
            processFrame(imageProxy)
        }

        val cam = provider.bindToLifecycle(owner, selector, preview, analysis)
        boundCamera = cam

        val zoomRatio = when (selectedLens) {
            AndroidLens.ULTRA_WIDE -> cam.cameraInfo.zoomState.value?.minZoomRatio ?: 0.5f
            AndroidLens.WIDE -> 1.0f
            AndroidLens.TELEPHOTO -> min(2.0f, cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 2.0f)
        }
        cam.cameraControl.setZoomRatio(zoomRatio)

        if (infinityFocusLocked) {
            val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
            val action = FocusMeteringAction.Builder(factory.createPoint(0.5f, 0.5f))
                .disableAutoCancel()
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        }
    }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
        return runCatching {
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val ySize = yPlane.buffer.remaining()
            val uSize = uPlane.buffer.remaining()
            val vSize = vPlane.buffer.remaining()

            val nv21 = ByteArray(ySize + uSize + vSize)
            yPlane.buffer.get(nv21, 0, ySize)
            vPlane.buffer.get(nv21, ySize, vSize)
            uPlane.buffer.get(nv21, ySize + vSize, uSize)

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
            val out = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 80, out)
            val bytes = out.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    private fun processFrame(imageProxy: ImageProxy) {
        val rawBitmap = imageProxyToBitmap(imageProxy)
        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
        imageProxy.close()

        if (rawBitmap == null) return
        val rotated = rotateBitmap(rawBitmap, rotation)

        val avgLuma = computeAverageLuma(rotated)
        smoothedLuma = smoothedLuma * 0.80 + avgLuma * 0.20
        val nowMs = SystemClock.elapsedRealtime()

        if (autoTorchEnabled && performanceMode != PerformanceMode.TURBO) {
            val canToggle = (nowMs - lastTorchToggleMs) >= 2000L
            if (!torchEnabled) {
                if (canToggle && smoothedLuma < 0.05) {
                    lastTorchToggleMs = nowMs
                    lastTorchAdjustMs = nowMs
                    ContextCompat.getMainExecutor(context).execute {
                        torchLevel = 0.02f
                        setTorchState(true, 0.02f)
                    }
                }
            } else {
                val shouldTurnOff = canToggle && (
                    (torchLevel <= 0.015f && smoothedLuma > 0.18) ||
                    (smoothedLuma > 0.30)
                )
                if (shouldTurnOff) {
                    lastTorchToggleMs = nowMs
                    ContextCompat.getMainExecutor(context).execute {
                        setTorchState(false, torchLevel)
                    }
                } else if ((nowMs - lastTorchAdjustMs) >= 250L) {
                    val lumaError = 0.12 - smoothedLuma
                    if (abs(lumaError) > 0.035) {
                        lastTorchAdjustMs = nowMs
                        val step = (lumaError * 0.10).toFloat()
                        val nextLevel = (torchLevel + step).coerceIn(0.01f, 0.30f)
                        if (abs(nextLevel - torchLevel) >= 0.005f) {
                            ContextCompat.getMainExecutor(context).execute {
                                torchLevel = nextLevel
                                setTorchState(true, nextLevel)
                            }
                        }
                    }
                }
            }
        }

        val darkness = (1.0 - (smoothedLuma / 0.25)).coerceIn(0.0, 1.0)
        val targetShadow = (darkness * 0.75).toFloat()
        val targetBoost = (darkness * 1.4f).toFloat()
        val targetDenoise = (darkness * 0.35).toFloat()

        val targetStealth = if (autoStealthDim) {
            if (torchEnabled) {
                val t = torchLevel.toDouble()
                when {
                    t <= 0.05 -> (0.88 - ((t - 0.01).coerceAtLeast(0.0) / 0.04) * 0.03).toFloat()
                    t <= 0.10 -> (0.85 - ((t - 0.05) / 0.05) * 0.10).toFloat()
                    else -> (0.75 - (((t - 0.10) / 0.20).coerceIn(0.0, 1.0)) * 0.15).toFloat()
                }
            } else {
                (darkness * 0.88).toFloat().coerceIn(0.0f, 0.88f)
            }
        } else {
            stealthDim.coerceIn(0.0f, 0.88f)
        }

        val filtered = applyNVGFilter(rotated, selectedFilter, targetBoost)

        if (enableVisionAI && !isProcessingVision && (nowMs - lastVisionMs) >= 220L) {
            isProcessingVision = true
            lastVisionMs = nowMs
            val inputImage = InputImage.fromBitmap(filtered, 0)
            objectDetector.process(inputImage)
                .addOnSuccessListener { objects ->
                    val normBoxes = objects.map { obj ->
                        val b: Rect = obj.boundingBox
                        RectF(
                            b.left.toFloat() / filtered.width.coerceAtLeast(1),
                            b.top.toFloat() / filtered.height.coerceAtLeast(1),
                            b.right.toFloat() / filtered.width.coerceAtLeast(1),
                            b.bottom.toFloat() / filtered.height.coerceAtLeast(1)
                        )
                    }
                    ContextCompat.getMainExecutor(context).execute {
                        detectedBoxes = normBoxes
                        detectedHumanCount = normBoxes.size
                    }
                }
                .addOnCompleteListener {
                    isProcessingVision = false
                }
        } else if (!enableVisionAI && detectedHumanCount != 0) {
            ContextCompat.getMainExecutor(context).execute {
                detectedBoxes = emptyList()
                detectedHumanCount = 0
            }
        }

        ContextCompat.getMainExecutor(context).execute {
            shadowLift = targetShadow
            digitalBoost = targetBoost
            denoiseStrength = targetDenoise
            if (autoStealthDim) {
                stealthDim = targetStealth
            }
            processedBitmap = filtered
        }
    }

    private fun applyNVGFilter(src: Bitmap, filter: NVGFilter, boost: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val scaleFactor = 1.0f + (boost * 0.35f)
        val cm = ColorMatrix().apply {
            setScale(scaleFactor, scaleFactor, scaleFactor, 1f)
            when (filter) {
                NVGFilter.NORMAL -> Unit
                NVGFilter.GREEN -> {
                    val mono = ColorMatrix().apply { setSaturation(0f) }
                    postConcat(mono)
                    postConcat(
                        ColorMatrix(
                            floatArrayOf(
                                0.10f, 0f, 0f, 0f, 0f,
                                0f, 1.00f, 0f, 0f, 8f,
                                0f, 0f, 0.22f, 0f, 0f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                }
                NVGFilter.WHITE -> {
                    val mono = ColorMatrix().apply { setSaturation(0f) }
                    postConcat(mono)
                    postConcat(
                        ColorMatrix(
                            floatArrayOf(
                                0.65f, 0f, 0f, 0f, 0f,
                                0f, 0.92f, 0f, 0f, 4f,
                                0f, 0f, 1.00f, 0f, 8f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                }
                NVGFilter.RED -> {
                    val mono = ColorMatrix().apply { setSaturation(0f) }
                    postConcat(mono)
                    postConcat(
                        ColorMatrix(
                            floatArrayOf(
                                1.00f, 0f, 0f, 0f, 8f,
                                0f, 0.06f, 0f, 0f, 0f,
                                0f, 0f, 0.06f, 0f, 0f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                }
            }
        }
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun computeAverageLuma(bitmap: Bitmap): Double {
        val sample = Bitmap.createScaledBitmap(bitmap, 32, 32, false)
        var sum = 0.0
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                val px = sample.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                sum += (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            }
        }
        return sum / (32.0 * 32.0)
    }

    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    fun release() {
        cameraProvider?.unbindAll()
        objectDetector.close()
        analysisExecutor.shutdown()
    }
}
