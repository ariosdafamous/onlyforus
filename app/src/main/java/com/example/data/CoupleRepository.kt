package com.example.data

import android.content.Context
import androidx.room.withTransaction
import android.net.Uri
import com.example.data.PartnerAvatars
import com.example.data.backup.CoupleBackupManager
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.DateIdeaEntity
import com.example.data.local.GameEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.ProcessedEventEntity
import com.example.data.local.SpecialDateEntity
import com.example.data.local.UserProfileEntity
import com.example.data.local.WishlistItemEntity
import com.example.data.yandex.CoupleSyncScheduler
import com.example.data.yandex.YandexDiskClient
import com.example.data.yandex.YandexAccessTokenProvider
import com.example.data.yandex.YandexOAuthClient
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
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import com.example.data.migration.PairMigrationResult
import com.example.data.migration.PairMigrationState
import com.example.data.migration.PairSpaceMigrator

class CoupleRepository(
    private val appContext: Context,
    private val dao: OnlyForUsDao,
    val sessionStore: YandexSessionStore,
    private val currentUserId: String,
    private val database: OnlyForUsDatabase = OnlyForUsDatabase.getInstance(appContext),
    private val accessTokenProvider: YandexAccessTokenProvider =
        YandexAccessTokenProvider(sessionStore, YandexOAuthClient(appContext)),
    private val diskClient: YandexDiskClient =
        YandexDiskClient(tokenProvider = { accessTokenProvider.getAccessToken() }),
    private val syncEngine: YandexDiskSyncEngine =
        YandexDiskSyncEngine(appContext, dao, diskClient, sessionStore),
    private val backgroundSyncEnqueuer: (String) -> Unit =
        { CoupleSyncScheduler.enqueue(appContext, it) },
    private val backgroundSyncCanceller: (String) -> Unit =
        { CoupleSyncScheduler.cancel(appContext, it) },
) {
    private val backupManager = CoupleBackupManager(appContext, database)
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

    fun observeWishlistItems(coupleId: String): Flow<List<WishlistItemDoc>> =
        dao.observeWishlistItems(coupleId).map { list -> list.map { it.toDoc() } }

    fun observeGames(coupleId: String): Flow<List<GameDoc>> =
        dao.observeGames(coupleId).map { list -> list.map { it.toDoc() } }

    fun observePendingOpsCount(coupleId: String): Flow<Int> =
        dao.observePendingOpsCount(coupleId)

    // --- Sync ---

    fun enqueueBackgroundSync(coupleId: String) {
        backgroundSyncEnqueuer(coupleId)
    }

    fun cancelBackgroundSync(coupleId: String) {
        backgroundSyncCanceller(coupleId)
    }

    suspend fun exportBackup(uri: Uri): Result<Unit> = backupManager.exportTo(uri)

    suspend fun restoreBackup(uri: Uri): Result<Unit> {
        val result = backupManager.restoreFrom(uri)
        if (result.isSuccess) {
            dao.getUserProfile(currentUserId)?.coupleId?.takeIf { it.isNotBlank() }?.let {
                enqueueBackgroundSync(it)
            }
        }
        return result
    }

    suspend fun syncNow(coupleId: String): Result<Unit> {
        _syncStatus.update {
            it.copy(
                isSyncing = true,
                lastError = null,
                sharedFolderPath = sessionStore.getSharedFolderPath(),
            )
        }
        val result = try {
            syncEngine.syncCoupleSpace(coupleId)
        } catch (error: CancellationException) {
            _syncStatus.update { it.copy(isSyncing = false) }
            throw error
        }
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
        val check = syncEngine.verifySharedFolderAccess(normalized, coupleId)
        if (check.isFailure) {
            return Result.failure(check.exceptionOrNull() ?: Exception("Не удалось открыть общую папку"))
        }
        if (check.getOrNull() != true) {
            return Result.failure(
                IllegalStateException("Не удалось открыть общую папку. Проверьте путь к папке или попробуйте найти её автоматически."),
            )
        }
        _syncStatus.update { it.copy(sharedFolderPath = normalized, isFolderConnected = true) }
        enqueueBackgroundSync(coupleId)
        return syncNow(coupleId)
    }

    suspend fun discoverAccessibleCoupleSpaces(): Result<List<DiscoveredCoupleSpace>> =
        discoverAccessibleCoupleSpacesDetailed().map { it.spaces }

    suspend fun discoverAccessibleCoupleSpacesDetailed(): Result<CoupleDiscoveryOutcome> =
        syncEngine.discoverAccessibleCoupleSpacesDetailed().map { outcome ->
            outcome.copy(
                spaces = outcome.spaces.map { space ->
                    space.copy(isOwnedByCurrentUser = space.ownerUid == currentUserId)
                },
            )
        }

    /**
     * Read-only cloud validation for the pair settings screen. It checks only
     * the currently configured folder, reads couple.json directly from Yandex
     * Disk and never writes local storage or changes the session folder.
     */
    suspend fun checkPairConnection(coupleId: String): PairConnectionCheckResult =
        withContext(Dispatchers.IO) {
            val checkedAt = System.currentTimeMillis()
            val normalizedId = coupleId.trim().uppercase()
            val folderPath = YandexSessionStore.normalizeDiskFolderPath(
                sessionStore.getSharedFolderPath(),
            )
            var folderAvailable: Boolean? = null
            var coupleJsonReadable: Boolean? = null
            var coupleJsonValid: Boolean? = null

            fun failure(
                failure: PairConnectionFailure,
                message: String,
                diagnostic: String?,
                httpCode: Int? = null,
                members: List<String> = emptyList(),
            ) = PairConnectionCheckResult(
                folderPath = folderPath,
                folderAvailable = folderAvailable,
                coupleJsonReadable = coupleJsonReadable,
                coupleJsonValid = coupleJsonValid,
                cloudMemberUids = members,
                failure = failure,
                httpCode = httpCode,
                errorMessage = message,
                diagnostic = diagnostic,
                checkedAt = checkedAt,
            )

            try {
                val exists = diskClient.folderExists(folderPath)
                folderAvailable = exists
                if (!exists) {
                    coupleJsonValid = false
                    return@withContext failure(
                        failure = PairConnectionFailure.NO_FOLDER_ACCESS,
                        message = "Общая папка не найдена или недоступна. Проверьте путь к папке и доступ к Яндекс Диску.",
                        diagnostic = "folderExists($folderPath) = false (404)",
                        httpCode = 404,
                    )
                }

                val rawSnapshot = diskClient.downloadText("$folderPath/couple.json")
                if (rawSnapshot == null) {
                    coupleJsonReadable = false
                    coupleJsonValid = false
                    return@withContext failure(
                        failure = PairConnectionFailure.CHECK_FAILED,
                        message = "В общей папке не найден файл couple.json. Проверьте выбранную папку.",
                        diagnostic = "$folderPath/couple.json: 404",
                        httpCode = 404,
                    )
                }
                coupleJsonReadable = true

                val json = runCatching { JSONObject(rawSnapshot) }.getOrNull()
                if (json == null) {
                    coupleJsonValid = false
                    return@withContext failure(
                        failure = PairConnectionFailure.CHECK_FAILED,
                        message = "Файл couple.json повреждён: не удалось прочитать данные пары.",
                        diagnostic = "$folderPath/couple.json: invalid JSON",
                    )
                }

                val remoteId = json.optString("id").trim()
                if (!remoteId.equals(normalizedId, ignoreCase = true)) {
                    coupleJsonValid = false
                    val reason = if (remoteId.isBlank()) {
                        "В файле couple.json отсутствует код пары."
                    } else {
                        "В общей папке находится другая пара: код не совпадает."
                    }
                    return@withContext failure(
                        failure = PairConnectionFailure.CHECK_FAILED,
                        message = reason,
                        diagnostic = "$folderPath/couple.json: expected id=$normalizedId, actual id=${remoteId.ifBlank { "<blank>" }}",
                    )
                }

                val members = buildList {
                    json.optJSONArray("memberUids")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            arr.optString(i).trim()
                                .takeIf { it.isNotBlank() }
                                ?.let(::add)
                        }
                    }
                }.distinct()
                if (members.isEmpty()) {
                    coupleJsonValid = false
                    return@withContext failure(
                        failure = PairConnectionFailure.CHECK_FAILED,
                        message = "В данных пары не указаны участники (memberUids).",
                        diagnostic = "$folderPath/couple.json: memberUids пуст или отсутствует",
                    )
                }

                coupleJsonValid = true
                if (currentUserId !in members) {
                    return@withContext failure(
                        failure = PairConnectionFailure.CHECK_FAILED,
                        message = "В облачных данных пары не найден текущий аккаунт. Проверьте, что вы вошли в правильный Яндекс-аккаунт.",
                        diagnostic = "$folderPath/couple.json: currentUserId=$currentUserId отсутствует в memberUids=$members",
                        members = members,
                    )
                }

                PairConnectionCheckResult(
                    folderPath = folderPath,
                    folderAvailable = true,
                    coupleJsonReadable = true,
                    coupleJsonValid = true,
                    cloudMemberUids = members,
                    failure = PairConnectionFailure.NONE,
                    checkedAt = checkedAt,
                    diagnostic = "$folderPath/couple.json: id=$remoteId; members=${members.size}",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SyncApiException) {
                logAppError(TAG, OperationType.GET, "checkPairConnection:$coupleId", e)
                val failureType = if (e.httpCode in setOf(401, 403, 404)) {
                    PairConnectionFailure.NO_FOLDER_ACCESS
                } else {
                    PairConnectionFailure.CHECK_FAILED
                }
                if (failureType == PairConnectionFailure.NO_FOLDER_ACCESS) {
                    folderAvailable = false
                }
                failure(
                    failure = failureType,
                    message = friendlyPairConnectionError(e.httpCode),
                    diagnostic = "HTTP ${e.httpCode} (${e.errorCode ?: "unknown"}): ${e.message}",
                    httpCode = e.httpCode,
                )
            } catch (e: IOException) {
                logAppError(TAG, OperationType.GET, "checkPairConnection:$coupleId", e)
                failure(
                    failure = PairConnectionFailure.CHECK_FAILED,
                    message = friendlyPairConnectionError(null, networkFailure = true),
                    diagnostic = "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                )
            } catch (e: Exception) {
                logAppError(TAG, OperationType.GET, "checkPairConnection:$coupleId", e)
                failure(
                    failure = PairConnectionFailure.CHECK_FAILED,
                    message = "Не удалось проверить подключение: ${e.localizedMessage ?: "неизвестная ошибка"}.",
                    diagnostic = "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                )
            }
        }

    // --- Onboarding / Pairing ---

    /**
     * Moves local records of [sourceCoupleId] into [targetCoupleId] without switching the
     * active profile or session folder. If the target space is not stored locally yet, it
     * is read from Yandex Disk and inserted once; the source space is never changed.
     */
    suspend fun migrateCoupleSpace(sourceCoupleId: String, targetCoupleId: String): PairMigrationResult {
        val sourceId = sourceCoupleId.trim()
        val requestedTargetId = targetCoupleId.trim().uppercase()
        if (!requestedTargetId.matches(COUPLE_CODE_REGEX)) {
            return PairMigrationResult(
                success = false,
                stage = MIGRATION_STAGE_PREPARED,
                message = "Код приглашения должен состоять из 6–16 латинских букв и цифр",
                journal = null,
            )
        }
        if (requestedTargetId.equals(sourceId, ignoreCase = true)) {
            return PairMigrationResult(
                success = false,
                stage = MIGRATION_STAGE_PREPARED,
                message = "Текущая и новая пара совпадают",
                journal = null,
            )
        }
        if (dao.getCoupleSpace(sourceId) == null) {
            return PairMigrationResult(
                success = false,
                stage = MIGRATION_STAGE_PREPARED,
                message = "Текущая пара не найдена",
                journal = null,
            )
        }
        val targetId = ensureTargetSpaceLoaded(requestedTargetId).getOrElse { error ->
            return PairMigrationResult(
                success = false,
                stage = MIGRATION_STAGE_PREPARED,
                message = error.localizedMessage ?: "Не удалось открыть новую пару",
                journal = null,
            )
        }
        return PairSpaceMigrator(database, dao).migrate(sourceId, targetId)
    }

    private suspend fun ensureTargetSpaceLoaded(requestedTargetId: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                dao.getCoupleSpace(requestedTargetId)?.let { return@withContext Result.success(it.id) }
                val folderPath = syncEngine.findSharedFolderPath(requestedTargetId)
                    ?: return@withContext Result.failure(
                        IllegalStateException(
                            "Не удалось найти пару с кодом $requestedTargetId. " +
                                "Проверьте код приглашения и доступ к общей папке.",
                        ),
                    )
                val rawSnapshot = diskClient.downloadText("$folderPath/couple.json")
                    ?: return@withContext Result.failure(
                        IllegalStateException("В общей папке нет данных пары. Попробуйте найти папку ещё раз."),
                    )
                val json = runCatching { JSONObject(rawSnapshot) }.getOrNull()
                    ?: return@withContext Result.failure(
                        IllegalStateException("Не удалось прочитать данные пары. Попробуйте ещё раз."),
                    )
                val remoteId = json.optString("id").trim()
                if (remoteId.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("В общей папке не найден код приглашения."),
                    )
                }
                if (!remoteId.equals(requestedTargetId, ignoreCase = true)) {
                    return@withContext Result.failure(
                        IllegalStateException("Код приглашения не совпадает с найденной парой."),
                    )
                }
                val entity = parseRemoteCoupleSpace(remoteId, json, System.currentTimeMillis())
                val resolvedId = database.withTransaction {
                    val existing = dao.getCoupleSpace(remoteId) ?: dao.getCoupleSpace(requestedTargetId)
                    if (existing != null) {
                        existing.id
                    } else {
                        dao.upsertCoupleSpace(entity)
                        entity.id
                    }
                }
                Result.success(resolvedId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logAppError(TAG, OperationType.UPDATE, "migration-load:$requestedTargetId", e)
                Result.failure(Exception(friendlyNetworkError(e), e))
            }
        }

    private fun parseRemoteCoupleSpace(
        coupleId: String,
        json: JSONObject,
        now: Long,
    ): CoupleSpaceEntity {
        val ownerUid = json.optString("ownerUid").ifBlank { currentUserId }
        val members = buildList {
            json.optJSONArray("memberUids")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.distinct().joinToString(",")
        val countersJson = json.optString("hugCountersJson", "{}").ifBlank { "{}" }
        val countersTotal = HugCounterState.total(countersJson)
        val legacyHugCount = if (json.has("legacyHugCount")) {
            json.optLong("legacyHugCount", 0L).coerceAtLeast(0L)
        } else {
            json.optLong("hugCount", 0L).coerceAtLeast(0L)
        }
        val rawHomePhotoName = if (json.isNull("homePhotoRemoteName")) {
            null
        } else {
            json.optString("homePhotoRemoteName")
        }
        val homePhotoName = rawHomePhotoName
            ?.ifBlank { null }
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf { it.matches(Regex("^[A-Za-z0-9._-]{4,120}$")) }
        val createdAt = json.optLong("createdAt", 0L).takeIf { it > 0L } ?: now
        val updatedAt = json.optLong("updatedAt", 0L).takeIf { it > 0L } ?: now
        return CoupleSpaceEntity(
            id = coupleId,
            ownerUid = ownerUid,
            memberUidsCsv = members,
            startDateEpochDay = if (json.isNull("startDateEpochDay")) null else json.optLong("startDateEpochDay"),
            startDateUpdatedAt = json.optLong("startDateUpdatedAt", 0L),
            lyovaMood = json.optString("lyovaMood").ifBlank { null },
            lyovaStatus = json.optString("lyovaStatus"),
            lyovaMoodUpdatedAt = json.optLong("lyovaMoodUpdatedAt", 0L),
            ulyashaMood = json.optString("ulyashaMood").ifBlank { null },
            ulyashaStatus = json.optString("ulyashaStatus"),
            ulyashaMoodUpdatedAt = json.optLong("ulyashaMoodUpdatedAt", 0L),
            hugCount = Math.addExact(legacyHugCount, countersTotal),
            lastHugBy = json.optString("lastHugBy").ifBlank { null },
            lastHugAt = json.optLong("lastHugAt", 0L),
            hugCountersJson = countersJson,
            legacyHugCount = legacyHugCount,
            helpPingAt = json.optLong("helpPingAt", 0L),
            helpPingMessage = json.optString("helpPingMessage"),
            helpPingError = json.optString("helpPingError"),
            helpPingSeenAt = json.optLong("helpPingSeenAt", 0L),
            lyovaAvatarKey = PartnerAvatars.sanitizeKey(json.optString("lyovaAvatarKey")),
            lyovaAvatarUpdatedAt = json.optLong("lyovaAvatarUpdatedAt", 0L),
            ulyashaAvatarKey = PartnerAvatars.sanitizeKey(json.optString("ulyashaAvatarKey")),
            ulyashaAvatarUpdatedAt = json.optLong("ulyashaAvatarUpdatedAt", 0L),
            homePhotoRemoteName = homePhotoName,
            homePhotoLocalPath = null,
            homePhotoUpdatedAt = json.optLong("homePhotoUpdatedAt", 0L),
            homePhotoRevision = json.optLong("homePhotoRevision", 0L).coerceAtLeast(0L),
            homePhotoAuthorUid = json.optString("homePhotoAuthorUid").ifBlank { ownerUid },
            homePhotoDeletedAt = if (json.isNull("homePhotoDeletedAt")) null else json.optLong("homePhotoDeletedAt"),
            revision = json.optLong("revision", 1L).coerceAtLeast(1L),
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    private suspend fun isConfirmedCompletedMigrationTarget(
        targetCoupleId: String,
        sourceCoupleId: String,
    ): Boolean {
        val target = dao.getCoupleSpace(targetCoupleId) ?: return false
        return target.pairMigrationState == PairMigrationState.COMPLETED &&
            target.pairMigrationSourceId == sourceCoupleId
    }

    /**
     * Read-only inventory for the local space. Includes deleted rows and the durable
     * outbox so the UI can show what must be preserved before any pair migration.
     */
    suspend fun inspectLocalData(coupleId: String): CoupleDataInventory = withContext(Dispatchers.IO) {
        val memories = dao.getAllMemoriesForMigration(coupleId)
        val pendingOps = dao.getPendingOps(coupleId)
        val couple = dao.getCoupleSpace(coupleId)

        fun isBackupMediaAvailable(remoteName: String?, localPath: String?): Boolean {
            val safeName = remoteName?.takeIf {
                it.matches(Regex("[A-Za-z0-9._-]{4,120}"))
            }
            val file = localPath?.takeIf { it.isNotBlank() }?.let(::File)
            return safeName != null && file?.isFile == true
        }

        val unavailableMemoryPhotos = memories.count { memory ->
            (!memory.photoRemoteName.isNullOrBlank() || !memory.localPhotoPath.isNullOrBlank()) &&
                !isBackupMediaAvailable(memory.photoRemoteName, memory.localPhotoPath)
        }
        val unavailablePendingPhotos = pendingOps.count { op ->
            (!op.photoRemoteName.isNullOrBlank() || !op.photoLocalPath.isNullOrBlank()) &&
                !isBackupMediaAvailable(op.photoRemoteName, op.photoLocalPath)
        }
        val unavailableHomePhoto = if (
            couple != null &&
            (!couple.homePhotoRemoteName.isNullOrBlank() || !couple.homePhotoLocalPath.isNullOrBlank())
        ) {
            if (isBackupMediaAvailable(couple.homePhotoRemoteName, couple.homePhotoLocalPath)) 0 else 1
        } else {
            0
        }

        CoupleDataInventory(
            coupleId = coupleId,
            notes = dao.countAllNotes(coupleId),
            ideas = dao.countAllIdeas(coupleId),
            specialDates = dao.countAllSpecialDates(coupleId),
            memories = memories.size,
            wishlistItems = dao.countAllWishlistItems(coupleId),
            games = dao.countAllGames(coupleId),
            pendingOperations = pendingOps.size,
            pendingPhotoOperations = pendingOps.count {
                !it.photoRemoteName.isNullOrBlank() || !it.photoLocalPath.isNullOrBlank()
            },
            unavailableBackupPhotos = unavailableMemoryPhotos + unavailablePendingPhotos + unavailableHomePhoto,
            attributedHugCount = couple?.let { HugCounterState.total(it.hugCountersJson) } ?: 0L,
            legacyHugCount = couple?.legacyHugCount ?: 0L,
            hugCountersJson = couple?.hugCountersJson ?: "{}",
        )
    }

    suspend fun createCoupleSpace(role: Partner, folderPath: String): Result<String> {
        val existingCoupleId = dao.getUserProfile(currentUserId)?.coupleId?.takeIf { it.isNotBlank() }
        if (existingCoupleId != null) {
            val completedTarget = dao.findCompletedMigrationTarget(existingCoupleId)
            if (completedTarget == null || completedTarget.pairMigrationSourceId != existingCoupleId) {
                return Result.failure(
                    IllegalStateException(
                        "У вас уже есть пара. Сначала перенесите её данные, затем создавайте новую.",
                    ),
                )
            }
        }
        return try {
            val now = System.currentTimeMillis()
            val code = generateCoupleCode()
            val normalizedFolder = YandexSessionStore.normalizeDiskFolderPath(folderPath)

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
                pairMigrationTargetInstanceId = UUID.randomUUID().toString(),
            )
            val remoteInitialization = syncEngine.initializeCoupleSpace(normalizedFolder, coupleEntity)
            if (remoteInitialization.isFailure) {
                return Result.failure(
                    remoteInitialization.exceptionOrNull() ?: IllegalStateException("Не удалось создать пару. Попробуйте ещё раз."),
                )
            }

            database.withTransaction {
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
            }
            // Commit the session folder only after remote initialization and the local
            // profile transaction both succeed. Failed setup must not redirect later syncs.
            withContext(Dispatchers.IO) { sessionStore.setSharedFolderPath(normalizedFolder) }
            enqueueBackgroundSync(code)
            syncNow(code)
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logAppError(TAG, OperationType.CREATE, "couple", e)
            Result.failure(e)
        }
    }

    suspend fun joinCoupleSpace(rawCode: String, role: Partner, folderPath: String): Result<String> =
        when (
            val outcome = joinCoupleSpaceWithConfirmation(
                rawCode = rawCode,
                role = role,
                folderPath = folderPath,
                confirmedExistingCoupleId = null,
            )
        ) {
            is JoinCoupleOutcome.Success -> Result.success(outcome.coupleId)
            is JoinCoupleOutcome.ReplacementRequired -> Result.failure(
                IllegalStateException(
                    "У вас уже есть пара. Сначала перенесите её данные, затем подключайтесь к другой паре.",
                ),
            )
            is JoinCoupleOutcome.Failure -> Result.failure(
                outcome.cause ?: IllegalStateException(outcome.message),
            )
        }

    /**
     * Validates the invite code and the target couple's cloud folder before touching
     * local data. If another local pair is present, returns [JoinCoupleOutcome.ReplacementRequired]
     * without modifying Room, the session folder, or scheduled work. A repeated call with
     * [confirmedExistingCoupleId] atomically removes only that old local pair and switches
     * the profile; no local data is merged and no cloud folder is modified.
     */
    suspend fun joinCoupleSpaceWithConfirmation(
        rawCode: String,
        role: Partner,
        folderPath: String,
        confirmedExistingCoupleId: String? = null,
    ): JoinCoupleOutcome {
        val code = rawCode.trim().uppercase()
        if (!code.matches(Regex("^[A-Z0-9]{6,16}$"))) {
            val message = "Код приглашения должен состоять из 6–16 латинских букв и цифр"
            return JoinCoupleOutcome.Failure(message, IllegalArgumentException(message))
        }
        val existingProfile = dao.getUserProfile(currentUserId)
        val existingCoupleId = existingProfile?.coupleId?.takeIf { it.isNotBlank() }
        if (confirmedExistingCoupleId != null && confirmedExistingCoupleId != existingCoupleId) {
            val message = "Локальная запись пары изменилась. Повторите присоединение."
            return JoinCoupleOutcome.Failure(message, IllegalStateException(message))
        }
        val requestedFolder = runCatching {
            YandexSessionStore.normalizeDiskFolderPath(folderPath)
        }.getOrNull()
        val currentFolder = sessionStore.getSharedFolderPath()
        val switchingToMigratedTarget = existingCoupleId != null &&
            !existingCoupleId.equals(code, ignoreCase = true) &&
            isConfirmedCompletedMigrationTarget(code, existingCoupleId)
        if (
            existingCoupleId != null &&
            existingCoupleId.equals(code, ignoreCase = true) &&
            !switchingToMigratedTarget &&
            (
                requestedFolder == null ||
                    !requestedFolder.equals(currentFolder, ignoreCase = true)
                )
        ) {
            val message =
                "У вас уже есть пара. Сначала перенесите её данные, затем подключайтесь к другой паре."
            return JoinCoupleOutcome.Failure(message, IllegalStateException(message))
        }
        return try {
            val now = System.currentTimeMillis()
            var normalizedFolder = requestedFolder ?: YandexSessionStore.normalizeDiskFolderPath(folderPath)

            // Read-only cloud check first: no local deletion or session change may happen
            // until the folder and the target couple.json are validated.
            var remoteCoupleRaw = if (diskClient.folderExists(normalizedFolder)) {
                diskClient.downloadText("$normalizedFolder/couple.json")
            } else {
                null
            }
            var parsedRemoteJson = remoteCoupleRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
            var discoveredCoupleId = parsedRemoteJson?.optString("id")?.takeIf { it.isNotBlank() }

            if (!discoveredCoupleId.equals(code, ignoreCase = true)) {
                val discoveredPath = syncEngine.findSharedFolderPath(code)
                if (discoveredPath != null) {
                    normalizedFolder = discoveredPath
                    remoteCoupleRaw = diskClient.downloadText("$normalizedFolder/couple.json")
                    parsedRemoteJson = remoteCoupleRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
                    discoveredCoupleId = parsedRemoteJson?.optString("id")?.takeIf { it.isNotBlank() }
                }
            }

            if (remoteCoupleRaw == null) {
                val message =
                    "Не удалось подключиться к паре. Проверьте код приглашения и убедитесь, что доступ к общей папке уже открыт."
                return JoinCoupleOutcome.Failure(message, IllegalStateException(message))
            }
            val remoteJson = parsedRemoteJson
                ?: return JoinCoupleOutcome.Failure(
                    "Не удалось прочитать данные пары. Попробуйте ещё раз.",
                    IllegalStateException("Не удалось прочитать данные пары. Попробуйте ещё раз."),
                )
            val resolvedCoupleId = discoveredCoupleId
                ?: return JoinCoupleOutcome.Failure(
                    "В общей папке не найден код приглашения.",
                    IllegalStateException("В общей папке не найден код приглашения."),
                )
            if (!resolvedCoupleId.equals(code, ignoreCase = true)) {
                val message = "Код приглашения не подходит к найденной паре. Проверьте код."
                return JoinCoupleOutcome.Failure(message, IllegalStateException(message))
            }

            // Re-read the profile after the network calls so a concurrent switch cannot
            // be overwritten by a stale confirmation.
            val latestExistingCoupleId = dao.getUserProfile(currentUserId)?.coupleId?.takeIf { it.isNotBlank() }
            if (latestExistingCoupleId != existingCoupleId) {
                val message = "Локальная запись пары изменилась. Повторите присоединение."
                return JoinCoupleOutcome.Failure(message, IllegalStateException(message))
            }

            val needsReplacement = existingCoupleId != null &&
                !existingCoupleId.equals(resolvedCoupleId, ignoreCase = true)
            val migrationAllowed = needsReplacement &&
                isConfirmedCompletedMigrationTarget(resolvedCoupleId, existingCoupleId)
            val replacementConfirmed = needsReplacement &&
                confirmedExistingCoupleId == existingCoupleId
            if (needsReplacement && !migrationAllowed && !replacementConfirmed) {
                return JoinCoupleOutcome.ReplacementRequired(
                    existingCoupleId = existingCoupleId,
                    targetCoupleId = resolvedCoupleId,
                )
            }
            val replacingOldCoupleId = if (needsReplacement && replacementConfirmed) {
                existingCoupleId
            } else {
                null
            }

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
                pairMigrationTargetInstanceId = UUID.randomUUID().toString(),
            )).copy(
                memberUidsCsv = members,
                updatedAt = now,
                revision = (existingLocal?.revision ?: remoteJson?.optLong("revision", 0L) ?: 0L) + 1L,
            )

            // Stop queued/running work for the old pair before switching the profile.
            // CoupleSyncWorker also re-checks the active profile coupleId before syncing.
            replacingOldCoupleId?.let(::cancelBackgroundSync)

            database.withTransaction {
                val profileNow = dao.getUserProfile(currentUserId)?.coupleId?.takeIf { it.isNotBlank() }
                if (profileNow != existingCoupleId) {
                    throw IllegalStateException("Локальная запись пары изменилась. Повторите присоединение.")
                }
                if (replacingOldCoupleId != null) {
                    dao.deletePendingOpsForCouple(replacingOldCoupleId)
                    dao.deleteMigrationJournalForCouple(replacingOldCoupleId)
                    dao.deleteNotesForCouple(replacingOldCoupleId)
                    dao.deleteIdeasForCouple(replacingOldCoupleId)
                    dao.deleteSpecialDatesForCouple(replacingOldCoupleId)
                    dao.deleteMemoriesForCouple(replacingOldCoupleId)
                    dao.deleteWishlistForCouple(replacingOldCoupleId)
                    dao.deleteGamesForCouple(replacingOldCoupleId)
                    dao.deleteCoupleSpaceById(replacingOldCoupleId)
                }
                dao.upsertCoupleSpace(coupleEntity)
                dao.upsertUserProfile(
                    UserProfileEntity(
                        userId = currentUserId,
                        role = role.name,
                        coupleId = resolvedCoupleId,
                        displayName = role.displayName,
                        createdAt = existingProfile?.createdAt ?: now,
                        updatedAt = now,
                    ),
                )
                enqueueCoupleEvent(resolvedCoupleId, coupleEntity)
            }
            // Commit the session folder only after cloud validation and the atomic
            // Room switch both succeed. Failed replacement keeps the old profile intact.
            withContext(Dispatchers.IO) { sessionStore.setSharedFolderPath(normalizedFolder) }
            enqueueBackgroundSync(resolvedCoupleId)
            syncNow(resolvedCoupleId)
            JoinCoupleOutcome.Success(resolvedCoupleId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logAppError(TAG, OperationType.UPDATE, "join:$code", e)
            val message = friendlyNetworkError(e)
            JoinCoupleOutcome.Failure(message, Exception(message, e))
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
        database.withTransaction {
            dao.upsertCoupleSpace(updated)
            enqueueCoupleEvent(coupleId, updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun setHomePhoto(coupleId: String, photoUri: Uri?): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val remoteName = if (photoUri != null) "home_${UUID.randomUUID()}.img" else null
        val localPath = if (photoUri != null && remoteName != null) {
            persistHomePhotoLocally(photoUri, remoteName)
                ?: return Result.failure(IllegalStateException("Не удалось прочитать выбранное изображение"))
        } else null
        try {
            database.withTransaction {
                // Read the latest row inside the transaction. Concurrent photo picks
                // must receive distinct revisions even when copying files overlaps.
                val current = requireCoupleMember(coupleId)
                val updated = current.copy(
                    homePhotoRemoteName = remoteName,
                    homePhotoLocalPath = localPath,
                    homePhotoUpdatedAt = now,
                    homePhotoRevision = current.homePhotoRevision + 1L,
                    homePhotoAuthorUid = currentUserId,
                    homePhotoDeletedAt = if (photoUri == null) now else null,
                    revision = current.revision + 1L,
                    updatedAt = now,
                )
                dao.upsertCoupleSpace(updated)
                enqueueCoupleEvent(coupleId, updated, localPath, remoteName)
            }
        } catch (error: Throwable) {
            localPath?.let { File(it).delete() }
            throw error
        }
        enqueueBackgroundSync(coupleId)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun persistHomePhotoLocally(uri: Uri, fileName: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(appContext.filesDir, "home_photo").apply { mkdirs() }
            val dest = File(dir, fileName)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            } ?: return@withContext null
            require(dest.length() in 1L..(25L * 1024L * 1024L)) { "Изображение должно быть не больше 25 МБ" }
            dest.absolutePath
        }.getOrNull()
    }

    suspend fun setPartnerAvatar(coupleId: String, partner: Partner, avatarKey: String): Result<Unit> = try {
        val safeKey = PartnerAvatars.sanitizeKey(avatarKey)
        val now = System.currentTimeMillis()
        val current = dao.getCoupleSpace(coupleId)
            ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val updated = when (partner) {
            Partner.LYOVA -> current.copy(
                lyovaAvatarKey = safeKey,
                lyovaAvatarUpdatedAt = now,
                revision = current.revision + 1L,
                updatedAt = now,
            )
            Partner.ULYASHA -> current.copy(
                ulyashaAvatarKey = safeKey,
                ulyashaAvatarUpdatedAt = now,
                revision = current.revision + 1L,
                updatedAt = now,
            )
        }
        database.withTransaction {
            dao.upsertCoupleSpace(updated)
            enqueueCoupleEvent(coupleId, updated)
        }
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
        database.withTransaction {
            dao.upsertCoupleSpace(updated)
            enqueueCoupleEvent(coupleId, updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun getHugDeviceId(): String = withContext(Dispatchers.IO) {
        synchronized(HUG_DEVICE_ID_LOCK) {
            val preferences = appContext.getSharedPreferences("onlyforus_device", Context.MODE_PRIVATE)
            val existing = preferences.getString("hug_device_id", null)
            if (!existing.isNullOrBlank()) return@synchronized existing
            val androidId = android.provider.Settings.Secure.getString(
                appContext.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )?.takeIf { it.isNotBlank() }
            val created = androidId ?: UUID.randomUUID().toString()
            check(preferences.edit().putString("hug_device_id", created).commit()) {
                "Не удалось сохранить идентификатор устройства для счётчика объятий."
            }
            created
        }
    }

    suspend fun sendHug(coupleId: String, sender: Partner): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val opId = "hug_${UUID.randomUUID()}"
        val deviceId = getHugDeviceId()
        database.withTransaction {
            val current = dao.getCoupleSpace(coupleId)
                ?: return@withTransaction false
            val counters = HugCounterState.increment(current.hugCountersJson, sender, deviceId)
            val updated = current.copy(
                hugCountersJson = counters,
                hugCount = Math.addExact(current.legacyHugCount, HugCounterState.total(counters)),
                lastHugBy = sender.name,
                lastHugAt = now,
                revision = current.revision + 1L,
                updatedAt = now,
            )
            val payload = JSONObject().apply {
                put("opId", opId)
                put("entityType", YandexDiskSyncEngine.ENTITY_HUG)
                put("data", JSONObject().apply {
                    put("sender", sender.name)
                    put("lastHugAt", now)
                    put("hugCountersJson", counters)
                })
            }.toString()
            dao.upsertCoupleSpace(updated)
            dao.markEventProcessed(ProcessedEventEntity(opId, now))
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
            true
        }.also { applied ->
            if (!applied) throw IllegalStateException("Пара не найдена")
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun sendHelpPing(
        coupleId: String,
        message: String,
        errorDetails: String,
    ): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val current = dao.getCoupleSpace(coupleId) ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val updated = current.copy(
            helpPingAt = now,
            helpPingMessage = message.trim().take(180),
            helpPingError = errorDetails.trim().take(240),
            revision = current.revision + 1L,
            updatedAt = now,
        )
        database.withTransaction {
            dao.upsertCoupleSpace(updated)
            enqueueCoupleEvent(coupleId, updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun dismissHelpPing(coupleId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val current = dao.getCoupleSpace(coupleId) ?: return Result.failure(IllegalStateException("Пара не найдена"))
        val updated = current.copy(
            helpPingSeenAt = maxOf(current.helpPingAt, now),
            revision = current.revision + 1L,
            updatedAt = now,
        )
        database.withTransaction {
            dao.upsertCoupleSpace(updated)
            enqueueCoupleEvent(coupleId, updated)
        }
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
        database.withTransaction {
            dao.upsertNote(entity)
            enqueueNoteEvent(coupleId, "CREATE", entity)
        }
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
        database.withTransaction {
            dao.upsertNote(updated)
            enqueueNoteEvent(coupleId, "UPDATE", updated)
        }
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
        database.withTransaction {
            dao.upsertNote(tombstone)
            enqueueNoteEvent(coupleId, "DELETE", tombstone)
        }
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
        database.withTransaction {
            dao.upsertIdea(entity)
            enqueueIdeaEvent(coupleId, "CREATE", entity)
        }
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
            database.withTransaction {
                dao.upsertIdea(entity)
                enqueueIdeaEvent(coupleId, "CREATE", entity)
            }
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun addIntimateIdeasPack(
        coupleId: String,
        memberUids: List<String>,
        author: Partner,
    ): Result<Unit> = try {
        val pack = listOf(
            "Вечер массажа при свечах" to "Тёплое масло, медленный плейлист и неспешный вечер вдвоём",
            "Правда или желание для двоих" to "Смелые вопросы и романтические желания по очереди",
            "Тёплая ванна или душ вдвоём" to "Пена, приглушённый свет, любимая музыка и телефоны за дверью",
            "Игра с повязкой на глазах" to "Доверие, нежные прикосновения, ароматы и маленькие сюрпризы",
            "Медленный танец в полумраке" to "Одна любимая песня на повторе и объятья без лишних слов",
            "Ночь в отеле без повода" to "Сменить обстановку, провести вечер красиво и заказать завтрак в номер",
            "Конверт с тайными желаниями" to "Написать по 3 смелых желания на карточках и вытянуть по одному",
            "Партия на романтическое желание" to "Карты или любимая игра — проигравший исполняет желание победителя",
        )
        val baseTime = System.currentTimeMillis()
        val members = (memberUids + currentUserId).distinct().joinToString(",")
        pack.forEachIndexed { index, (title, details) ->
            val ts = baseTime + index
            val entity = DateIdeaEntity(
                id = UUID.randomUUID().toString(),
                coupleId = coupleId,
                authorUid = currentUserId,
                author = author.name,
                memberUidsCsv = members,
                title = title,
                details = details,
                category = IdeaCategory.INTIMATE.name,
                done = false,
                favorite = false,
                revision = 1L,
                createdAt = ts,
                updatedAt = ts,
                deletedAt = null,
            )
            database.withTransaction {
                dao.upsertIdea(entity)
                enqueueIdeaEvent(coupleId, "CREATE", entity)
            }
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
        database.withTransaction {
            dao.upsertIdea(updated)
            enqueueIdeaEvent(coupleId, "UPDATE", updated)
        }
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
        database.withTransaction {
            dao.upsertIdea(updated)
            enqueueIdeaEvent(coupleId, "UPDATE", updated)
        }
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
        database.withTransaction {
            dao.upsertIdea(tombstone)
            enqueueIdeaEvent(coupleId, "DELETE", tombstone)
        }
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
        database.withTransaction {
            dao.upsertSpecialDate(entity)
            enqueueDateEvent(coupleId, "CREATE", entity)
        }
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
        database.withTransaction {
            dao.upsertSpecialDate(tombstone)
            enqueueDateEvent(coupleId, "DELETE", tombstone)
        }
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
        database.withTransaction {
            dao.upsertMemory(entity)
            enqueueMemoryEvent(coupleId, "CREATE", entity)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteMemory(coupleId: String, memoryId: String): Result<Unit> = try {
        val local = dao.getMemoryById(memoryId) ?: return Result.success(Unit)
        require(local.coupleId == coupleId) { "Воспоминание принадлежит другой паре" }
        // Keep the tombstone strictly newer so its outbox event is ordered after CREATE.
        val now = maxOf(System.currentTimeMillis(), local.updatedAt + 1L)
        // Keep the local photo until the DELETE event reaches Disk. A queued CREATE
        // may still need this file first; deleting it here would block the whole outbox.
        val tombstone = local.copy(
            deletedAt = now,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        database.withTransaction {
            dao.upsertMemory(tombstone)
            enqueueMemoryEvent(coupleId, "DELETE", tombstone)
        }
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

    // --- Wishlist ---

    suspend fun addWishlistItem(
        coupleId: String,
        memberUids: List<String>,
        owner: Partner,
        title: String,
        notes: String,
        link: String,
        priceHint: String,
        priority: WishlistPriority,
    ): Result<Unit> = try {
        val cleanTitle = title.trim().take(100)
        require(cleanTitle.isNotEmpty()) { "Название желания не может быть пустым" }
        val cleanLink = sanitizeHttpUrl(link)
        database.withTransaction {
            val couple = requireWishlistMember(coupleId)
            val coupleMembers = couple.memberUidsCsv.split(",").filter { it.isNotBlank() }
            require(memberUids.filter { it.isNotBlank() }.all { it in coupleMembers }) {
                "Нельзя добавлять в желание участников другой пары"
            }
            val now = System.currentTimeMillis()
            val entity = WishlistItemEntity(
                id = UUID.randomUUID().toString(),
                coupleId = coupleId,
                authorUid = currentUserId,
                ownerPartner = owner.name,
                memberUidsCsv = coupleMembers.joinToString(","),
                title = cleanTitle,
                notes = notes.trim().take(240),
                link = cleanLink,
                priceHint = priceHint.trim().take(40),
                priority = priority.name,
                purchased = false,
                revision = 1L,
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
            )
            dao.upsertWishlistItem(entity)
            enqueueWishlistEvent(coupleId, "CREATE", entity)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun toggleWishlistPurchased(coupleId: String, item: WishlistItemDoc): Result<Unit> = try {
        database.withTransaction {
            val local = requireWishlistItem(coupleId, item.id)
            require(local.deletedAt == null) { "Удалённую позицию нельзя изменить" }
            val updated = local.copy(
                purchased = !local.purchased,
                revision = local.revision + 1L,
                updatedAt = System.currentTimeMillis(),
            )
            dao.upsertWishlistItem(updated)
            enqueueWishlistEvent(coupleId, "UPDATE", updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun updateWishlistItem(coupleId: String, item: WishlistItemDoc): Result<Unit> = try {
        val title = item.title.trim().take(100)
        require(title.isNotEmpty()) { "Название желания не может быть пустым" }
        database.withTransaction {
            val current = requireWishlistItem(coupleId, item.id)
            require(current.deletedAt == null) { "Удалённую позицию нельзя изменить" }
            val updated = current.copy(
                ownerPartner = Partner.fromStored(item.ownerPartner).name,
                title = title,
                notes = item.notes.trim().take(240),
                link = sanitizeHttpUrl(item.link),
                priceHint = item.priceHint.trim().take(40),
                priority = WishlistPriority.fromStored(item.priority).name,
                purchased = item.purchased,
                revision = current.revision + 1L,
                updatedAt = System.currentTimeMillis(),
            )
            dao.upsertWishlistItem(updated)
            enqueueWishlistEvent(coupleId, "UPDATE", updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteWishlistItem(coupleId: String, itemId: String): Result<Unit> = try {
        database.withTransaction {
            val local = requireWishlistItem(coupleId, itemId)
            if (local.deletedAt == null) {
                val now = System.currentTimeMillis()
                val tombstone = local.copy(
                    deletedAt = now,
                    revision = local.revision + 1L,
                    updatedAt = now,
                )
                dao.upsertWishlistItem(tombstone)
                enqueueWishlistEvent(coupleId, "DELETE", tombstone)
            }
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun requireWishlistMember(coupleId: String): CoupleSpaceEntity {
        val couple = dao.getCoupleSpace(coupleId)
            ?: throw IllegalArgumentException("Пара не найдена")
        val members = couple.memberUidsCsv.split(",").filter { it.isNotBlank() }
        require(currentUserId in members) { "Нет доступа к вишлисту этой пары" }
        return couple
    }

    private suspend fun requireCoupleMember(coupleId: String): CoupleSpaceEntity {
        val couple = dao.getCoupleSpace(coupleId)
            ?: throw IllegalArgumentException("Пара не найдена")
        val members = couple.memberUidsCsv.split(",").filter { it.isNotBlank() }
        require(currentUserId in members) { "Нет доступа к фотографиям этой пары" }
        return couple
    }

    private suspend fun requireWishlistItem(coupleId: String, itemId: String): WishlistItemEntity {
        requireWishlistMember(coupleId)
        val item = dao.getWishlistItemById(itemId)
            ?: throw IllegalArgumentException("Позиция вишлиста не найдена")
        require(item.coupleId == coupleId) { "Позиция вишлиста принадлежит другой паре" }
        return item
    }

    // --- Games ---

    suspend fun addGame(
        coupleId: String,
        memberUids: List<String>,
        addedBy: Partner,
        title: String,
        platform: GamePlatform,
        genre: String,
        coop: Boolean,
        status: GameStatus,
        rating: Int = 0,
        review: String = "",
    ): Result<Unit> = try {
        val cleanTitle = title.trim().take(100)
        require(cleanTitle.isNotEmpty()) { "Название игры не может быть пустым" }
        val now = System.currentTimeMillis()
        val members = (memberUids + currentUserId).distinct()
        val safeRating = if (status == GameStatus.COMPLETED) rating.coerceIn(0, 5) else 0
        val entity = GameEntity(
            id = UUID.randomUUID().toString(),
            coupleId = coupleId,
            authorUid = currentUserId,
            addedBy = addedBy.name,
            memberUidsCsv = members.joinToString(","),
            title = cleanTitle,
            platform = platform.name,
            genre = genre.trim().take(50),
            coop = coop,
            status = status.name,
            rating = safeRating,
            review = review.trim().take(400),
            completedAt = if (status == GameStatus.COMPLETED) now else null,
            revision = 1L,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        database.withTransaction {
            dao.upsertGame(entity)
            enqueueGameEvent(coupleId, "CREATE", entity)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun markGameStatus(
        coupleId: String,
        gameId: String,
        status: GameStatus,
        rating: Int,
        review: String,
    ): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getGameById(gameId)
            ?: return Result.failure(IllegalStateException("Игра не найдена"))
        val updated = local.copy(
            status = status.name,
            rating = if (status == GameStatus.COMPLETED) rating.coerceIn(0, 5) else 0,
            review = review.trim().take(400),
            completedAt = if (status == GameStatus.COMPLETED) (local.completedAt ?: now) else null,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        database.withTransaction {
            dao.upsertGame(updated)
            enqueueGameEvent(coupleId, "UPDATE", updated)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteGame(coupleId: String, gameId: String): Result<Unit> = try {
        val now = System.currentTimeMillis()
        val local = dao.getGameById(gameId) ?: return Result.success(Unit)
        val tombstone = local.copy(
            deletedAt = now,
            revision = local.revision + 1L,
            updatedAt = now,
        )
        database.withTransaction {
            dao.upsertGame(tombstone)
            enqueueGameEvent(coupleId, "DELETE", tombstone)
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun sanitizeHttpUrl(raw: String): String {
        val trimmed = raw.trim().take(300)
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return runCatching {
            val uri = Uri.parse(withScheme)
            val scheme = uri.scheme?.lowercase()
            if (scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) withScheme else ""
        }.getOrDefault("")
    }

    // --- Event Queue Helpers ---

    private suspend fun enqueueCoupleEvent(
        coupleId: String,
        entity: CoupleSpaceEntity,
        photoLocalPath: String? = null,
        photoRemoteName: String? = null,
    ) {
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
                photoLocalPath = photoLocalPath,
                photoRemoteName = photoRemoteName,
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

    private suspend fun enqueueWishlistEvent(coupleId: String, opType: String, entity: WishlistItemEntity) {
        val opId = "wish_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_WISHLIST)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("ownerPartner", entity.ownerPartner)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("notes", entity.notes)
                put("link", entity.link)
                put("priceHint", entity.priceHint)
                put("priority", entity.priority)
                put("purchased", entity.purchased)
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
                entityType = YandexDiskSyncEngine.ENTITY_WISHLIST,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private suspend fun enqueueGameEvent(coupleId: String, opType: String, entity: GameEntity) {
        val opId = "game_${UUID.randomUUID()}"
        val payload = JSONObject().apply {
            put("opId", opId)
            put("entityType", YandexDiskSyncEngine.ENTITY_GAME)
            put("data", JSONObject().apply {
                put("id", entity.id)
                put("authorUid", entity.authorUid)
                put("addedBy", entity.addedBy)
                put("memberUids", csvToJsonArray(entity.memberUidsCsv))
                put("title", entity.title)
                put("platform", entity.platform)
                put("genre", entity.genre)
                put("coop", entity.coop)
                put("status", entity.status)
                put("rating", entity.rating)
                put("review", entity.review)
                if (entity.completedAt == null) put("completedAt", JSONObject.NULL) else put("completedAt", entity.completedAt)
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
                entityType = YandexDiskSyncEngine.ENTITY_GAME,
                entityId = entity.id,
                opType = opType,
                payloadJson = payload,
                createdAt = entity.updatedAt,
            ),
        )
    }

    private fun csvToJsonArray(csv: String): JSONArray =
        JSONArray(csv.split(",").map { it.trim() }.filter { it.isNotBlank() })

    private companion object {
        const val TAG = "CoupleRepository"
        val HUG_DEVICE_ID_LOCK = Any()
        val COUPLE_CODE_REGEX = Regex("^[A-Z0-9]{6,16}$")
        const val MIGRATION_STAGE_PREPARED = "PREPARED"
    }
}
