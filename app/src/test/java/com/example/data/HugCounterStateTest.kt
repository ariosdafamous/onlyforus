package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
    fun separateSpacesWithSameDeviceKeyRemainIndependentAndMigrationIsIdempotent() {
        val target = HugCounterState.increment("{}", Partner.LYOVA, "same-phone")
        val source = HugCounterState.increment("{}", Partner.LYOVA, "same-phone")

        val once = HugCounterState.mergeFromSeparateSpace(target, source, "old-space")
        val twice = HugCounterState.mergeFromSeparateSpace(once, source, "old-space")

        assertEquals(2L, HugCounterState.count(once, Partner.LYOVA))
        assertEquals(once, twice)
    }

    @Test
    fun repeatedIncrementOnSameDeviceAdvancesOnlyThatDeviceCounter() {
        val once = HugCounterState.increment("{}", Partner.ULYASHA, "phone-b")
        val twice = HugCounterState.increment(once, Partner.ULYASHA, "phone-b")

        assertEquals(2L, HugCounterState.count(twice, Partner.ULYASHA))
        assertEquals(2L, HugCounterState.total(twice))
    }

    @Test
    fun migrationInventoryShowsHugsByPartnerDirection() {
        val counters = HugCounterState.increment("{}", Partner.LYOVA, "lyova-phone")
        val both = HugCounterState.increment(counters, Partner.ULYASHA, "ulyasha-phone")
        val inventory = CoupleDataInventory(
            coupleId = "inventory-space",
            notes = 0,
            ideas = 0,
            specialDates = 0,
            memories = 0,
            wishlistItems = 0,
            games = 0,
            pendingOperations = 0,
            pendingPhotoOperations = 0,
            unavailableBackupPhotos = 0,
            attributedHugCount = HugCounterState.total(both),
            legacyHugCount = 3L,
            hugCountersJson = both,
        )

        assertEquals(1L, inventory.lyovaHugs)
        assertEquals(1L, inventory.ulyashaHugs)
        assertEquals(2L, inventory.attributedHugCount)
        assertEquals(3L, inventory.legacyHugCount)
    }

    @Test
    fun separateSpaceMigrationPreservesBothPartnerDirections() {
        val target = HugCounterState.increment("{}", Partner.LYOVA, "shared-device")
        val source = HugCounterState.increment("{}", Partner.ULYASHA, "shared-device")

        val merged = HugCounterState.mergeFromSeparateSpace(target, source, "ulyasha-old-space")

        assertEquals(1L, HugCounterState.count(merged, Partner.LYOVA))
        assertEquals(1L, HugCounterState.count(merged, Partner.ULYASHA))
        assertEquals(2L, HugCounterState.total(merged))
    }

    @Test
    fun malformedCounterJsonIsRejectedInsteadOfBeingSilentlyReset() {
        assertThrows(IllegalArgumentException::class.java) { HugCounterState.total("{broken") }
        assertThrows(IllegalArgumentException::class.java) {
            HugCounterState.increment("not-json", Partner.LYOVA, "device")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HugCounterState.merge("{}", "[1,2,3]")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HugCounterState.mergeFromSeparateSpace("{}", """{"LYOVA:x":""", "old-space")
        }
        assertEquals(0L, HugCounterState.total(""))
        assertEquals(0L, HugCounterState.total("{}"))
    }

    @Test
    fun negativeAndNonNumericCounterValuesAreCoercedToZeroAndUnknownKeysIgnored() {
        val raw = """{"LYOVA:negative":-5,"LYOVA:text":"abc","ULYASHA:valid":"3","OTHER:ignored":10}"""
        assertEquals(0L, HugCounterState.count(raw, Partner.LYOVA))
        assertEquals(3L, HugCounterState.count(raw, Partner.ULYASHA))
        assertEquals(3L, HugCounterState.total(raw))

        val merged = HugCounterState.merge("{}", raw)
        assertFalse(merged.contains("OTHER:ignored"))
        assertEquals(0L, HugCounterState.count(merged, Partner.LYOVA))
        assertEquals(3L, HugCounterState.count(merged, Partner.ULYASHA))
        assertEquals(3L, HugCounterState.total(merged))
    }

    @Test
    fun incrementAtLongMaxValueFailsInsteadOfOverflowing() {
        val raw = """{"LYOVA:device":${Long.MAX_VALUE}}"""
        assertThrows(ArithmeticException::class.java) {
            HugCounterState.increment(raw, Partner.LYOVA, "device")
        }
    }

    @Test
    fun sumsFailOnLongOverflow() {
        val twoDevices = """{"LYOVA:a":${Long.MAX_VALUE},"LYOVA:b":1}"""
        assertThrows(ArithmeticException::class.java) { HugCounterState.count(twoDevices, Partner.LYOVA) }
        val twoPartners = """{"LYOVA:a":${Long.MAX_VALUE},"ULYASHA:b":1}"""
        assertThrows(ArithmeticException::class.java) { HugCounterState.total(twoPartners) }
    }
}
