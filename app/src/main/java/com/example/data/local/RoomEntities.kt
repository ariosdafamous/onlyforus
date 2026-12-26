package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.CoupleSpaceDoc
import com.example.data.DateIdeaDoc
import com.example.data.GameDoc
import com.example.data.LoveNoteDoc
import com.example.data.MemoryDoc
import com.example.data.SpecialDateDoc
import com.example.data.UserProfileDoc
import com.example.data.WishlistItemDoc
import com.example.data.migration.PairMigrationState

private fun encodeList(values: List<String>): String =
    values.filter { it.isNotBlank() }.distinct().joinToString(",")

private fun decodeList(raw: String): List<String> =
    raw.split(",").map { it.trim() }.filter { it.isNotBlank() }

@Entity(tableName = "user_profiles")
data class UserProfileEntity(
    @PrimaryKey val userId: String,
    val role: String,
    val coupleId: String?,
    val displayName: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toDoc(): UserProfileDoc = UserProfileDoc(
        id = userId,
        userId = userId,
        role = role,
        coupleId = coupleId,
        displayName = displayName,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

@Entity(tableName = "couple_spaces")
data class CoupleSpaceEntity(
    @PrimaryKey val id: String,
    val ownerUid: String,
    val memberUidsCsv: String,
    val startDateEpochDay: Long?,
    val startDateUpdatedAt: Long,
    val lyovaMood: String?,
    val lyovaStatus: String,
    val lyovaMoodUpdatedAt: Long,
    val ulyashaMood: String?,
    val ulyashaStatus: String,
    val ulyashaMoodUpdatedAt: Long,
    val hugCount: Long,
    val lastHugBy: String?,
    val lastHugAt: Long,
    @ColumnInfo(defaultValue = "'{}'") val hugCountersJson: String = "{}",
    @ColumnInfo(defaultValue = "0") val legacyHugCount: Long = hugCount,
    @ColumnInfo(defaultValue = "0") val helpPingAt: Long = 0L,
    @ColumnInfo(defaultValue = "''") val helpPingMessage: String = "",
    @ColumnInfo(defaultValue = "''") val helpPingError: String = "",
    @ColumnInfo(defaultValue = "0") val helpPingSeenAt: Long = 0L,
    @ColumnInfo(defaultValue = "'default'") val lyovaAvatarKey: String = "default",
    @ColumnInfo(defaultValue = "0") val lyovaAvatarUpdatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "'default'") val ulyashaAvatarKey: String = "default",
    @ColumnInfo(defaultValue = "0") val ulyashaAvatarUpdatedAt: Long = 0L,
    val homePhotoRemoteName: String? = null,
    val homePhotoLocalPath: String? = null,
    @ColumnInfo(defaultValue = "0") val homePhotoUpdatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val homePhotoRevision: Long = 0L,
    @ColumnInfo(defaultValue = "''") val homePhotoAuthorUid: String = "",
    val homePhotoDeletedAt: Long? = null,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    // Local-only marker of the pair-space migration. Never serialized into the cloud snapshot:
    // each device has to prove its own merge independently.
    @ColumnInfo(defaultValue = "NULL") val pairMigrationSourceId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val pairMigrationSourceChecksum: String? = null,
    @ColumnInfo(defaultValue = "0") val pairMigrationCompletedAt: Long = 0L,
    @ColumnInfo(defaultValue = "'NEW'") val pairMigrationState: String = PairMigrationState.NEW,
    @ColumnInfo(defaultValue = "NULL") val pairMigrationTargetInstanceId: String? = null,
) {
    fun toDoc(): CoupleSpaceDoc = CoupleSpaceDoc(
        id = id,
        ownerUid = ownerUid,
        memberUids = decodeList(memberUidsCsv),
        startDateEpochDay = startDateEpochDay,
        startDateUpdatedAt = startDateUpdatedAt,
        lyovaMood = lyovaMood,
        lyovaStatus = lyovaStatus,
        lyovaMoodUpdatedAt = lyovaMoodUpdatedAt,
        ulyashaMood = ulyashaMood,
        ulyashaStatus = ulyashaStatus,
        ulyashaMoodUpdatedAt = ulyashaMoodUpdatedAt,
        hugCount = hugCount,
        lastHugBy = lastHugBy,
        lastHugAt = lastHugAt,
        hugCountersJson = hugCountersJson,
        legacyHugCount = legacyHugCount,
        helpPingAt = helpPingAt,
        helpPingMessage = helpPingMessage,
        helpPingError = helpPingError,
        helpPingSeenAt = helpPingSeenAt,
        lyovaAvatarKey = lyovaAvatarKey,
        lyovaAvatarUpdatedAt = lyovaAvatarUpdatedAt,
        ulyashaAvatarKey = ulyashaAvatarKey,
        ulyashaAvatarUpdatedAt = ulyashaAvatarUpdatedAt,
        homePhotoRemoteName = homePhotoRemoteName,
        homePhotoUpdatedAt = homePhotoUpdatedAt,
        homePhotoRevision = homePhotoRevision,
        homePhotoAuthorUid = homePhotoAuthorUid,
        homePhotoDeletedAt = homePhotoDeletedAt,
        homePhotoLocalPath = homePhotoLocalPath,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun fromDoc(doc: CoupleSpaceDoc): CoupleSpaceEntity = CoupleSpaceEntity(
            id = doc.id,
            ownerUid = doc.ownerUid,
            memberUidsCsv = encodeList(doc.memberUids),
            startDateEpochDay = doc.startDateEpochDay,
            startDateUpdatedAt = doc.startDateUpdatedAt,
            lyovaMood = doc.lyovaMood,
            lyovaStatus = doc.lyovaStatus,
            lyovaMoodUpdatedAt = doc.lyovaMoodUpdatedAt,
            ulyashaMood = doc.ulyashaMood,
            ulyashaStatus = doc.ulyashaStatus,
            ulyashaMoodUpdatedAt = doc.ulyashaMoodUpdatedAt,
            hugCount = doc.hugCount,
            lastHugBy = doc.lastHugBy,
            lastHugAt = doc.lastHugAt,
            hugCountersJson = doc.hugCountersJson,
            legacyHugCount = doc.legacyHugCount,
            helpPingAt = doc.helpPingAt,
            helpPingMessage = doc.helpPingMessage,
            helpPingError = doc.helpPingError,
            helpPingSeenAt = doc.helpPingSeenAt,
            lyovaAvatarKey = doc.lyovaAvatarKey,
            lyovaAvatarUpdatedAt = doc.lyovaAvatarUpdatedAt,
            ulyashaAvatarKey = doc.ulyashaAvatarKey,
            ulyashaAvatarUpdatedAt = doc.ulyashaAvatarUpdatedAt,
            homePhotoRemoteName = doc.homePhotoRemoteName,
            homePhotoLocalPath = doc.homePhotoLocalPath,
            homePhotoUpdatedAt = doc.homePhotoUpdatedAt,
            homePhotoRevision = doc.homePhotoRevision,
            homePhotoAuthorUid = doc.homePhotoAuthorUid,
            homePhotoDeletedAt = doc.homePhotoDeletedAt,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
        )
    }
}

@Entity(tableName = "love_notes")
data class LoveNoteEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val author: String,
    val memberUidsCsv: String,
    val title: String,
    val body: String,
    val category: String,
    val paperTint: String,
    val favorite: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): LoveNoteDoc = LoveNoteDoc(
        id = id,
        authorUid = authorUid,
        author = author,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        body = body,
        category = category,
        paperTint = paperTint,
        favorite = favorite,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: LoveNoteDoc): LoveNoteEntity = LoveNoteEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            author = doc.author,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            body = doc.body,
            category = doc.category,
            paperTint = doc.paperTint,
            favorite = doc.favorite,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "date_ideas")
