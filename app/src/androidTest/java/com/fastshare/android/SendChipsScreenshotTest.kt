package com.fastshare.android

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Send tab pills (29 · A) on a 360 dp wide phone, at normal and large text; pictures go to the cache, under shots. */
@RunWith(AndroidJUnit4::class)
class SendChipsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(chips: List<SendChip>, fontScale: Float) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MaterialTheme(colorScheme = GlassColors, typography = Typography()) {
                    GlassBackdrop(emptyList()) {
                        Box(Modifier.width(360.dp).testTag("row").padding(16.dp)) { SendChipsRow(chips, onTap = {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun save(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "shots").apply { mkdirs() }
        val bitmap = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
        File(directory, "chips_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun checkEach(chips: List<SendChip>) {
        val widths = chips.map { chip ->
            val node = compose.onNodeWithContentDescription(chip.spoken).fetchSemanticsNode()
            assertTrue(hasClickAction().matches(node))
            assertTrue(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button).matches(node))
            with(compose.density) {
                assertTrue("${chip.label} is under 48 dp tall", node.size.height.toDp() >= 48.dp)
            }
            node.size.width
        }
        assertTrue("the pills share the width equally: $widths", widths.max() - widths.min() <= 1)
    }

    @Test
    fun threePillsAtLargeText() {
        val all = SendChip.entries
        show(all, 1.3f)
        checkEach(all)
        compose.onAllNodesWithContentDescription("Send", substring = true).assertCountEquals(3)
        save("three_1.3")
    }

    @Test
    fun threePillsAtNormalText() {
        show(SendChip.entries, 1f)
        checkEach(SendChip.entries)
        save("three_1.0")
    }

    @Test
    fun twoPillsShareTheWholeRow() {
        val two = listOf(SendChip.Folder, SendChip.Contact)
        show(two, 1.3f)
        checkEach(two)
        val row = compose.onNodeWithTag("row").fetchSemanticsNode().size.width
        val pill = compose.onNodeWithContentDescription("Send a contact").fetchSemanticsNode().size.width
        with(compose.density) { assertEquals((row.toDp() - 32.dp - 8.dp).value / 2, pill.toDp().value, 1f) }
        save("two_1.3")
    }
}
