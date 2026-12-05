package com.fastshare.android.turbo

import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fastshare.android.qr.QrDecoder
import com.fastshare.android.qr.QrScratch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Camera preview that reports the first valid FastShare Turbo code it sees. */
@Composable
fun TurboScanner(modifier: Modifier = Modifier, onOffer: (TurboOffer) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val delivered = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner) {
        // A fresh analysis thread and buffers for each setup, so a new lifecycle owner gets a live executor.
        val analyzerExecutor = Executors.newSingleThreadExecutor()
        val frame = FrameBuffer()
        // Set when the scanner closes; a camera that becomes ready after that is never bound.
        val disposed = AtomicBoolean(false)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (disposed.get()) return@addListener
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            // FastShare's own QR reader works on the luminance plane. 16:9 at 1280x720 gives the PC's code about
            // twice the pixels per module of the 640x480 default; a camera without it gives the closest size it has.
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val mainExecutor = ContextCompat.getMainExecutor(context)
            analysis.setAnalyzer(analyzerExecutor) { image ->
                // Found on the camera thread; the app hears about it on the main thread, as before.
                analyze(image, frame, delivered) { offer -> mainExecutor.execute { onOffer(offer) } }
            }
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed.set(true)
            if (providerFuture.isDone) runCatching { providerFuture.get().unbindAll() }
            analyzerExecutor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

private const val QR_LOG_TAG = "FastShareQr"

/** Reused copy of a frame's luminance plane and the reader's working memory, so frames do not allocate. */
private class FrameBuffer {
    var bytes = ByteArray(0)
    val scratch = QrScratch()
    /** Whether a code that isn't FastShare's was already logged for this scanner, so it is logged once. */
    var warned = false
}

private fun analyze(
    image: ImageProxy,
    frame: FrameBuffer,
    delivered: AtomicBoolean,
    onOffer: (TurboOffer) -> Unit,
) {
    try {
        if (delivered.get()) return
        // Plane 0 of YUV_420_888 is luminance, one byte per pixel; rows may be padded to rowStride.
        val plane = image.planes[0]
        if (plane.pixelStride != 1) return
        val buffer = plane.buffer
        val size = buffer.remaining()
        if (frame.bytes.size < size) frame.bytes = ByteArray(size)
        buffer.get(frame.bytes, 0, size)
        val start = System.nanoTime()
        val text = QrDecoder.decode(frame.bytes, image.width, image.height, plane.rowStride, frame.scratch)
        // Per-frame time, for checking the budget on a phone. Off by default; turn on with
        // `adb shell setprop log.tag.FastShareQr DEBUG`, then read with `adb logcat -s FastShareQr`.
        if (Log.isLoggable(QR_LOG_TAG, Log.DEBUG)) {
            Log.d(QR_LOG_TAG, "QR frame ${image.width}x${image.height}: ${(System.nanoTime() - start) / 1_000_000} ms, ${if (text != null) "read" else "none"}")
        }
        if (text == null) return
        val offer = TurboOffer.parse(text)
        if (offer == null) {
            // Read, but not a FastShare code (or one this version can't use). Only its length is logged, never its text.
            if (!frame.warned) { frame.warned = true; com.fastshare.android.AppLog.w("Scanner: read a code that isn't a FastShare code (${text.length} chars)") }
            return
        }
        if (delivered.compareAndSet(false, true)) onOffer(offer)
    } catch (_: RuntimeException) {
        // A bad frame is skipped; the next one comes a moment later.
    } finally {
        image.close()
    }
}
