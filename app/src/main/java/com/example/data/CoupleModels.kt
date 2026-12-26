package com.example.data

data class UserProfileDoc(
    val id: String = "",
    val userId: String = "",
    val role: String = Partner.LYOVA.name,
    val coupleId: String? = null,
    val displayName: String = Partner.LYOVA.displayName,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

data class DiscoveredCoupleSpace(
    val code: String,
    val folderPath: String,
    val ownerUid: String? = null,
    val memberUids: List<String> = emptyList(),
    val isOwnedByCurrentUser: Boolean = false,
)

data class DiscoveryIssue(
    val path: String? = null,
    val httpCode: Int? = null,
    val errorCode: String? = null,
    val diagnostic: String,
)

data class CoupleDiscoveryOutcome(
    val spaces: List<DiscoveredCoupleSpace> = emptyList(),
    val issues: List<DiscoveryIssue> = emptyList(),
) {
    val isComplete: Boolean
        get() = issues.isEmpty()
}

data class CoupleSpaceDoc(
    val id: String = "",
    val ownerUid: String = "",
    val memberUids: List<String> = emptyList(),
    val startDateEpochDay: Long? = null,
    val startDateUpdatedAt: Long = 0L,
    val lyovaMood: String? = null,
    val lyovaStatus: String = "",
    val lyovaMoodUpdatedAt: Long = 0L,
    val ulyashaMood: String? = null,
    val ulyashaStatus: String = "",
    val ulyashaMoodUpdatedAt: Long = 0L,
    val hugCount: Long = 0L,
    val lastHugBy: String? = null,
    val lastHugAt: Long = 0L,
    val hugCountersJson: String = "{}",
    val legacyHugCount: Long = hugCount,
    val helpPingAt: Long = 0L,
    val helpPingMessage: String = "",
    val helpPingError: String = "",
    val helpPingSeenAt: Long = 0L,
    val lyovaAvatarKey: String = "default",
    val lyovaAvatarUpdatedAt: Long = 0L,
    val ulyashaAvatarKey: String = "default",
    val ulyashaAvatarUpdatedAt: Long = 0L,
    val homePhotoRemoteName: String? = null,
    val homePhotoUpdatedAt: Long = 0L,
    val homePhotoRevision: Long = 0L,
    val homePhotoAuthorUid: String = "",
    val homePhotoDeletedAt: Long? = null,
    val homePhotoLocalPath: String? = null,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

data class LoveNoteDoc(
    val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val body: String = "",
    val category: String = NoteCategory.COMPLIMENT.name,
    val paperTint: String = NotePaperTint.CREAM.name,
    val favorite: Boolean = false,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class DateIdeaDoc(
    val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val details: String = "",
    val category: String = IdeaCategory.DATE.name,
    val done: Boolean = false,
    val favorite: Boolean = false,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class SpecialDateDoc(
    val id: String = "",
    val authorUid: String = "",
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val epochDay: Long = 0L,
    val repeatsYearly: Boolean = true,
    val iconKey: String = "HEART",
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class MemoryDoc(
    val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val story: String = "",
    val epochDay: Long = 0L,
    val photoRemoteName: String? = null,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class WishlistItemDoc(
    val id: String = "",
    val authorUid: String = "",
    val ownerPartner: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val notes: String = "",
    val link: String = "",
    val priceHint: String = "",
    val priority: String = WishlistPriority.NORMAL.name,
    val purchased: Boolean = false,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class GameDoc(
    val id: String = "",
    val authorUid: String = "",
    val addedBy: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val platform: String = GamePlatform.PC.name,
    val genre: String = "",
    val coop: Boolean = true,
    val status: String = GameStatus.WANT_TO_PLAY.name,
    val rating: Int = 0,
    val review: String = "",
    val completedAt: Long? = null,
    val revision: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

sealed interface JoinCoupleOutcome {
    data class Success(val coupleId: String) : JoinCoupleOutcome
    data class ReplacementRequired(
        val existingCoupleId: String,
        val targetCoupleId: String,
    ) : JoinCoupleOutcome
    data class Failure(
        val message: String,
        val cause: Throwable? = null,
    ) : JoinCoupleOutcome
}

enum class PairConnectionFailure {
    NONE,
    NO_FOLDER_ACCESS,
    CHECK_FAILED,
}

data class PairConnectionCheckResult(
    val folderPath: String = "",
    val folderAvailable: Boolean? = null,
    val coupleJsonReadable: Boolean? = null,
    val coupleJsonValid: Boolean? = null,
    val cloudMemberUids: List<String> = emptyList(),
    val failure: PairConnectionFailure = PairConnectionFailure.NONE,
    val httpCode: Int? = null,
    val errorMessage: String? = null,
    val diagnostic: String? = null,
    val checkedAt: Long = 0L,
)

data class SyncStatus(
    val isSyncing: Boolean = false,
    val pendingOpsCount: Int = 0,
    val lastSyncedAt: Long = 0L,
    val lastError: String? = null,
    val sharedFolderPath: String = "disk:/OnlyForUs",
    val isFolderConnected: Boolean = false,
    val isNetworkAvailable: Boolean = true,
)
