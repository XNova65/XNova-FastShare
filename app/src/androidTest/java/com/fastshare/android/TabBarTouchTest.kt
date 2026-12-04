package com.fastshare.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.fastshare.android.model.ScreenLayout
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The floating tab bar over a tappable card: a tap on the capsule's glass (its rim, or between two tabs) belongs to the
 * bar and never reaches the card behind it, while a tap in the margin beside the capsule still does.
 */
class TabBarTouchTest {
    @get:Rule
    val rule = createComposeRule()

    private var cardTaps = 0
    private var tab = 0

    private fun show(layout: ScreenLayout) {
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalScreenLayout provides layout) {
                    var selected by remember { mutableIntStateOf(0) }
                    Box(Modifier.width(layout.widthDp.dp).fillMaxSize()) {
                        Box(Modifier.fillMaxSize().testTag("card").clickable { cardTaps++ })
                        TabBar(selected, { selected = it; tab = it }, layout, Modifier.align(Alignment.BottomCenter).testTag("bar"))
                    }
                }
            }
        }
    }

    private fun tapBar(at: androidx.compose.ui.test.TouchInjectionScope.() -> Offset) {
        rule.onNodeWithTag("bar").performTouchInput { click(at()) }
        rule.waitForIdle()
    }

    @Test
    fun tapsOnTheCapsuleRimStayWithTheBar() {
        show(ScreenLayout(360, 780))
        // The outer box holds the 16 dp side margins; the capsule starts 16 dp in. Its rim and padding sit 16-24 dp in.
        tapBar { Offset(20.dp.toPx(), centerY - 8.dp.toPx()) }
        tapBar { Offset(width - 20.dp.toPx(), centerY - 8.dp.toPx()) }
        // The capsule's top edge, inside its padding, in the middle of a tab cell.
        tapBar { Offset(centerX, 2.dp.toPx()) }
        assertEquals("taps on the capsule went through to the card", 0, cardTaps)
    }

    @Test
    fun tapsInTheMarginBesideTheCapsuleStillReachTheCard() {
        show(ScreenLayout(360, 780))
        tapBar { Offset(6.dp.toPx(), centerY) }
        assertEquals(1, cardTaps)
    }

    @Test
    fun tabsStillSwitch() {
        show(ScreenLayout(360, 780))
        tapBar { Offset(width - 80.dp.toPx(), centerY) }
        assertEquals(2, tab)
        // A tap whose finger shifts a little still switches the tab.
        rule.onNodeWithTag("bar").performTouchInput {
            val p = Offset(centerX, centerY - 8.dp.toPx())
            down(p); moveBy(Offset(3.dp.toPx(), 1.dp.toPx())); up()
        }
        rule.waitForIdle()
        assertEquals(1, tab)
        assertEquals(0, cardTaps)
    }

    @Test
    fun theThinBarKeepsTapsOnItsRimToo() {
        show(ScreenLayout(560, 400))
        tapBar { Offset(19.dp.toPx(), centerY) }
        assertEquals(0, cardTaps)
        tapBar { Offset(6.dp.toPx(), centerY) }
        assertEquals(1, cardTaps)
    }
}
