package com.example.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.ui.TransferOldDataStatus
import com.example.ui.TransferOldDataUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferOldDataSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `transfer requires explicit confirmation and shows summary and source warning`() {
        var confirmedCode: String? = null

        composeRule.setContent {
            MaterialTheme {
                TransferOldDataSheet(
                    sourceCoupleId = "OLD123",
                    state = TransferOldDataUiState(),
                    onConfirmTransfer = { confirmedCode = it },
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Перенести данные").assertIsDisplayed()
        composeRule.onNodeWithTag("transfer_old_data_summary")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Заметки, идеи, важные даты, воспоминания, желания, игры и объятия.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("transfer_old_data_warning")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Исходные данные сохраняются")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("confirm_transfer_old_data_button")
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.onNodeWithTag("transfer_target_code_input")
            .performScrollTo()
            .performTextInput("newpair1")
        assertNull(confirmedCode)

        composeRule.onNodeWithTag("confirm_transfer_old_data_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals("NEWPAIR1", confirmedCode)
    }

    @Test
    fun `running transfer disables navigation and confirmation`() {
        composeRule.setContent {
            MaterialTheme {
                TransferOldDataSheet(
                    sourceCoupleId = "OLD123",
                    state = TransferOldDataUiState(
                        status = TransferOldDataStatus.MIGRATING,
                        message = "Переносим данные…",
                    ),
                    onConfirmTransfer = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("transfer_progress")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onAllNodesWithText("Переносим данные…")[0]
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("transfer_old_data_back_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("confirm_transfer_old_data_button")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun `failed transfer shows friendly message and allows retry by explicit button`() {
        var retriedCode: String? = null

        composeRule.setContent {
            MaterialTheme {
                TransferOldDataSheet(
                    sourceCoupleId = "OLD123",
                    state = TransferOldDataUiState(
                        status = TransferOldDataStatus.ERROR,
                        message = "Не удалось подключиться к новой паре. Исходная пара сохранена.",
                    ),
                    onConfirmTransfer = { retriedCode = it },
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("transfer_error")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Не удалось подключиться к новой паре. Исходная пара сохранена.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("transfer_target_code_input")
            .performScrollTo()
            .performTextInput("NEWPAIR1")
        composeRule.onNodeWithText("Повторить перенос")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals("NEWPAIR1", retriedCode)
    }

    @Test
    fun `completed transfer shows result and done closes sheet`() {
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                TransferOldDataSheet(
                    sourceCoupleId = "OLD123",
                    state = TransferOldDataUiState(
                        status = TransferOldDataStatus.COMPLETED,
                        message = "Данные перенесены. Вы подключились к новой паре. Исходная пара сохранена.",
                    ),
                    onConfirmTransfer = {},
                    onBack = {},
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithTag("transfer_success")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Данные перенесены. Вы подключились к новой паре. Исходная пара сохранена.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_transfer_old_data_button").assertDoesNotExist()
        composeRule.onNodeWithTag("transfer_done_button")
            .performScrollTo()
            .performClick()
        assertTrue(dismissed)
    }
}
