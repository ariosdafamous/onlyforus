package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HugCounterStateTest {

    @Test
    fun mergeKeepsConcurrentPerDeviceIncrementsAndIsIdempotent() {
        val lyovaPhone = HugCounterState.increment("{}", Partner.LYOVA, "phone-a")
        val lyovaTablet = HugCounterState.increment("{}", Partner.LYOVA, "tablet-a")
        val merged = HugCounterState.merge(lyovaPhone, lyovaTablet)

        assertEquals(2L, HugCounterState.count(merged, Partner.LYOVA))
        assertEquals(0L, HugCounterState.count(merged, Partner.ULYASHA))
        assertEquals(merged, HugCounterState.merge(merged, lyovaPhone))
        assertEquals(2L, HugCounterState.total(HugCounterState.merge(merged, merged)))
    }

    @Test
    fun repeatedIncrementOnSameDeviceAdvancesOnlyThatDeviceCounter() {
        val once = HugCounterState.increment("{}", Partner.ULYASHA, "phone-b")
        val twice = HugCounterState.increment(once, Partner.ULYASHA, "phone-b")

        assertEquals(2L, HugCounterState.count(twice, Partner.ULYASHA))
        assertEquals(2L, HugCounterState.total(twice))
    }
}
