package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.Partner
import com.example.data.SyncStatus
import com.example.ui.GigaChatConfigUiState
import com.example.ui.JoinPairUiState
import com.example.ui.PairConnectionStatus
import com.example.ui.PairConnectionUiState
import com.example.ui.theme.ThemeStyle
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
class ProfileSettingsSheetsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `author switch preserves partner selection and settings navigation`() {
        var selected: Partner? = null
        var pairSettingsOpened = false
        var appSettingsOpened = false

        composeRule.setContent {
            MaterialTheme {
                AuthorSwitchSheet(
                    activePartner = Partner.LYOVA,
                    onSelectPartner = { selected = it },
                    onOpenPairSettings = { pairSettingsOpened = true },
                    onOpenAppSettings = { appSettingsOpened = true },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("select_partner_ulyasha").performClick()
        assertEquals(Partner.ULYASHA, selected)

        composeRule.onNodeWithTag("open_pair_settings_button").performClick()
        assertTrue(pairSettingsOpened)

        composeRule.onNodeWithTag("open_app_settings_button").performClick()
        assertTrue(appSettingsOpened)
    }

    @Test
    fun `pair settings shows paired status and invitation code with copy confirmation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(ClipboardManager::class.java)

        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 2,
                    memberUids = listOf("u1", "u2"),
                    activePartner = Partner.LYOVA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/OnlyForUs"),
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("pair_status_value").assertIsDisplayed()
        composeRule.onNodeWithText("В паре").assertIsDisplayed()
        composeRule.onNodeWithText("Код приглашения").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pair_invite_code").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("COUPLE1").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("copy_pair_invite_code_button").performScrollTo().performClick()

        assertEquals("COUPLE1", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        composeRule.onNodeWithTag("pair_code_copied").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Код скопирован").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `pair settings status is without pair for one member and updates when partner joins`() {
        var members by mutableStateOf(listOf("u1"))

        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = members.size,
                    memberUids = members,
                    activePartner = Partner.LYOVA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/OnlyForUs"),
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Без пары").assertIsDisplayed()

        composeRule.runOnIdle { members = listOf("u1", "u2") }

        composeRule.onNodeWithText("В паре").assertIsDisplayed()
    }

    @Test
    fun `pair settings without invite code shows create and join cards instead of fake code`() {
        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "",
                    localDataInventory = null,
                    memberCount = 1,
                    memberUids = listOf("u1"),
                    activePartner = Partner.LYOVA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/OnlyForUs"),
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("pair_invite_code").assertDoesNotExist()
        composeRule.onNodeWithText("Без пары").assertIsDisplayed()
        composeRule.onNodeWithTag("pair_create_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pair_join_card").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `pair settings keeps avatar sync details invite transfer date and pair management callbacks`() {
        var synced = false
        var selectedAvatar: Pair<Partner, String>? = null
        var inspectedCoupleId: String? = null
        var joined: Triple<String, Partner, String>? = null
        var created: Pair<Partner, String>? = null
        val events = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 2,
                    memberUids = listOf("u1", "u2"),
                    activePartner = Partner.LYOVA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/OnlyForUs"),
                    onSyncNow = { synced = true },
                    onExportBackup = { events += "export" },
                    onImportBackup = { events += "import" },
                    onUpdateFolderPath = { events += "folder:$it" },
                    onAvatarChange = { partner, key -> selectedAvatar = partner to key },
                    onPickStartDate = { events += "pick_date" },
                    onOpenInvite = { events += "open_invite" },
                    onOpenTransfer = { events += "open_transfer" },
                    onCreatePair = { partner, path ->
                        created = partner to path
                        events += "create"
                    },
                    onJoinPair = { code, partner, path -> joined = Triple(code, partner, path) },
                    onInspectLocalData = { inspectedCoupleId = it },
                    onBack = { events += "back" },
                    onDismiss = { events += "dismiss" },
                )
            }
        }

        composeRule.onNodeWithText("Настройки пары").assertIsDisplayed()
        composeRule.onNodeWithTag("pair_settings_back_button").performClick()
        assertEquals("back", events.last())

        composeRule.onNodeWithTag("open_invite_partner_button").performScrollTo().performClick()
        assertEquals("open_invite", events.last())

        composeRule.onNodeWithTag("pair_details_toggle").performScrollTo().performClick()
        assertEquals("COUPLE1", inspectedCoupleId)

        composeRule.onNodeWithTag("open_transfer_old_data_button").performScrollTo().performClick()
        assertEquals("open_transfer", events.last())

        composeRule.onNodeWithTag("avatar_lyova_cat").performScrollTo().performClick()
        assertEquals(Partner.LYOVA to "cat", selectedAvatar)

        composeRule.onNodeWithTag("sync_now_button").performScrollTo().performClick()
        assertTrue(synced)

        composeRule.onNodeWithTag("profile_edit_start_date").performScrollTo().performClick()
        assertEquals(listOf("dismiss", "pick_date"), events.takeLast(2))

        composeRule.onNodeWithTag("pair_create_card").performScrollTo().performClick()
        composeRule.onNodeWithTag("pair_dialog_details_toggle").performClick()
        composeRule.onNodeWithTag("pair_folder_path_input").assertIsDisplayed()
        composeRule.onNodeWithTag("create_pair_button").assertIsEnabled().performClick()
        assertEquals(Partner.LYOVA to "disk:/OnlyForUs", created)
        assertEquals(listOf("dismiss", "create"), events.takeLast(2))

        composeRule.onNodeWithTag("pair_join_card").performScrollTo().performClick()
        composeRule.onNodeWithTag("pair_invite_code_input").performTextInput("abc123")
        composeRule.onNodeWithTag("join_pair_button")
            .assertIsEnabled()
            .performClick()
        assertEquals(Triple("ABC123", Partner.LYOVA, "disk:/OnlyForUs"), joined)
    }

    @Test
    fun `pair settings shows live cloud diagnostics and invokes connection check`() {
        var checks = 0
        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 2,
                    memberUids = listOf("u1", "u2"),
                    activePartner = Partner.ULYASHA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/shared"),
                    pairConnectionState = PairConnectionUiState(
                        status = PairConnectionStatus.CONNECTED,
                        folderPath = "disk:/shared",
                        folderAvailable = true,
                        coupleJsonReadable = true,
                        coupleJsonValid = true,
                        cloudMemberUids = listOf("u1", "u2"),
                        lyovaPresent = true,
                        ulyashaPresent = true,
                        lastSuccessfulCheckAt = 1_700_000_000_000L,
                        checkedAt = 1_700_000_000_000L,
                    ),
                    onCheckConnection = { checks += 1 },
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Пара подключена").assertIsDisplayed()
        composeRule.onNodeWithText("Общая папка: доступна").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Чтение couple.json: прочитан").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Проверка couple.json: данные пары подтверждены")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Участники в облаке: u1, u2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Лёва: есть").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ульяша: есть").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Последняя успешная проверка:", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("pair_connection_check_button").performScrollTo().performClick()
        assertEquals(1, checks)
    }

    @Test
    fun `pair settings shows missing partner and access error reason`() {
        var state by mutableStateOf(
            PairConnectionUiState(
                status = PairConnectionStatus.WAITING_FOR_PARTNER,
                folderPath = "disk:/shared",
                folderAvailable = true,
                coupleJsonReadable = true,
                coupleJsonValid = true,
                cloudMemberUids = listOf("u1"),
                lyovaPresent = false,
                ulyashaPresent = true,
                lastSuccessfulCheckAt = 1_700_000_000_000L,
                checkedAt = 1_700_000_000_000L,
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 1,
                    memberUids = listOf("u1"),
                    activePartner = Partner.ULYASHA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/shared"),
                    pairConnectionState = state,
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Ожидаем подключения партнёра").assertIsDisplayed()
        composeRule.onNodeWithText("Лёва: нет").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ульяша: есть").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle {
            state = PairConnectionUiState(
                status = PairConnectionStatus.NO_FOLDER_ACCESS,
                folderPath = "disk:/shared",
                folderAvailable = false,
                coupleJsonReadable = null,
                coupleJsonValid = false,
                httpCode = 403,
                errorMessage = "Нет доступа к общей папке Яндекс Диска. Проверьте разрешения и повторите проверку.",
                checkedAt = 1_700_000_100_000L,
            )
        }

        composeRule.onNodeWithText("Нет доступа к общей папке").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Общая папка: недоступна").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Причина: Нет доступа к общей папке Яндекс Диска.", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `pair settings shows synchronization error status and reason`() {
        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 2,
                    memberUids = listOf("u1", "u2"),
                    activePartner = Partner.ULYASHA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(
                        sharedFolderPath = "disk:/shared",
                        lastError = "Нет соединения с сетью.",
                    ),
                    pairConnectionState = PairConnectionUiState(
                        status = PairConnectionStatus.CONNECTED,
                        folderPath = "disk:/shared",
                        folderAvailable = true,
                        coupleJsonReadable = true,
                        coupleJsonValid = true,
                        cloudMemberUids = listOf("u1", "u2"),
                        lyovaPresent = true,
                        ulyashaPresent = true,
                        checkedAt = 1_700_000_000_000L,
                    ),
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Ошибка синхронизации").assertIsDisplayed()
        composeRule.onNodeWithText("Причина: Нет соединения с сетью.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `pair settings shows explicit joining progress and final result`() {
        var joinState by mutableStateOf(
            JoinPairUiState(
                isJoining = true,
                message = "Присоединяемся к паре…",
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                PairSettingsSheet(
                    coupleId = "COUPLE1",
                    localDataInventory = null,
                    memberCount = 2,
                    memberUids = listOf("u1", "u2"),
                    activePartner = Partner.ULYASHA,
                    lyovaAvatarKey = "default",
                    ulyashaAvatarKey = "default",
                    startDateEpochDay = null,
                    syncStatus = SyncStatus(sharedFolderPath = "disk:/shared"),
                    joinState = joinState,
                    onSyncNow = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onUpdateFolderPath = {},
                    onAvatarChange = { _, _ -> },
                    onPickStartDate = {},
                    onOpenInvite = {},
                    onOpenTransfer = {},
                    onCreatePair = { _, _ -> },
                    onJoinPair = { _, _, _ -> },
                    onInspectLocalData = {},
                    onBack = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("pair_join_result").assertIsDisplayed()
        composeRule.onNodeWithText("Присоединяемся к паре…").assertIsDisplayed()

        composeRule.runOnIdle {
            joinState = JoinPairUiState(
                isJoining = false,
                isSuccess = true,
                message = "Вы присоединились к паре.",
                coupleId = "COUPLE2",
            )
        }
        composeRule.onNodeWithText("Вы присоединились к паре.").assertIsDisplayed()

        composeRule.runOnIdle {
            joinState = JoinPairUiState(
                isJoining = false,
                isSuccess = false,
                message = "Не удалось подключиться к паре. Проверьте код приглашения и доступ к общей папке.",
            )
        }
        composeRule.onNodeWithText("Не удалось подключиться", substring = true).assertIsDisplayed()
    }

    @Test
    fun `app settings keeps giga chat theme updates sign out and back callbacks`() {
        var selectedTheme: ThemeStyle? = null
        var updatesChecked = false
        var backRequested = false
        val events = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                AppSettingsSheet(
                    gigaChatConfigState = GigaChatConfigUiState(),
                    themeStyle = ThemeStyle.MONET,
                    onThemeStyleChange = { selectedTheme = it },
                    onSaveGigaChatKey = {},
                    onClearGigaChatKey = {},
                    onSignOut = { events += "sign_out" },
                    onCheckUpdates = { updatesChecked = true },
                    onBack = { backRequested = true },
                    onDismiss = { events += "dismiss" },
                )
            }
        }

        composeRule.onNodeWithTag("app_settings_back_button").performClick()
        assertTrue(backRequested)

        composeRule.onNodeWithText("Помощник ИИ · GigaChat").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_option_classic").performScrollTo().performClick()
        assertEquals(ThemeStyle.CLASSIC, selectedTheme)

        composeRule.onNodeWithTag("check_updates_button").performScrollTo().performClick()
        assertTrue(updatesChecked)

        composeRule.onNodeWithTag("sign_out_button").performScrollTo().performClick()
        assertEquals(listOf("dismiss", "sign_out"), events.takeLast(2))
    }
}
