package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CoupleAiRepository
import com.example.data.GameDoc
import com.example.data.GamePlatform
import com.example.data.GeneratedDateIdea
import com.example.data.GeneratedGameSuggestion
import com.example.data.IdeaCategory
import com.example.data.MoodType
import com.example.data.NoteCategory
import com.example.data.Partner
import com.example.data.friendlyNetworkError
import com.example.data.gigachat.GigaChatKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AiTextUiState {
    data object Idle : AiTextUiState
    data object Loading : AiTextUiState
    data class Streaming(val text: String) : AiTextUiState
    data class Success(val text: String) : AiTextUiState
    data class Error(val message: String) : AiTextUiState
}

sealed interface AiIdeasUiState {
    data object Idle : AiIdeasUiState
    data object Loading : AiIdeasUiState
    data class Success(val ideas: List<GeneratedDateIdea>) : AiIdeasUiState
    data class Error(val message: String) : AiIdeasUiState
}

sealed interface AiGamesUiState {
    data object Idle : AiGamesUiState
    data object Loading : AiGamesUiState
    data class Success(val games: List<GeneratedGameSuggestion>) : AiGamesUiState
    data class Error(val message: String) : AiGamesUiState
}

data class GigaChatConfigUiState(
    val isConfigured: Boolean = false,
    val isVerifying: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false,
)

private const val TAG = "CoupleAiViewModel"

