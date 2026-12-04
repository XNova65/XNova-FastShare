package com.fastshare.android

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.LeftOutNote
import com.fastshare.android.model.SelectedFile
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Penpot 27 · 3: the "left out" note inside the Send screen's files card, at whatever window and text size the device
 * has (set with `wm size`, `wm density` and the font scale). Pass `-e tag <name>` to name the pictures; they are saved in
 * the app's cache, under shots.
 */
@RunWith(AndroidJUnit4::class)
class LeftOutNoteScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                GlassBackdrop(emptyList()) {
                    Column(
                        Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 72.dp).contentColumn(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { content() }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_500)
        Thread.sleep(400)
        compose.mainClock.advanceTimeBy(500)
        Thread.sleep(300)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val tag = InstrumentationRegistry.getArguments().getString("tag") ?: "leftout"
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val directory = File(instrumentation.targetContext.cacheDir, "shots").apply { mkdirs() }
        File(directory, "${tag}_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val photo = SelectedFile(android.net.Uri.parse("content://shots/IMG_2041.jpg"), "IMG_2041.jpg", 2_400_000L, "image/jpeg")

    /** The board as drawn: one photo chosen, one video left out. */
    @Test fun oneVideoLeftOut() = shoot("video") {
        FilesCard(listOf(photo), enabled = true, onPick = {}, onClear = {}, note = LeftOutNote(photos = 0, videos = 1))
    }

    /** Several of both, for lack of space: the longest wording. */
    @Test fun manyLeftOutNoSpace() = shoot("nospace") {
        FilesCard(listOf(photo), enabled = true, onPick = {}, onClear = {}, note = LeftOutNote(photos = 2, videos = 1, noSpace = true))
    }

    /** A tap on the note never opens the file picker; its × and link do their own thing. */
    @Test fun noteTapsStayInTheNote() {
        var picks = 0
        var closes = 0
        var settings = 0
        compose.setContent {
            MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                FilesCard(listOf(photo), enabled = true, onPick = { picks++ }, onClear = {}, note = LeftOutNote(0, 1),
                    onCloseNote = { closes++ }, onLocationSettings = { settings++ })
            }
        }
        compose.onNodeWithText("1 video left out").performClick()
        compose.onNodeWithText("Couldn't remove its location", substring = true).performClick()
        compose.onNodeWithText("Location settings").performClick()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(0, picks)
            org.junit.Assert.assertEquals(1, settings)
            org.junit.Assert.assertEquals(1, closes)
        }
        compose.onNodeWithText("1 item", substring = true).performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(1, picks) }
    }

    /** Everything chosen was left out: the card has no files, only the note under "Choose files". */
    @Test fun allLeftOut() = shoot("empty") {
        FilesCard(emptyList(), enabled = true, onPick = {}, onClear = {}, note = LeftOutNote(photos = 0, videos = 2))
    }
}
