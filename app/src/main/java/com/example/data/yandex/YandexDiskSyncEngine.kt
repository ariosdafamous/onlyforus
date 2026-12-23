package com.example.data.yandex

import android.content.Context
import android.util.Log
import com.example.data.OperationType
import com.example.data.HugCounterState
import com.example.data.PartnerAvatars
import com.example.data.friendlyNetworkError
import com.example.data.local.CoupleSpaceEntity
import com.example.data.local.DateIdeaEntity
import com.example.data.local.GameEntity
import com.example.data.local.LoveNoteEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.OnlyForUsDao
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.ProcessedEventEntity
import com.example.data.local.SpecialDateEntity
import com.example.data.local.WishlistItemEntity
import com.example.data.logAppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Conflict-free append-only sync protocol over a shared Yandex Disk folder:
 *
 *   <sharedFolder>/
 *     couple.json                                      (metadata snapshot)
 *     changes/<updatedAt>_<authorUid>_<opId>.json      (immutable change events)
 *     media/<safePhotoFileName>                        (memory JPEGs)
 *
 * Why append-only change files?
 * Yandex Disk is not a transactional database. Two phones editing simultaneously
 * would overwrite each other if they shared a single JSON file. Immutable per-op
 * event files prevent lost writes; Room merges them idempotently by opId and
 * resolves concurrent record edits deterministically via (updatedAt, revision, authorUid)
 * with soft-delete tombstones (deletedAt).
 */