data class DateIdeaEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val author: String,
    val memberUidsCsv: String,
    val title: String,
    val details: String,
    val category: String,
    val done: Boolean,
    val favorite: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): DateIdeaDoc = DateIdeaDoc(
        id = id,
        authorUid = authorUid,
        author = author,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        details = details,
        category = category,
        done = done,
        favorite = favorite,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: DateIdeaDoc): DateIdeaEntity = DateIdeaEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            author = doc.author,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            details = doc.details,
            category = doc.category,
            done = doc.done,
            favorite = doc.favorite,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "special_dates")
data class SpecialDateEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val memberUidsCsv: String,
    val title: String,
    val epochDay: Long,
    val repeatsYearly: Boolean,
    val iconKey: String,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): SpecialDateDoc = SpecialDateDoc(
        id = id,
        authorUid = authorUid,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        epochDay = epochDay,
        repeatsYearly = repeatsYearly,
        iconKey = iconKey,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: SpecialDateDoc): SpecialDateEntity = SpecialDateEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            epochDay = doc.epochDay,
            repeatsYearly = doc.repeatsYearly,
            iconKey = doc.iconKey,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val author: String,
    val memberUidsCsv: String,
    val title: String,
    val story: String,
    val epochDay: Long,
    val photoRemoteName: String?,
    val localPhotoPath: String?,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): MemoryDoc = MemoryDoc(
        id = id,
        authorUid = authorUid,
        author = author,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        story = story,
        epochDay = epochDay,
        photoRemoteName = photoRemoteName,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: MemoryDoc, localPhotoPath: String?): MemoryEntity = MemoryEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            author = doc.author,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            story = doc.story,
            epochDay = doc.epochDay,
            photoRemoteName = doc.photoRemoteName,
            localPhotoPath = localPhotoPath,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "wishlist_items")
