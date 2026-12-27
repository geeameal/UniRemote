package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test

class DiscoveryClassifierTest {
    @Test fun androidV2AndCastAreDifferentSignals() {
        assertTrue(TvProtocol.ANDROID_REMOTE in DiscoveryClassifier.mdns("_androidtvremote2._tcp.", "Living room", emptyMap()))
        val cast = DiscoveryClassifier.mdns("_googlecast._tcp.", "TCL TV", emptyMap())
        assertTrue(TvProtocol.GOOGLE_CAST in cast)
        assertFalse(TvProtocol.ANDROID_REMOTE in cast)
    }
    @Test fun brandAloneDoesNotProveOperatingSystem() {
        val info = DeviceDescription("Devant TV", "Devant", "Unknown", "")
        val protocols = DiscoveryClassifier.ssdp(emptyMap(), info)
        assertEquals(setOf(TvProtocol.UNKNOWN_TV), protocols)
        val vidaa = info.copy(model = "VIDAA")
        assertTrue(TvProtocol.VIDAA_HINT in DiscoveryClassifier.ssdp(emptyMap(), vidaa))
    }
    @Test fun rokuEvidenceAndHeaderParsing() {
        val headers = SsdpResponse.parse("HTTP/1.1 200 OK\r\nST: roku:ecp\r\nLOCATION: http://192.168.1.2:8060/\r\n\r\n")
        assertEquals("roku:ecp", headers["st"])
        assertTrue(TvProtocol.ROKU_ECP in DiscoveryClassifier.ssdp(headers, null))
        assertTrue(SsdpResponse.parse("NOTIFY * HTTP/1.1\r\nST: roku:ecp").isEmpty())
    }
    @Test fun genericRootRouterIsNotClassifiedAsTv() {
        val generic = DeviceDescription("Samsung printer", "Samsung", "Router", "urn:schemas-upnp-org:device:InternetGatewayDevice:1")
        assertTrue(DiscoveryClassifier.ssdp(mapOf("st" to "upnp:rootdevice"), generic).isEmpty())
    }
    @Test fun descriptorUrlsAreScopedToTheAdvertisingPeer() {
        val url = SsdpResponse.safeLocation("http://192.168.1.3:38400/device.xml?token=redacted", "192.168.1.3")!!
        assertEquals("http://192.168.1.3:38400/device.xml (query omitted)", SsdpResponse.reportLocation(url))
        assertNull(SsdpResponse.safeLocation("http://192.168.1.99/device.xml", "192.168.1.3"))
        assertNull(SsdpResponse.safeLocation("http://user:password@192.168.1.3/device.xml", "192.168.1.3"))
        assertNull(SsdpResponse.safeLocation("file:///etc/passwd", "192.168.1.3"))
    }
    @Test fun rootDescriptorsMergeOnlyIntoKnownDevices() {
        val root = DeviceObservation("192.168.1.3", "192.168.1.3", emptySet(), setOf("SSDP: upnp:rootdevice"),
            descriptorLocations = setOf("http://192.168.1.3:38400/device.xml"))
        assertTrue(mergeObservations(listOf(root)).isEmpty())
        val dial = DeviceObservation("192.168.1.3", "Living room TV", setOf(TvProtocol.DIAL), setOf("DIAL"), namePriority = 2)
        val merged = mergeObservations(listOf(dial, root)).single()
        assertEquals(dial.name, merged.name)
        assertEquals(root.descriptorLocations, merged.descriptorLocations)
    }
    @Test fun observationsMergeByAddress() {
        val a = DeviceObservation("192.168.1.2", "TCL TV", setOf(TvProtocol.ANDROID_REMOTE), setOf("mDNS"), setOf(6466), 2)
        val b = DeviceObservation("192.168.1.2", "Living room TV", setOf(TvProtocol.GOOGLE_CAST), setOf("Cast"), setOf(8009), 4)
        val merged = mergeObservations(listOf(a,b)).single()
        assertEquals("Living room TV", merged.name)
        assertEquals(setOf(TvProtocol.ANDROID_REMOTE,TvProtocol.GOOGLE_CAST), merged.protocols)
        assertEquals(setOf(6466,8009), merged.ports)
    }
}
