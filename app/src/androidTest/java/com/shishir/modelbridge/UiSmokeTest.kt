package com.shishir.modelbridge

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** On-device UI smoke tests: navigation, composer, settings sections, no clipped actions. */
class UiSmokeTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun navigationTabsWork() {
        rule.onNodeWithContentDescription("Home").assertIsDisplayed()
        rule.onNodeWithContentDescription("Keys").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Add key").assertIsDisplayed()
        rule.onNodeWithContentDescription("Activity").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Activity").assertIsDisplayed()
    }

    @Test
    fun chatComposerVisibleWithPlaceholder() {
        rule.onNodeWithContentDescription("Chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("New chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Ask anything").assertIsDisplayed()
        rule.onNodeWithContentDescription("Attach").assertIsDisplayed()
        rule.onNodeWithContentDescription("Voice typing").assertIsDisplayed()
    }

    @Test
    fun settingsShowsBackupAndServerSections() {
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Security & backup").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Export backup").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Client allowlist (IPs / CIDRs, empty = any)").performScrollTo().assertIsDisplayed()
    }
}