package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfileDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = Partner.LYOVA.name,
    val coupleId: String? = null,
    val displayName: String = Partner.LYOVA.displayName,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CoupleSpaceDoc(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val memberUids: List<String> = emptyList(),
    val startDateEpochDay: Long? = null,
    val lyovaMood: String? = null,
    val lyovaStatus: String = "",
    val lyovaMoodUpdatedAt: Long = 0L,
    val ulyashaMood: String? = null,
    val ulyashaStatus: String = "",
    val ulyashaMoodUpdatedAt: Long = 0L,
    val hugCount: Long = 0L,
    val lastHugBy: String? = null,
    val lastHugAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class LoveNoteDoc(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val body: String = "",
    val category: String = NoteCategory.COMPLIMENT.name,
    val paperTint: String = NotePaperTint.CREAM.name,
    val favorite: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class DateIdeaDoc(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val details: String = "",
    val category: String = IdeaCategory.DATE.name,
    val done: Boolean = false,
    val favorite: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SpecialDateDoc(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val epochDay: Long = 0L,
    val repeatsYearly: Boolean = true,
    val iconKey: String = "HEART",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class MemoryDoc(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val author: String = Partner.LYOVA.name,
    val memberUids: List<String> = emptyList(),
    val title: String = "",
    val story: String = "",
    val epochDay: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)
