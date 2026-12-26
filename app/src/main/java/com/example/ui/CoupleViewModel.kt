package com.example.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CoupleDiscoveryException
import com.example.data.CoupleRepository
import com.example.data.CoupleDataInventory
import com.example.data.CoupleSpaceDoc
import com.example.data.DateIdeaDoc
import com.example.data.DateUtils
import com.example.data.friendlyDiscoveryError
import com.example.data.GameDoc
import com.example.data.GamePlatform
import com.example.data.GameStatus
import com.example.data.IdeaCategory
import com.example.data.JoinCoupleOutcome
import com.example.data.LoveNoteDoc
import com.example.data.MemoryDoc
import com.example.data.MoodType
import com.example.data.NoteCategory
import com.example.data.NotePaperTint
import com.example.data.Partner
import com.example.data.PairConnectionFailure
import com.example.data.primaryDiscoveryIssue
import com.example.data.SpecialDateDoc
import com.example.data.SyncApiException
import com.example.data.SyncStatus
import com.example.data.WishlistItemDoc
import com.example.data.WishlistPriority
import com.example.data.friendlyNetworkError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

enum class AppTab {
    HOME, NOTES, IDEAS, GAMES, DATES
}

enum class NoteFilter(val label: String) {
    ALL("Все"),
    SHARED("Общие"),
    LYOVA("От Лёвы"),
    ULYASHA("От Ульяши"),
    FAVORITES("Избранное"),
}

enum class IdeasSubTab(val label: String) {
    DATES("Свидания"),
    WISHLIST("Вишлист"),
}

enum class DatesSubTab(val label: String) {
    EVENTS("Важные даты"),
    MEMORIES("Воспоминания"),
}

data class SpecialDateUi(
    val doc: SpecialDateDoc,
    val daysUntil: Long,
    val countdownLabel: String,
    val formattedDate: String,
)

data class MemoryUi(
    val doc: MemoryDoc,
    val localPhotoPath: String?,
)

sealed interface CoupleScreenState {
    data object Loading : CoupleScreenState
    data class NeedsSetup(val isBusy: Boolean = false, val errorMessage: String? = null) : CoupleScreenState
    data class Error(val message: String) : CoupleScreenState
    data class Ready(val data: CoupleUiState) : CoupleScreenState
}

data class CoupleUiState(
    val coupleId: String = "",
    val memberCount: Int = 1,
    val memberUids: List<String> = emptyList(),
    val couple: CoupleSpaceDoc = CoupleSpaceDoc(),
    val activePartner: Partner = Partner.LYOVA,
    val notes: List<LoveNoteDoc> = emptyList(),
    val ideas: List<DateIdeaDoc> = emptyList(),
    val wishlistItems: List<WishlistItemDoc> = emptyList(),
    val games: List<GameDoc> = emptyList(),
    val specialDates: List<SpecialDateUi> = emptyList(),
    val memories: List<MemoryUi> = emptyList(),
    val noteFilter: NoteFilter = NoteFilter.ALL,
    val ideaFilter: IdeaCategory? = null,
    val ideasSubTab: IdeasSubTab = IdeasSubTab.DATES,
    val wishlistOwner: Partner = Partner.LYOVA,
    val gamesStatusFilter: GameStatus = GameStatus.WANT_TO_PLAY,
    val gamesCoopOnly: Boolean = false,
    val datesSubTab: DatesSubTab = DatesSubTab.EVENTS,
    val spotlightIdea: DateIdeaDoc? = null,
    val spotlightGame: GameDoc? = null,
) {
    val hasBothParticipants: Boolean
        get() = memberUids.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .count() >= 2

    val filteredNotes: List<LoveNoteDoc>
        get() = when (noteFilter) {
            NoteFilter.ALL -> notes
            NoteFilter.SHARED -> notes.filter { it.category == NoteCategory.SHARED.name }
            NoteFilter.LYOVA -> notes.filter { it.author == Partner.LYOVA.name }
            NoteFilter.ULYASHA -> notes.filter { it.author == Partner.ULYASHA.name }
            NoteFilter.FAVORITES -> notes.filter { it.favorite }
        }

    val filteredIdeas: List<DateIdeaDoc>
        get() = if (ideaFilter == null) ideas else ideas.filter { it.category == ideaFilter.name }

    val filteredWishlist: List<WishlistItemDoc>
        get() = wishlistItems.filter { it.ownerPartner == wishlistOwner.name }

    val lyovaWishlistCount: Int
        get() = wishlistItems.count { it.ownerPartner == Partner.LYOVA.name && !it.purchased }

    val ulyashaWishlistCount: Int
        get() = wishlistItems.count { it.ownerPartner == Partner.ULYASHA.name && !it.purchased }

    val wishlistGames: List<GameDoc>
        get() = games.filter { it.status == GameStatus.WANT_TO_PLAY.name }

    val completedGames: List<GameDoc>
        get() = games.filter { it.status == GameStatus.COMPLETED.name }

    val filteredGames: List<GameDoc>
        get() = games.filter { game ->
            game.status == gamesStatusFilter.name && (!gamesCoopOnly || game.coop)
        }

    val completedIdeasCount: Int
        get() = ideas.count { it.done }

    val latestNote: LoveNoteDoc?
        get() = notes.firstOrNull()

    val nearestEvent: SpecialDateUi?
        get() = specialDates.firstOrNull { it.daysUntil >= 0L } ?: specialDates.firstOrNull()
}

