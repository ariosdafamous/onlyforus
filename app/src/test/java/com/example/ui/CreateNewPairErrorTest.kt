package com.example.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CoupleRepository
import com.example.data.Partner
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.UserProfileEntity
import com.example.data.yandex.YandexSessionStore
import com.example.ui.theme.ThemeStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class CreateNewPairErrorTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `create new pair shows error snackbar and keeps current couple profile`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = database.dao()
        val sessionStore = YandexSessionStore(context).apply {
            setSharedFolderPath("disk:/source-folder")
        }
        runBlocking {
            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = USER_ID,
                    role = Partner.ULYASHA.name,
                    coupleId = OLD_COUPLE_ID,
                    displayName = Partner.ULYASHA.displayName,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = OLD_COUPLE_ID,
                    ownerUid = "owner-old",
                    memberUidsCsv = "u1,u2",
                    startDateEpochDay = null,
                    startDateUpdatedAt = 0L,
                    lyovaMood = null,
                    lyovaStatus = "",
                    lyovaMoodUpdatedAt = 0L,
                    ulyashaMood = null,
                    ulyashaStatus = "",
                    ulyashaMoodUpdatedAt = 0L,
                    hugCount = 0L,
                    lastHugBy = null,
                    lastHugAt = 0L,
                    revision = 1L,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
        }
        val repository = CoupleRepository(
            appContext = context,
            dao = dao,
            sessionStore = sessionStore,
            currentUserId = USER_ID,
            database = database,
            backgroundSyncEnqueuer = {},
        )
        val viewModel = CoupleViewModel(repository, USER_ID, context)

        composeRule.setContent {
            MaterialTheme {
                CoupleApp(
                    viewModel = viewModel,
                    sessionStore = sessionStore,
                    themeStyle = ThemeStyle.MONET,
                    onThemeStyleChange = {},
                    onSignOut = {},
                    onCheckUpdates = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("author_switch_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("author_switch_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("open_pair_settings_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("open_pair_settings_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("pair_create_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pair_create_card").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("create_pair_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("create_pair_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("уже есть пара", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("уже есть пара", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("pair_create_card").assertDoesNotExist()
        runBlocking {
            assertEquals(OLD_COUPLE_ID, dao.getUserProfile(USER_ID)?.coupleId)
            assertTrue(dao.getCoupleSpace(OLD_COUPLE_ID) != null)
        }
    }

    private companion object {
        const val USER_ID = "ulyasha-user"
        const val OLD_COUPLE_ID = "OLDSPACE"
    }
}
