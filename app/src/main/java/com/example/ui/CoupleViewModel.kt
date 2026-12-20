package com.example.ui

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CoupleFirestoreRepository
import com.example.data.CoupleSpaceDoc
import com.example.data.DateIdeaDoc
import com.example.data.DateUtils
import com.example.data.IdeaCategory
import com.example.data.LoveNoteDoc
import com.example.data.MemoryDoc
import com.example.data.MoodType
import com.example.data.NoteCategory
import com.example.data.NotePaperTint
import com.example.data.Partner
import com.example.data.SpecialDateDoc
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppTab {
    HOME, NOTES, IDEAS, DATES
}

enum class NoteFilter(val label: String) {
    ALL("Все"),
    LYOVA("От Лёвы"),
    ULYASHA("От Ульяши"),
    FAVORITES("Избранное"),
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
    val specialDates: List<SpecialDateUi> = emptyList(),
    val memories: List<MemoryUi> = emptyList(),
    val noteFilter: NoteFilter = NoteFilter.ALL,
    val ideaFilter: IdeaCategory? = null,
    val datesSubTab: DatesSubTab = DatesSubTab.EVENTS,
    val spotlightIdea: DateIdeaDoc? = null,
) {
    val filteredNotes: List<LoveNoteDoc>
        get() = when (noteFilter) {
            NoteFilter.ALL -> notes
            NoteFilter.LYOVA -> notes.filter { it.author == Partner.LYOVA.name }
            NoteFilter.ULYASHA -> notes.filter { it.author == Partner.ULYASHA.name }
            NoteFilter.FAVORITES -> notes.filter { it.favorite }
        }

    val filteredIdeas: List<DateIdeaDoc>
        get() = if (ideaFilter == null) ideas else ideas.filter { it.category == ideaFilter.name }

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
    val datesSubTab: DatesSubTab = DatesSubTab.EVENTS,
    val spotlightIdeaId: String? = null,
)

