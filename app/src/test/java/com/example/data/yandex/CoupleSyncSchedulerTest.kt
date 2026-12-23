package com.example.data.yandex

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoupleSyncSchedulerTest {

    @Test
    fun enqueueDuringExistingUniqueWork_appendsAnotherDrainPass() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
        val workManager = WorkManager.getInstance(context)
        val uniqueWorkName = "couple_sync_test-couple"

        CoupleSyncScheduler.enqueue(context, "test-couple")
        assertEquals(
            1,
            workManager.getWorkInfosForUniqueWork(uniqueWorkName).get().size,
        )

        CoupleSyncScheduler.enqueue(context, "test-couple")
        assertEquals(
            2,
            workManager.getWorkInfosForUniqueWork(uniqueWorkName).get().size,
        )
    }
}