class YandexDiskSyncEngine(
    private val appContext: Context,
    private val dao: OnlyForUsDao,
    private val diskClient: YandexDiskClient,
    private val sessionStore: YandexSessionStore,
) {
    private val syncMutex = processSyncMutex
    private val safeFileRegex = Regex("^[A-Za-z0-9._-]{4,120}$")
    @Volatile private var lastFolderDiscoveryDiagnostic: String = "Проверка ещё не выполнялась"

    suspend fun syncCoupleSpace(coupleId: String): Result<Unit> = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            var currentStep = "init"
            try {
                var root = sessionStore.getSharedFolderPath()
                currentStep = "verifySharedFolder($root)"
                var initialSnapshot = if (diskClient.folderExists(root)) {
                    diskClient.downloadText("$root/couple.json")
                } else {
                    null
                }
                val currentSnapshotMatches = initialSnapshot?.let { raw ->
                    runCatching { JSONObject(raw).optString("id").equals(coupleId, ignoreCase = true) }
                        .getOrDefault(false)
                } == true
                if (!currentSnapshotMatches) {
                    currentStep = "discoverSharedFolder"
                    val discoveredPath = findSharedFolderPath(coupleId)
                    if (discoveredPath != null) {
                        root = discoveredPath
                        sessionStore.setSharedFolderPath(root)
                        initialSnapshot = diskClient.downloadText("$root/couple.json")
                    }
                }
                check(initialSnapshot != null) {
                    "Не удалось найти общую папку OnlyForUs с кодом этой пары. " +
                        "Диагностика API: $lastFolderDiscoveryDiagnostic"
                }
                currentStep = "verifyCoupleSnapshot"
                val initialJson = JSONObject(initialSnapshot)
                check(initialJson.optString("id").equals(coupleId, ignoreCase = true)) {
                    "В выбранной общей папке находится другое пространство OnlyForUs. Синхронизация остановлена."
                }
                val changesDir = "$root/changes"
                val mediaDir = "$root/media"
                val coupleFile = "$root/couple.json"

                // Create only app-owned subfolders after the shared root and couple ID are verified.
                currentStep = "ensureFolder($changesDir)"
                diskClient.ensureFolder(changesDir)
                currentStep = "ensureFolder($mediaDir)"
                diskClient.ensureFolder(mediaDir)

                // 2. Push local pending ops & photos first (append-only, safe concurrently)
                currentStep = "pushPendingOps"
                val pending = dao.getPendingOps(coupleId)
                var pendingPushFailure: Exception? = null
                for (op in pending) {
                    try {
                        if (!op.photoRemoteName.isNullOrBlank()) {
                            val safeName = sanitizeMediaName(op.photoRemoteName)
                                ?: error("Недопустимое имя фотографии в очереди синхронизации")
                            val localPath = op.photoLocalPath
                                ?: error("Для фотографии $safeName отсутствует локальный файл. Запись оставлена в очереди.")
                            val localFile = File(localPath)
                            check(localFile.isFile) {
                                "Локальная фотография $safeName не найдена. Запись оставлена в очереди."
                            }
                            diskClient.uploadFile("$mediaDir/$safeName", localFile)
                        }
                        val fileName = "${op.createdAt}_${sanitizeSegment(op.opId)}.json"
                        diskClient.uploadText("$changesDir/$fileName", op.payloadJson)
                        dao.markEventProcessed(ProcessedEventEntity(op.opId, System.currentTimeMillis()))
                        dao.deletePendingOp(op.opId)
                        if (op.entityType == ENTITY_COUPLE && !op.photoLocalPath.isNullOrBlank()) {
                            val currentPhotoPath = dao.getCoupleSpace(coupleId)?.homePhotoLocalPath
                            if (currentPhotoPath != op.photoLocalPath) runCatching { File(op.photoLocalPath).delete() }
                        }
                        if (op.entityType == ENTITY_MEMORY && op.opType == "DELETE") {
                            val deletedMemory = dao.getMemoryById(op.entityId)
                            if (deletedMemory?.deletedAt != null) {
                                deletedMemory.localPhotoPath?.let { path ->
                                    runCatching { File(path).delete() }
                                    dao.updateMemoryLocalPhoto(deletedMemory.id, null)
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        dao.incrementRetry(op.opId)
                        if (pendingPushFailure == null) pendingPushFailure = e
                        Log.w(TAG, "Pending sync operation ${op.opId} remains queued; continuing with other changes", e)
                    }
                }

                // A failed outbox item must not block pulling the partner's changes.
                // Keep the canonical snapshot untouched until every local operation is published.
                currentStep = "applyRemoteCoupleSnapshot"
                applyRemoteCoupleSnapshot(coupleId, initialSnapshot)

                // Pull & apply unseen append-only change files.
                currentStep = "listChanges"
                val remoteChanges = diskClient.listFiles(changesDir)
                    .filter { it.type == "file" && it.name.endsWith(".json") }
                    .sortedBy { it.name }

                currentStep = "pullChanges"
                // Legacy clients publish a cumulative hugCount snapshot as well as
                // immutable hug events. Reconcile them with max(), never addition:
                // the snapshot may already include every event in this journal.
                val legacyHugEventIds = linkedSetOf<String>()
                for (item in remoteChanges) {
                    val raw = diskClient.downloadText(item.path) ?: continue
                    val eventJson = runCatching { JSONObject(raw) }.getOrNull()
                    val opId = eventJson?.optString("opId")
                        ?.takeIf { it.isNotBlank() }
                    val eventData = eventJson?.optJSONObject("data")
                    if (
                        opId != null &&
                        eventJson?.optString("entityType") == ENTITY_HUG &&
                        eventData != null &&
                        !eventData.has("hugCountersJson")
                    ) {
                        // Count even already-processed events: a clean install has no
                        // processed_events rows, while an existing install may have them.
                        legacyHugEventIds += opId
                    }
                    if (opId != null && dao.isEventProcessed(opId)) continue
                    applyChangeEvent(coupleId, raw)
                }

                // The append-only journal is the deduplicated source for legacy hugs.
                // Keep a larger snapshot baseline in case an older history predates
                // the journal, but never add journal events on top of that baseline.
                dao.getCoupleSpace(coupleId)?.let { localCouple ->
                    val reconciledLegacyHugs = maxOf(
                        localCouple.legacyHugCount,
                        legacyHugEventIds.size.toLong(),
                    )
                    val reconciledHugCount =
                        reconciledLegacyHugs + HugCounterState.total(localCouple.hugCountersJson)
                    if (
                        reconciledLegacyHugs != localCouple.legacyHugCount ||
                        reconciledHugCount != localCouple.hugCount
                    ) {
                        dao.upsertCoupleSpace(
                            localCouple.copy(
                                legacyHugCount = reconciledLegacyHugs,
                                hugCount = reconciledHugCount,
                            ),
                        )
                    }
                }

                // 5. Refresh the metadata snapshot after legacy journal reconciliation.
                currentStep = "uploadCoupleSnapshot"
                if (pendingPushFailure == null) {
                    dao.getCoupleSpace(coupleId)?.let { localCouple ->
                        diskClient.uploadText(coupleFile, serializeCoupleSnapshot(localCouple))
                    }
                }

                // 6. Download missing memory photos from Yandex Disk media/
                currentStep = "downloadMedia"
                val activeMemories = dao.getActiveMemories(coupleId)
                val memoriesDir = File(appContext.filesDir, "memories").apply { mkdirs() }
                for (memory in activeMemories) {
                    val remoteName = sanitizeMediaName(memory.photoRemoteName) ?: continue
                    val existingLocal = memory.localPhotoPath?.let { File(it) }
                    if (existingLocal != null && existingLocal.exists()) continue
                    val dest = File(memoriesDir, remoteName)
                    if (dest.exists() || diskClient.downloadFile("$mediaDir/$remoteName", dest)) {
                        dao.updateMemoryLocalPhoto(memory.id, dest.absolutePath)
                    }
                }

                val couplePhoto = dao.getCoupleSpace(coupleId)
                val homePhotoName = sanitizeMediaName(couplePhoto?.homePhotoRemoteName)
                if (homePhotoName != null) {
                    val existing = couplePhoto?.homePhotoLocalPath?.let(::File)
                    if (existing == null || !existing.isFile || existing.length() == 0L) {
                        currentStep = "downloadHomePhoto($homePhotoName)"
                        val photoDir = File(appContext.filesDir, "home_photo").apply { mkdirs() }
                        val destination = File(photoDir, homePhotoName)
                        var downloaded = destination.isFile && destination.length() > 0L
                        var attempt = 0
                        while (!downloaded && attempt < 3) {
                            if (attempt > 0) delay(1500L * attempt)
                            downloaded = diskClient.downloadFile("$mediaDir/$homePhotoName", destination) &&
                                destination.isFile && destination.length() > 0L
                            attempt += 1
                        }
                        check(downloaded) {
                            "Фотография $homePhotoName пока недоступна на Яндекс Диске. Синхронизация будет повторена."
                        }
                        dao.updateHomePhotoLocalPath(coupleId, destination.absolutePath)
                    }
                }

                pendingPushFailure?.let { failure ->
                    throw IllegalStateException(
                        "Не удалось отправить часть локальных изменений. Они сохранены в очереди; входящие изменения получены.",
                        failure,
                    )
                }
                sessionStore.setLastSyncedAt(System.currentTimeMillis())
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logAppError(TAG, OperationType.SYNC, "$coupleId:$currentStep", e)
                Result.failure(e)
            }
        }
    }

    suspend fun verifySharedFolderAccess(folderPath: String, coupleId: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            try {
                val normalized = YandexSessionStore.normalizeDiskFolderPath(folderPath)
                val exists = diskClient.folderExists(normalized)
                val rawSnapshot = if (exists) diskClient.downloadText("$normalized/couple.json") else null
                val remoteId = rawSnapshot?.let {
                    runCatching { JSONObject(it).optString("id") }.getOrNull()
                }
                if (!remoteId.isNullOrBlank() && remoteId.equals(coupleId, ignoreCase = true)) {
                    sessionStore.setSharedFolderPath(normalized)
                    return@withContext Result.success(true)
                }

                val discoveredPath = findSharedFolderPath(coupleId)
                if (discoveredPath != null) {
                    sessionStore.setSharedFolderPath(discoveredPath)
                    return@withContext Result.success(true)
                }

                if (!exists) return@withContext Result.success(false)
                if (rawSnapshot == null) {
                    return@withContext Result.failure(
                        IllegalStateException("В папке нет couple.json. Выберите принятую общую папку OnlyForUs."),
                    )
                }
                Result.failure(
                    IllegalStateException("В этой папке нет пространства с кодом текущей пары."),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(Exception(friendlyNetworkError(e), e))
            }
        }

    /**
     * Finds the accepted shared folder on this account. Yandex Disk mounts an
     * invited shared folder as a copy, so its path can differ from the owner's.
     * We identify the correct folder by the couple ID stored in couple.json,
     * not by assuming both accounts have the same path.
     */
    suspend fun findSharedFolderPath(coupleId: String): String? = withContext(Dispatchers.IO) {
        val candidates = linkedSetOf(
            YandexSessionStore.normalizeDiskFolderPath(sessionStore.getSharedFolderPath()),
            "disk:/onlyforuscloud",
            "disk:/onlyforus/onlyforuscloud",
        )
        val diagnostics = mutableListOf<String>()

        suspend fun inspectCandidate(candidate: String): String? {
            return try {
                val exists = diskClient.folderExists(candidate)
                if (!exists) {
                    diagnostics += "$candidate: папка не найдена (404)"
                    return null
                }
                val snapshot = diskClient.downloadText("$candidate/couple.json")
                if (snapshot == null) {
                    diagnostics += "$candidate: couple.json не найден (404)"
                    return null
                }
                val remoteId = runCatching { JSONObject(snapshot).optString("id") }.getOrNull()
                val matches = remoteId.equals(coupleId, ignoreCase = true)
                diagnostics += "$candidate: couple.json прочитан, ID ${if (matches) "совпадает" else "не совпадает/пустой"}"
                if (matches) candidate else null
            } catch (e: Exception) {
                val detail = if (e is com.example.data.SyncApiException) {
                    "HTTP ${e.httpCode} (${e.errorCode ?: "unknown"})"
                } else {
                    e.javaClass.simpleName
                }
                diagnostics += "$candidate: ошибка $detail"
                null
            }
        }

        for (candidate in candidates.toList()) {
            val found = inspectCandidate(candidate)
            if (found != null) {
                lastFolderDiscoveryDiagnostic = "найдена папка $found"
                return@withContext found
            }
        }

        try {
            val rootItems = diskClient.listFiles("disk:/")
            val directories = rootItems.filter { it.type == "dir" }
            diagnostics += "корень disk:/ доступен, папок: ${directories.size}"
            directories.forEach { item ->
                diagnostics += "корень: ${item.name} (${item.path})"
                // A shared folder can itself be mounted directly in the invited user's
                // disk root (for example disk:/OnlyForUs). Inspect every root directory
                // instead of assuming a particular lowercase nested folder structure.
                candidates.add(YandexSessionStore.normalizeDiskFolderPath(item.path))

                val children = diskClient.listFiles(item.path)
                diagnostics += "${item.path}: вложенных элементов ${children.size}"
                children.filter { it.type == "dir" }.forEach { child ->
                    candidates.add(YandexSessionStore.normalizeDiskFolderPath(child.path))
                }
            }
        } catch (e: Exception) {
            val detail = if (e is com.example.data.SyncApiException) {
                "HTTP ${e.httpCode} (${e.errorCode ?: "unknown"})"
            } else {
                e.javaClass.simpleName
            }
            diagnostics += "список корня disk:/: ошибка $detail"
        }

        for (candidate in candidates) {
            val found = inspectCandidate(candidate)
            if (found != null) {
                lastFolderDiscoveryDiagnostic = "найдена папка $found"
                return@withContext found
            }
        }

        lastFolderDiscoveryDiagnostic = diagnostics.take(12).joinToString("; ")
            .ifBlank { "API не вернул ни одной записи о папке" }
        Log.w(TAG, "Shared-folder discovery: $lastFolderDiscoveryDiagnostic")
        null
    }

    suspend fun initializeCoupleSpace(folderPath: String, couple: CoupleSpaceEntity): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val root = YandexSessionStore.normalizeDiskFolderPath(folderPath)
                val coupleFile = "$root/couple.json"
                val changesDir = "$root/changes"
                val mediaDir = "$root/media"

                if (!diskClient.folderExists(root)) {
                    // Folder creation is allowed only from the explicit "Create our space" action.
                    diskClient.ensureFolder(root)
                }

                val existingSnapshot = diskClient.downloadText(coupleFile)
                if (existingSnapshot != null) {
                    val existingId = runCatching { JSONObject(existingSnapshot).optString("id") }.getOrNull()
                    check(existingId.equals(couple.id, ignoreCase = true)) {
                        "В выбранной папке уже находится другое пространство OnlyForUs."
                    }
                } else {
                    check(diskClient.listFiles(root).isEmpty()) {
                        "Выбранная папка не пустая и в ней нет пространства OnlyForUs. Выберите отдельную пустую папку."
                    }
                    diskClient.uploadText(coupleFile, serializeCoupleSnapshot(couple))
                }

                diskClient.ensureFolder(changesDir)
                diskClient.ensureFolder(mediaDir)
                sessionStore.setSharedFolderPath(root)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(Exception(friendlyNetworkError(e), e))
            }
        }

    private suspend fun applyRemoteCoupleSnapshot(coupleId: String, rawJson: String) {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val remoteCoupleId = json.optString("id").ifBlank { coupleId }
        if (remoteCoupleId != coupleId) return
        val local = dao.getCoupleSpace(coupleId)
        val mergedMembers = buildSet {
            local?.memberUidsCsv?.split(",")?.filter { it.isNotBlank() }?.let(::addAll)
            json.optJSONArray("memberUids")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.joinToString(",")

        val remoteStartUpdated = json.optLong("startDateUpdatedAt", 0L)
        val remoteStartValue = if (json.isNull("startDateEpochDay")) "" else json.optLong("startDateEpochDay").toString()
        val useRemoteStart = local == null || remoteFieldWins(
            remoteStartUpdated,
            local.startDateUpdatedAt,
            remoteStartValue,
            local.startDateEpochDay?.toString().orEmpty(),
        )
        val remoteLyovaUpdated = json.optLong("lyovaMoodUpdatedAt", 0L)
        val remoteLyovaMood = json.optString("lyovaMood").ifBlank { null }
        val remoteLyovaStatus = json.optString("lyovaStatus")
        val useRemoteLyova = local == null || remoteFieldWins(
            remoteLyovaUpdated,
            local.lyovaMoodUpdatedAt,
            "${remoteLyovaMood.orEmpty()}\u0000$remoteLyovaStatus",
            "${local.lyovaMood.orEmpty()}\u0000${local.lyovaStatus}",
        )
        val remoteUlyashaUpdated = json.optLong("ulyashaMoodUpdatedAt", 0L)
        val remoteUlyashaMood = json.optString("ulyashaMood").ifBlank { null }
        val remoteUlyashaStatus = json.optString("ulyashaStatus")
        val useRemoteUlyasha = local == null || remoteFieldWins(
            remoteUlyashaUpdated,
            local.ulyashaMoodUpdatedAt,
            "${remoteUlyashaMood.orEmpty()}\u0000$remoteUlyashaStatus",
            "${local.ulyashaMood.orEmpty()}\u0000${local.ulyashaStatus}",
        )

        val remoteHelpPingAt = json.optLong("helpPingAt", 0L)
        val remoteHelpPingKey = "${json.optString("helpPingMessage")}\u0000${json.optString("helpPingError")}"
        val useRemoteHelpPing = local == null || remoteFieldWins(
            remoteHelpPingAt,
            local.helpPingAt,
            remoteHelpPingKey,
            "${local.helpPingMessage}\u0000${local.helpPingError}",
        )

        val remoteLyovaAvatarUpdatedAt = json.optLong("lyovaAvatarUpdatedAt", 0L)
        val remoteLyovaAvatar = PartnerAvatars.sanitizeKey(json.optString("lyovaAvatarKey"))
        val useRemoteLyovaAvatar = local == null || remoteFieldWins(
            remoteLyovaAvatarUpdatedAt,
            local.lyovaAvatarUpdatedAt,
            remoteLyovaAvatar,
            local.lyovaAvatarKey,
        )
        val remoteUlyashaAvatarUpdatedAt = json.optLong("ulyashaAvatarUpdatedAt", 0L)
        val remoteUlyashaAvatar = PartnerAvatars.sanitizeKey(json.optString("ulyashaAvatarKey"))
        val useRemoteUlyashaAvatar = local == null || remoteFieldWins(
            remoteUlyashaAvatarUpdatedAt,
            local.ulyashaAvatarUpdatedAt,
            remoteUlyashaAvatar,
            local.ulyashaAvatarKey,
        )

        val remoteHomePhotoName = if (json.isNull("homePhotoRemoteName")) {
            null
        } else {
            sanitizeMediaName(json.optString("homePhotoRemoteName").ifBlank { null })
        }
        val remoteHomePhotoUpdatedAt = json.optLong("homePhotoUpdatedAt", 0L)
        val remoteHomePhotoRevision = json.optLong("homePhotoRevision", 0L).coerceAtLeast(0L)
        val remoteHomePhotoAuthorUid = json.optString("homePhotoAuthorUid")
            .ifBlank { json.optString("ownerUid") }
        val remoteHomePhotoDeletedAt = if (json.isNull("homePhotoDeletedAt")) null else json.optLong("homePhotoDeletedAt")
        val localHomePhotoDeletedAt = local?.homePhotoDeletedAt
        val homePhotoVersionOrder = if (local == null) {
            1
        } else {
            compareHomePhotoVersion(
                remoteHomePhotoRevision,
                remoteHomePhotoAuthorUid,
                local.homePhotoRevision,
                local.homePhotoAuthorUid.ifBlank { local.ownerUid },
            )
        }
        val remoteHomePhotoTieBreak = remoteHomePhotoName.orEmpty()
        val localHomePhotoTieBreak = local?.homePhotoRemoteName.orEmpty()
        val useRemoteHomePhoto = local == null ||
            ((remoteHomePhotoDeletedAt != null) != (localHomePhotoDeletedAt != null) && remoteHomePhotoDeletedAt != null) ||
            ((remoteHomePhotoDeletedAt != null) == (localHomePhotoDeletedAt != null) &&
                (homePhotoVersionOrder > 0 ||
                    (homePhotoVersionOrder == 0 && remoteHomePhotoTieBreak > localHomePhotoTieBreak)))

        val mergedHugCounters = HugCounterState.merge(
            local?.hugCountersJson ?: "{}",
            json.optString("hugCountersJson", "{}"),
        )
        val localLegacyHugs = maxOf(
            local?.legacyHugCount ?: 0L,
            ((local?.hugCount ?: 0L) - HugCounterState.total(local?.hugCountersJson ?: "{}")).coerceAtLeast(0L),
        )
        // A pre-1.0.9 client knows nothing about CRDT counters. Its aggregate
        // hugCount is usable as a legacy baseline only before this install has
        // CRDT hugs; afterward it may already include some replayed CRDT events.
        val remoteLegacyHugs = if (json.has("legacyHugCount")) {
            json.optLong("legacyHugCount", 0L).coerceAtLeast(0L)
        } else if (HugCounterState.total(local?.hugCountersJson ?: "{}") > 0L) {
            // Once this install has CRDT hugs, an old client may have rewritten
            // hugCount after replaying some of those events. That aggregate is
            // ambiguous; keep the known legacy baseline and reconcile old events
            // from the append-only journal below instead of double-counting CRDT hugs.
            localLegacyHugs
        } else {
            (json.optLong("hugCount", 0L) - HugCounterState.total(mergedHugCounters)).coerceAtLeast(0L)
        }
        val mergedLegacyHugs = maxOf(localLegacyHugs, remoteLegacyHugs)

        val merged = CoupleSpaceEntity(
            id = coupleId,
            ownerUid = local?.ownerUid?.ifBlank { json.optString("ownerUid") }
                ?: json.optString("ownerUid"),
            memberUidsCsv = mergedMembers,
            startDateEpochDay = if (useRemoteStart) {
                if (json.isNull("startDateEpochDay")) null else json.optLong("startDateEpochDay")
            } else {
                local.startDateEpochDay
            },
            startDateUpdatedAt = if (useRemoteStart) remoteStartUpdated else local.startDateUpdatedAt,
            lyovaMood = if (useRemoteLyova) remoteLyovaMood else local.lyovaMood,
            lyovaStatus = if (useRemoteLyova) remoteLyovaStatus else local.lyovaStatus,
            lyovaMoodUpdatedAt = if (useRemoteLyova) remoteLyovaUpdated else local.lyovaMoodUpdatedAt,
            ulyashaMood = if (useRemoteUlyasha) remoteUlyashaMood else local.ulyashaMood,
            ulyashaStatus = if (useRemoteUlyasha) remoteUlyashaStatus else local.ulyashaStatus,
            ulyashaMoodUpdatedAt = if (useRemoteUlyasha) remoteUlyashaUpdated else local.ulyashaMoodUpdatedAt,
            hugCountersJson = mergedHugCounters,
            legacyHugCount = mergedLegacyHugs,
            hugCount = mergedLegacyHugs + HugCounterState.total(mergedHugCounters),
            lastHugBy = if (json.optLong("lastHugAt", 0L) >= (local?.lastHugAt ?: 0L)) {
                json.optString("lastHugBy").ifBlank { local?.lastHugBy }
            } else {
                local?.lastHugBy
            },
            lastHugAt = maxOf(local?.lastHugAt ?: 0L, json.optLong("lastHugAt", 0L)),
            helpPingAt = if (useRemoteHelpPing) remoteHelpPingAt else local.helpPingAt,
            helpPingMessage = if (useRemoteHelpPing) json.optString("helpPingMessage") else local.helpPingMessage,
            helpPingError = if (useRemoteHelpPing) json.optString("helpPingError") else local.helpPingError,
            helpPingSeenAt = maxOf(local?.helpPingSeenAt ?: 0L, json.optLong("helpPingSeenAt", 0L)),
            lyovaAvatarKey = if (useRemoteLyovaAvatar) remoteLyovaAvatar else local.lyovaAvatarKey,
            lyovaAvatarUpdatedAt = if (useRemoteLyovaAvatar) remoteLyovaAvatarUpdatedAt else local.lyovaAvatarUpdatedAt,
            ulyashaAvatarKey = if (useRemoteUlyashaAvatar) remoteUlyashaAvatar else local.ulyashaAvatarKey,
            ulyashaAvatarUpdatedAt = if (useRemoteUlyashaAvatar) remoteUlyashaAvatarUpdatedAt else local.ulyashaAvatarUpdatedAt,
            homePhotoRemoteName = if (useRemoteHomePhoto) remoteHomePhotoName else local?.homePhotoRemoteName,
            homePhotoLocalPath = if (useRemoteHomePhoto) {
                if (remoteHomePhotoName != null && remoteHomePhotoName == local?.homePhotoRemoteName) local?.homePhotoLocalPath else null
            } else local?.homePhotoLocalPath,
            homePhotoUpdatedAt = if (useRemoteHomePhoto) {
                remoteHomePhotoUpdatedAt
            } else local?.homePhotoUpdatedAt ?: 0L,
            homePhotoRevision = if (useRemoteHomePhoto) remoteHomePhotoRevision else local?.homePhotoRevision ?: 0L,
            homePhotoAuthorUid = if (useRemoteHomePhoto) remoteHomePhotoAuthorUid else local?.homePhotoAuthorUid.orEmpty(),
            homePhotoDeletedAt = if (useRemoteHomePhoto) remoteHomePhotoDeletedAt else local?.homePhotoDeletedAt,
            revision = maxOf(local?.revision ?: 0L, json.optLong("revision", 0L)),
            createdAt = minPositive(local?.createdAt ?: 0L, json.optLong("createdAt", 0L)),
            updatedAt = maxOf(local?.updatedAt ?: 0L, json.optLong("updatedAt", 0L)),
        )
        dao.upsertCoupleSpace(merged)
    }

    private suspend fun applyChangeEvent(coupleId: String, rawJson: String): Boolean {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        val opId = json.optString("opId").takeIf { it.isNotBlank() } ?: return false
        if (dao.isEventProcessed(opId)) return true
        val entityType = json.optString("entityType")
        val data = json.optJSONObject("data") ?: return false

        // Keep malformed or newer unsupported events unprocessed so a later app version
        // or a repaired remote file can apply them instead of silently losing the change.
        if (entityType !in SUPPORTED_ENTITY_TYPES) return false
        if (entityType != ENTITY_COUPLE && entityType != ENTITY_HUG && data.optString("id").isBlank()) {
            return false
        }

        val applied = when (entityType) {
            ENTITY_COUPLE -> { mergeCoupleEvent(coupleId, data); true }
            ENTITY_HUG -> mergeHugEvent(coupleId, opId, data)
            ENTITY_NOTE -> { mergeNoteEvent(coupleId, data); true }
            ENTITY_IDEA -> { mergeIdeaEvent(coupleId, data); true }
            ENTITY_DATE -> { mergeSpecialDateEvent(coupleId, data); true }
            ENTITY_MEMORY -> { mergeMemoryEvent(coupleId, data); true }
            ENTITY_WISHLIST -> { mergeWishlistEvent(coupleId, data); true }
            ENTITY_GAME -> { mergeGameEvent(coupleId, data); true }
            else -> false
        }
        if (!applied) return false
        dao.markEventProcessed(ProcessedEventEntity(opId, System.currentTimeMillis()))
        return true
    }

    private suspend fun mergeCoupleEvent(coupleId: String, data: JSONObject) {
        applyRemoteCoupleSnapshot(
            coupleId = coupleId,
            rawJson = data.apply { put("id", coupleId) }.toString(),
        )
    }

    private suspend fun mergeHugEvent(coupleId: String, opId: String, data: JSONObject): Boolean {
        val hugKey = if (opId.startsWith("hug_")) opId else "hug_$opId"
        if (dao.isEventProcessed(hugKey)) return true
        val local = dao.getCoupleSpace(coupleId) ?: return false
        val sentAt = data.optLong("lastHugAt", 0L)
        val sender = data.optString("sender").ifBlank { local.lastHugBy }
        val mergedCounters = HugCounterState.merge(
            local.hugCountersJson,
            data.optString("hugCountersJson", "{}"),
        )
        // Legacy events are counted from the complete append-only journal after
        // the pull pass. Do not increment here: the couple.json snapshot may
        // already include this event, which would otherwise count it twice.
        val legacyCount = local.legacyHugCount
        dao.applyRemoteHug(
            local.copy(
                hugCountersJson = mergedCounters,
                legacyHugCount = legacyCount,
                hugCount = legacyCount + HugCounterState.total(mergedCounters),
                lastHugBy = if (sentAt >= local.lastHugAt) sender else local.lastHugBy,
                lastHugAt = maxOf(local.lastHugAt, sentAt),
                updatedAt = maxOf(local.updatedAt, sentAt),
            ),
            ProcessedEventEntity(hugKey, System.currentTimeMillis()),
        )
        return true
    }

    private suspend fun mergeNoteEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getNoteById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remote = LoveNoteEntity(
            id = id,
            coupleId = coupleId,
            authorUid = data.optString("authorUid"),
            author = data.optString("author"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            body = data.optString("body"),
            category = data.optString("category"),
            paperTint = data.optString("paperTint"),
            favorite = data.optBoolean("favorite", false),
            revision = data.optLong("revision", 0L),
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt"),
        )
        if (local != null && !remoteWins(
                local.updatedAt, local.revision, local.authorUid, local.deletedAt,
                stableTieBreakKey(local.toDoc().copy(memberUids = local.toDoc().memberUids.sorted())),
                remote.updatedAt, remote.revision, remote.authorUid, remote.deletedAt,
                stableTieBreakKey(remote.toDoc().copy(memberUids = remote.toDoc().memberUids.sorted())),
            )
        ) return
        dao.upsertNote(remote)
    }

        private suspend fun mergeIdeaEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getIdeaById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remote = DateIdeaEntity(
            id = id,
            coupleId = coupleId,
            authorUid = data.optString("authorUid"),
            author = data.optString("author"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            details = data.optString("details"),
            category = data.optString("category"),
            done = data.optBoolean("done", false),
            favorite = data.optBoolean("favorite", false),
            revision = data.optLong("revision", 0L),
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt"),
        )
        if (local != null && !remoteWins(
                local.updatedAt, local.revision, local.authorUid, local.deletedAt,
                stableTieBreakKey(local.toDoc().copy(memberUids = local.toDoc().memberUids.sorted())),
                remote.updatedAt, remote.revision, remote.authorUid, remote.deletedAt,
                stableTieBreakKey(remote.toDoc().copy(memberUids = remote.toDoc().memberUids.sorted())),
            )
        ) return
        dao.upsertIdea(remote)
    }

        private suspend fun mergeSpecialDateEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getSpecialDateById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remote = SpecialDateEntity(
            id = id,
            coupleId = coupleId,
            authorUid = data.optString("authorUid"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            epochDay = data.optLong("epochDay", 0L),
            repeatsYearly = data.optBoolean("repeatsYearly", true),
            iconKey = data.optString("iconKey", "HEART"),
            revision = data.optLong("revision", 0L),
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt"),
        )
        if (local != null && !remoteWins(
                local.updatedAt, local.revision, local.authorUid, local.deletedAt,
                stableTieBreakKey(local.toDoc().copy(memberUids = local.toDoc().memberUids.sorted())),
                remote.updatedAt, remote.revision, remote.authorUid, remote.deletedAt,
                stableTieBreakKey(remote.toDoc().copy(memberUids = remote.toDoc().memberUids.sorted())),
            )
        ) return
        dao.upsertSpecialDate(remote)
    }

        private suspend fun mergeMemoryEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getMemoryById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remoteDeletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt")
        val remote = MemoryEntity(
            id = id,
            coupleId = coupleId,
            authorUid = data.optString("authorUid"),
            author = data.optString("author"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            story = data.optString("story"),
            epochDay = data.optLong("epochDay", 0L),
            photoRemoteName = sanitizeMediaName(data.optString("photoRemoteName").ifBlank { null }),
            localPhotoPath = if (remoteDeletedAt == null &&
                sanitizeMediaName(data.optString("photoRemoteName").ifBlank { null }) == local?.photoRemoteName
            ) local?.localPhotoPath else null,
            revision = data.optLong("revision", 0L),
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = remoteDeletedAt,
        )
        if (local != null && !remoteWins(
                local.updatedAt, local.revision, local.authorUid, local.deletedAt,
                stableTieBreakKey(local.toDoc().copy(memberUids = local.toDoc().memberUids.sorted())),
                remote.updatedAt, remote.revision, remote.authorUid, remote.deletedAt,
                stableTieBreakKey(remote.toDoc().copy(memberUids = remote.toDoc().memberUids.sorted())),
            )
        ) return
        dao.upsertMemory(remote)
        if (remoteDeletedAt != null) {
            local?.localPhotoPath?.let { path -> runCatching { File(path).delete() } }
        }
    }

        private suspend fun mergeWishlistEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getWishlistItemById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remoteRevision = data.optLong("revision", 0L)
        val remoteAuthor = data.optString("authorUid")
        val remote = WishlistItemEntity(
            id = id,
            coupleId = coupleId,
            authorUid = remoteAuthor,
            ownerPartner = data.optString("ownerPartner"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            notes = data.optString("notes"),
            link = data.optString("link"),
            priceHint = data.optString("priceHint"),
            priority = data.optString("priority"),
            purchased = data.optBoolean("purchased", false),
            revision = remoteRevision,
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt"),
        )
        if (local != null && !wishlistRemoteWins(local, remote)) {
            return
        }
        dao.upsertWishlistItem(remote)
    }

    private suspend fun mergeGameEvent(coupleId: String, data: JSONObject) {
        val id = data.optString("id").ifBlank { return }
        val local = dao.getGameById(id)
        val remoteUpdatedAt = data.optLong("updatedAt", 0L)
        val remote = GameEntity(
            id = id,
            coupleId = coupleId,
            authorUid = data.optString("authorUid"),
            addedBy = data.optString("addedBy"),
            memberUidsCsv = decodeArrayToCsv(data.optJSONArray("memberUids")),
            title = data.optString("title"),
            platform = data.optString("platform"),
            genre = data.optString("genre"),
            coop = data.optBoolean("coop", true),
            status = data.optString("status"),
            rating = data.optInt("rating", 0).coerceIn(0, 5),
            review = data.optString("review"),
            completedAt = if (data.isNull("completedAt")) null else data.optLong("completedAt"),
            revision = data.optLong("revision", 0L),
            createdAt = data.optLong("createdAt", remoteUpdatedAt),
            updatedAt = remoteUpdatedAt,
            deletedAt = if (data.isNull("deletedAt")) null else data.optLong("deletedAt"),
        )
        if (local != null && !remoteWins(
                local.updatedAt, local.revision, local.authorUid, local.deletedAt,
                stableTieBreakKey(local.toDoc().copy(memberUids = local.toDoc().memberUids.sorted())),
                remote.updatedAt, remote.revision, remote.authorUid, remote.deletedAt,
                stableTieBreakKey(remote.toDoc().copy(memberUids = remote.toDoc().memberUids.sorted())),
            )
        ) return
        dao.upsertGame(remote)
    }

        private fun remoteWins(
        localUpdatedAt: Long,
        localRevision: Long,
        localAuthor: String,
        localDeletedAt: Long?,
        localTieBreakKey: String,
        remoteUpdatedAt: Long,
        remoteRevision: Long,
        remoteAuthor: String,
        remoteDeletedAt: Long?,
        remoteTieBreakKey: String,
    ): Boolean {
        // A tombstone must beat an active copy even when device clocks differ.
        if ((remoteDeletedAt != null) != (localDeletedAt != null)) return remoteDeletedAt != null
        if (remoteRevision != localRevision) return remoteRevision > localRevision
        if (remoteUpdatedAt != localUpdatedAt) return remoteUpdatedAt > localUpdatedAt
        if (remoteAuthor != localAuthor) return remoteAuthor > localAuthor
        // Devices belonging to one partner share authorUid. Compare canonical payloads
        // so simultaneous edits with equal clocks/revisions converge on the same row.
        return remoteTieBreakKey > localTieBreakKey
    }

    private fun stableTieBreakKey(value: Any): String = value.toString()

    private fun wishlistRemoteWins(
        local: WishlistItemEntity,
        remote: WishlistItemEntity,
    ): Boolean {
        if ((remote.deletedAt != null) != (local.deletedAt != null)) return remote.deletedAt != null
        if (remote.revision != local.revision) return remote.revision > local.revision
        if (remote.updatedAt != local.updatedAt) return remote.updatedAt > local.updatedAt
        if (remote.authorUid != local.authorUid) return remote.authorUid > local.authorUid
        return wishlistTieBreakKey(remote) > wishlistTieBreakKey(local)
    }

    private fun wishlistTieBreakKey(item: WishlistItemEntity): String =
        listOf(
            item.ownerPartner,
            item.memberUidsCsv.split(',').filter { it.isNotBlank() }.sorted().joinToString(","),
            item.title,
            item.notes,
            item.link,
            item.priceHint,
            item.priority,
            item.purchased.toString(),
            item.deletedAt?.toString().orEmpty(),
        ).joinToString("\u0000")

    private fun remoteFieldWins(
        remoteUpdatedAt: Long,
        localUpdatedAt: Long,
        remoteValueKey: String,
        localValueKey: String,
    ): Boolean =
        remoteUpdatedAt > localUpdatedAt ||
            (remoteUpdatedAt == localUpdatedAt && remoteValueKey > localValueKey)

    private fun compareHomePhotoVersion(
        firstRevision: Long,
        firstAuthorUid: String,
        secondRevision: Long,
        secondAuthorUid: String,
    ): Int {
        val revisionOrder = firstRevision.compareTo(secondRevision)
        return if (revisionOrder != 0) revisionOrder else firstAuthorUid.compareTo(secondAuthorUid)
    }

    private fun sanitizeMediaName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        return name.takeIf { safeFileRegex.matches(it) }
    }

    private fun sanitizeSegment(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)

    private fun decodeArrayToCsv(array: JSONArray?): String {
        if (array == null) return ""
        val items = mutableListOf<String>()
        for (i in 0 until array.length()) {
            array.optString(i).takeIf { it.isNotBlank() }?.let(items::add)
        }
        return items.distinct().joinToString(",")
    }

    private fun minPositive(a: Long, b: Long): Long = when {
        a <= 0L -> b
        b <= 0L -> a
        else -> minOf(a, b)
    }

    companion object {
        private val processSyncMutex = Mutex()
        private const val TAG = "YandexSyncEngine"
        const val ENTITY_COUPLE = "COUPLE"
        const val ENTITY_HUG = "HUG"
        const val ENTITY_NOTE = "NOTE"
        const val ENTITY_IDEA = "IDEA"
        const val ENTITY_DATE = "DATE"
        const val ENTITY_MEMORY = "MEMORY"
        const val ENTITY_WISHLIST = "WISHLIST"
        const val ENTITY_GAME = "GAME"
        private val SUPPORTED_ENTITY_TYPES = setOf(
            ENTITY_COUPLE,
            ENTITY_HUG,
            ENTITY_NOTE,
            ENTITY_IDEA,
            ENTITY_DATE,
            ENTITY_MEMORY,
            ENTITY_WISHLIST,
            ENTITY_GAME,
        )

        fun serializeCoupleSnapshot(entity: CoupleSpaceEntity): String = JSONObject().apply {
            put("id", entity.id)
            put("ownerUid", entity.ownerUid)
            put("memberUids", JSONArray(entity.memberUidsCsv.split(",").filter { it.isNotBlank() }))
            if (entity.startDateEpochDay == null) put("startDateEpochDay", JSONObject.NULL)
            else put("startDateEpochDay", entity.startDateEpochDay)
            put("startDateUpdatedAt", entity.startDateUpdatedAt)
            if (entity.lyovaMood == null) put("lyovaMood", JSONObject.NULL) else put("lyovaMood", entity.lyovaMood)
            put("lyovaStatus", entity.lyovaStatus)
            put("lyovaMoodUpdatedAt", entity.lyovaMoodUpdatedAt)
            if (entity.ulyashaMood == null) put("ulyashaMood", JSONObject.NULL) else put("ulyashaMood", entity.ulyashaMood)
            put("ulyashaStatus", entity.ulyashaStatus)
            put("ulyashaMoodUpdatedAt", entity.ulyashaMoodUpdatedAt)
            put("hugCount", entity.hugCount)
            put("hugCountersJson", entity.hugCountersJson)
            put("legacyHugCount", entity.legacyHugCount)
            if (entity.lastHugBy == null) put("lastHugBy", JSONObject.NULL) else put("lastHugBy", entity.lastHugBy)
            put("lastHugAt", entity.lastHugAt)
            put("helpPingAt", entity.helpPingAt)
            put("helpPingMessage", entity.helpPingMessage)
            put("helpPingError", entity.helpPingError)
            put("helpPingSeenAt", entity.helpPingSeenAt)
            put("lyovaAvatarKey", PartnerAvatars.sanitizeKey(entity.lyovaAvatarKey))
            put("lyovaAvatarUpdatedAt", entity.lyovaAvatarUpdatedAt)
            put("ulyashaAvatarKey", PartnerAvatars.sanitizeKey(entity.ulyashaAvatarKey))
            put("ulyashaAvatarUpdatedAt", entity.ulyashaAvatarUpdatedAt)
            if (entity.homePhotoRemoteName == null) put("homePhotoRemoteName", JSONObject.NULL)
            else put("homePhotoRemoteName", entity.homePhotoRemoteName)
            put("homePhotoUpdatedAt", entity.homePhotoUpdatedAt)
            put("homePhotoRevision", entity.homePhotoRevision)
            put("homePhotoAuthorUid", entity.homePhotoAuthorUid)
            if (entity.homePhotoDeletedAt == null) put("homePhotoDeletedAt", JSONObject.NULL)
            else put("homePhotoDeletedAt", entity.homePhotoDeletedAt)
            put("revision", entity.revision)
            put("createdAt", entity.createdAt)
            put("updatedAt", entity.updatedAt)
        }.toString()
    }
}
