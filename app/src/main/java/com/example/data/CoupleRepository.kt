package com.example.data

import android.content.Context
import android.net.Uri
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.DateIdeaEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.ProcessedEventEntity
import com.example.data.local.SpecialDateEntity
import com.example.data.local.UserProfileEntity
import com.example.data.yandex.YandexDiskClient
import com.example.data.yandex.YandexDiskSyncEngine
import com.example.data.yandex.YandexSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.UUID

class CoupleRepository(
    private val appContext: Context,
    private val dao: OnlyForUsDao,
    val sessionStore: YandexSessionStore,
    private val currentUserId: String,
) {
    private val diskClient = YandexDiskClient(tokenProvider = { sessionStore.getAccessToken() })
    private val syncEngine = YandexDiskSyncEngine(appContext, dao, diskClient, sessionStore)
    private val secureRandom = SecureRandom()
    private val codeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val _syncStatus = MutableStateFlow(
        SyncStatus(
            lastSyncedAt = sessionStore.getLastSyncedAt(),
            sharedFolderPath = sessionStore.getSharedFolderPath(),
        ),
    )
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private fun generateCoupleCode(length: Int = 8): String =
        buildString(length) {
            repeat(length) {
                append(codeAlphabet[secureRandom.nextInt(codeAlphabet.length)])
            }
        }

    // --- Reactive Observers (Offline-First from Room) ---

    fun observeUserProfile(userId: String): Flow<UserProfileDoc?> =
        dao.observeUserProfile(userId).map { it?.toDoc() }

    fun observeCoupleSpace(coupleId: String): Flow<CoupleSpaceDoc?> =
        dao.observeCoupleSpace(coupleId).map { it?.toDoc() }

    fun observeNotes(coupleId: String): Flow<List<LoveNoteDoc>> =
        dao.observeNotes(coupleId).map { list -> list.map { it.toDoc() } }

    fun observeIdeas(coupleId: String): Flow<List<DateIdeaDoc>> =
        dao.observeIdeas(coupleId).map { list -> list.map { it.toDoc() } }

    fun observeSpecialDates(coupleId: String): Flow<List<SpecialDateDoc>> =
        dao.observeSpecialDates(coupleId).map { list -> list.map { it.toDoc() } }

    fun observeMemories(coupleId: String): Flow<List<MemoryEntity>> =
        dao.observeMemories(coupleId)

    fun observePendingOpsCount(coupleId: String): Flow<Int> =
        dao.observePendingOpsCount(coupleId)

    // --- Sync ---

    suspend fun syncNow(coupleId: String): Result<Unit> {
        _syncStatus.update {
            it.copy(
                isSyncing = true,
                lastError = null,
                sharedFolderPath = sessionStore.getSharedFolderPath(),
            )
        }
        val result = syncEngine.syncCoupleSpace(coupleId)
        _syncStatus.update {
            it.copy(
                isSyncing = false,
                lastSyncedAt = sessionStore.getLastSyncedAt(),
                lastError = result.exceptionOrNull()?.let(::friendlyNetworkError),
                isFolderConnected = result.isSuccess,
                sharedFolderPath = sessionStore.getSharedFolderPath(),
            )
        }
        return result
    }

    suspend fun updateSharedFolderPath(coupleId: String, folderPath: String): Result<Unit> {
        val normalized = YandexSessionStore.normalizeDiskFolderPath(folderPath)
        val check = syncEngine.verifySharedFolderAccess(normalized)
        if (check.isFailure) {
            return Result.failure(check.exceptionOrNull() ?: Exception("Не удалось открыть папку на Яндекс Диске"))
        }
        _syncStatus.update { it.copy(sharedFolderPath = normalized, isFolderConnected = true) }
        return syncNow(coupleId)
    }

    // --- Onboarding / Pairing ---

    suspend fun createCoupleSpace(role: Partner, folderPath: String): Result<String> {
        return try {
            val now = System.currentTimeMillis()
            val code = generateCoupleCode()
            val normalizedFolder = YandexSessionStore.normalizeDiskFolderPath(folderPath)
            sessionStore.setSharedFolderPath(normalizedFolder)

            val coupleEntity = CoupleSpaceEntity(
                id = code,
                ownerUid = currentUserId,
                memberUidsCsv = currentUserId,
                startDateEpochDay = null,
                startDateUpdatedAt = 0L,
                lyovaMood = null,
                lyovaStatus = "",
                lyovaMoodUpdatedAt = 0L,
                ulyashaMood = null,
                ulyashaStatus = "",
                ulyashaMoodUpdatedAt = 0L,
                hugCount = 0L,
                lastHugBy = null,
                lastHugAt = 0L,
                revision = 1L,
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertCoupleSpace(coupleEntity)
            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = currentUserId,
                    role = role.name,
                    coupleId = code,
                    displayName = role.displayName,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            enqueueCoupleEvent(code, coupleEntity)
            syncNow(code)
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logAppError(TAG, OperationType.CREATE, "couple", e)
            Result.failure(e)
        }
    }

    suspend fun joinCoupleSpace(rawCode: String, role: Partner, folderPath: String): Result<String> {
        val code = rawCode.trim().uppercase()
        if (!code.matches(Regex("^[A-Z0-9]{6,16}$"))) {
            return Result.failure(IllegalArgumentException("Код должен состоять из 6–16 латинских букв и цифр"))
        }
        return try {
            val now = System.currentTimeMillis()
            val normalizedFolder = YandexSessionStore.normalizeDiskFolderPath(folderPath)
            sessionStore.setSharedFolderPath(normalizedFolder)

            // Check shared folder access & pull existing couple.json if present
            val remoteCheck = diskClient.folderExists(normalizedFolder)
            if (!remoteCheck) {
                return Result.failure(
                    IllegalStateException("Папка «$normalizedFolder» не найдена на вашем Яндекс Диске. Сначала примите приглашение в общую папку."),
                )
            }

            val remoteCoupleRaw = diskClient.downloadText("$normalizedFolder/couple.json")
            val remoteJson = remoteCoupleRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
            val resolvedCoupleId = remoteJson?.optString("id")?.takeIf { it.isNotBlank() } ?: code

            val existingLocal = dao.getCoupleSpace(resolvedCoupleId)
            val members = buildSet {
                existingLocal?.memberUidsCsv?.split(",")?.filter { it.isNotBlank() }?.let(::addAll)
                remoteJson?.optJSONArray("memberUids")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(currentUserId)
            }.joinToString(",")

            val coupleEntity = (existingLocal ?: CoupleSpaceEntity(
                id = resolvedCoupleId,
                ownerUid = remoteJson?.optString("ownerUid").orEmpty().ifBlank { currentUserId },
                memberUidsCsv = members,
                startDateEpochDay = null,
                startDateUpdatedAt = 0L,
                lyovaMood = null,
                lyovaStatus = "",
                lyovaMoodUpdatedAt = 0L,
                ulyashaMood = null,
                ulyashaStatus = "",
                ulyashaMoodUpdatedAt = 0L,
                hugCount = 0L,
                lastHugBy = null,
                lastHugAt = 0L,
                revision = 1L,
                createdAt = now,
                updatedAt = now,
            )).copy(
                memberUidsCsv = members,
                updatedAt = now,
                revision = (existingLocal?.revision ?: remoteJson?.optLong("revision", 0L) ?: 0L) + 1L,
            )

            dao.upsertCoupleSpace(coupleEntity)
            dao.upsertUserProfile(
                UserProfileEntity(
                    userId = currentUserId,
                    role = role.name,
                    coupleId = resolvedCoupleId,
                    displayName = role.displayName,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            enqueueCoupleEvent(resolvedCoupleId, coupleEntity)
            syncNow(resolvedCoupleId)
            Result.success(resolvedCoupleId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logAppError(TAG, OperationType.UPDATE, "join:$code", e)
            Result.failure(Exception(friendlyNetworkError(e), e))
        }
    }

    suspend fun updateRole(role: Partner): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val existing = dao.getUserProfile(currentUserId)
        dao.upsertUserProfile(
            UserProfileEntity(
                userId = currentUserId,
                role = role.name,
                coupleId = existing?.coupleId,
                displayName = role.displayName,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logAppError(TAG, OperationType.UPDATE, "role", e)
        Result.failure(e)
    }

    // --- Couple Space Mutations ---

    suspend fun setStartDate(coupleId: String, epochDay: Long): Result<Unit> = try {
        require(epochDay in -50000L..100000L) { "Недопустимая дата" }
        val now = System.currentTimeMillis()
        val current = dao.getCoupleSpace(coupleId) ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val updated = current.copy(
            startDateEpochDay = epochDay,
            startDateUpdatedAt = now,
            revision = current.revision + 1L,
            updatedAt = now,
        )
        dao.upsertCoupleSpace(updated)
        enqueueCoupleEvent(coupleId, updated)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun updateMood(coupleId: String, partner: Partner, mood: MoodType, status: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val trimmed = status.trim().take(80)
        val current = dao.getCoupleSpace(coupleId) ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val updated = when (partner) {
            Partner.LYOVA -> current.copy(
                lyovaMood = mood.name,
                lyovaStatus = trimmed,
                lyovaMoodUpdatedAt = now,
                revision = current.revision + 1L,
                updatedAt = now,
            )
            Partner.ULYASHA -> current.copy(
                ulyashaMood = mood.name,
                ulyashaStatus = trimmed,
                ulyashaMoodUpdatedAt = now,
                revision = current.revision + 1L,
                updatedAt = now,
            )
        }
        dao.upsertCoupleSpace(updated)
        enqueueCoupleEvent(coupleId, updated)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun sendHug(coupleId: String, sender: Partner): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val current = dao.getCoupleSpace(coupleId) ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val opId = "hug_${UUID.randomUUID()}"
        val updated = current.copy(
            hugCount = current.hugCount + 1L,
            lastHugBy = sender.name,
            lastHugAt = now,
            revision = current.revision + 1L,
            updatedAt = now,
        )
        dao.upsertCoupleSpace(updated)
        dao.markEventProcessed(ProcessedEventEntity(opId, now))
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
            put("data", JSONObject().apply {
                put("sender", sender.name)
                put("lastHugAt", now)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_HUG,
                entityId = coupleId,
                opType = "CREATE",
                payloadJson = payload,
                createdAt = now,
            ),
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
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
    ): Result<Unit> = try {
        val cleanBody = body.trim().take(600)
        require(cleanBody.isNotEmpty()) { "Текст записки не может быть пустым" }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val members = (memberUids + currentUserId).distinct()
        val entity = LoveNoteEntity(
            id = id,
            coupleId = coupleId,
            authorUid = currentUserId,
            author = author.name,
            memberUidsCsv = members.joinToString(","),
            title = title.trim().take(60),
            body = cleanBody,
            category = category.name,
            paperTint = paperTint.name,
            favorite = false,
            revision = 1L,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        dao.upsertNote(entity)
        enqueueNoteEvent(coupleId, "CREATE", entity)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun toggleNoteFavorite(coupleId: String, note: LoveNoteDoc): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getNoteById(note.id) ?: return Result.failure(IllegalStateException("Записка не найдена"))
        val updated = local.copy(
            favorite = !local.favorite,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        dao.upsertNote(updated)
        enqueueNoteEvent(coupleId, "UPDATE", updated)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteNote(coupleId: String, noteId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getNoteById(noteId) ?: return Result.success(Unit)
        val tombstone = local.copy(
            deletedAt = now,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        dao.upsertNote(tombstone)
        enqueueNoteEvent(coupleId, "DELETE", tombstone)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // --- Ideas ---

    suspend fun addIdea(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
        title: String,
        details: String,
        category: IdeaCategory,
    ): Result<Unit> = try {
        val cleanTitle = title.trim().take(80)
        require(cleanTitle.isNotEmpty()) { "Название идеи не может быть пустым" }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val members = (memberUids + currentUserId).distinct()
        val entity = DateIdeaEntity(
            id = id,
            coupleId = coupleId,
            authorUid = currentUserId,
            author = author.name,
            memberUidsCsv = members.joinToString(","),
            title = cleanTitle,
            details = details.trim().take(200),
            category = category.name,
            done = false,
            favorite = false,
            revision = 1L,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        dao.upsertIdea(entity)
        enqueueIdeaEvent(coupleId, "CREATE", entity)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun addStarterIdeasPack(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
    ): Result<Unit> = try {
        val starter = listOf(
            Triple("Пикник на закате с пледом", "Термос с чаем, круассаны и плейлист для двоих", IdeaCategory.DATE),
            Triple("Домашняя пицца и любимый фильм", "Замесить тесто вместе и выбрать кино без телефона", IdeaCategory.HOME),
            Triple("Поездка на выходные к воде", "Прогулка без будильников и завтрак на террасе", IdeaCategory.TRAVEL),
            Triple("Утро в новой кофейне", "Попробовать авторский раф и написать по 3 цели на сезон", IdeaCategory.DATE),
            Triple("Вечер настольных игр при свечах", "Уютный плед, какао и партия на желание", IdeaCategory.HOME),
            Triple("Распечатать общие фото в альбом", "Подписать каждое тёплыми словами на память", IdeaCategory.GIFT),
        )
        val baseTime = System.currentTimeMillis()
        val members = (memberUids + currentUserId).distinct().joinToString(",")
        starter.forEachIndexed { index, (title, details, category) ->
            val ts = baseTime + index
            val entity = DateIdeaEntity(
                id = UUID.randomUUID().toString(),
                coupleId = coupleId,
                authorUid = currentUserId,
                author = author.name,
                memberUidsCsv = members,
                title = title,
                details = details,
                category = category.name,
                done = false,
                favorite = false,
                revision = 1L,
                createdAt = ts,
                updatedAt = ts,
                deletedAt = null,
            )
            dao.upsertIdea(entity)
            enqueueIdeaEvent(coupleId, "CREATE", entity)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun toggleIdeaDone(coupleId: String, idea: DateIdeaDoc): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getIdeaById(idea.id) ?: return Result.failure(IllegalStateException("Идея не найдена"))
        val updated = local.copy(done = !local.done, revision = local.revision + 1L, updatedAt = now)
        dao.upsertIdea(updated)
        enqueueIdeaEvent(coupleId, "UPDATE", updated)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun toggleIdeaFavorite(coupleId: String, idea: DateIdeaDoc): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getIdeaById(idea.id) ?: return Result.failure(IllegalStateException("Идея не найдена"))
        val updated = local.copy(favorite = !local.favorite, revision = local.revision + 1L, updatedAt = now)
        dao.upsertIdea(updated)
        enqueueIdeaEvent(coupleId, "UPDATE", updated)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteIdea(coupleId: String, ideaId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getIdeaById(ideaId) ?: return Result.success(Unit)
        val tombstone = local.copy(deletedAt = now, revision = local.revision + 1L, updatedAt = now)
        dao.upsertIdea(tombstone)
        enqueueIdeaEvent(coupleId, "DELETE", tombstone)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // --- Special Dates ---

    suspend fun addSpecialDate(
        coupleId: String,
        memberUids: List<String>,
        title: String,
        epochDay: Long,
        repeatsYearly: Boolean,
        iconKey: String,
    ): Result<Unit> = try {
        val cleanTitle = title.trim().take(60)
        require(cleanTitle.isNotEmpty()) { "Название события не может быть пустым" }
        val safeIcon = if (iconKey in setOf("HEART", "CAKE", "FLIGHT", "HOME", "STAR")) iconKey else "HEART"
        val now = System.currentTimeMillis()
        val members = (memberUids + currentUserId).distinct()
        val entity = SpecialDateEntity(
            id = UUID.randomUUID().toString(),
            coupleId = coupleId,
            authorUid = currentUserId,
            memberUidsCsv = members.joinToString(","),
            title = cleanTitle,
            epochDay = epochDay,
            repeatsYearly = repeatsYearly,
            iconKey = safeIcon,
            revision = 1L,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        dao.upsertSpecialDate(entity)
        enqueueDateEvent(coupleId, "CREATE", entity)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteSpecialDate(coupleId: String, dateId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getSpecialDateById(dateId) ?: return Result.success(Unit)
        val tombstone = local.copy(deletedAt = now, revision = local.revision + 1L, updatedAt = now)
        dao.upsertSpecialDate(tombstone)
        enqueueDateEvent(coupleId, "DELETE", tombstone)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // --- Memories (metadata + photo synced to Yandex Disk media/) ---

    suspend fun addMemory(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
        title: String,
        story: String,
        epochDay: Long,
        photoUri: Uri?,
    ): Result<Unit> = try {
        val cleanTitle = title.trim().take(80)
        require(cleanTitle.isNotEmpty()) { "Название момента не может быть пустым" }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val remotePhotoName = if (photoUri != null) "mem_$id.jpg" else null
        val localPhotoPath = if (photoUri != null && remotePhotoName != null) {
            persistPhotoLocally(photoUri, remotePhotoName)
        } else {
            null
        }
        val members = (memberUids + currentUserId).distinct()
        val entity = MemoryEntity(
            id = id,
            coupleId = coupleId,
            authorUid = currentUserId,
            author = author.name,
            memberUidsCsv = members.joinToString(","),
            title = cleanTitle,
            story = story.trim().take(600),
            epochDay = epochDay,
            photoRemoteName = if (localPhotoPath != null) remotePhotoName else null,
            localPhotoPath = localPhotoPath,
            revision = 1L,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        dao.upsertMemory(entity)
        enqueueMemoryEvent(coupleId, "CREATE", entity)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteMemory(coupleId: String, memoryId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getMemoryById(memoryId) ?: return Result.success(Unit)
        local.localPhotoPath?.let { path ->
            withContext(Dispatchers.IO) { runCatching { File(path).delete() } }
        }
        val tombstone = local.copy(
            localPhotoPath = null,
            deletedAt = now,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        dao.upsertMemory(tombstone)
        enqueueMemoryEvent(coupleId, "DELETE", tombstone)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun persistPhotoLocally(uri: Uri, fileName: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(appContext.filesDir, "memories").apply { mkdirs() }
            val dest = File(dir, fileName)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            } ?: return@withContext null
            dest.absolutePath
        }.getOrNull()
    }

    // --- Event Queue Helpers ---

    private suspend fun enqueueCoupleEvent(coupleId: String, entity: CoupleSpaceEntity) {
        val opId = "couple_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_COUPLE)
            put("data", JSONObject(YandexDiskSyncEngine.serializeCoupleSnapshot(entity)))
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_COUPLE,
                entityId = coupleId,
                opType = "UPSERT",
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private suspend fun enqueueNoteEvent(coupleId: String, opType: String, entity: LoveNoteEntity) {
        val opId = "note_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_NOTE)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("author", entity.author)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("body", entity.body)
                put("category", entity.category)
                put("paperTint", entity.paperTint)
                put("favorite", entity.favorite)
                put("revision", entity.revision)
                put("createdAt", entity.createdAt)
                put("updatedAt", entity.updatedAt)
                if (entity.deletedAt == null) put("deletedAt", JSONObject.NULL) else put("deletedAt", entity.deletedAt)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_NOTE,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private suspend fun enqueueIdeaEvent(coupleId: String, opType: String, entity: DateIdeaEntity) {
        val opId = "idea_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_IDEA)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("author", entity.author)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("details", entity.details)
                put("category", entity.category)
                put("done", entity.done)
                put("favorite", entity.favorite)
                put("revision", entity.revision)
                put("createdAt", entity.createdAt)
                put("updatedAt", entity.updatedAt)
                if (entity.deletedAt == null) put("deletedAt", JSONObject.NULL) else put("deletedAt", entity.deletedAt)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_IDEA,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private suspend fun enqueueDateEvent(coupleId: String, opType: String, entity: SpecialDateEntity) {
        val opId = "date_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_DATE)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("epochDay", entity.epochDay)
                put("repeatsYearly", entity.repeatsYearly)
                put("iconKey", entity.iconKey)
                put("revision", entity.revision)
                put("createdAt", entity.createdAt)
                put("updatedAt", entity.updatedAt)
                if (entity.deletedAt == null) put("deletedAt", JSONObject.NULL) else put("deletedAt", entity.deletedAt)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_DATE,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private suspend fun enqueueMemoryEvent(coupleId: String, opType: String, entity: MemoryEntity) {
        val opId = "mem_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_MEMORY)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("author", entity.author)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("story", entity.story)
                put("epochDay", entity.epochDay)
                if (entity.photoRemoteName == null) put("photoRemoteName", JSONObject.NULL)
                else put("photoRemoteName", entity.photoRemoteName)
                put("revision", entity.revision)
                put("createdAt", entity.createdAt)
                put("updatedAt", entity.updatedAt)
                if (entity.deletedAt == null) put("deletedAt", JSONObject.NULL) else put("deletedAt", entity.deletedAt)
            })
        }.toString()
        dao.enqueueOp(
            PendingSyncOpEntity(
                opId = opId,
                coupleId = coupleId,
                entityType = YandexDiskSyncEngine.ENTITY_MEMORY,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                photoLocalPath = if (opType == "CREATE") entity.localPhotoPath else null,
                photoRemoteName = if (opType == "CREATE") entity.photoRemoteName else null,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private fun csvToJsonArray(csv: String): JSONArray =
        JSONArray(csv.split(",").map { it.trim() }.filter { it.isNotBlank() })

    private companion object {
        const val TAG = "CoupleRepository"
    }
}
