package com.fastshare.android

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.network.PcEntry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Draws the PC folders screen with the design's sample data and saves pictures of it, so it can be compared with the design. */
@RunWith(AndroidJUnit4::class)
class PcFoldersScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val sample = listOf(
        PcEntry("Invoices 2026", true, 0, 1_731_000_000),
        PcEntry("Scans", true, 0, 1_730_000_000),
        PcEntry("Contract-final.pdf", false, 2_400_000, 1_731_370_000),
        PcEntry("Budget-Q4.xlsx", false, 380_000, 1_731_100_000),
        PcEntry("Site-walkthrough.mp4", false, 1_200_000_000, 1_730_600_000),
        PcEntry("Floor-plan.heic", false, 4_200_000, 1_730_400_000),
        PcEntry("Archive-2025.zip", false, 860_000_000, 1_730_100_000),
    )

    private fun show(name: String, trail: List<String>, entries: List<PcEntry>?, error: String? = null,
                     selected: Set<String> = emptySet(), notice: String? = null) {
        compose.setContent {
            // The same wrapper the app puts around every screen: the dusk backdrop and light text on it.
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalContentColor provides GlassColors.onSurface,
                    ) {
                        PcFoldersContent("Office PC", trail, entries, false, error, notice, selected,
                            onBack = {}, onCrumb = {}, onOpen = {}, onToggle = {}, onRetry = {}, onPull = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "shots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun browsing() = show("pc_folders_browse", listOf("Documents", "Reports"), sample,
        selected = setOf("Documents/Reports/Contract-final.pdf", "Documents/Reports/Budget-Q4.xlsx"))

    @Test fun topLevelNothingShared() = show("pc_folders_empty", emptyList(), emptyList())

    @Test fun cannotReachThePc() = show("pc_folders_error", emptyList(), null,
        error = "Office PC isn't on the network right now. Open FastShare on it and try again.")

    @Test fun afterPulling() = show("pc_folders_pulled", listOf("Documents"), sample,
        notice = "Office PC is sending 2 file(s) (2.8 MB). They arrive in Downloads/FastShare.")
}
