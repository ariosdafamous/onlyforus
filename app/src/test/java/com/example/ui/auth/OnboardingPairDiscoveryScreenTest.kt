package com.example.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.data.DiscoveredCoupleSpace
import com.example.data.Partner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class OnboardingPairDiscoveryScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val levaPair = DiscoveredCoupleSpace(
        code = "LEVAPAIR",
        folderPath = "disk:/shared/leva",
        ownerUid = "leva-user",
    )
    private val otherPair = DiscoveredCoupleSpace(
        code = "OTHERPAIR",
        folderPath = "disk:/shared/other",
        ownerUid = "other-user",
    )

    @Test
    fun singlePairPromptShowsCodeAndJoinsExistingPair() {
        var joinedPair: DiscoveredCoupleSpace? = null
        var joinedRole: Partner? = null
        composeRule.setContent {
            MaterialTheme {
                OnboardingPairDiscoveryScreen(
                    pairs = listOf(levaPair),
                    isBusy = false,
                    errorMessage = null,
                    onJoin = { pair, role ->
                        joinedPair = pair
                        joinedRole = role
                    },
                    onNotNow = {},
                )
            }
        }

        composeRule.onNodeWithText("Найдена пара. Подключиться?").assertIsDisplayed()
        composeRule.onNodeWithText("Код приглашения").assertIsDisplayed()
        composeRule.onNodeWithTag("discovered_pair_code").assertIsDisplayed()
        composeRule.onNodeWithText("LEVAPAIR").assertIsDisplayed()
        composeRule.onNodeWithTag("discovery_role_ulyasha").performClick()
        composeRule.onNodeWithTag("onboarding_discovered_join_button").performClick()

        assertEquals(levaPair, joinedPair)
        assertEquals(Partner.ULYASHA, joinedRole)
    }

    @Test
    fun notNowLeavesPromptWithoutJoining() {
        var joined = false
        var declined = false
        composeRule.setContent {
            MaterialTheme {
                OnboardingPairDiscoveryScreen(
                    pairs = listOf(levaPair),
                    isBusy = false,
                    errorMessage = null,
                    onJoin = { _, _ -> joined = true },
                    onNotNow = { declined = true },
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_discovered_not_now_button").performClick()

        assertTrue(declined)
        assertFalse(joined)
    }

    @Test
    fun multiplePairsRequireExplicitSelection() {
        var joinedPair: DiscoveredCoupleSpace? = null
        composeRule.setContent {
            MaterialTheme {
                OnboardingPairDiscoveryScreen(
                    pairs = listOf(levaPair, otherPair),
                    isBusy = false,
                    errorMessage = null,
                    onJoin = { pair, _ -> joinedPair = pair },
                    onNotNow = {},
                )
            }
        }

        composeRule.onNodeWithText("Найдены пары. Выберите, к какой подключиться").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_discovered_join_button").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("discovered_pair_option_OTHERPAIR").performScrollTo().performClick()
        composeRule.onNodeWithTag("onboarding_discovered_join_button").performScrollTo().performClick()

        assertEquals(otherPair, joinedPair)
    }

    @Test
    fun onboardingFirstScreenShowsTwoMainActionsAndFormsOpenTheirFields() {
        var signedOut = false
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { _, _ -> },
                    onJoinCouple = { _, _, _ -> },
                    onSignOut = { signedOut = true },
                )
            }
        }

        composeRule.onNodeWithText("Создать пару").assertIsDisplayed()
        composeRule.onNodeWithText("Начните пользоваться приложением вместе и пригласите партнёра")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Присоединиться к паре").assertIsDisplayed()
        composeRule.onNodeWithText("Введите код приглашения от партнёра").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_create_pair_card").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_join_pair_card").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_folder_path_input").assertDoesNotExist()

        composeRule.onNodeWithTag("onboarding_create_pair_card").performClick()
        composeRule.onNodeWithTag("create_couple_button").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_folder_path_input").assertDoesNotExist()
        composeRule.onNodeWithTag("onboarding_details_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("setup_folder_path_input").assertExists()

        composeRule.onNodeWithTag("onboarding_setup_back_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("onboarding_join_pair_card").performClick()
        composeRule.onNodeWithTag("invite_code_input").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_folder_path_input").assertDoesNotExist()
        composeRule.onNodeWithTag("onboarding_details_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("setup_folder_path_input").assertExists()

        composeRule.onNodeWithTag("onboarding_setup_back_button").performScrollTo().performClick()
        composeRule.onNodeWithText("Выйти из аккаунта").performScrollTo().performClick()
        assertTrue(signedOut)
    }

    @Test
    fun joinFormInvokesJoinCallbackWithEnteredCodeRoleAndDefaultFolder() {
        var joined: Triple<String, Partner, String>? = null
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { _, _ -> },
                    onJoinCouple = { code, role, path -> joined = Triple(code, role, path) },
                    onSignOut = {},
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_join_pair_card").performClick()
        composeRule.onNodeWithTag("setup_role_ulyasha").performClick()
        composeRule.onNodeWithTag("invite_code_input").performTextInput("abc123")
        composeRule.onNodeWithTag("join_couple_button").performScrollTo().performClick()

        assertEquals(
            Triple("ABC123", Partner.ULYASHA, "disk:/onlyforus/onlyforuscloud"),
            joined,
        )
    }

    @Test
    fun setupScreenWithoutDiscoveredPairsKeepsExistingCreateFlow() {
        var createdPair: Pair<Partner, String>? = null
        var confirmedPair: Pair<Partner, String>? = null
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { role, path -> createdPair = role to path },
                    onJoinCouple = { _, _, _ -> },
                    onSignOut = {},
                    onConfirmCreateCouple = { role, path -> confirmedPair = role to path },
                    hasDiscoveredPairs = false,
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_create_pair_card").performClick()
        composeRule.onNodeWithText("Кто вы в паре?").assertIsDisplayed()
        composeRule.onNodeWithTag("create_couple_button").performScrollTo().performClick()

        assertEquals(Partner.LYOVA to "disk:/onlyforus/onlyforuscloud", createdPair)
        assertNull(confirmedPair)
    }

    @Test
    fun setupScreenRequiresConfirmationBeforeCreatingNewPairWhenPairExists() {
        var createdPair: Pair<Partner, String>? = null
        var confirmedPair: Pair<Partner, String>? = null
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { role, path -> createdPair = role to path },
                    onJoinCouple = { _, _, _ -> },
                    onSignOut = {},
                    onConfirmCreateCouple = { role, path -> confirmedPair = role to path },
                    hasDiscoveredPairs = true,
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_create_pair_card").performClick()
        composeRule.onNodeWithTag("create_couple_button").performScrollTo().performClick()
        composeRule.onNodeWithText("Создать новую пару?").assertIsDisplayed()
        assertNull(createdPair)
        assertNull(confirmedPair)
        composeRule.onNodeWithTag("cancel_create_pair_with_existing_button").performClick()
        assertNull(createdPair)
        assertNull(confirmedPair)

        composeRule.onNodeWithTag("create_couple_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_create_pair_with_existing_button").performClick()

        assertNull(createdPair)
        assertEquals(Partner.LYOVA to "disk:/onlyforus/onlyforuscloud", confirmedPair)
    }

    @Test
    fun discoveryErrorShowsRetryAndKeepsOnboardingAvailable() {
        var retried = false
        val errorText = "Яндекс временно ограничил количество запросов. Повторите поиск через несколько секунд."
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { _, _ -> },
                    onJoinCouple = { _, _, _ -> },
                    onSignOut = {},
                    discoveryErrorMessage = errorText,
                    onRetryDiscovery = { retried = true },
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_discovery_error").assertIsDisplayed()
        composeRule.onNodeWithText(errorText).assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_create_pair_card").assertExists()
        composeRule.onNodeWithTag("onboarding_join_pair_card").assertExists()
        composeRule.onNodeWithTag("onboarding_discovery_retry_button").performScrollTo().performClick()

        assertTrue(retried)
    }

    @Test
    fun partialDiscoveryPromptShowsWarningAndExplicitRetry() {
        var retried = false
        val warning = "Поиск выполнен не полностью: часть папок не удалось проверить. " +
            "Найденные пары показаны ниже — подключайтесь только к своей."
        composeRule.setContent {
            MaterialTheme {
                OnboardingPairDiscoveryScreen(
                    pairs = listOf(levaPair),
                    isBusy = false,
                    errorMessage = null,
                    onJoin = { _, _ -> },
                    onNotNow = {},
                    warningMessage = warning,
                    onRetry = { retried = true },
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_discovery_warning").assertIsDisplayed()
        composeRule.onNodeWithText(warning).assertIsDisplayed()
        composeRule.onNodeWithText("LEVAPAIR").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_discovery_retry_button").performScrollTo().performClick()

        assertTrue(retried)
    }

    @Test
    fun setupScreenShowsPartialDiscoveryWarningAndRetry() {
        var retried = false
        val warning = "Поиск выполнен не полностью: часть папок не удалось проверить."
        composeRule.setContent {
            MaterialTheme {
                CoupleSetupScreen(
                    isBusy = false,
                    defaultFolderPath = "disk:/onlyforus/onlyforuscloud",
                    errorMessage = null,
                    onCreateCouple = { _, _ -> },
                    onJoinCouple = { _, _, _ -> },
                    onSignOut = {},
                    discoveryWarningMessage = warning,
                    onRetryDiscovery = { retried = true },
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_discovery_warning").assertIsDisplayed()
        composeRule.onNodeWithText(warning).assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_discovery_retry_button").performScrollTo().performClick()

        assertTrue(retried)
    }
}