private data class FilterState(
    val noteFilter: NoteFilter = NoteFilter.ALL,
    val ideaFilter: IdeaCategory? = null,
    val ideasSubTab: IdeasSubTab = IdeasSubTab.DATES,
    val wishlistOwner: Partner = Partner.LYOVA,
    val gamesStatusFilter: GameStatus = GameStatus.WANT_TO_PLAY,
    val gamesCoopOnly: Boolean = false,
    val datesSubTab: DatesSubTab = DatesSubTab.EVENTS,
    val spotlightIdeaId: String? = null,
    val spotlightGameId: String? = null,
)

private data class SetupBusyState(
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CoupleViewModel(
    private val repository: CoupleRepository,
    private val currentUserId: String,
    private val appContext: Context,
) : ViewModel() {

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val networkAvailable = MutableStateFlow(hasValidatedNetwork())

    private fun hasValidatedNetwork(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            networkAvailable.value = hasValidatedNetwork()
        }

        override fun onLost(network: Network) {
            networkAvailable.value = hasValidatedNetwork()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            networkAvailable.value = hasInternet
            if (hasInternet) {
                viewModelScope.launch {
                    currentReady?.coupleId?.takeIf { it.isNotBlank() }?.let { coupleId -> triggerBackgroundSync(coupleId) }
                }
            }
        }
    }

    override fun onCleared() {
        foregroundSyncJob?.cancel()
        runCatching {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        }
        super.onCleared()
    }

    fun onAppForegrounded() {
        if (foregroundSyncJob?.isActive == true) return
        foregroundSyncJob = viewModelScope.launch {
            while (isActive) {
                currentReady?.coupleId?.takeIf { it.isNotBlank() }?.let { coupleId ->
                    // The app is already alive: sync directly without appending another
                    // durable WorkManager request every minute.
                    triggerBackgroundSync(coupleId, enqueueDurable = false)
                }
                delay(60_000L)
            }
        }
    }

    fun onAppBackgrounded() {
        foregroundSyncJob?.cancel()
        foregroundSyncJob = null
    }

    private val filters = MutableStateFlow(FilterState())
    private val setupState = MutableStateFlow(SetupBusyState())
    private val _onboardingPairDiscoveryState = MutableStateFlow(OnboardingPairDiscoveryUiState())
    val onboardingPairDiscoveryState: StateFlow<OnboardingPairDiscoveryUiState> =
        _onboardingPairDiscoveryState.asStateFlow()
    private var onboardingDiscoveryStarted = false
    private var onboardingDiscoveryJob: Job? = null
    private val _localDataInventory = MutableStateFlow<CoupleDataInventory?>(null)
    val localDataInventory: StateFlow<CoupleDataInventory?> = _localDataInventory
    private val _pairMigrationState = MutableStateFlow<PairMigrationUiState?>(null)
    val pairMigrationState: StateFlow<PairMigrationUiState?> = _pairMigrationState
    private val _transferOldDataState = MutableStateFlow(TransferOldDataUiState())
    val transferOldDataState: StateFlow<TransferOldDataUiState> = _transferOldDataState
    private var transferOldDataJob: Job? = null
    private val _pairConnectionState = MutableStateFlow(PairConnectionUiState())
    val pairConnectionState: StateFlow<PairConnectionUiState> = _pairConnectionState.asStateFlow()
    private var pairConnectionCheckJob: Job? = null
    private val _joinPairState = MutableStateFlow(JoinPairUiState())
    val joinPairState: StateFlow<JoinPairUiState> = _joinPairState.asStateFlow()
    private var pendingJoinReplacement: PendingJoinReplacement? = null

    private data class PendingJoinReplacement(
        val code: String,
        val role: Partner,
        val folderPath: String,
        val existingCoupleId: String,
    )
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    val defaultFolderPath: String
        get() = repository.sessionStore.getSharedFolderPath()

    private var initialSyncStartedForCoupleId: String? = null
    private var authErrorNotified = false
    private var syncJob: Job? = null
    private var foregroundSyncJob: Job? = null
    private var syncRequestVersion = 0L

    val screenState: StateFlow<CoupleScreenState> = repository.observeUserProfile(currentUserId)
        .flatMapLatest { userProfile ->
            val coupleId = userProfile?.coupleId?.takeIf { it.isNotBlank() }
            if (coupleId == null) {
                combine(flowOf(Unit), setupState) { _, busy ->
                    CoupleScreenState.NeedsSetup(isBusy = busy.isBusy, errorMessage = busy.errorMessage)
                }
            } else {
                val activePartner = Partner.fromStored(userProfile.role)
                val coreUiFlow = combine(
                    repository.observeCoupleSpace(coupleId),
                    repository.observeNotes(coupleId),
                    repository.observeIdeas(coupleId),
                    repository.observeSpecialDates(coupleId),
                    repository.observeMemories(coupleId),
                ) { coupleDoc, notes, ideas, dates, memoryEntities ->
                    val safeCouple = coupleDoc ?: CoupleSpaceDoc(id = coupleId, memberUids = listOf(currentUserId))
                    val sortedDates = dates.map { doc ->
                        val days = DateUtils.daysUntilEvent(doc.epochDay, doc.repeatsYearly)
                        SpecialDateUi(
                            doc = doc,
                            daysUntil = days,
                            countdownLabel = DateUtils.formatCountdownLabel(days),
                            formattedDate = if (doc.repeatsYearly) {
                                DateUtils.formatDayAndMonth(doc.epochDay)
                            } else {
                                DateUtils.formatEpochDay(doc.epochDay)
                            },
                        )
                    }.sortedWith(
                        compareBy<SpecialDateUi> { if (it.daysUntil < 0) 1 else 0 }
                            .thenBy { if (it.daysUntil >= 0) it.daysUntil else -it.daysUntil },
                    )
                    val memoriesUi = memoryEntities.map { entity ->
                        MemoryUi(doc = entity.toDoc(), localPhotoPath = entity.localPhotoPath)
                    }
                    CoupleUiState(
                        coupleId = coupleId,
                        memberCount = safeCouple.memberUids.size.coerceAtLeast(1),
                        memberUids = safeCouple.memberUids.ifEmpty { listOf(currentUserId) },
                        couple = safeCouple,
                        activePartner = activePartner,
                        notes = notes,
                        ideas = ideas,
                        specialDates = sortedDates,
                        memories = memoriesUi,
                    )
                }

                combine(
                    coreUiFlow,
                    repository.observeWishlistItems(coupleId),
                    repository.observeGames(coupleId),
                ) { base, wishlistItems, games ->
                    base.copy(
                        wishlistItems = wishlistItems,
                        games = games,
                    )
                }.onEach { ui ->
                    if (initialSyncStartedForCoupleId != ui.coupleId) {
                        initialSyncStartedForCoupleId = ui.coupleId
                        triggerBackgroundSync(ui.coupleId)
                    }
                }.combine(filters) { base, f ->
                    CoupleScreenState.Ready(
                        base.copy(
                            noteFilter = f.noteFilter,
                            ideaFilter = f.ideaFilter,
                            ideasSubTab = f.ideasSubTab,
                            wishlistOwner = f.wishlistOwner,
                            gamesStatusFilter = f.gamesStatusFilter,
                            gamesCoopOnly = f.gamesCoopOnly,
                            datesSubTab = f.datesSubTab,
                            spotlightIdea = f.spotlightIdeaId?.let { id -> base.ideas.firstOrNull { it.id == id } },
                            spotlightGame = f.spotlightGameId?.let { id -> base.games.firstOrNull { it.id == id } },
                        ),
                    )
                }
            }
        }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing couple space", error)
            emit(CoupleScreenState.Error(error.message ?: "Не удалось загрузить данные"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = CoupleScreenState.Loading,
        )

    val syncStatus: StateFlow<SyncStatus> = repository.observeUserProfile(currentUserId)
        .map { it?.coupleId?.takeIf { id -> id.isNotBlank() } }
        .flatMapLatest { coupleId ->
            if (coupleId == null) {
                combine(repository.syncStatus, networkAvailable) { status, online ->
                    status.copy(isNetworkAvailable = online)
                }
            } else {
                combine(
                    repository.syncStatus,
                    repository.observePendingOpsCount(coupleId),
                    networkAvailable,
                ) { status, pendingCount, online ->
                    status.copy(pendingOpsCount = pendingCount, isNetworkAvailable = online)
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = repository.syncStatus.value.copy(isNetworkAvailable = networkAvailable.value),
        )

    private val currentReady: CoupleUiState?
        get() = (screenState.value as? CoupleScreenState.Ready)?.data

    init {
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        }.onFailure { Log.w(TAG, "Could not register network callback", it) }
    }

    // --- Sync ---

    private fun triggerBackgroundSync(coupleId: String, enqueueDurable: Boolean = true) {
        // Durable request: WorkManager waits for connectivity and retries after transient failures.
        if (enqueueDurable) repository.enqueueBackgroundSync(coupleId)
        syncRequestVersion += 1L
        if (syncJob?.isActive == true) return

        // Coalesce rapid edits without cancelling a sync that is already using the network.
        syncJob = viewModelScope.launch {
            while (true) {
                delay(SYNC_DEBOUNCE_MILLIS)
                val versionBeingSynced = syncRequestVersion
                repository.syncNow(coupleId)
                    .onSuccess { authErrorNotified = false }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "Background sync deferred: ${error.message}")
                        val authError = generateSequence(error) { it.cause }
                            .filterIsInstance<SyncApiException>()
                            .firstOrNull()
                        if (!authErrorNotified && authError != null && authError.httpCode in setOf(401, 403)) {
                            authErrorNotified = true
                            _toastEvents.tryEmit(friendlyNetworkError(authError))
                        }
                    }
                if (syncRequestVersion == versionBeingSynced) break
            }
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            repository.exportBackup(uri)
                .onSuccess { _toastEvents.tryEmit("Резервная копия сохранена") }
                .onFailure { error -> _toastEvents.tryEmit("Не удалось создать копию: ${error.localizedMessage ?: "ошибка"}") }
        }
    }

    fun restoreBackup(uri: Uri) {
        viewModelScope.launch {
            repository.restoreBackup(uri)
                .onSuccess { _toastEvents.tryEmit("Резервная копия восстановлена. Синхронизация поставлена в очередь.") }
                .onFailure { error -> _toastEvents.tryEmit("Не удалось восстановить копию: ${error.localizedMessage ?: "ошибка"}") }
        }
    }

    fun cancelBackgroundSync() {
        (currentReady?.coupleId ?: initialSyncStartedForCoupleId)
            ?.let(repository::cancelBackgroundSync)
    }

    fun syncNow() {
        val ready = currentReady ?: return
        repository.enqueueBackgroundSync(ready.coupleId)
        viewModelScope.launch {
            repository.syncNow(ready.coupleId)
                .onSuccess { _toastEvents.tryEmit("Синхронизация завершена") }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _toastEvents.tryEmit(friendlyNetworkError(error))
                }
        }
    }

    fun updateSharedFolderPath(folderPath: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.updateSharedFolderPath(ready.coupleId, folderPath)
                .onSuccess { _toastEvents.tryEmit("Общая папка подключена и синхронизирована") }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _toastEvents.tryEmit(friendlyNetworkError(error))
                }
        }
    }

    fun inspectLocalData(coupleId: String) {
        _localDataInventory.value = null
        viewModelScope.launch {
            runCatching { repository.inspectLocalData(coupleId) }
                .onSuccess { _localDataInventory.value = it }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _toastEvents.tryEmit(error.localizedMessage ?: "Не удалось проверить локальные данные")
                }
        }
    }

    fun startSpaceMigration(sourceCoupleId: String, targetCoupleId: String) {
        if (_pairMigrationState.value?.isRunning == true) return
        val sourceId = sourceCoupleId.trim()
        val targetId = targetCoupleId.trim().uppercase()
        val validationError = when {
            !targetId.matches(COUPLE_CODE_REGEX) ->
                "Код должен состоять из 6–16 латинских букв и цифр"
            targetId.equals(sourceId, ignoreCase = true) ->
                "Текущая и новая пара совпадают"
            else -> null
        }
        if (validationError != null) {
            _pairMigrationState.value = PairMigrationUiState(
                isRunning = false,
                stage = null,
                message = validationError,
                journal = null,
            )
            _toastEvents.tryEmit(validationError)
            return
        }
        _pairMigrationState.value = PairMigrationUiState(
            isRunning = true,
            stage = null,
            message = "Перенос начат…",
            journal = null,
        )
        viewModelScope.launch {
            runCatching { repository.migrateCoupleSpace(sourceId, targetId) }
                .onSuccess { result ->
                    _pairMigrationState.value = PairMigrationUiState(
                        isRunning = false,
                        stage = result.stage,
                        message = result.message,
                        journal = result.journal,
                    )
                    _toastEvents.tryEmit(result.message)
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _pairMigrationState.value = PairMigrationUiState(
                        isRunning = false,
                        stage = null,
                        message = error.localizedMessage ?: "Не удалось выполнить перенос",
                        journal = null,
                    )
                }
        }
    }

    fun resetTransferOldDataState() {
        if (_transferOldDataState.value.isRunning) return
        _transferOldDataState.value = TransferOldDataUiState()
    }

    fun startTransferOldData(
        sourceCoupleId: String,
        targetCoupleId: String,
        role: Partner,
        folderPath: String,
        confirmed: Boolean,
    ) {
        if (!confirmed) {
            _transferOldDataState.value = TransferOldDataUiState(
                status = TransferOldDataStatus.ERROR,
                message = "Перенос не запущен: подтвердите действие отдельной кнопкой.",
            )
            return
        }
        if (_transferOldDataState.value.isRunning || transferOldDataJob?.isActive == true) return
        if (_transferOldDataState.value.isCompleted) return
        if (_pairMigrationState.value?.isRunning == true) return
        val sourceId = sourceCoupleId.trim()
        val targetId = targetCoupleId.trim().uppercase()
        val validationError = when {
            !targetId.matches(COUPLE_CODE_REGEX) ->
                "Введите код приглашения новой пары из 6–16 латинских букв и цифр."
            targetId.equals(sourceId, ignoreCase = true) ->
                "Новая пара должна отличаться от текущей."
            else -> null
        }
        if (validationError != null) {
            _transferOldDataState.value = TransferOldDataUiState(
                status = TransferOldDataStatus.ERROR,
                message = validationError,
            )
            return
        }
        _transferOldDataState.value = TransferOldDataUiState(
            status = TransferOldDataStatus.MIGRATING,
            message = "Переносим данные…",
        )
        transferOldDataJob = viewModelScope.launch {
            val migration = try {
                repository.migrateCoupleSpace(sourceId, targetId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (migration == null || !migration.isCompletedMigrationResult()) {
                _transferOldDataState.value = TransferOldDataUiState(
                    status = TransferOldDataStatus.ERROR,
                    message = friendlyMigrationError(migration?.message, migration?.journal?.status),
                )
                return@launch
            }
            _transferOldDataState.value = TransferOldDataUiState(
                status = TransferOldDataStatus.CONNECTING,
                message = "Данные перенесены. Подключаемся к новой паре…",
            )
            val joinResult = try {
                repository.joinCoupleSpace(targetId, role, folderPath)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            if (joinResult.isSuccess) {
                _transferOldDataState.value = TransferOldDataUiState(
                    status = TransferOldDataStatus.COMPLETED,
                    message = "Данные перенесены. Вы подключились к новой паре. Исходная пара сохранена.",
                )
            } else {
                _transferOldDataState.value = TransferOldDataUiState(
                    status = TransferOldDataStatus.ERROR,
                    message = "Не удалось подключиться к новой паре. Данные перенесены, исходная пара и её данные сохранены. Проверьте доступ к общей папке и повторите попытку.",
                )
            }
        }
    }

    private fun com.example.data.migration.PairMigrationResult.isCompletedMigrationResult(): Boolean =
        success &&
            stage == "COMMITTED" &&
            journal?.status == "COMPLETED"

    private fun friendlyMigrationError(rawMessage: String?, journalStatus: String?): String = when {
        rawMessage.orEmpty().contains("фото", ignoreCase = true) ||
            journalStatus == "BLOCKED" ->
            "Не удалось завершить перенос: не все фотографии текущей пары доступны на устройстве. Исходная пара сохранена — восстановите файлы и повторите попытку."
        rawMessage.orEmpty().contains("изменились", ignoreCase = true) ->
            "Данные изменились после начала переноса. Повторный перенос остановлен, исходная пара сохранена."
        rawMessage.orEmpty().contains("Не удалось найти", ignoreCase = true) ||
            rawMessage.orEmpty().contains("Не удалось загрузить", ignoreCase = true) ||
            rawMessage.orEmpty().contains("приглашение", ignoreCase = true) ||
            rawMessage.orEmpty().contains("доступ", ignoreCase = true) ->
            "Не удалось открыть новую пару. Проверьте код приглашения и убедитесь, что доступ к общей папке уже открыт. Исходная пара сохранена."
        rawMessage.orEmpty().contains("исходн", ignoreCase = true) ->
            "Не удалось найти данные текущей пары для переноса. Исходная пара сохранена."
        else ->
            "Не удалось перенести старые данные. Исходная пара и её данные сохранены — попробуйте ещё раз."
    }

    // --- Onboarding ---

    fun startOnboardingPairDiscovery() {
        if (onboardingDiscoveryStarted || onboardingDiscoveryJob?.isActive == true) return
        onboardingDiscoveryStarted = true
        runOnboardingPairDiscovery()
    }

    fun retryOnboardingPairDiscovery() {
        if (onboardingDiscoveryJob?.isActive == true) return
        if (_onboardingPairDiscoveryState.value.isSearching) return
        onboardingDiscoveryStarted = true
        runOnboardingPairDiscovery()
    }

    private fun runOnboardingPairDiscovery() {
        _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState(isSearching = true)
        onboardingDiscoveryJob = viewModelScope.launch {
            try {
                repository.discoverAccessibleCoupleSpacesDetailed()
                    .onSuccess { outcome ->
                        _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState(
                            isSearching = false,
                            hasSearched = true,
                            availablePairs = outcome.spaces,
                            issues = outcome.issues,
                            warningMessage = if (outcome.issues.isNotEmpty()) {
                                val reason = friendlyDiscoveryError(
                                    primaryDiscoveryIssue(outcome.issues)?.httpCode,
                                )
                                "Поиск выполнен не полностью: $reason " +
                                    "Найденные пары показаны ниже — подключайтесь только к своей."
                            } else {
                                null
                            },
                            isPromptDismissed = false,
                        )
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        val discoveryError = error as? CoupleDiscoveryException
                        Log.w(
                            TAG,
                            "Onboarding pair discovery failed (HTTP ${discoveryError?.httpCode ?: "?"}, " +
                                "code ${discoveryError?.errorCode ?: "?"}): " +
                                (discoveryError?.diagnostic ?: error.message.orEmpty()),
                        )
                        _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState(
                            isSearching = false,
                            hasSearched = true,
                            availablePairs = emptyList(),
                            errorMessage = discoveryError?.message ?: friendlyNetworkError(error),
                            errorHttpCode = discoveryError?.httpCode,
                            errorDiagnostic = discoveryError?.diagnostic ?: error.message,
                            issues = discoveryError?.issues.orEmpty(),
                            isPromptDismissed = false,
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState(
                    isSearching = false,
                    hasSearched = true,
                    availablePairs = emptyList(),
                    errorMessage = friendlyNetworkError(e),
                    errorDiagnostic = e.message,
                    isPromptDismissed = false,
                )
            }
        }
    }

    fun dismissOnboardingPairPrompt() {
        if (setupState.value.isBusy) return
        setupState.value = SetupBusyState()
        _onboardingPairDiscoveryState.update { it.copy(isPromptDismissed = true) }
    }

    fun createCoupleSpace(role: Partner, folderPath: String) {
        if (_onboardingPairDiscoveryState.value.availablePairs.isNotEmpty()) {
            val message = "Найдена существующая пара. Подключитесь к ней или подтвердите создание новой пары."
            setupState.value = SetupBusyState(isBusy = false, errorMessage = message)
            if (currentReady != null) _toastEvents.tryEmit(message)
            return
        }
        launchCreateCoupleSpace(role, folderPath)
    }

    fun confirmCreateCoupleSpace(role: Partner, folderPath: String) {
        _onboardingPairDiscoveryState.update { it.copy(isPromptDismissed = true) }
        launchCreateCoupleSpace(role, folderPath)
    }

    private fun launchCreateCoupleSpace(role: Partner, folderPath: String) {
        viewModelScope.launch {
            setupState.value = SetupBusyState(isBusy = true, errorMessage = null)
            val result = repository.createCoupleSpace(role, folderPath)
            if (result.isSuccess) {
                setupState.value = SetupBusyState()
                _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState()
                _toastEvents.tryEmit("Пара создана! Отправьте партнёру код приглашения и откройте доступ к общей папке.")
            } else {
                val message = result.exceptionOrNull()?.localizedMessage ?: "Не удалось создать пару"
                setupState.value = SetupBusyState(isBusy = false, errorMessage = message)
                if (currentReady != null) _toastEvents.tryEmit(message)
            }
        }
    }

    fun clearJoinPairResult() {
        if (_joinPairState.value.isJoining) return
        pendingJoinReplacement = null
        _joinPairState.value = JoinPairUiState()
    }

    fun joinCoupleSpace(code: String, role: Partner, folderPath: String) {
        pendingJoinReplacement = null
        launchJoinCoupleSpace(
            code = code,
            role = role,
            folderPath = folderPath,
            confirmedExistingCoupleId = null,
        )
    }

    fun confirmJoinCoupleReplacement() {
        val pending = pendingJoinReplacement ?: return
        pendingJoinReplacement = null
        launchJoinCoupleSpace(
            code = pending.code,
            role = pending.role,
            folderPath = pending.folderPath,
            confirmedExistingCoupleId = pending.existingCoupleId,
        )
    }

    fun cancelJoinCoupleReplacement() {
        pendingJoinReplacement = null
        if (_joinPairState.value.isJoining) return
        _joinPairState.value = JoinPairUiState()
    }

    private fun launchJoinCoupleSpace(
        code: String,
        role: Partner,
        folderPath: String,
        confirmedExistingCoupleId: String?,
    ) {
        if (_joinPairState.value.isJoining || setupState.value.isBusy) return
        _joinPairState.value = JoinPairUiState(
            isJoining = true,
            message = "Присоединяемся к паре…",
        )
        viewModelScope.launch {
            setupState.value = SetupBusyState(isBusy = true, errorMessage = null)
            try {
                when (
                    val outcome = repository.joinCoupleSpaceWithConfirmation(
                        rawCode = code,
                        role = role,
                        folderPath = folderPath,
                        confirmedExistingCoupleId = confirmedExistingCoupleId,
                    )
                ) {
                    is JoinCoupleOutcome.Success -> {
                        pendingJoinReplacement = null
                        setupState.value = SetupBusyState()
                        _onboardingPairDiscoveryState.value = OnboardingPairDiscoveryUiState()
                        _pairConnectionState.value = PairConnectionUiState()
                        _joinPairState.value = JoinPairUiState(
                            isJoining = false,
                            isSuccess = true,
                            message = "Вы присоединились к паре.",
                            coupleId = outcome.coupleId,
                        )
                        _toastEvents.tryEmit("Вы успешно подключились к паре!")
                    }

                    is JoinCoupleOutcome.ReplacementRequired -> {
                        pendingJoinReplacement = PendingJoinReplacement(
                            code = code,
                            role = role,
                            folderPath = folderPath,
                            existingCoupleId = outcome.existingCoupleId,
                        )
                        setupState.value = SetupBusyState()
                        _joinPairState.value = JoinPairUiState(
                            isJoining = false,
                            isSuccess = null,
                            message = "Найдена старая локальная пара. Подтвердите замену, чтобы присоединиться к новой паре.",
                            replacementPrompt = JoinReplacementPrompt(
                                existingCoupleId = outcome.existingCoupleId,
                                targetCoupleId = outcome.targetCoupleId,
                            ),
                        )
                    }

                    is JoinCoupleOutcome.Failure -> {
                        val message = outcome.message.ifBlank {
                            "Не удалось подключиться к паре. Проверьте код приглашения и доступ к общей папке."
                        }
                        setupState.value = SetupBusyState(isBusy = false, errorMessage = message)
                        _joinPairState.value = JoinPairUiState(
                            isJoining = false,
                            isSuccess = false,
                            message = message,
                        )
                        if (currentReady != null) _toastEvents.tryEmit(message)
                    }
                }
            } catch (e: CancellationException) {
                pendingJoinReplacement = null
                _joinPairState.value = JoinPairUiState(
                    isJoining = false,
                    isSuccess = false,
                    message = "Присоединение к паре отменено.",
                )
                throw e
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "Не удалось подключиться к паре. Попробуйте ещё раз."
                setupState.value = SetupBusyState(isBusy = false, errorMessage = message)
                _joinPairState.value = JoinPairUiState(
                    isJoining = false,
                    isSuccess = false,
                    message = message,
                )
                if (currentReady != null) _toastEvents.tryEmit(message)
            } finally {
                if (_joinPairState.value.isJoining) {
                    _joinPairState.value = _joinPairState.value.copy(isJoining = false)
                }
                if (setupState.value.isBusy) setupState.value = SetupBusyState()
            }
        }
    }

    fun checkPairConnection() {
        if (pairConnectionCheckJob?.isActive == true || _pairConnectionState.value.isChecking) return
        val ready = currentReady ?: return
        val coupleId = ready.coupleId
        val partner = ready.activePartner
        _pairConnectionState.update { it.copy(isChecking = true) }
        pairConnectionCheckJob = viewModelScope.launch {
            try {
                val result = repository.checkPairConnection(coupleId)
                if (currentReady?.coupleId != coupleId) return@launch
                val distinctMembers = result.cloudMemberUids
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .toList()
                val currentPresent = currentUserId in distinctMembers
                val otherPresent = distinctMembers.any { it != currentUserId }
                val (lyovaPresent, ulyashaPresent) = if (distinctMembers.isEmpty()) {
                    null to null
                } else {
                    computePartnerPresence(distinctMembers, currentUserId, partner)
                }
                val baseStatus = when (result.failure) {
                    PairConnectionFailure.NO_FOLDER_ACCESS -> PairConnectionStatus.NO_FOLDER_ACCESS
                    PairConnectionFailure.CHECK_FAILED -> PairConnectionStatus.CHECK_FAILED
                    PairConnectionFailure.NONE -> when {
                        !currentPresent -> PairConnectionStatus.CHECK_FAILED
                        otherPresent -> PairConnectionStatus.CONNECTED
                        else -> PairConnectionStatus.WAITING_FOR_PARTNER
                    }
                }
                val previousSuccessAt = _pairConnectionState.value.lastSuccessfulCheckAt
                val errorMessage = when {
                    result.failure == PairConnectionFailure.NONE &&
                        baseStatus == PairConnectionStatus.CHECK_FAILED ->
                        "В облачных данных пары не найден текущий аккаунт. Проверьте, что вы вошли в правильный Яндекс-аккаунт."
                    else -> result.errorMessage
                }
                _pairConnectionState.value = PairConnectionUiState(
                    isChecking = false,
                    status = baseStatus,
                    folderPath = result.folderPath,
                    folderAvailable = result.folderAvailable,
                    coupleJsonReadable = result.coupleJsonReadable,
                    coupleJsonValid = result.coupleJsonValid,
                    cloudMemberUids = result.cloudMemberUids,
                    lyovaPresent = lyovaPresent,
                    ulyashaPresent = ulyashaPresent,
                    lastSuccessfulCheckAt = if (result.failure == PairConnectionFailure.NONE) {
                        result.checkedAt
                    } else {
                        previousSuccessAt
                    },
                    checkedAt = result.checkedAt,
                    errorMessage = errorMessage,
                    httpCode = result.httpCode,
                    diagnostic = result.diagnostic,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val checkedAt = System.currentTimeMillis()
                _pairConnectionState.update { previous ->
                    previous.copy(
                        isChecking = false,
                        status = PairConnectionStatus.CHECK_FAILED,
                        checkedAt = checkedAt,
                        errorMessage = "Не удалось проверить подключение: ${e.localizedMessage ?: "неизвестная ошибка"}",
                        diagnostic = e.message,
                    )
                }
            } finally {
                if (_pairConnectionState.value.isChecking) {
                    _pairConnectionState.update { it.copy(isChecking = false) }
                }
            }
        }
    }

    // --- Couple Space Actions ---

    fun notifyCodeCopied() {
        _toastEvents.tryEmit("Код приглашения скопирован")
    }

    fun setActivePartner(partner: Partner) {
        viewModelScope.launch {
            repository.updateRole(partner).onFailure {
                _toastEvents.tryEmit("Не удалось обновить профиль")
            }
        }
    }

    fun setHomePhoto(uri: Uri?) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.setHomePhoto(ready.coupleId, uri)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit(it.message ?: "Не удалось сохранить фотографию") }
        }
    }

    fun setPartnerAvatar(partner: Partner, avatarKey: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.setPartnerAvatar(ready.coupleId, partner, avatarKey)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить аватар") }
        }
    }

    fun setStartDate(epochDay: Long) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.setStartDate(ready.coupleId, epochDay)
                .onSuccess {
                    _toastEvents.tryEmit("Дата начала сохранена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить дату") }
        }
    }

    fun updateMood(partner: Partner, mood: MoodType, status: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.updateMood(ready.coupleId, partner, mood, status)
                .onSuccess {
                    _toastEvents.tryEmit("Настроение обновлено")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить настроение") }
        }
    }

    fun sendHug() {
        val ready = currentReady ?: return
        val sender = ready.activePartner
        viewModelScope.launch {
            repository.sendHug(ready.coupleId, sender)
                .onSuccess {
                    val message = if (sender == Partner.LYOVA) "Лёва обнял Ульяшу" else "Ульяша обняла Лёву"
                    _toastEvents.tryEmit(message)
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось отправить объятие") }
        }
    }

    fun sendHelpPing(message: String, includeLastError: Boolean) {
        val ready = currentReady ?: return
        val errorText = if (includeLastError) syncStatus.value.lastError.orEmpty() else ""
        viewModelScope.launch {
            repository.sendHelpPing(ready.coupleId, message, errorText)
                .onSuccess {
                    _toastEvents.tryEmit("Сигнал отправлен Лёве — синхронизирую…")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось отправить сигнал") }
        }
    }

    fun dismissHelpPing() {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.dismissHelpPing(ready.coupleId)
                .onSuccess {
                    _toastEvents.tryEmit("Отмечено — Ульяша увидит, что ты рядом")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить статус") }
        }
    }

    fun setNoteFilter(filter: NoteFilter) {
        filters.value = filters.value.copy(noteFilter = filter)
    }

    fun setIdeaFilter(category: IdeaCategory?) {
        filters.value = filters.value.copy(ideaFilter = category)
    }

    fun setIdeasSubTab(tab: IdeasSubTab) {
        filters.value = filters.value.copy(ideasSubTab = tab)
    }

    fun setWishlistOwner(owner: Partner) {
        filters.value = filters.value.copy(wishlistOwner = owner)
    }

    fun setGamesStatusFilter(status: GameStatus) {
        filters.value = filters.value.copy(gamesStatusFilter = status)
    }

    fun toggleGamesCoopOnly() {
        filters.value = filters.value.copy(gamesCoopOnly = !filters.value.gamesCoopOnly)
    }

    fun setDatesSubTab(tab: DatesSubTab) {
        filters.value = filters.value.copy(datesSubTab = tab)
    }

    fun addNote(title: String, body: String, category: NoteCategory, tint: NotePaperTint) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addNote(ready.coupleId, ready.memberUids, ready.activePartner, title, body, category, tint)
                .onSuccess {
                    _toastEvents.tryEmit("Записка сохранена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить записку") }
        }
    }

    fun toggleNoteFavorite(note: LoveNoteDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleNoteFavorite(ready.coupleId, note)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить записку") }
        }
    }

    fun deleteNote(noteId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteNote(ready.coupleId, noteId)
                .onSuccess {
                    _toastEvents.tryEmit("Записка удалена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить записку") }
        }
    }

    fun addIdea(title: String, details: String, category: IdeaCategory) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addIdea(ready.coupleId, ready.memberUids, ready.activePartner, title, details, category)
                .onSuccess {
                    _toastEvents.tryEmit("Идея добавлена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить идею") }
        }
    }

    fun toggleIdeaDone(idea: DateIdeaDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleIdeaDone(ready.coupleId, idea)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить идею") }
        }
    }

    fun toggleIdeaFavorite(idea: DateIdeaDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleIdeaFavorite(ready.coupleId, idea)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить идею") }
        }
    }

    fun deleteIdea(ideaId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            if (filters.value.spotlightIdeaId == ideaId) {
                filters.value = filters.value.copy(spotlightIdeaId = null)
            }
            repository.deleteIdea(ready.coupleId, ideaId)
                .onSuccess {
                    _toastEvents.tryEmit("Идея удалена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить идею") }
        }
    }

    fun loadStarterIdeas() {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addStarterIdeasPack(ready.coupleId, ready.memberUids, ready.activePartner)
                .onSuccess {
                    _toastEvents.tryEmit("Готовые идеи добавлены")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить идеи") }
        }
    }

    fun loadIntimateIdeas() {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addIntimateIdeasPack(ready.coupleId, ready.memberUids, ready.activePartner)
                .onSuccess {
                    _toastEvents.tryEmit("Подборка 18+ для двоих добавлена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить подборку") }
        }
    }

    fun pickRandomIdea() {
        val pending = currentReady?.ideas?.filter { !it.done }.orEmpty()
        if (pending.isEmpty()) {
            _toastEvents.tryEmit("Нет невыполненных идей")
            return
        }
        val currentId = filters.value.spotlightIdeaId
        val candidates = if (pending.size > 1) pending.filter { it.id != currentId } else pending
        filters.value = filters.value.copy(spotlightIdeaId = candidates.random().id)
    }

    fun clearSpotlightIdea() {
        filters.value = filters.value.copy(spotlightIdeaId = null)
    }

    fun addSpecialDate(title: String, epochDay: Long, repeatsYearly: Boolean, iconKey: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addSpecialDate(ready.coupleId, ready.memberUids, title, epochDay, repeatsYearly, iconKey)
                .onSuccess {
                    _toastEvents.tryEmit("Дата сохранена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить дату") }
        }
    }

    fun deleteSpecialDate(dateId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteSpecialDate(ready.coupleId, dateId)
                .onSuccess {
                    _toastEvents.tryEmit("Дата удалена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить дату") }
        }
    }

    fun addMemory(title: String, story: String, epochDay: Long, photoUri: Uri?) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addMemory(ready.coupleId, ready.memberUids, ready.activePartner, title, story, epochDay, photoUri)
                .onSuccess {
                    _toastEvents.tryEmit("Воспоминание сохранено")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить воспоминание") }
        }
    }

    fun deleteMemory(memoryId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteMemory(ready.coupleId, memoryId)
                .onSuccess {
                    _toastEvents.tryEmit("Воспоминание удалено")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить воспоминание") }
        }
    }

    // --- Wishlist Actions ---

    fun addWishlistItem(
        owner: Partner,
        title: String,
        notes: String,
        link: String,
        priceHint: String,
        priority: WishlistPriority,
    ) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addWishlistItem(ready.coupleId, ready.memberUids, owner, title, notes, link, priceHint, priority)
                .onSuccess {
                    _toastEvents.tryEmit("Добавлено в вишлист ${owner.genitiveName}")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить желание") }
        }
    }

    fun updateWishlistItem(item: WishlistItemDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.updateWishlistItem(ready.coupleId, item)
                .onSuccess {
                    _toastEvents.tryEmit("Желание обновлено")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить желание") }
        }
    }

    fun toggleWishlistPurchased(item: WishlistItemDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleWishlistPurchased(ready.coupleId, item)
                .onSuccess { triggerBackgroundSync(ready.coupleId) }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить желание") }
        }
    }

    fun deleteWishlistItem(itemId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteWishlistItem(ready.coupleId, itemId)
                .onSuccess {
                    _toastEvents.tryEmit("Удалено из вишлиста")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить желание") }
        }
    }

    // --- Games Actions ---

    fun addGame(
        title: String,
        platform: GamePlatform,
        genre: String,
        coop: Boolean,
        status: GameStatus,
        rating: Int = 0,
        review: String = "",
    ) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addGame(ready.coupleId, ready.memberUids, ready.activePartner, title, platform, genre, coop, status, rating, review)
                .onSuccess {
                    val msg = if (status == GameStatus.COMPLETED) "Игра добавлена в пройденные" else "Игра добавлена в список желаний"
                    _toastEvents.tryEmit(msg)
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить игру") }
        }
    }

    fun markGameStatus(gameId: String, status: GameStatus, rating: Int, review: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.markGameStatus(ready.coupleId, gameId, status, rating, review)
                .onSuccess {
                    val msg = if (status == GameStatus.COMPLETED) "Отмечено как пройденное" else "Перенесено в «Хотим сыграть»"
                    _toastEvents.tryEmit(msg)
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось обновить игру") }
        }
    }

    fun deleteGame(gameId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            if (filters.value.spotlightGameId == gameId) {
                filters.value = filters.value.copy(spotlightGameId = null)
            }
            repository.deleteGame(ready.coupleId, gameId)
                .onSuccess {
                    _toastEvents.tryEmit("Игра удалена")
                    triggerBackgroundSync(ready.coupleId)
                }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить игру") }
        }
    }

    fun pickRandomGame() {
        val candidatesPool = currentReady?.wishlistGames.orEmpty()
            .let { list -> if (currentReady?.gamesCoopOnly == true) list.filter { it.coop } else list }
        if (candidatesPool.isEmpty()) {
            _toastEvents.tryEmit("Список «Хотим сыграть» пуст")
            return
        }
        val currentId = filters.value.spotlightGameId
        val candidates = if (candidatesPool.size > 1) candidatesPool.filter { it.id != currentId } else candidatesPool
        filters.value = filters.value.copy(spotlightGameId = candidates.random().id)
    }

    fun clearSpotlightGame() {
        filters.value = filters.value.copy(spotlightGameId = null)
    }

    private companion object {
        const val TAG = "CoupleVM"
        const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val SYNC_DEBOUNCE_MILLIS = 650L
        val COUPLE_CODE_REGEX = Regex("^[A-Z0-9]{6,16}$")
    }
}
