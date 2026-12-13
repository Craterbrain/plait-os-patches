package app.plait.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class PortCacheTest {
    @Test fun leavesRoomForNewDevicesUntilCapacity() {
        val entries = (0 until 499).associate { "device-$it" to """{"t":$it}""" }
        assertEquals(emptyList<String>(), PortCache.keysToEvict(emptyMap<String, String>(), "new-device"))
        assertEquals(emptyList<String>(), PortCache.keysToEvict(entries, "new-device"))
    }

    @Test fun evictsMalformedEntriesAndOldestTimestampWhenOverCapacity() {
        val entries = (1..500).reversed().associate { "device-$it" to """{"t":$it}""" } +
            mapOf("broken-json" to "{", "wrong-type" to 12, "updated" to """{"t":-1}""")
        assertEquals(listOf("broken-json", "wrong-type", "device-1"),
            PortCache.keysToEvict(entries, "updated"))
    }

    @Test fun replacingOldestAtCapacityDoesNotEvictItOrAnotherDevice() {
        val entries = (0 until 500).associate { "device-$it" to """{"t":$it}""" }
        assertEquals(emptyList<String>(), PortCache.keysToEvict(entries, "device-0"))
        assertEquals(listOf("device-0"), PortCache.keysToEvict(entries, "new-device"))
    }
}
