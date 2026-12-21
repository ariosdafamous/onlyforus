package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.CoupleSpaceDoc
import com.example.data.DateIdeaDoc
import com.example.data.LoveNoteDoc
import com.example.data.MemoryDoc
import com.example.data.SpecialDateDoc
import com.example.data.UserProfileDoc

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
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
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