class CoupleAiViewModel(
    private val aiRepository: CoupleAiRepository = CoupleAiRepository(),
    private val gigaChatKeyStore: GigaChatKeyStore? = null,
) : ViewModel() {

    private val _noteDraftState = MutableStateFlow<AiTextUiState>(AiTextUiState.Idle)
    val noteDraftState: StateFlow<AiTextUiState> = _noteDraftState.asStateFlow()

    private val _dailyQuestionState = MutableStateFlow<AiTextUiState>(AiTextUiState.Idle)
    val dailyQuestionState: StateFlow<AiTextUiState> = _dailyQuestionState.asStateFlow()

    private val _ideasState = MutableStateFlow<AiIdeasUiState>(AiIdeasUiState.Idle)
    val ideasState: StateFlow<AiIdeasUiState> = _ideasState.asStateFlow()

    private val _gamesState = MutableStateFlow<AiGamesUiState>(AiGamesUiState.Idle)
    val gamesState: StateFlow<AiGamesUiState> = _gamesState.asStateFlow()

    private val _gigaChatConfigState = MutableStateFlow(
        GigaChatConfigUiState(isConfigured = gigaChatKeyStore?.getAuthKey() != null),
    )
    val gigaChatConfigState: StateFlow<GigaChatConfigUiState> = _gigaChatConfigState.asStateFlow()

    private var noteJob: Job? = null
    private var questionJob: Job? = null
    private var ideasJob: Job? = null
    private var gamesJob: Job? = null
    private var verifyKeyJob: Job? = null
    private var lastQuestion: String? = null

    fun saveGigaChatKey(rawKey: String) {
        val store = gigaChatKeyStore ?: return
        verifyKeyJob?.cancel()
        verifyKeyJob = viewModelScope.launch {
            _gigaChatConfigState.value = _gigaChatConfigState.value.copy(
                isVerifying = true,
                statusMessage = null,
                isError = false,
            )
            val result = aiRepository.verifyAuthKey(rawKey)
            result.onSuccess {
                store.saveAuthKey(rawKey)
                _gigaChatConfigState.value = GigaChatConfigUiState(
                    isConfigured = true,
                    isVerifying = false,
                    statusMessage = "GigaChat подключён и ключ сохранён в Keystore.",
                    isError = false,
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "GigaChat key verification failed", error)
                _gigaChatConfigState.value = _gigaChatConfigState.value.copy(
                    isVerifying = false,
                    statusMessage = friendlyNetworkError(error),
                    isError = true,
                )
            }
        }
    }

    fun clearGigaChatKey() {
        verifyKeyJob?.cancel()
        gigaChatKeyStore?.clearAuthKey()
        aiRepository.clearCachedToken()
        _gigaChatConfigState.value = GigaChatConfigUiState(
            isConfigured = false,
            isVerifying = false,
            statusMessage = "Ключ GigaChat удалён с устройства.",
            isError = false,
        )
    }

    fun dismissGigaChatMessage() {
        _gigaChatConfigState.value = _gigaChatConfigState.value.copy(statusMessage = null, isError = false)
    }

    fun draftLoveNote(
        author: Partner,
        category: NoteCategory,
        hint: String,
        onTextUpdated: (String) -> Unit,
    ) {
        noteJob?.cancel()
        noteJob = viewModelScope.launch {
            _noteDraftState.value = AiTextUiState.Loading
            try {
                val result = aiRepository.streamLoveNote(
                    author = author,
                    category = category,
                    hint = hint,
                    onChunk = { accumulated ->
                        _noteDraftState.value = AiTextUiState.Streaming(accumulated)
                        onTextUpdated(accumulated.take(600))
                    },
                )
                if (result.isNotBlank()) {
                    _noteDraftState.value = AiTextUiState.Success(result)
                    onTextUpdated(result.take(600))
                } else {
                    _noteDraftState.value = AiTextUiState.Error("Модель вернула пустой ответ.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Love note generation timed out", e)
                _noteDraftState.value = AiTextUiState.Error(
                    "Ответ занял слишком много времени. Попробуйте ещё раз.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Love note generation failed", e)
                _noteDraftState.value = AiTextUiState.Error(
                    e.localizedMessage ?: "Не удалось сгенерировать текст.",
                )
            }
        }
    }

    fun resetNoteDraftState() {
        noteJob?.cancel()
        _noteDraftState.value = AiTextUiState.Idle
    }

    fun loadDailyQuestion(
        lyovaMood: MoodType?,
        ulyashaMood: MoodType?,
    ) {
        questionJob?.cancel()
        questionJob = viewModelScope.launch {
            _dailyQuestionState.value = AiTextUiState.Loading
            try {
                val result = aiRepository.streamDailyQuestion(
                    lyovaMood = lyovaMood,
                    ulyashaMood = ulyashaMood,
                    previousQuestion = lastQuestion,
                    onChunk = { accumulated ->
                        _dailyQuestionState.value = AiTextUiState.Streaming(accumulated)
                    },
                )
                if (result.isNotBlank()) {
                    lastQuestion = result
                    _dailyQuestionState.value = AiTextUiState.Success(result)
                } else {
                    _dailyQuestionState.value = AiTextUiState.Error("Модель вернула пустой ответ.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Daily question timed out", e)
                _dailyQuestionState.value = AiTextUiState.Error(
                    "Время ожидания истекло. Попробуйте снова.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Daily question failed", e)
                _dailyQuestionState.value = AiTextUiState.Error(
                    e.localizedMessage ?: "Не удалось получить вопрос дня.",
                )
            }
        }
    }

    fun generateDateIdeas(
        wishHint: String,
        preferredCategory: IdeaCategory?,
        existingTitles: List<String>,
    ) {
        ideasJob?.cancel()
        ideasJob = viewModelScope.launch {
            _ideasState.value = AiIdeasUiState.Loading
            try {
                val ideas = aiRepository.generateDateIdeas(
                    wishHint = wishHint,
                    preferredCategory = preferredCategory,
                    existingTitles = existingTitles,
                )
                if (ideas.isNotEmpty()) {
                    _ideasState.value = AiIdeasUiState.Success(ideas)
                } else {
                    _ideasState.value = AiIdeasUiState.Error("Не удалось подобрать идеи. Попробуйте уточнить запрос.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Date ideas generation timed out", e)
                _ideasState.value = AiIdeasUiState.Error(
                    "Подбор идей занял слишком много времени. Попробуйте ещё раз.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Date ideas generation failed", e)
                _ideasState.value = AiIdeasUiState.Error(
                    e.localizedMessage ?: "Не удалось подобрать идеи.",
                )
            }
        }
    }

    fun resetIdeasState() {
        ideasJob?.cancel()
        _ideasState.value = AiIdeasUiState.Idle
    }

    fun generateGameRecommendations(
        moodHint: String,
        preferredPlatform: GamePlatform?,
        coopOnly: Boolean,
        completedGames: List<GameDoc>,
        wishlistGames: List<GameDoc>,
    ) {
        gamesJob?.cancel()
        gamesJob = viewModelScope.launch {
            _gamesState.value = AiGamesUiState.Loading
            try {
                val suggestions = aiRepository.generateGameRecommendations(
                    moodHint = moodHint,
                    preferredPlatform = preferredPlatform,
                    coopOnly = coopOnly,
                    completedGames = completedGames,
                    wishlistGames = wishlistGames,
                )
                if (suggestions.isNotEmpty()) {
                    _gamesState.value = AiGamesUiState.Success(suggestions)
                } else {
                    _gamesState.value = AiGamesUiState.Error("Не удалось подобрать игры. Попробуйте уточнить запрос.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Game recommendations timed out", e)
                _gamesState.value = AiGamesUiState.Error(
                    "Подбор игр занял слишком много времени. Попробуйте ещё раз.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Game recommendations failed", e)
                _gamesState.value = AiGamesUiState.Error(
                    e.localizedMessage ?: "Не удалось подобрать игры.",
                )
            }
        }
    }

    fun resetGameSuggestionsState() {
        gamesJob?.cancel()
        _gamesState.value = AiGamesUiState.Idle
    }
}
