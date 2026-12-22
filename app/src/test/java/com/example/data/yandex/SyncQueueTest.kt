package com.example.data.yandex

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OnlyForUsDao
import com.example.data.local.OnlyForUsDatabase
import com.example.data.local.PendingSyncOpEntity
import com.example.data.local.ProcessedEventEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncQueueTest {

    @Test
    fun pendingOperations_areOrderedAndIsolatedByCouple() = withDao { dao ->
        dao.enqueueOp(operation("later", "couple-a", createdAt = 20L))
        dao.enqueueOp(operation("other-couple", "couple-b", createdAt = 5L))
        dao.enqueueOp(operation("earlier", "couple-a", createdAt = 10L))

        assertEquals(
            listOf("earlier", "later"),
            dao.getPendingOps("couple-a").map { it.opId },
        )
        assertEquals(
            listOf("other-couple"),
            dao.getPendingOps("couple-b").map { it.opId },
        )
    }

    @Test
    fun retryIncrementsCounterWithoutRemovingOrChangingPayload() = withDao { dao ->
        val original = operation("retry-me", "couple-a", createdAt = 10L)
        dao.enqueueOp(original)

        dao.incrementRetry(original.opId)
        dao.incrementRetry(original.opId)

        val pending = dao.getPendingOps("couple-a").single()
        assertEquals(2, pending.retryCount)
        assertEquals(original.payloadJson, pending.payloadJson)
        assertEquals(original.opId, pending.opId)
    }

    @Test
    fun deletingOnePendingOperation_keepsOtherQueuedOperations() = withDao { dao ->
        dao.enqueueOp(operation("first", "couple-a", createdAt = 10L))
        dao.enqueueOp(operation("second", "couple-a", createdAt = 20L))

        dao.deletePendingOp("first")

        assertEquals(listOf("second"), dao.getPendingOps("couple-a").map { it.opId })
    }

    @Test
    fun processedEventMarker_isIdempotentAndDoesNotCrossEventIds() = withDao { dao ->
        dao.markEventProcessed(ProcessedEventEntity("event-1", processedAt = 100L))
        dao.markEventProcessed(ProcessedEventEntity("event-1", processedAt = 200L))

        assertTrue(dao.isEventProcessed("event-1"))
        assertFalse(dao.isEventProcessed("event-2"))
    }

    private fun operation(
        opId: String,
        coupleId: String,
        createdAt: Long,
    ) = PendingSyncOpEntity(
        opId = opId,
        coupleId = coupleId,
        entityType = "WISHLIST",
        entityId = "item-$opId",
        opType = "CREATE",
        payloadJson = """{"opId":"$opId","data":{"title":"test"}}""",
        createdAt = createdAt,
    )

    private fun withDao(block: suspend (OnlyForUsDao) -> Unit) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            OnlyForUsDatabase::class.java,
        ).allowMainThreadQueries().build()

        try {
            block(database.dao())
        } finally {
            database.close()
        }
    }
}
