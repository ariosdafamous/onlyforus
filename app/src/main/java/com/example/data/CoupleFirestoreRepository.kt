package com.example.data

import android.content.Context
import android.net.Uri
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.UUID

class CoupleFirestoreRepository(
    private val db: FirebaseFirestore,
    private val appContext: Context,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private val photoPrefs = appContext.getSharedPreferences("memory_photos_v1", Context.MODE_PRIVATE)
    private val codeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val secureRandom = SecureRandom()

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun getLocalPhotoPath(memoryId: String): String? =
        photoPrefs.getString(memoryId, null)?.takeIf { File(it).exists() }

    private fun saveLocalPhotoPath(memoryId: String, path: String?) {
        val editor = photoPrefs.edit()
        if (path == null) editor.remove(memoryId) else editor.putString(memoryId, path)
        editor.apply()
    }

    private fun generateCoupleCode(length: Int = 8): String =
        buildString(length) {
            repeat(length) {
                append(codeAlphabet[secureRandom.nextInt(codeAlphabet.length)])
            }
        }

    // --- Real-time Observers ---

    fun observeUserProfile(userId: String): Flow<UserProfileDoc?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.GET, path)
                    throw error
                },
        )
    }

    fun observeCoupleSpace(coupleId: String, userId: String): Flow<CoupleSpaceDoc?> = flow {
        val path = "couples/$coupleId"
        emitAll(
            db.collection("couples").document(coupleId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(CoupleSpaceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.GET, path)
                    throw error
                },
        )
    }

    fun observeNotes(coupleId: String, userId: String): Flow<List<LoveNoteDoc>> = flow {
        val path = "couples/$coupleId/notes"
        emitAll(
            db.collection("couples").document(coupleId).collection("notes")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(LoveNoteDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                },
        )
    }

    fun observeIdeas(coupleId: String, userId: String): Flow<List<DateIdeaDoc>> = flow {
        val path = "couples/$coupleId/ideas"
        emitAll(
            db.collection("couples").document(coupleId).collection("ideas")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(DateIdeaDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareBy<DateIdeaDoc> { it.done }
                                .thenByDescending { it.favorite }
                                .thenByDescending { it.createdAt?.toDate()?.time ?: 0L },
                        )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                },
        )
    }

    fun observeSpecialDates(coupleId: String, userId: String): Flow<List<SpecialDateDoc>> = flow {
        val path = "couples/$coupleId/specialDates"
        emitAll(
            db.collection("couples").document(coupleId).collection("specialDates")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(SpecialDateDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                },
        )
    }

    fun observeMemories(coupleId: String, userId: String): Flow<List<MemoryDoc>> = flow {
        val path = "couples/$coupleId/memories"
        emitAll(
            db.collection("couples").document(coupleId).collection("memories")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(MemoryDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<MemoryDoc> { it.epochDay }
                                .thenByDescending { it.createdAt?.toDate()?.time ?: 0L },
                        )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                },
        )
    }

    private fun logStreamErrorIfActive(
        error: Throwable,
        expectedUid: String,
        op: OperationType,
        path: String,
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: error
        if (auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
    }

    // --- Onboarding / Pairing ---

    suspend fun createCoupleSpace(role: Partner): Result<String> {
        var path = "couples"
        return try {
            val uid = requireUserId()
            val code = generateCoupleCode()
            path = "couples/$code"
            val couplePayload = mapOf(
                "ownerUid" to uid,
                "memberUids" to listOf(uid),
                "lyovaStatus" to "",
                "lyovaMoodUpdatedAt" to 0L,
                "ulyashaStatus" to "",
                "ulyashaMoodUpdatedAt" to 0L,
                "hugCount" to 0L,
                "lastHugAt" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.collection("couples").document(code).set(couplePayload).await()
            upsertUserProfile(uid = uid, role = role, coupleId = code)
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinCoupleSpace(rawCode: String, role: Partner): Result<String> {
        val code = rawCode.trim().uppercase()
        if (!code.matches(Regex("^[A-Z0-9]{6,16}$"))) {
            return Result.failure(IllegalArgumentException("Код должен состоять из 6–16 латинских букв и цифр"))
        }
        val path = "couples/$code"
        return try {
            val uid = requireUserId()
            db.collection("couples").document(code).update(
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            upsertUserProfile(uid = uid, role = role, coupleId = code)
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private suspend fun upsertUserProfile(uid: String, role: Partner, coupleId: String) {
        val userRef = db.collection("users").document(uid)
        val existing = userRef.get().await()
        if (existing.exists()) {
            userRef.update(
                mapOf(
                    "role" to role.name,
                    "displayName" to role.displayName,
                    "coupleId" to coupleId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        } else {
            val payload = mapOf(
                "userId" to uid,
                "role" to role.name,
                "displayName" to role.displayName,
                "coupleId" to coupleId,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            userRef.set(payload).await()
        }
    }

    suspend fun updateRole(role: Partner): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Не выполнен вход"))
        val path = "users/$uid"
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "role" to role.name,
                    "displayName" to role.displayName,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun backfillPartnerMembership(
        coupleId: String,
        targetMemberUids: List<String>,
        notes: List<LoveNoteDoc>,
        ideas: List<DateIdeaDoc>,
        dates: List<SpecialDateDoc>,
        memories: List<MemoryDoc>,
    ) {
        if (targetMemberUids.size < 2) return
        val uid = auth.currentUser?.uid ?: return
        if (uid !in targetMemberUids) return
        val targetSet = targetMemberUids.toSet()
        try {
            val coupleRef = db.collection("couples").document(coupleId)
            val updates = mutableListOf<Pair<String, String>>()
            notes.filter { it.memberUids.toSet() != targetSet }.forEach { updates += "notes" to it.id }
            ideas.filter { it.memberUids.toSet() != targetSet }.forEach { updates += "ideas" to it.id }
            dates.filter { it.memberUids.toSet() != targetSet }.forEach { updates += "specialDates" to it.id }
            memories.filter { it.memberUids.toSet() != targetSet }.forEach { updates += "memories" to it.id }
            updates.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { (col, id) ->
                    if (id.isNotBlank()) {
                        batch.update(
                            coupleRef.collection(col).document(id),
                            mapOf(
                                "memberUids" to targetMemberUids,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                    }
                }
                batch.commit().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "couples/$coupleId")
        }
    }

    // --- Couple Space Mutations ---

    suspend fun setStartDate(coupleId: String, epochDay: Long): Result<Unit> {
        val path = "couples/$coupleId"
        return try {
            requireUserId()
            require(epochDay in -50000L..100000L) { "Недопустимая дата" }
            db.collection("couples").document(coupleId).update(
                mapOf(
                    "startDateEpochDay" to epochDay,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMood(coupleId: String, partner: Partner, mood: MoodType, status: String): Result<Unit> {
        val path = "couples/$coupleId"
        return try {
            requireUserId()
            val now = System.currentTimeMillis()
            val trimmed = status.trim().take(80)
            val fields = when (partner) {
                Partner.LYOVA -> mapOf(
                    "lyovaMood" to mood.name,
                    "lyovaStatus" to trimmed,
                    "lyovaMoodUpdatedAt" to now,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                Partner.ULYASHA -> mapOf(
                    "ulyashaMood" to mood.name,
                    "ulyashaStatus" to trimmed,
                    "ulyashaMoodUpdatedAt" to now,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            }
            db.collection("couples").document(coupleId).update(fields).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendHug(coupleId: String, sender: Partner): Result<Unit> {
        val path = "couples/$coupleId"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).update(
                mapOf(
                    "hugCount" to FieldValue.increment(1L),
                    "lastHugBy" to sender.name,
                    "lastHugAt" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Notes ---

    suspend fun addNote(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
        title: String,
        body: String,
        category: NoteCategory,
        paperTint: NotePaperTint,
    ): Result<Unit> {
        val path = "couples/$coupleId/notes"
        return try {
            val uid = requireUserId()
            val cleanBody = body.trim().take(600)
            require(cleanBody.isNotEmpty()) { "Текст записки не может быть пустым" }
            val members = if (uid in memberUids) memberUids else listOf(uid)
            val payload = mapOf(
                "authorUid" to uid,
                "author" to author.name,
                "memberUids" to members,
                "title" to title.trim().take(60),
                "body" to cleanBody,
                "category" to category.name,
                "paperTint" to paperTint.name,
                "favorite" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.collection("couples").document(coupleId).collection("notes").document().set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleNoteFavorite(coupleId: String, note: LoveNoteDoc): Result<Unit> {
        val path = "couples/$coupleId/notes/${note.id}"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("notes").document(note.id).update(
                mapOf(
                    "favorite" to !note.favorite,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteNote(coupleId: String, noteId: String): Result<Unit> {
        val path = "couples/$coupleId/notes/$noteId"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("notes").document(noteId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Ideas ---

    suspend fun addIdea(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
        title: String,
        details: String,
        category: IdeaCategory,
    ): Result<Unit> {
        val path = "couples/$coupleId/ideas"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(80)
            require(cleanTitle.isNotEmpty()) { "Название идеи не может быть пустым" }
            val members = if (uid in memberUids) memberUids else listOf(uid)
            val payload = mapOf(
                "authorUid" to uid,
                "author" to author.name,
                "memberUids" to members,
                "title" to cleanTitle,
                "details" to details.trim().take(200),
                "category" to category.name,
                "done" to false,
                "favorite" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.collection("couples").document(coupleId).collection("ideas").document().set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun addStarterIdeasPack(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
    ): Result<Unit> {
        val path = "couples/$coupleId/ideas"
        return try {
            val uid = requireUserId()
            val members = if (uid in memberUids) memberUids else listOf(uid)
            val starter = listOf(
                Triple("Пикник на закате с пледом", "Термос с чаем, круассаны и плейлист для двоих", IdeaCategory.DATE),
                Triple("Домашняя пицца и любимый фильм", "Замесить тесто вместе и выбрать кино без телефона", IdeaCategory.HOME),
                Triple("Поездка на выходные к воде", "Прогулка без будильников и завтрак на террасе", IdeaCategory.TRAVEL),
                Triple("Утро в новой кофейне", "Попробовать авторский раф и написать по 3 цели на сезон", IdeaCategory.DATE),
                Triple("Вечер настольных игр при свечах", "Уютный плед, какао и партия на желание", IdeaCategory.HOME),
                Triple("Распечатать общие фото в альбом", "Подписать каждое тёплыми словами на память", IdeaCategory.GIFT),
            )
            val batch = db.batch()
            val col = db.collection("couples").document(coupleId).collection("ideas")
            starter.forEach { (title, details, category) ->
                batch.set(
                    col.document(),
                    mapOf(
                        "authorUid" to uid,
                        "author" to author.name,
                        "memberUids" to members,
                        "title" to title,
                        "details" to details,
                        "category" to category.name,
                        "done" to false,
                        "favorite" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleIdeaDone(coupleId: String, idea: DateIdeaDoc): Result<Unit> {
        val path = "couples/$coupleId/ideas/${idea.id}"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("ideas").document(idea.id).update(
                mapOf(
                    "done" to !idea.done,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleIdeaFavorite(coupleId: String, idea: DateIdeaDoc): Result<Unit> {
        val path = "couples/$coupleId/ideas/${idea.id}"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("ideas").document(idea.id).update(
                mapOf(
                    "favorite" to !idea.favorite,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteIdea(coupleId: String, ideaId: String): Result<Unit> {
        val path = "couples/$coupleId/ideas/$ideaId"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("ideas").document(ideaId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Special Dates ---

    suspend fun addSpecialDate(
        coupleId: String,
        memberUids: List<String>,
        title: String,
        epochDay: Long,
        repeatsYearly: Boolean,
        iconKey: String,
    ): Result<Unit> {
        val path = "couples/$coupleId/specialDates"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(60)
            require(cleanTitle.isNotEmpty()) { "Название события не может быть пустым" }
            val safeIcon = if (iconKey in setOf("HEART", "CAKE", "FLIGHT", "HOME", "STAR")) iconKey else "HEART"
            val members = if (uid in memberUids) memberUids else listOf(uid)
            val payload = mapOf(
                "authorUid" to uid,
                "memberUids" to members,
                "title" to cleanTitle,
                "epochDay" to epochDay,
                "repeatsYearly" to repeatsYearly,
                "iconKey" to safeIcon,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.collection("couples").document(coupleId).collection("specialDates").document().set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteSpecialDate(coupleId: String, dateId: String): Result<Unit> {
        val path = "couples/$coupleId/specialDates/$dateId"
        return try {
            requireUserId()
            db.collection("couples").document(coupleId).collection("specialDates").document(dateId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Memories (metadata synced to Firestore; optional photo kept locally) ---

    suspend fun addMemory(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
        title: String,
        story: String,
        epochDay: Long,
        photoUri: Uri?,
    ): Result<Unit> {
        val path = "couples/$coupleId/memories"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(80)
            require(cleanTitle.isNotEmpty()) { "Название момента не может быть пустым" }
            val members = if (uid in memberUids) memberUids else listOf(uid)
            val docRef = db.collection("couples").document(coupleId).collection("memories").document()
            val localPath = photoUri?.let { persistPhotoLocally(it) }
            val payload = mapOf(
                "authorUid" to uid,
                "author" to author.name,
                "memberUids" to members,
                "title" to cleanTitle,
                "story" to story.trim().take(600),
                "epochDay" to epochDay,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            if (localPath != null) saveLocalPhotoPath(docRef.id, localPath)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(coupleId: String, memoryId: String): Result<Unit> {
        val path = "couples/$coupleId/memories/$memoryId"
        return try {
            requireUserId()
            getLocalPhotoPath(memoryId)?.let { localPath ->
                withContext(Dispatchers.IO) { runCatching { File(localPath).delete() } }
            }
            saveLocalPhotoPath(memoryId, null)
            db.collection("couples").document(coupleId).collection("memories").document(memoryId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private suspend fun persistPhotoLocally(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(appContext.filesDir, "memories").apply { mkdirs() }
            val dest = File(dir, "mem_${UUID.randomUUID()}.jpg")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            } ?: return@withContext null
            dest.absolutePath
        }.getOrNull()
    }
}
