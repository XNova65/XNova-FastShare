package com.fastshare.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransferModeUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun phoneOpensOnNearbyDevicesScreen() {
        composeRule.onNodeWithText("Nearby devices").assertIsDisplayed()
        composeRule.onNodeWithText("Choose files").assertIsDisplayed()
        composeRule.onNodeWithText("Receive").assertIsDisplayed()
        composeRule.onAllNodesWithText("Make phone visible").assertCountEquals(0)
    }
}
