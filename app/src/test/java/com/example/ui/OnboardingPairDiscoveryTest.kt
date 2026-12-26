package com.example.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CoupleDiscoveryException
import com.example.data.CoupleRepository
import com.example.data.PairConnectionFailure
import com.example.data.Partner
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.UserProfileEntity
import com.example.data.yandex.YandexDiskClient
import com.example.data.yandex.YandexDiskSyncEngine
import com.example.data.yandex.YandexSessionStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnboardingPairDiscoveryTest {

    @Test
    fun discoverFindsAcceptedSharedFolderAndDoesNotChangeLocalState() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            val result = f.repository.discoverAccessibleCoupleSpaces()

            assertTrue(result.isSuccess)
            val pairs = result.getOrThrow()
            assertEquals(1, pairs.size)
            val pair = pairs.single()
            assertEquals(LEVA_CODE, pair.code)
            assertEquals(SHARED_FOLDER, pair.folderPath)
            assertFalse(pair.isOwnedByCurrentUser)
            assertEquals(OLD_FOLDER, f.sessionStore.getSharedFolderPath())
            assertNull(f.dao.getUserProfile(USER_ID))
        }
    }

    @Test
    fun discoverReturnsAllAccessiblePairsForManualSelection() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_ROOT/leva/couple.json" to coupleJson(LEVA_CODE, LEVA_USER),
                "$SHARED_ROOT/other/couple.json" to coupleJson(OTHER_CODE, OTHER_USER),
            ),
            diskFolders = setOf(SHARED_ROOT, "$SHARED_ROOT/leva", "$SHARED_ROOT/other"),
        ) { f ->
            val pairs = f.repository.discoverAccessibleCoupleSpaces().getOrThrow()

            assertEquals(setOf(LEVA_CODE, OTHER_CODE), pairs.map { it.code }.toSet())
            assertEquals(setOf("$SHARED_ROOT/leva", "$SHARED_ROOT/other"), pairs.map { it.folderPath }.toSet())
        }
    }

    @Test
    fun discoverIgnoresCoupleJsonWithNonPairId() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_FOLDER/couple.json" to JSONObject()
                    .put("id", "oauth-code-123456")
                    .put("ownerUid", LEVA_USER)
                    .toString(),
            ),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            val pairs = f.repository.discoverAccessibleCoupleSpaces().getOrThrow()

            assertTrue(pairs.isEmpty())
            assertEquals(OLD_FOLDER, f.sessionStore.getSharedFolderPath())
            assertNull(f.dao.getUserProfile(USER_ID))
        }
    }

    @Test
    fun onboardingPromptJoinsExistingPairWithoutCreatingNewSpace() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    viewModel.startOnboardingPairDiscovery()
                    val discovery = awaitDiscovery(viewModel) { it.hasSearched }
                    val pair = discovery.availablePairs.single()
                    val coupleFilesBefore = f.disk.files.keys.filter { it.endsWith("/couple.json") }.toSet()

                    viewModel.joinCoupleSpace(pair.code, Partner.ULYASHA, pair.folderPath)

                    withTimeout(5_000) {
                        while (f.dao.getUserProfile(USER_ID)?.coupleId != pair.code) delay(10)
                    }
                    withTimeout(5_000) {
                        while (viewModel.joinPairState.value.isSuccess != true) delay(10)
                    }
                    val joinResult = viewModel.joinPairState.value
                    assertFalse(joinResult.isJoining)
                    assertEquals("Вы присоединились к паре.", joinResult.message)
                    assertEquals(pair.code, f.dao.getUserProfile(USER_ID)?.coupleId)
                    assertEquals(pair.folderPath, f.sessionStore.getSharedFolderPath())
                    assertEquals(
                        coupleFilesBefore,
                        f.disk.files.keys.filter { it.endsWith("/couple.json") }.toSet(),
                    )
                    assertNotNull(f.dao.getCoupleSpace(pair.code))
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun failedJoinShowsExplicitErrorAndStopsProgress() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)

                viewModel.joinCoupleSpace(LEVA_CODE, Partner.ULYASHA, OLD_FOLDER)

                withTimeout(5_000) {
                    while (viewModel.joinPairState.value.isJoining ||
                        viewModel.joinPairState.value.message == null
                    ) {
                        delay(10)
                    }
                }
                val result = viewModel.joinPairState.value
                assertFalse(result.isJoining)
                assertEquals(false, result.isSuccess)
                assertNotNull(result.message)
                assertNull(f.dao.getUserProfile(USER_ID))
                assertTrue(f.disk.files.keys.none { it.endsWith("/couple.json") })
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun decliningPromptKeepsUserOnOnboardingAndChangesNothing() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    viewModel.startOnboardingPairDiscovery()
                    awaitDiscovery(viewModel) { it.hasSearched }
                    viewModel.dismissOnboardingPairPrompt()

                    val state = viewModel.onboardingPairDiscoveryState.value
                    assertTrue(state.isPromptDismissed)
                    assertFalse(state.shouldShowPrompt)
                    assertNull(f.dao.getUserProfile(USER_ID))
                    assertEquals(OLD_FOLDER, f.sessionStore.getSharedFolderPath())
                    assertEquals(1, f.disk.files.keys.count { it.endsWith("/couple.json") })
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun noAccessibleFoldersLeavesNormalCreateFlowWorking() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    viewModel.startOnboardingPairDiscovery()
                    val discovery = awaitDiscovery(viewModel) { it.hasSearched }
                    assertTrue(discovery.availablePairs.isEmpty())
                    assertNull(discovery.errorMessage)
                    assertNull(f.dao.getUserProfile(USER_ID))

                    viewModel.createCoupleSpace(Partner.ULYASHA, NEW_FOLDER)
                    withTimeout(5_000) {
                        while (f.dao.getUserProfile(USER_ID)?.coupleId == null) delay(10)
                    }
                    val createdCode = f.dao.getUserProfile(USER_ID)?.coupleId
                    assertNotNull(createdCode)
                    assertTrue(createdCode!!.matches(Regex("^[A-Z0-9]{6,16}$")))
                    assertTrue(f.disk.files.containsKey("$NEW_FOLDER/couple.json"))
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun apiErrorDoesNotBlockOnboardingAndRetryWorks() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    f.disk.failAll = true
                    viewModel.startOnboardingPairDiscovery()
                    val failed = awaitDiscovery(viewModel) { it.hasSearched }
                    assertFalse(failed.isSearching)
                    assertTrue(failed.availablePairs.isEmpty())
                    assertNotNull(failed.errorMessage)
                    withTimeout(5_000) {
                        while (viewModel.screenState.value !is CoupleScreenState.NeedsSetup) delay(10)
                    }
                    assertNull(f.dao.getUserProfile(USER_ID))

                    f.disk.failAll = false
                    viewModel.retryOnboardingPairDiscovery()
                    val retried = awaitDiscovery(viewModel) {
                        it.hasSearched && it.errorMessage == null
                    }
                    assertEquals(1, retried.availablePairs.size)
                    assertEquals(LEVA_CODE, retried.availablePairs.single().code)
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun repeatedStartDoesNotRunInfiniteDiscovery() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.startOnboardingPairDiscovery()
                viewModel.startOnboardingPairDiscovery()
                awaitDiscovery(viewModel) { it.hasSearched }
                val requestCount = f.disk.requests.size
                assertTrue(requestCount > 0)

                viewModel.startOnboardingPairDiscovery()
                delay(100)

                assertEquals(requestCount, f.disk.requests.size)
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun createIsBlockedUntilExplicitlyConfirmedWhenAvailablePairExists() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                viewModel.startOnboardingPairDiscovery()
                awaitDiscovery(viewModel) { it.hasSearched }
                val filesBefore = f.disk.files.keys.toSet()
                val foldersBefore = f.disk.folders.toSet()

                viewModel.createCoupleSpace(Partner.ULYASHA, NEW_FOLDER)
                delay(100)

                assertNull(f.dao.getUserProfile(USER_ID))
                assertEquals(filesBefore, f.disk.files.keys.toSet())
                assertEquals(foldersBefore, f.disk.folders.toSet())

                viewModel.confirmCreateCoupleSpace(Partner.ULYASHA, NEW_FOLDER)
                withTimeout(5_000) {
                    while (f.dao.getUserProfile(USER_ID)?.coupleId == null) delay(10)
                }
                val createdCode = f.dao.getUserProfile(USER_ID)?.coupleId
                assertNotNull(createdCode)
                assertFalse(createdCode == LEVA_CODE)
                assertTrue(f.disk.files.containsKey("$NEW_FOLDER/couple.json"))
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun pairConnectionCheckReadsActualCloudMembersInsteadOfLocalRoom() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_FOLDER/couple.json" to coupleJson(
                    LEVA_CODE,
                    LEVA_USER,
                    listOf(USER_ID, LEVA_USER),
                ),
            ),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)

            val result = f.repository.checkPairConnection(LEVA_CODE)

            assertEquals(PairConnectionFailure.NONE, result.failure)
            assertEquals(SHARED_FOLDER, result.folderPath)
            assertEquals(true, result.folderAvailable)
            assertEquals(true, result.coupleJsonReadable)
            assertEquals(true, result.coupleJsonValid)
            assertEquals(listOf(USER_ID, LEVA_USER), result.cloudMemberUids)
            assertTrue(result.checkedAt > 0L)
            assertNull(result.errorMessage)
            assertNull(f.dao.getUserProfile(USER_ID))
            assertEquals(1, f.disk.files.keys.count { it.endsWith("/couple.json") })
        }
    }

    @Test
    fun pairConnectionCheckShowsConnectedCloudMembersAndLastSuccessTime() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_FOLDER/couple.json" to coupleJson(
                    LEVA_CODE,
                    LEVA_USER,
                    listOf(USER_ID, LEVA_USER),
                ),
            ),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)
            withReadyViewModel(f, Partner.ULYASHA) { viewModel ->
                viewModel.checkPairConnection()
                val state = awaitPairCheck(viewModel)

                assertEquals(PairConnectionStatus.CONNECTED, state.status)
                assertEquals(true, state.folderAvailable)
                assertEquals(true, state.coupleJsonReadable)
                assertEquals(true, state.coupleJsonValid)
                assertEquals(listOf(USER_ID, LEVA_USER), state.cloudMemberUids)
                assertEquals(true, state.lyovaPresent)
                assertEquals(true, state.ulyashaPresent)
                assertNotNull(state.lastSuccessfulCheckAt)
                assertFalse(state.isChecking)
                assertNull(state.errorMessage)
            }
        }
    }

    @Test
    fun pairConnectionCheckShowsWaitingForMissingPartner() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_FOLDER/couple.json" to coupleJson(
                    LEVA_CODE,
                    USER_ID,
                    listOf(USER_ID),
                ),
            ),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)
            withReadyViewModel(
                f,
                Partner.ULYASHA,
                localMemberUids = listOf(USER_ID),
            ) { viewModel ->
                viewModel.checkPairConnection()
                val state = awaitPairCheck(viewModel)

                assertEquals(PairConnectionStatus.WAITING_FOR_PARTNER, state.status)
                assertEquals(listOf(USER_ID), state.cloudMemberUids)
                assertEquals(false, state.lyovaPresent)
                assertEquals(true, state.ulyashaPresent)
                assertEquals(true, state.coupleJsonValid)
                assertNotNull(state.lastSuccessfulCheckAt)
                assertFalse(state.isChecking)
            }
        }
    }

    @Test
    fun pairConnectionCheckReportsNoFolderAccessReason() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)
            f.disk.forcedStatus[SHARED_FOLDER] = 403
            withReadyViewModel(f, Partner.ULYASHA) { viewModel ->
                viewModel.checkPairConnection()
                val state = awaitPairCheck(viewModel)

                assertEquals(PairConnectionStatus.NO_FOLDER_ACCESS, state.status)
                assertEquals(false, state.folderAvailable)
                assertEquals(403, state.httpCode)
                assertTrue(state.errorMessage.orEmpty().contains("Нет доступа"))
                assertNull(state.lastSuccessfulCheckAt)
                assertFalse(state.isChecking)
            }
        }
    }

    @Test
    fun pairConnectionCheckReportsNetworkError() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)
            f.disk.failAll = true
            withReadyViewModel(f, Partner.ULYASHA) { viewModel ->
                viewModel.checkPairConnection()
                val state = awaitPairCheck(viewModel)

                assertEquals(PairConnectionStatus.CHECK_FAILED, state.status)
                assertNull(state.folderAvailable)
                assertNull(state.httpCode)
                assertTrue(state.errorMessage.orEmpty().contains("нет соединения"))
                assertNull(state.lastSuccessfulCheckAt)
                assertFalse(state.isChecking)
            }
        }
    }

    @Test
    fun pairConnectionCheckCanBeRepeatedAfterNetworkRecovery() = runBlocking {
        withFixture(
            diskFiles = mapOf(
                "$SHARED_FOLDER/couple.json" to coupleJson(
                    LEVA_CODE,
                    LEVA_USER,
                    listOf(USER_ID, LEVA_USER),
                ),
            ),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            f.sessionStore.setSharedFolderPath(SHARED_FOLDER)
            f.disk.failAll = true
            withReadyViewModel(f, Partner.ULYASHA) { viewModel ->
                viewModel.checkPairConnection()
                val failed = awaitPairCheck(viewModel)
                assertEquals(PairConnectionStatus.CHECK_FAILED, failed.status)
                assertNull(failed.lastSuccessfulCheckAt)

                f.disk.failAll = false
                viewModel.checkPairConnection()
                val rechecked = awaitPairCheck(viewModel) { state ->
                    !state.isChecking && state.checkedAt != null && state.status != PairConnectionStatus.CHECK_FAILED
                }

                assertEquals(PairConnectionStatus.CONNECTED, rechecked.status)
                assertNotNull(rechecked.lastSuccessfulCheckAt)
                assertNull(rechecked.errorMessage)
                assertFalse(rechecked.isChecking)
            }
        }
    }

    @Test
    fun allSourcesNotFoundReturnsSuccessfulEmptyDetailedOutcome() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            val result = f.repository.discoverAccessibleCoupleSpacesDetailed()

            assertTrue(result.isSuccess)
            val outcome = result.getOrThrow()
            assertTrue(outcome.spaces.isEmpty())
            assertTrue(outcome.issues.isEmpty())
            assertTrue(outcome.isComplete)
        }
    }

    @Test
    fun forbiddenWithoutPairsReturnsAccessErrorWithHttpCodeAndDiagnostic() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 403

            val result = f.repository.discoverAccessibleCoupleSpacesDetailed()

            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertTrue(error is CoupleDiscoveryException)
            val discoveryError = error as CoupleDiscoveryException
            assertEquals(403, discoveryError.httpCode)
            assertNotNull(discoveryError.errorCode)
            assertTrue(discoveryError.message.contains("Нет доступа"))
            assertTrue(discoveryError.diagnostic.contains("HTTP 403"))
            assertTrue(discoveryError.issues.any { it.httpCode == 403 && it.path == OLD_FOLDER })
        }
    }

    @Test
    fun rateLimitedDiscoveryReportsTemporaryRequestLimit() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 429

            val result = f.repository.discoverAccessibleCoupleSpacesDetailed()

            assertTrue(result.isFailure)
            val discoveryError = result.exceptionOrNull() as CoupleDiscoveryException
            assertEquals(429, discoveryError.httpCode)
            assertTrue(discoveryError.message.contains("ограничил"))
            assertTrue(discoveryError.diagnostic.contains("HTTP 429"))
        }
    }

    @Test
    fun serverErrorDiscoveryReportsTemporaryServerProblem() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 503

            val result = f.repository.discoverAccessibleCoupleSpacesDetailed()

            assertTrue(result.isFailure)
            val discoveryError = result.exceptionOrNull() as CoupleDiscoveryException
            assertEquals(503, discoveryError.httpCode)
            assertTrue(discoveryError.message.contains("временно недоступен"))
            assertTrue(discoveryError.diagnostic.contains("HTTP 503"))
        }
    }

    @Test
    fun mixed404AndMultipleApiErrorsReturnsFailureNotEmptySuccess() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 403
            f.disk.forcedStatus["disk:/onlyforuscloud"] = 500

            val result = f.repository.discoverAccessibleCoupleSpacesDetailed()

            assertTrue(result.isFailure)
            val discoveryError = result.exceptionOrNull() as CoupleDiscoveryException
            assertEquals(403, discoveryError.httpCode)
            assertTrue(discoveryError.diagnostic.contains("HTTP 403"))
            assertTrue(discoveryError.diagnostic.contains("HTTP 500"))
            assertTrue(discoveryError.issues.any { it.httpCode == 403 })
            assertTrue(discoveryError.issues.any { it.httpCode == 500 })
        }
    }

    @Test
    fun rateLimitFailureShowsMessageAndRetriesOnlyAfterManualAction() = runBlocking {
        withFixture(diskFiles = emptyMap(), diskFolders = emptySet()) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 429
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    viewModel.startOnboardingPairDiscovery()
                    val failed = awaitDiscovery(viewModel) { it.hasSearched }
                    assertEquals(429, failed.errorHttpCode)
                    assertNotNull(failed.errorDiagnostic)
                    assertTrue(failed.availablePairs.isEmpty())
                    assertTrue(failed.errorMessage.orEmpty().contains("ограничил"))
                    assertTrue(failed.issues.any { it.httpCode == 429 })

                    val requestsAfterFailure = f.disk.requests.size
                    delay(200)
                    assertEquals(requestsAfterFailure, f.disk.requests.size)
                    assertNull(f.dao.getUserProfile(USER_ID))

                    f.disk.forcedStatus.remove(OLD_FOLDER)
                    viewModel.retryOnboardingPairDiscovery()
                    val retried = awaitDiscovery(viewModel) {
                        it.hasSearched && it.errorMessage == null
                    }
                    assertTrue(retried.availablePairs.isEmpty())
                    assertTrue(retried.issues.isEmpty())
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun foundPairWithPartialErrorShowsWarningAndDoesNotAutoJoin() = runBlocking {
        withFixture(
            diskFiles = mapOf("$SHARED_FOLDER/couple.json" to coupleJson(LEVA_CODE, LEVA_USER)),
            diskFolders = setOf(SHARED_FOLDER),
        ) { f ->
            f.disk.forcedStatus[OLD_FOLDER] = 403
            val detailed = f.repository.discoverAccessibleCoupleSpacesDetailed()
            assertTrue(detailed.isSuccess)
            val outcome = detailed.getOrThrow()
            assertEquals(LEVA_CODE, outcome.spaces.single().code)
            assertFalse(outcome.isComplete)
            assertTrue(outcome.issues.any { it.httpCode == 403 })

            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    viewModel.startOnboardingPairDiscovery()
                    val state = awaitDiscovery(viewModel) { it.hasSearched }
                    assertEquals(LEVA_CODE, state.availablePairs.single().code)
                    assertNotNull(state.warningMessage)
                    assertNull(state.errorMessage)
                    assertTrue(state.issues.any { it.httpCode == 403 })
                    assertTrue(state.shouldShowPrompt)

                    val requestsAfterDiscovery = f.disk.requests.size
                    delay(200)
                    assertEquals(requestsAfterDiscovery, f.disk.requests.size)
                    assertNull(f.dao.getUserProfile(USER_ID))
                    assertEquals(1, f.disk.files.keys.count { it.endsWith("/couple.json") })
                } finally {
                    observeJob.cancel()
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    private suspend fun awaitDiscovery(
        viewModel: CoupleViewModel,
        predicate: (OnboardingPairDiscoveryUiState) -> Boolean,
    ): OnboardingPairDiscoveryUiState {
        var state = viewModel.onboardingPairDiscoveryState.value
        withTimeout(5_000) {
            while (!predicate(state)) {
                delay(10)
                state = viewModel.onboardingPairDiscoveryState.value
            }
        }
        return state
    }

    private suspend fun awaitPairCheck(
        viewModel: CoupleViewModel,
        predicate: (PairConnectionUiState) -> Boolean = { !it.isChecking && it.checkedAt != null },
    ): PairConnectionUiState {
        var state = viewModel.pairConnectionState.value
        withTimeout(5_000) {
            while (!predicate(state)) {
                delay(10)
                state = viewModel.pairConnectionState.value
            }
        }
        return state
    }

    private suspend fun withReadyViewModel(
        f: Fixture,
        role: Partner,
        localMemberUids: List<String> = listOf(USER_ID, LEVA_USER),
        block: suspend (CoupleViewModel) -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            f.dao.upsertUserProfile(
                UserProfileEntity(
                    userId = USER_ID,
                    role = role.name,
                    coupleId = LEVA_CODE,
                    displayName = role.displayName,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            f.dao.upsertCoupleSpace(
                CoupleSpaceEntity(
                    id = LEVA_CODE,
                    ownerUid = LEVA_USER,
                    memberUidsCsv = localMemberUids.joinToString(","),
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
            val viewModel = CoupleViewModel(f.repository, USER_ID, f.context)
            coroutineScope {
                val observeJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    viewModel.screenState.collect { }
                }
                try {
                    withTimeout(5_000) {
                        while (viewModel.screenState.value !is CoupleScreenState.Ready) delay(10)
                    }
                    block(viewModel)
                } finally {
                    observeJob.cancel()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class Fixture(
        val context: Context,
        val database: OnlyForUsDatabase,
        val dao: OnlyForUsDao,
        val sessionStore: YandexSessionStore,
        val disk: FakeDisk,
        val repository: CoupleRepository,
    )

    private suspend fun withFixture(
        diskFiles: Map<String, String>,
        diskFolders: Set<String>,
        block: suspend (Fixture) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, OnlyForUsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = database.dao()
            val sessionStore = YandexSessionStore(context)
            sessionStore.setSharedFolderPath(OLD_FOLDER)
            val disk = FakeDisk(diskFiles, diskFolders)
            val repository = CoupleRepository(
                appContext = context,
                dao = dao,
                sessionStore = sessionStore,
                currentUserId = USER_ID,
                database = database,
                diskClient = YandexDiskClient(
                    tokenProvider = { "test-token" },
                    httpClient = disk.client,
                ),
                backgroundSyncEnqueuer = {},
            )
            block(Fixture(context, database, dao, sessionStore, disk, repository))
        } finally {
            database.close()
        }
    }

    private fun coupleJson(
        code: String,
        ownerUid: String,
        memberUids: List<String> = listOf(ownerUid),
    ): String = JSONObject()
        .put("id", code)
        .put("ownerUid", ownerUid)
        .put("memberUids", JSONArray(memberUids))
        .put("revision", 1L)
        .put("createdAt", 1L)
        .put("updatedAt", 1L)
        .toString()

    private class FakeDisk(
        initialFiles: Map<String, String> = emptyMap(),
        initialFolders: Set<String> = emptySet(),
    ) {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val files = ConcurrentHashMap<String, String>().apply { putAll(initialFiles) }
        val folders = ConcurrentHashMap.newKeySet<String>().apply { addAll(initialFolders) }
        val forcedStatus = ConcurrentHashMap<String, Int>()

        @Volatile
        var failAll: Boolean = false

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                if (failAll) throw IOException("network down")
                val url = request.url
                val path = url.encodedPath
                val diskPath = url.queryParameter("path")
                requests.add("${request.method} $path?path=$diskPath")
                val forcedCode = diskPath?.let { forcedStatus[it] }
                if (forcedCode != null) {
                    val body = JSONObject()
                        .put("error", "Forced$forcedCode")
                        .put("message", "forced http $forcedCode")
                        .toString()
                    respond(request, forcedCode, body)
                } else when {
                    url.host == "download.yandex.net" -> {
                        val body = diskPath?.let { files[it] }
                        if (body == null) respond(request, 404, "") else respond(request, 200, body)
                    }

                    url.host == "uploader.yandex.net" && request.method == "PUT" -> {
                        val buffer = Buffer()
                        request.body?.writeTo(buffer)
                        if (diskPath != null) files[diskPath] = buffer.readUtf8()
                        respond(request, 201, "")
                    }

                    path.endsWith("/resources/download") -> {
                        if (diskPath != null && files.containsKey(diskPath)) {
                            val href = "https://download.yandex.net/file?path=" +
                                URLEncoder.encode(diskPath, "UTF-8")
                            respond(request, 200, """{"href":"$href"}""")
                        } else {
                            respond(request, 404, """{"error":"NotFoundError"}""")
                        }
                    }

                    path.endsWith("/resources/upload") -> {
                        if (diskPath != null) {
                            val href = "https://uploader.yandex.net/upload?path=" +
                                URLEncoder.encode(diskPath, "UTF-8")
                            respond(request, 200, """{"href":"$href"}""")
                        } else {
                            respond(request, 400, """{"error":"BadRequest"}""")
                        }
                    }

                    path.endsWith("/resources") && request.method == "PUT" -> {
                        if (diskPath != null) folders.add(diskPath)
                        respond(request, 201, "")
                    }

                    path.endsWith("/resources") && url.queryParameter("limit") == "0" -> {
                        if (diskPath != null && folders.contains(diskPath)) {
                            respond(request, 200, """{"name":"folder","type":"dir"}""")
                        } else {
                            respond(request, 404, """{"error":"NotFoundError"}""")
                        }
                    }

                    path.endsWith("/resources") -> {
                        val requestedPath = diskPath.orEmpty()
                        val items = JSONArray()
                        files.keys.filter { parentPath(it) == requestedPath }
                            .sorted()
                            .forEach { filePath ->
                                items.put(
                                    JSONObject()
                                        .put("name", filePath.substringAfterLast('/'))
                                        .put("path", filePath)
                                        .put("type", "file")
                                        .put("modified", "2026-01-01"),
                                )
                            }
                        folders.filter { it != requestedPath && parentPath(it) == requestedPath }
                            .sorted()
                            .forEach { folderPath ->
                                items.put(
                                    JSONObject()
                                        .put("name", folderPath.substringAfterLast('/'))
                                        .put("path", folderPath)
                                        .put("type", "dir")
                                        .put("modified", "2026-01-01"),
                                )
                            }
                        val body = JSONObject()
                            .put(
                                "_embedded",
                                JSONObject().put("total", items.length()).put("items", items),
                            )
                            .toString()
                        respond(request, 200, body)
                    }

                    else -> respond(request, 404, """{"error":"UnexpectedRequest"}""")
                }
            }
            .build()

        private fun parentPath(path: String): String {
            val slash = path.lastIndexOf('/')
            if (slash < 0) return ""
            val prefix = path.substring(0, slash)
            return if (prefix == "disk:") "disk:/" else prefix
        }

        private fun respond(request: Request, code: Int, body: String): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake response")
                .body(body.toResponseBody())
                .build()
    }

    private companion object {
        const val USER_ID = "ulyasha-user"
        const val LEVA_USER = "leva-user"
        const val OTHER_USER = "other-user"
        const val LEVA_CODE = "LEVAPAIR"
        const val OTHER_CODE = "OTHERPAIR"
        const val OLD_FOLDER = "disk:/old-folder"
        const val SHARED_ROOT = "disk:/shared"
        const val SHARED_FOLDER = "disk:/shared"
        const val NEW_FOLDER = "disk:/new-pair"
    }
}
