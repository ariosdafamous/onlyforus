package com.example.data.yandex

import com.example.data.SyncApiException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoupleSyncWorkerTest {
    @Test
    fun authenticationAndPermissionErrorsAreNotRetriedForever() {
        assertTrue(CoupleSyncWorker.isPermanentSyncFailure(SyncApiException(401, "expired")))
        assertTrue(CoupleSyncWorker.isPermanentSyncFailure(SyncApiException(403, "forbidden")))
    }

    @Test
    fun transientServerAndNetworkErrorsRemainRetryable() {
        assertFalse(CoupleSyncWorker.isPermanentSyncFailure(SyncApiException(429, "rate limited")))
        assertFalse(CoupleSyncWorker.isPermanentSyncFailure(SyncApiException(503, "unavailable")))
        assertFalse(CoupleSyncWorker.isPermanentSyncFailure(IllegalStateException("offline")))
    }

    @Test
    fun staleWorkerIsSkipsWorkForReplacedPairAndKeepsMatchingWorkAlive() {
        assertTrue(CoupleSyncWorker.isStaleCoupleWork("NEWSPACE", "OLDSPACE"))
        assertTrue(CoupleSyncWorker.isStaleCoupleWork(null, "OLDSPACE"))
        assertTrue(CoupleSyncWorker.isStaleCoupleWork("  ", "OLDSPACE"))
        assertFalse(CoupleSyncWorker.isStaleCoupleWork("OLDSPACE", "OLDSPACE"))
    }

    @Test
    fun permanentFailureIsDetectedThroughWrappedCause() {
        val wrapped = IllegalStateException("sync failed", SyncApiException(401, "expired"))
        assertTrue(CoupleSyncWorker.isPermanentSyncFailure(wrapped))
    }
}
