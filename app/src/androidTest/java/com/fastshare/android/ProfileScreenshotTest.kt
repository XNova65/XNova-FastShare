package com.fastshare.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.UiState
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Draws the "This phone" settings and the device circles with and without a photo, to look at them. */
@RunWith(AndroidJUnit4::class)
class ProfileScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val fingerprint = "ab".repeat(32)

    /** A stand-in photo: a warm gradient with a simple face, so a round crop is easy to judge. */
    private fun samplePhoto(): ByteArray {
        val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(240, 150, 90))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(255, 225, 190); canvas.drawCircle(80f, 60f, 38f, paint)
        paint.color = Color.rgb(60, 40, 40); canvas.drawCircle(66f, 54f, 5f, paint); canvas.drawCircle(94f, 54f, 5f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f; canvas.drawArc(62f, 56f, 98f, 88f, 20f, 140f, false, paint)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun save(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = File(context.cacheDir, "shots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun thisPhoneWithAPhoto() {
        val file = File(context.cacheDir, "sample-photo.jpg").apply { writeBytes(samplePhoto()) }
        check(DeviceProfile.setOwn(context, Uri.fromFile(file)))
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides GlassColors.onSurface) {
                        Column(Modifier.fillMaxSize().padding(16.dp)) {
                            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 48.dp))
                            ThisPhoneSection(UiState(deviceName = "Alex's Phone"), TransferController.shared)
                        }
                    }
                }
            }
        }
        compose.waitForIdle(); save("profile_settings")
        DeviceProfile.clearOwn(context)
    }

    @Test fun thisPhoneWithoutAPhoto() {
        DeviceProfile.clearOwn(context)
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides GlassColors.onSurface) {
                        Column(Modifier.fillMaxSize().padding(16.dp)) {
                            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 48.dp))
                            ThisPhoneSection(UiState(deviceName = "Galaxy M35 5G"), TransferController.shared)
                        }
                    }
                }
            }
        }
        compose.waitForIdle(); save("profile_settings_empty")
    }

    @Test fun deviceCirclesWithAndWithoutAPhoto() {
        val bytes = samplePhoto()
        DeviceProfile.savePeer(context, fingerprint, "abcdefabcdef", bytes)
        val withPhoto = NearbyReceiver("1".repeat(32), "Priya's Pixel", "10.0.0.2", 39771, "1".repeat(32), fingerprint, "android", "abcdefabcdef")
        val plainPhone = NearbyReceiver("2".repeat(32), "Aarav", "10.0.0.3", 39771, "2".repeat(32), "cd".repeat(32), "android")
        val plainPc = NearbyReceiver("3".repeat(32), "Office PC", "10.0.0.4", 39771, "3".repeat(32), "ef".repeat(32), "windows")
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides GlassColors.onSurface) {
                        Row(Modifier.fillMaxSize().padding(top = 120.dp, start = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(withPhoto, plainPhone, plainPc).forEach { DeviceTile(it, UiState(), TransferController.shared) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle(); save("profile_circles")
        DeviceProfile.forgetPeer(context, fingerprint)
    }
    @Test fun circleCropEditor() {
        val picture = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.rgb(70, 120, 200))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(250, 215, 175); canvas.drawCircle(470f, 250f, 150f, paint)
        paint.color = Color.rgb(50, 35, 35); canvas.drawCircle(420f, 220f, 18f, paint); canvas.drawCircle(520f, 220f, 18f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 12f; canvas.drawArc(410f, 230f, 530f, 340f, 15f, 150f, false, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.rgb(230, 120, 60); canvas.drawRect(0f, 480f, 800f, 600f, paint)
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(0.dp)) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().then(Modifier)) {}
                    Cropper(picture, onUse = {}, onCancel = {})
                }
            }
        }
        compose.waitForIdle(); save("profile_crop")
    }
}
