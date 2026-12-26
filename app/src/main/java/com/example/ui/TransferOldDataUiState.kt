package com.example.ui

enum class TransferOldDataStatus {
    IDLE,
    MIGRATING,
    CONNECTING,
    COMPLETED,
    ERROR,
}

data class TransferOldDataUiState(
    val status: TransferOldDataStatus = TransferOldDataStatus.IDLE,
    val message: String = "",
) {
    val isRunning: Boolean
        get() = status == TransferOldDataStatus.MIGRATING ||
            status == TransferOldDataStatus.CONNECTING

    val isCompleted: Boolean
        get() = status == TransferOldDataStatus.COMPLETED

    val isError: Boolean
        get() = status == TransferOldDataStatus.ERROR
}
