package com.fastshare.android

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.model.UiState
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pictures of the Accept sheet and the transfer and done views at whatever window size and text size the device has
 * (set with `wm size`, `wm density` and the font scale), so each size can be checked by eye. Pass `-e tag <name>` to
 * name the pictures; they are saved in the app's cache, under shots.
 */
@RunWith(AndroidJUnit4::class)
class SizesScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val photos = listOf("IMG_2041.jpg", "IMG_2042.jpg", "Beach-sunset.jpg").mapIndexed { i, name ->
        OfferedFile("$i".repeat(32), name, 3_400_000L + i * 250_000, "image/jpeg")
    }

    private fun shoot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(2_500)
        Thread.sleep(400)
        compose.mainClock.advanceTimeBy(500)
        Thread.sleep(300)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val tag = InstrumentationRegistry.getArguments().getString("tag") ?: "size"
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val directory = File(instrumentation.targetContext.cacheDir, "shots").apply { mkdirs() }
        File(directory, "${tag}_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun acceptSheet() = shoot("accept") {
        IncomingSheet(IncomingOffer("Office PC with a long name", photos + OfferedFile("9".repeat(32), "Setup.exe", 80_000_000)),
            canTrust = true, onAccept = {}, onReject = {}, onAlways = {}, onBlock = {})
    }

    @Test fun doneView() = shoot("done") {
        DevelopScreen(UiState(doneTitle = "Received 3 files", incomingFiles = photos, turboSummary = "Under 1 s", lastSender = "Office PC"),
            onStop = {}, onDone = {}, onAdd = {}, onOpenDownloads = {})
    }

    @Test fun transferView() = shoot("transfer") {
        DevelopScreen(UiState(transfer = TransferProgress(4_200_000, 10_650_000, 42_000_000, "IMG_2042.jpg", receiving = true),
            incomingFiles = photos, lastSender = "Office PC"), onStop = {}, onDone = {}, onAdd = {}, onOpenDownloads = {})
    }

    @Test fun tapConfirm() = shoot("tapconfirm") {
        com.fastshare.android.tap.TapConfirmSheet(UiState(
            selectedFiles = photos.map { com.fastshare.android.model.SelectedFile(android.net.Uri.parse("content://shots/${it.name}"), it.name, it.size, it.mimeType) },
            tapConfirm = com.fastshare.android.model.NearbyReceiver("id", "Galaxy A35 of someone with a long name", "10.0.0.2", 1, "s", "f", "android"),
        )) {}
    }

    @Test fun tapHold() = shoot("taphold") {
        Column(Modifier.fillMaxSize().padding(16.dp).contentColumn()) {
            com.fastshare.android.tap.HoldSteady()
        }
    }

    /** Design 27: the hold panel names the touched phone while "Send to <name>?" asks. */
    @Test fun tapSendTo() = shoot("tapsendto") {
        val name = "Pixel 8"
        Column(Modifier.fillMaxSize().padding(16.dp).contentColumn()) {
            com.fastshare.android.tap.HoldSteady(name, com.fastshare.android.tap.TapConfirmText.PHONES_TOUCHED)
        }
        com.fastshare.android.tap.TapConfirmSheet(UiState(
            selectedFiles = listOf(3_000_000L, 3_100_000L).mapIndexed { i, size ->
                com.fastshare.android.model.SelectedFile(android.net.Uri.parse("content://shots/IMG_$i.jpg"), "IMG_$i.jpg", size, "image/jpeg")
            },
            tapConfirm = com.fastshare.android.model.NearbyReceiver("id", name, "10.0.0.2", 1, "s", "f", "android"),
        )) {}
    }
}
