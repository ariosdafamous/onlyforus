package com.example.data.yandex

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.CoupleRepository
import com.example.data.SyncApiException
import com.example.data.local.OnlyForUsDatabase
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * Persistent network-constrained sync. Pending operations remain in Room until
 * their immutable event files are uploaded successfully.
 */
class CoupleSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val coupleId = inputData.getString(KEY_COUPLE_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val sessionStore = YandexSessionStore(applicationContext)
        val session = sessionStore.getSession()
            ?: return Result.failure(workDataOf(KEY_ERROR to "Сессия Яндекса недоступна. Требуется повторный вход."))
        val dao = OnlyForUsDatabase.getInstance(applicationContext).dao()
        val repository = CoupleRepository(
            appContext = applicationContext,
            dao = dao,
            sessionStore = sessionStore,
            currentUserId = session.userId,
        )

        // Drain writes that arrived while a previous sync was already running.
        repeat(MAX_DRAIN_PASSES) {
            val result = repository.syncNow(coupleId)
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (error is SyncApiException && error.httpCode in setOf(401, 403)) {
                    return Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Требуется повторная авторизация Яндекса.")))
                }
                return Result.retry()
            }
            if (dao.getPendingOpsCount(coupleId) == 0) {
                // Give a concurrent UI edit a chance to enter the durable outbox
                // before declaring this work item fully drained.
                delay(500)
                if (dao.getPendingOpsCount(coupleId) == 0) return Result.success()
            }
        }
        return Result.retry()
    }

    companion object {
        const val KEY_COUPLE_ID = "couple_id"
        const val KEY_ERROR = "sync_error"
        private const val MAX_DRAIN_PASSES = 5
    }
}

object CoupleSyncScheduler {
    private const val ONE_TIME_PREFIX = "couple_sync_"
    private const val PERIODIC_PREFIX = "couple_periodic_sync_"

    fun cancel(context: Context, coupleId: String) {
        if (coupleId.isBlank()) return
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.cancelUniqueWork(ONE_TIME_PREFIX + coupleId)
        workManager.cancelUniqueWork(PERIODIC_PREFIX + coupleId)
    }

    fun enqueue(context: Context, coupleId: String) {
        if (coupleId.isBlank()) return
        val workManager = WorkManager.getInstance(context.applicationContext)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<CoupleSyncWorker>()
            .setInputData(workDataOf(CoupleSyncWorker.KEY_COUPLE_ID to coupleId))
            .setConstraints(constraints)
            .setInitialDelay(2, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            ONE_TIME_PREFIX + coupleId,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )

        val periodic = PeriodicWorkRequestBuilder<CoupleSyncWorker>(6, TimeUnit.HOURS)
            .setInputData(workDataOf(CoupleSyncWorker.KEY_COUPLE_ID to coupleId))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_PREFIX + coupleId,
            ExistingPeriodicWorkPolicy.KEEP,
            periodic,
        )
    }
}
