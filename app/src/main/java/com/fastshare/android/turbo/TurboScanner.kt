package com.fastshare.android.turbo

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Camera preview that reports the first valid FastShare Turbo code it sees. */
@Composable
fun TurboScanner(modifier: Modifier = Modifier, onOffer: (TurboOffer) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val frame = remember { FrameBuffer() }
    val delivered = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            // FastShare's own QR reader works on the luminance plane of CameraX's default 640x480 analysis frames.
            val analysis = ImageAnalysis.Builder()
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
            if (providerFuture.isDone) runCatching { providerFuture.get().unbindAll() }
            analyzerExecutor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

/** Reused copy of a frame's luminance plane, so each frame does not allocate. */
private class FrameBuffer {
    var bytes = ByteArray(0)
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
        val text = QrDecoder.decode(frame.bytes, image.width, image.height, plane.rowStride) ?: return
        val offer = TurboOffer.parse(text) ?: return
        if (delivered.compareAndSet(false, true)) onOffer(offer)
    } catch (_: RuntimeException) {
        // A bad frame is skipped; the next one comes a moment later.
    } finally {
        image.close()
    }
}
