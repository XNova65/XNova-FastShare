package com.fastshare.android.snap

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.fastshare.android.AppLog
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot

/** One camera frame's verdict: is a hand in view, and how pinched are the thumb and middle finger (relative to hand size). */
data class HandFrame(val time: Long, val visible: Boolean, val pinch: Float?, val brightness: Float)

/**
 * The front camera and on-device hand tracking (Google MediaPipe Hand Landmarker), used only while the snap screen
 * is open. Frames are analysed in memory and dropped; nothing is saved or sent anywhere.
 */
class HandWatcher(private val context: Context, private val onFrame: (HandFrame) -> Unit) {
    private var provider: ProcessCameraProvider? = null
    private var landmarker: HandLandmarker? = null
    private var analysisExecutor: ExecutorService? = null
    @Volatile private var closed = false
    @Volatile private var lastBrightness = 0.5f

    /** Starts the camera bound to [owner], showing it in [preview] (null for no preview). Fails if the model can't load. */
    fun start(owner: LifecycleOwner, preview: Preview.SurfaceProvider?, onReady: (Boolean) -> Unit) {
        closed = false
        val executor = Executors.newSingleThreadExecutor().also { analysisExecutor = it }
        executor.execute {
            val marker = runCatching {
                HandLandmarker.createFromOptions(context, HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f).setMinHandPresenceConfidence(0.5f).setMinTrackingConfidence(0.5f)
                    .setResultListener { result: HandLandmarkerResult, _ -> report(result) }
                    .setErrorListener { error -> AppLog.w("Hand tracking error", error) }
                    .build())
            }.onFailure { AppLog.w("Hand tracking couldn't start", it) }.getOrNull()
            if (marker == null || closed) { marker?.close(); ContextCompat.getMainExecutor(context).execute { onReady(false) }; return@execute }
            landmarker = marker
            ContextCompat.getMainExecutor(context).execute { bind(owner, preview, onReady) }
        }
    }

    private fun bind(owner: LifecycleOwner, surface: Preview.SurfaceProvider?, onReady: (Boolean) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (closed) return@addListener
            val cameraProvider = runCatching { future.get() }.getOrNull() ?: return@addListener onReady(false)
            provider = cameraProvider
            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                    .setResolutionStrategy(androidx.camera.core.resolutionselector.ResolutionStrategy(android.util.Size(640, 480),
                        androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                .build()
            analysis.setAnalyzer(analysisExecutor ?: return@addListener onReady(false)) { image ->
                try {
                    val marker = landmarker
                    if (marker == null || closed) return@setAnalyzer
                    val bitmap = image.toBitmap()
                    lastBrightness = brightness(bitmap)
                    marker.detectAsync(BitmapImageBuilder(bitmap).build(),
                        ImageProcessingOptions.builder().setRotationDegrees(image.imageInfo.rotationDegrees).build(),
                        SystemClock.uptimeMillis())
                } catch (error: Exception) {
                    AppLog.w("Couldn't read a camera frame", error)
                } finally { image.close() }
            }
            val useCases = buildList {
                add(analysis)
                surface?.let { add(Preview.Builder().build().also { p -> p.surfaceProvider = it }) }
            }
            val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val ok = runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(owner, selector, *useCases.toTypedArray())
            }.onFailure { AppLog.w("Camera couldn't start", it) }.isSuccess
            onReady(ok)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun report(result: HandLandmarkerResult) {
        val time = SystemClock.uptimeMillis()
        val hand = result.landmarks().firstOrNull()
        if (hand == null || hand.size < 21) { onFrame(HandFrame(time, false, null, lastBrightness)); return }
        // Landmarks: 0 wrist, 4 thumb tip, 9 middle-finger knuckle, 12 middle-finger tip.
        val size = hypot(hand[0].x() - hand[9].x(), hand[0].y() - hand[9].y()).coerceAtLeast(1e-3f)
        val pinch = hypot(hand[4].x() - hand[12].x(), hand[4].y() - hand[12].y()) / size
        onFrame(HandFrame(time, true, pinch, lastBrightness))
    }

    /** Average brightness from a sparse sample of pixels, 0..1, to tell the user when the light is too low. */
    private fun brightness(bitmap: Bitmap): Float {
        var sum = 0f
        var n = 0
        val stepX = (bitmap.width / 16).coerceAtLeast(1)
        val stepY = (bitmap.height / 16).coerceAtLeast(1)
        for (y in 0 until bitmap.height step stepY) for (x in 0 until bitmap.width step stepX) {
            val c = bitmap.getPixel(x, y)
            sum += (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
            n++
        }
        return if (n == 0) 0.5f else sum / n
    }

    /** Turns the camera off and frees the model. Safe to call more than once. */
    fun stop() {
        closed = true
        runCatching { provider?.unbindAll() }
        provider = null
        val executor = analysisExecutor
        analysisExecutor = null
        executor?.execute { runCatching { landmarker?.close() }; landmarker = null }
        executor?.shutdown()
    }
}