data class WishlistItemEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val ownerPartner: String,
    val memberUidsCsv: String,
    val title: String,
    val notes: String,
    val link: String,
    val priceHint: String,
    val priority: String,
    val purchased: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): WishlistItemDoc = WishlistItemDoc(
        id = id,
        authorUid = authorUid,
        ownerPartner = ownerPartner,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        notes = notes,
        link = link,
        priceHint = priceHint,
        priority = priority,
        purchased = purchased,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: WishlistItemDoc): WishlistItemEntity = WishlistItemEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            ownerPartner = doc.ownerPartner,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            notes = doc.notes,
            link = doc.link,
            priceHint = doc.priceHint,
            priority = doc.priority,
            purchased = doc.purchased,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val id: String,
    val coupleId: String,
    val authorUid: String,
    val addedBy: String,
    val memberUidsCsv: String,
    val title: String,
    val platform: String,
    val genre: String,
    val coop: Boolean,
    val status: String,
    val rating: Int,
    val review: String,
    val completedAt: Long? = null,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    fun toDoc(): GameDoc = GameDoc(
        id = id,
        authorUid = authorUid,
        addedBy = addedBy,
        memberUids = decodeList(memberUidsCsv),
        title = title,
        platform = platform,
        genre = genre,
        coop = coop,
        status = status,
        rating = rating,
        review = review,
        completedAt = completedAt,
        revision = revision,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    companion object {
        fun fromDoc(coupleId: String, doc: GameDoc): GameEntity = GameEntity(
            id = doc.id,
            coupleId = coupleId,
            authorUid = doc.authorUid,
            addedBy = doc.addedBy,
            memberUidsCsv = encodeList(doc.memberUids),
            title = doc.title,
            platform = doc.platform,
            genre = doc.genre,
            coop = doc.coop,
            status = doc.status,
            rating = doc.rating,
            review = doc.review,
            completedAt = doc.completedAt,
            revision = doc.revision,
            createdAt = doc.createdAt,
            updatedAt = doc.updatedAt,
            deletedAt = doc.deletedAt,
        )
    }
}

@Entity(tableName = "pending_sync_ops")
data class PendingSyncOpEntity(
    @PrimaryKey val opId: String,
    val coupleId: String,
    val entityType: String,
    val entityId: String,
    val opType: String,
    val payloadJson: String,
    val photoLocalPath: String? = null,
    val photoRemoteName: String? = null,
    val retryCount: Int = 0,
    val createdAt: Long,
)

@Entity(tableName = "processed_events")
data class ProcessedEventEntity(
    @PrimaryKey val eventId: String,
    val processedAt: Long,
)

@Entity(tableName = "pair_migration_journal")
data class PairMigrationJournalEntity(
    @PrimaryKey val migrationId: String,
    val sourceCoupleId: String,
    val targetCoupleId: String,
    val stage: String,
    val status: String,
    val sourceChecksum: String,
    val notesMerged: Int,
    val ideasMerged: Int,
    val datesMerged: Int,
    val memoriesMerged: Int,
    val wishlistMerged: Int,
    val gamesMerged: Int,
    val conflicts: Int,
    val remappedIds: Int,
    val outboxRewired: Int,
    val mediaPending: Int,
    val lastError: String?,
    val createdAt: Long,
    val updatedAt: Long,
)
