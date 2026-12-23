package com.example.data

/**
 * Local-only inventory used before moving data between couple spaces.
 * Counts include soft-deleted records so migration planning cannot hide tombstones.
 */
data class CoupleDataInventory(
    val coupleId: String,
    val notes: Int,
    val ideas: Int,
    val specialDates: Int,
    val memories: Int,
    val wishlistItems: Int,
    val games: Int,
    val pendingOperations: Int,
    val pendingPhotoOperations: Int,
    val unavailableBackupPhotos: Int,
    val attributedHugCount: Long,
    val legacyHugCount: Long,
    val hugCountersJson: String = "{}",
) {
    val lyovaHugs: Long
        get() = HugCounterState.count(hugCountersJson, Partner.LYOVA)

    val ulyashaHugs: Long
        get() = HugCounterState.count(hugCountersJson, Partner.ULYASHA)

    val totalRecords: Int
        get() = notes + ideas + specialDates + memories + wishlistItems + games
}