private data class SetupBusyState(
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CoupleViewModel(
    private val repository: CoupleFirestoreRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val filters = MutableStateFlow(FilterState())
    private val setupState = MutableStateFlow(SetupBusyState())
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private var lastSyncedSignature: String? = null

    val screenState: StateFlow<CoupleScreenState> = repository.observeUserProfile(currentUserId)
        .flatMapLatest { userProfile ->
            val coupleId = userProfile?.coupleId?.takeIf { it.isNotBlank() }
            if (coupleId == null) {
                combine(flowOf(Unit), setupState) { _, busy ->
                    CoupleScreenState.NeedsSetup(isBusy = busy.isBusy, errorMessage = busy.errorMessage)
                }
            } else {
                val activePartner = Partner.fromStored(userProfile.role)
                combine(
                    repository.observeCoupleSpace(coupleId, currentUserId),
                    repository.observeNotes(coupleId, currentUserId),
                    repository.observeIdeas(coupleId, currentUserId),
                    repository.observeSpecialDates(coupleId, currentUserId),
                    repository.observeMemories(coupleId, currentUserId),
                ) { coupleDoc, notes, ideas, dates, memories ->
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
                    val memoriesUi = memories.map { doc ->
                        MemoryUi(doc = doc, localPhotoPath = repository.getLocalPhotoPath(doc.id))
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
                }.onEach { ui ->
                    if (ui.memberUids.size == 2) {
                        val needsBackfill = ui.notes.any { it.memberUids.size < 2 } ||
                            ui.ideas.any { it.memberUids.size < 2 } ||
                            ui.specialDates.any { it.doc.memberUids.size < 2 } ||
                            ui.memories.any { it.doc.memberUids.size < 2 }
                        val sig = "${ui.coupleId}:${ui.memberUids.sorted().joinToString(",")}:${ui.notes.size}:${ui.ideas.size}:${ui.specialDates.size}:${ui.memories.size}"
                        if (needsBackfill && sig != lastSyncedSignature) {
                            lastSyncedSignature = sig
                            viewModelScope.launch {
                                repository.backfillPartnerMembership(
                                    coupleId = ui.coupleId,
                                    targetMemberUids = ui.memberUids,
                                    notes = ui.notes,
                                    ideas = ui.ideas,
                                    dates = ui.specialDates.map { it.doc },
                                    memories = ui.memories.map { it.doc },
                                )
                            }
                        }
                    }
                }.combine(filters) { base, f ->
                    CoupleScreenState.Ready(
                        base.copy(
                            noteFilter = f.noteFilter,
                            ideaFilter = f.ideaFilter,
                            datesSubTab = f.datesSubTab,
                            spotlightIdea = f.spotlightIdeaId?.let { id -> base.ideas.firstOrNull { it.id == id } },
                        ),
                    )
                }
            }
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing couple space", rootError)
            emit(CoupleScreenState.Error(rootError.message ?: "Не удалось загрузить данные"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = CoupleScreenState.Loading,
        )

    private val currentReady: CoupleUiState?
        get() = (screenState.value as? CoupleScreenState.Ready)?.data

    // --- Onboarding ---

    fun createCoupleSpace(role: Partner) {
        viewModelScope.launch {
            setupState.value = SetupBusyState(isBusy = true, errorMessage = null)
            val result = repository.createCoupleSpace(role)
            if (result.isSuccess) {
                setupState.value = SetupBusyState()
                _toastEvents.tryEmit("Пространство создано! Поделитесь кодом с партнёром")
            } else {
                setupState.value = SetupBusyState(
                    isBusy = false,
                    errorMessage = result.exceptionOrNull()?.localizedMessage ?: "Не удалось создать пространство",
                )
            }
        }
    }

    fun joinCoupleSpace(code: String, role: Partner) {
        viewModelScope.launch {
            setupState.value = SetupBusyState(isBusy = true, errorMessage = null)
            val result = repository.joinCoupleSpace(code, role)
            if (result.isSuccess) {
                setupState.value = SetupBusyState()
                _toastEvents.tryEmit("Вы успешно подключились к паре!")
            } else {
                setupState.value = SetupBusyState(
                    isBusy = false,
                    errorMessage = "Не удалось подключиться. Проверьте код приглашения и попробуйте ещё раз.",
                )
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

    fun setStartDate(epochDay: Long) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.setStartDate(ready.coupleId, epochDay)
                .onSuccess { _toastEvents.tryEmit("Дата начала сохранена") }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить дату") }
        }
    }

    fun updateMood(partner: Partner, mood: MoodType, status: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.updateMood(ready.coupleId, partner, mood, status)
                .onSuccess { _toastEvents.tryEmit("Настроение обновлено") }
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
                }
                .onFailure { _toastEvents.tryEmit("Не удалось отправить объятие") }
        }
    }

    fun setNoteFilter(filter: NoteFilter) {
        filters.value = filters.value.copy(noteFilter = filter)
    }

    fun setIdeaFilter(category: IdeaCategory?) {
        filters.value = filters.value.copy(ideaFilter = category)
    }

    fun setDatesSubTab(tab: DatesSubTab) {
        filters.value = filters.value.copy(datesSubTab = tab)
    }

    fun addNote(title: String, body: String, category: NoteCategory, tint: NotePaperTint) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addNote(ready.coupleId, ready.memberUids, ready.activePartner, title, body, category, tint)
                .onSuccess { _toastEvents.tryEmit("Записка сохранена") }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить записку") }
        }
    }

    fun toggleNoteFavorite(note: LoveNoteDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleNoteFavorite(ready.coupleId, note)
                .onFailure { _toastEvents.tryEmit("Не удалось обновить записку") }
        }
    }

    fun deleteNote(noteId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteNote(ready.coupleId, noteId)
                .onSuccess { _toastEvents.tryEmit("Записка удалена") }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить записку") }
        }
    }

    fun addIdea(title: String, details: String, category: IdeaCategory) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addIdea(ready.coupleId, ready.memberUids, ready.activePartner, title, details, category)
                .onSuccess { _toastEvents.tryEmit("Идея добавлена") }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить идею") }
        }
    }

    fun toggleIdeaDone(idea: DateIdeaDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleIdeaDone(ready.coupleId, idea)
                .onFailure { _toastEvents.tryEmit("Не удалось обновить идею") }
        }
    }

    fun toggleIdeaFavorite(idea: DateIdeaDoc) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.toggleIdeaFavorite(ready.coupleId, idea)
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
                .onSuccess { _toastEvents.tryEmit("Идея удалена") }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить идею") }
        }
    }

    fun loadStarterIdeas() {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addStarterIdeasPack(ready.coupleId, ready.memberUids, ready.activePartner)
                .onSuccess { _toastEvents.tryEmit("Готовые идеи добавлены") }
                .onFailure { _toastEvents.tryEmit("Не удалось добавить идеи") }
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
                .onSuccess { _toastEvents.tryEmit("Дата сохранена") }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить дату") }
        }
    }

    fun deleteSpecialDate(dateId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteSpecialDate(ready.coupleId, dateId)
                .onSuccess { _toastEvents.tryEmit("Дата удалена") }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить дату") }
        }
    }

    fun addMemory(title: String, story: String, epochDay: Long, photoUri: Uri?) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.addMemory(ready.coupleId, ready.memberUids, ready.activePartner, title, story, epochDay, photoUri)
                .onSuccess { _toastEvents.tryEmit("Воспоминание сохранено") }
                .onFailure { _toastEvents.tryEmit("Не удалось сохранить воспоминание") }
        }
    }

    fun deleteMemory(memoryId: String) {
        val ready = currentReady ?: return
        viewModelScope.launch {
            repository.deleteMemory(ready.coupleId, memoryId)
                .onSuccess { _toastEvents.tryEmit("Воспоминание удалено") }
                .onFailure { _toastEvents.tryEmit("Не удалось удалить воспоминание") }
        }
    }

    private companion object {
        const val TAG = "CoupleVM"
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
