package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HugCounterSpaceMigrationTest {

    @Test
    fun alreadyNamespacedSourceIsNotPrefixedTwice() {
        val target = HugCounterState.increment("{}", Partner.LYOVA, "phone-a")
        val source = HugCounterState.increment("{}", Partner.LYOVA, "phone-a")

        val once = HugCounterState.mergeFromSeparateSpace(target, source, "old-space")
        val twice = HugCounterState.mergeFromSeparateSpace(once, once, "old-space")

        assertEquals(2L, HugCounterState.count(once, Partner.LYOVA))
        assertEquals(2L, HugCounterState.count(twice, Partner.LYOVA))
        assertEquals(once, twice)
    }
}
