package com.example.ui

import com.example.data.DiscoveredCoupleSpace
import com.example.data.DiscoveryIssue

data class OnboardingPairDiscoveryUiState(
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val availablePairs: List<DiscoveredCoupleSpace> = emptyList(),
    val errorMessage: String? = null,
    val errorHttpCode: Int? = null,
    val errorDiagnostic: String? = null,
    val issues: List<DiscoveryIssue> = emptyList(),
    val warningMessage: String? = null,
    val isPromptDismissed: Boolean = false,
) {
    val isInitialSearchPending: Boolean
        get() = !hasSearched

    val shouldShowPrompt: Boolean
        get() = hasSearched && availablePairs.isNotEmpty() && !isPromptDismissed
}
