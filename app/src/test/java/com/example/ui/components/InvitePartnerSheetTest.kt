package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InvitePartnerSheetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `invite sheet shows code copy and folder editing instruction without migration details`() {
        var copied = false
        var backRequested = false
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(ClipboardManager::class.java)

        composeRule.setContent {
            MaterialTheme {
                InvitePartnerSheet(
                    coupleId = "COUPLE123",
                    sharedFolderPath = "disk:/OnlyForUs",
                    onCodeCopied = { copied = true },
                    onBack = { backRequested = true },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Пригласить партнёра").assertIsDisplayed()
        composeRule.onNodeWithTag("invite_partner_code").assertIsDisplayed()
        composeRule.onNodeWithText("COUPLE123").assertIsDisplayed()
        composeRule.onNodeWithText("Путь к папке: disk:/OnlyForUs").assertDoesNotExist()
        composeRule.onNodeWithTag("invite_folder_details_toggle").performScrollTo().performClick()
        composeRule.onNodeWithText("Путь к папке: disk:/OnlyForUs").assertExists()

        composeRule.onNodeWithTag("copy_invite_code_button").performClick()
        assertTrue(copied)
        assertEquals(
            "COUPLE123",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )

        composeRule.onNodeWithTag("share_invite_code_button").performClick()
        val chooserIntent = shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull(chooserIntent)
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        @Suppress("DEPRECATION")
        val shareIntent = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(shareIntent)
        assertEquals(Intent.ACTION_SEND, shareIntent?.action)
        assertEquals("text/plain", shareIntent?.type)
        val shareText = shareIntent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(shareText.contains("COUPLE123"))
        assertTrue(shareText.contains("Прими приглашение на общую папку"))
        assertTrue(shareText.contains("коду приглашения"))
        assertFalse(shareText.contains("disk:/OnlyForUs"))

        composeRule.onNodeWithText("Как открыть доступ партнёру")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("правом редактирования", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("второму аккаунту", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Перенос", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Локальные данные", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Управление парой", substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag("invite_settings_back_button")
            .performScrollTo()
            .performClick()
        assertTrue(backRequested)
    }
}
