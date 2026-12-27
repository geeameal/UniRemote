package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test

class DeviceNamingTest {
    private val uuid = "9d1c9ffe-bda0-480d-becb-c32fc7a43e3f"
    private val ids = DiscoveryIdentity.ssdp("uuid:$uuid::upnp:rootdevice")
    private fun tv(address: String = "192.168.1.3", keys: Set<String> = ids) =
        DeviceObservation(address, address, setOf(TvProtocol.DIAL), emptySet(), identityKeys = keys)

    @Test fun aliasesSurviveAddressChangeWhenStableIdAvailable() {
        val saved = DeviceNaming.change(tv(), "  Living room TV  ", emptyMap())
        assertEquals("Living room TV", DeviceNaming.display(tv("192.168.1.14"), saved))
        assertNull(DeviceNaming.alias(tv(keys = setOf("upnp:another")), saved))
        assertNull(DeviceNaming.alias(tv(keys = emptySet()), saved))
    }

    @Test fun ipFallbackIsExplicitlyLimitedToTheAddress() {
        val original = tv(keys = emptySet())
        val saved = DeviceNaming.change(original, "Bedroom TV", emptyMap())
        assertEquals("Bedroom TV", DeviceNaming.display(original, saved))
        assertEquals("TV at 192.168.1.14", DeviceNaming.display(tv("192.168.1.14", emptySet()), saved))
        assertNull(DeviceNaming.alias(tv(), saved))
        assertTrue(DeviceNaming.change(original, "", saved).isEmpty())
    }

    @Test fun mergeKeepsAllAdvertisedIdentitiesAndNameCanBeReset() {
        val cast = DiscoveryIdentity.cast("_googlecast._tcp.", uuid.uppercase())
        assertEquals(1, ids.size)
        assertEquals(1, cast.size)
        val merged = mergeObservations(listOf(tv(), tv(keys = cast))).single()
        assertEquals(ids + cast, merged.identityKeys)
        val saved = DeviceNaming.change(merged, "Devant", emptyMap())
        assertEquals("Devant", DeviceNaming.display(tv(keys = cast), saved))
        assertTrue(DeviceNaming.change(merged, " ", saved).isEmpty())
    }

    @Test fun rejectNonUuidAndConflictingAliases() {
        assertTrue(DiscoveryIdentity.ssdp("uuid:generic").isEmpty())
        assertTrue(DiscoveryIdentity.cast("_other._tcp.", uuid).isEmpty())
        val second = tv(keys = setOf("cast:another"))
        val a = DeviceNaming.change(tv(), "First", emptyMap())
        val b = DeviceNaming.change(second, "Second", a)
        assertNull(DeviceNaming.alias(tv(keys = ids + second.identityKeys), b))
        assertEquals(60, DeviceNaming.normalize("A".repeat(100)).length)
    }
}
