package com.example.ui

import com.example.data.migration.MigrationJournal

/** Состояние запуска переноса данных между локальными пространствами пары. */
data class PairMigrationUiState(
    val isRunning: Boolean,
    val stage: String?,
    val message: String,
    val journal: MigrationJournal?,
)
