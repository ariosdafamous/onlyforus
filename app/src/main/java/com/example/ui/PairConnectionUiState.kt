package com.example.ui

import com.example.data.Partner

enum class PairConnectionStatus {
    CONNECTED,
    WAITING_FOR_PARTNER,
    NO_FOLDER_ACCESS,
    CHECK_FAILED,
    SYNC_ERROR,
}

data class JoinReplacementPrompt(
    val existingCoupleId: String,
    val targetCoupleId: String,
)

data class JoinPairUiState(
    val isJoining: Boolean = false,
    val isSuccess: Boolean? = null,
    val message: String? = null,
    val coupleId: String? = null,
    val replacementPrompt: JoinReplacementPrompt? = null,
)

data class PairConnectionUiState(
    val isChecking: Boolean = false,
    val status: PairConnectionStatus? = null,
    val folderPath: String = "",
    val folderAvailable: Boolean? = null,
    val coupleJsonReadable: Boolean? = null,
    val coupleJsonValid: Boolean? = null,
    val cloudMemberUids: List<String> = emptyList(),
    val lyovaPresent: Boolean? = null,
    val ulyashaPresent: Boolean? = null,
    val lastSuccessfulCheckAt: Long? = null,
    val checkedAt: Long? = null,
    val errorMessage: String? = null,
    val httpCode: Int? = null,
    val diagnostic: String? = null,
) {
    fun effectiveStatus(syncError: String?): PairConnectionStatus? {
        if (status == PairConnectionStatus.NO_FOLDER_ACCESS || status == PairConnectionStatus.CHECK_FAILED) {
            return status
        }
        if (!syncError.isNullOrBlank()) return PairConnectionStatus.SYNC_ERROR
        return status
    }

    fun effectiveErrorMessage(syncError: String?): String? {
        if (status == PairConnectionStatus.NO_FOLDER_ACCESS || status == PairConnectionStatus.CHECK_FAILED) {
            return errorMessage
        }
        if (!syncError.isNullOrBlank()) return syncError
        return errorMessage
    }
}

fun PairConnectionStatus?.displayText(): String = when (this) {
    PairConnectionStatus.CONNECTED -> "Пара подключена"
    PairConnectionStatus.WAITING_FOR_PARTNER -> "Ожидаем подключения партнёра"
    PairConnectionStatus.NO_FOLDER_ACCESS -> "Нет доступа к общей папке"
    PairConnectionStatus.CHECK_FAILED -> "Не удалось проверить подключение"
    PairConnectionStatus.SYNC_ERROR -> "Ошибка синхронизации"
    null -> "Проверка ещё не выполнялась"
}

fun computePartnerPresence(
    cloudMemberUids: List<String>,
    currentUserId: String,
    activePartner: Partner,
): Pair<Boolean?, Boolean?> {
    val members = cloudMemberUids
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    if (members.isEmpty() || currentUserId !in members) return null to null
    val currentPresent = true
    val otherPresent = members.any { it != currentUserId }
    return when (activePartner) {
        Partner.LYOVA -> currentPresent to otherPresent
        Partner.ULYASHA -> otherPresent to currentPresent
    }
}
