package io.github.adyan5786.phantompad.core.discovery

import io.github.adyan5786.phantompad.core.protocol.Bytes16
import io.github.adyan5786.phantompad.core.protocol.DiscoverRespPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.ProtocolCapabilities
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.session.SecureSession
import io.github.adyan5786.phantompad.core.time.FakeClock
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryClientTests {

    @Test
    fun discoveryOrder_unicastTrustedFirst_thenDirectedBroadcastWithBoundInterface_thenManualEntry() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        var nextTag = 100L
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            probeTagProvider = { nextTag++ },
        )

        val trusted = makeTrustedHost("192.168.1.42:45821")
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(iface)) { result = it }

        // Step 1: Unicast to last-known address first (no broadcast yet).
        assertEquals(1, transport.sends.size)
        val step1 = transport.sends[0]
        assertTrue(step1 is RecordedSend.Unicast)
        assertEquals("192.168.1.42", (step1 as RecordedSend.Unicast).targetAddress)
        assertEquals(45821, step1.port)
        assertEquals(ProtocolConstants.DISCOVER_REQ_MIN_FRAME_SIZE, step1.frame.size)
        assertTrue(step1.frame.copyOfRange(25, 109).all { it == 0.toByte() })

        // Advance past unicast timeout -> Step 2: Directed broadcast bound to chosen interface.
        clock.advanceNs(DiscoveryClient.DEFAULT_UNICAST_TIMEOUT_NS)
        assertEquals(2, transport.sends.size)
        val step2 = transport.sends[1]
        assertTrue(step2 is RecordedSend.Broadcast)
        assertEquals("192.168.1.77", (step2 as RecordedSend.Broadcast).localBindAddress)
        assertEquals("192.168.1.255", step2.broadcastAddress)
        assertEquals(ProtocolConstants.DISCOVER_REQ_MIN_FRAME_SIZE, step2.frame.size)

        // Advance past broadcast timeout -> Step 3: Manual IP entry required.
        clock.advanceNs(DiscoveryClient.DEFAULT_BROADCAST_TIMEOUT_NS)
        assertTrue(result is DiscoveryResult.ManualEntryRequired)
    }

    @Test
    fun unicastTrustedHit_completesImmediatelyWithoutBroadcast() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val client = DiscoveryClient(transport, clock, probeTagProvider = { 0x12345678L })

        val trusted = makeTrustedHost("192.168.1.50:45821")
        val expectedId = HostIdHash.fromPublicKey(trusted.publicKey)
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(iface)) { result = it }
        assertEquals(1, transport.sends.size)

        val resp = buildDiscoverResp(
            probeTag = 0x12345678L,
            hostId = expectedId,
            hostName = "Gaming-PC",
        )
        client.onDatagramReceived(resp, 0, resp.size, "192.168.1.50")

        val found = result as DiscoveryResult.Found
        assertEquals(DiscoveryStep.UNICAST_TRUSTED, found.host.step)
        assertEquals("192.168.1.50", found.host.address)
        assertEquals("Gaming-PC", found.host.hostName)
        assertEquals(expectedId, found.host.hostId)

        // Advancing timers after match does not trigger broadcast.
        clock.advanceNs(DiscoveryClient.DEFAULT_UNICAST_TIMEOUT_NS + DiscoveryClient.DEFAULT_BROADCAST_TIMEOUT_NS)
        assertEquals(1, transport.sends.size)
    }

    @Test
    fun reconnectToTrustedHost_ignoresReplyFromUnexpectedHostIdHash() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        var tag = 10L
        val client = DiscoveryClient(transport, clock, probeTagProvider = { tag++ })

        val trusted = makeTrustedHost("192.168.1.50:45821")
        val expectedId = HostIdHash.fromPublicKey(trusted.publicKey)
        val rogueKey = SecureSession.generateStaticKeyPair().use { it.publicKey }
        val rogueId = HostIdHash.fromPublicKey(rogueKey)
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(iface)) { result = it }

        // Rogue host replies during unicast (tag = 10) -> MUST be ignored.
        val rogueUnicastResp = buildDiscoverResp(probeTag = 10L, hostId = rogueId, hostName = "Rogue-PC")
        client.onDatagramReceived(rogueUnicastResp, 0, rogueUnicastResp.size, "192.168.1.50")
        assertEquals(null, result)

        // Advance to broadcast (tag = 11).
        clock.advanceNs(DiscoveryClient.DEFAULT_UNICAST_TIMEOUT_NS)
        assertEquals(2, transport.sends.size)

        // Rogue host replies during broadcast -> MUST be ignored.
        val rogueBcastResp = buildDiscoverResp(probeTag = 11L, hostId = rogueId, hostName = "Rogue-PC")
        client.onDatagramReceived(rogueBcastResp, 0, rogueBcastResp.size, "192.168.1.99")
        assertEquals(null, result)

        // Real trusted host replies at new IP -> accepted.
        val realResp = buildDiscoverResp(probeTag = 11L, hostId = expectedId, hostName = "Gaming-PC")
        client.onDatagramReceived(realResp, 0, realResp.size, "192.168.1.88")
        val found = result as DiscoveryResult.Found
        assertEquals(DiscoveryStep.DIRECTED_BROADCAST, found.host.step)
        assertEquals("192.168.1.88", found.host.address)
        assertEquals(expectedId, found.host.hostId)
    }

    @Test
    fun ignoresMismatchedProbeTag_andIncompatibleVersion() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            versionRange = ProtocolVersionRange(1, 1),
            probeTagProvider = { 0xABCDEF01L },
        )
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(emptyList(), interfaces = listOf(iface)) { result = it }
        assertEquals(1, transport.sends.size)
        assertTrue(transport.sends[0] is RecordedSend.Broadcast)

        val anyId = Bytes16(1L, 2L)
        val wrongTag = buildDiscoverResp(probeTag = 0x99999999L, hostId = anyId, hostName = "HostA")
        client.onDatagramReceived(wrongTag, 0, wrongTag.size, "192.168.1.10")
        assertEquals(null, result)

        val wrongVer = buildDiscoverResp(probeTag = 0xABCDEF01L, hostId = anyId, hostName = "HostB", minVer = 2, maxVer = 2)
        client.onDatagramReceived(wrongVer, 0, wrongVer.size, "192.168.1.11")
        assertEquals(null, result)

        val valid = buildDiscoverResp(probeTag = 0xABCDEF01L, hostId = anyId, hostName = "HostC")
        client.onDatagramReceived(valid, 0, valid.size, "192.168.1.12")
        val found = result as DiscoveryResult.Found
        assertEquals("HostC", found.host.hostName)
    }

    @Test
    fun usbTetherSubnet_withPhoneAsDefaultGateway_runsUnicastThenDirectedBroadcastSameAsLan() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        var nextTag = 500L
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            probeTagProvider = { nextTag++ },
        )

        val trusted = makeTrustedHost("192.168.42.10:45821")
        val expectedId = HostIdHash.fromPublicKey(trusted.publicKey)
        // Phone's rndis0 IP (192.168.42.129) is also the PC's default gateway on 192.168.42.0/24.
        val usbTetherIface = InterfaceSubnet("rndis0", "192.168.42.129", "192.168.42.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(usbTetherIface)) { result = it }

        assertEquals(1, transport.sends.size)
        val unicast = transport.sends[0] as RecordedSend.Unicast
        assertEquals("192.168.42.10", unicast.targetAddress)

        // Simulate host IP change on the USB-tether subnet -> falls back to bound directed broadcast.
        clock.advanceNs(DiscoveryClient.DEFAULT_UNICAST_TIMEOUT_NS)
        assertEquals(2, transport.sends.size)
        val broadcast = transport.sends[1] as RecordedSend.Broadcast
        assertEquals("192.168.42.129", broadcast.localBindAddress)
        assertEquals("192.168.42.255", broadcast.broadcastAddress)

        val resp = buildDiscoverResp(
            probeTag = 501L,
            hostId = expectedId,
            hostName = "Gaming-PC",
        )
        client.onDatagramReceived(resp, 0, resp.size, "192.168.42.25")

        val found = result as DiscoveryResult.Found
        assertEquals(DiscoveryStep.DIRECTED_BROADCAST, found.host.step)
        assertEquals("192.168.42.25", found.host.address)
        assertEquals(expectedId, found.host.hostId)
    }

    @Test
    fun twoPairedHosts_unicastsAllHintsAndAcceptsEitherId() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val client = DiscoveryClient(transport, clock, probeTagProvider = { 0x22334455L })

        val pubA = SecureSession.generateStaticKeyPair().use { it.publicKey }
        val pubB = SecureSession.generateStaticKeyPair().use { it.publicKey }
        val hostA = PairedHostRecord.create(
            name = "HostA",
            publicKey = pubA,
            lastAddresses = mapOf(
                LinkKind.USB to "192.168.42.10:45821",
                LinkKind.WIFI to "192.168.1.10:45821",
            ),
        )
        val hostB = PairedHostRecord.create(
            name = "HostB",
            publicKey = pubB,
            lastAddresses = mapOf(LinkKind.HOTSPOT to "192.168.43.10:45821"),
        )
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(listOf(hostA, hostB), listOf(iface)) { result = it }

        val unicastTargets = transport.sends.filterIsInstance<RecordedSend.Unicast>().map { it.targetAddress }
        assertEquals(listOf("192.168.42.10", "192.168.1.10", "192.168.43.10"), unicastTargets)

        val idB = HostIdHash.fromPublicKey(pubB)
        val respB = buildDiscoverResp(probeTag = 0x22334455L, hostId = idB, hostName = "HostB")
        client.onDatagramReceived(respB, 0, respB.size, "192.168.43.10")

        val found = result as DiscoveryResult.Found
        assertEquals(idB, found.host.hostId)
        assertEquals("HostB", found.host.hostName)
    }

    @Test
    fun unknownHostId_ignoredWhenPairedHostsExist_acceptedWhenStoreEmpty() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        var tag = 700L
        val client = DiscoveryClient(transport, clock, probeTagProvider = { tag++ })
        val paired = makeTrustedHost("192.168.1.50:45821")
        val unknownPub = SecureSession.generateStaticKeyPair().use { it.publicKey }
        val unknownId = HostIdHash.fromPublicKey(unknownPub)
        val iface = InterfaceSubnet("wlan0", "192.168.1.77", "192.168.1.255")
        var result: DiscoveryResult? = null

        client.start(listOf(paired), listOf(iface)) { result = it }
        val unknownUnicast = buildDiscoverResp(probeTag = 700L, hostId = unknownId, hostName = "Unknown")
        client.onDatagramReceived(unknownUnicast, 0, unknownUnicast.size, "192.168.1.50")
        assertNull(result)

        clock.advanceNs(DiscoveryClient.DEFAULT_UNICAST_TIMEOUT_NS)
        val unknownBcast = buildDiscoverResp(probeTag = 701L, hostId = unknownId, hostName = "Unknown")
        client.onDatagramReceived(unknownBcast, 0, unknownBcast.size, "192.168.1.99")
        assertNull(result)

        clock.advanceNs(DiscoveryClient.DEFAULT_BROADCAST_TIMEOUT_NS)
        assertTrue(result is DiscoveryResult.ManualEntryRequired)

        result = null
        client.start(emptyList(), listOf(iface)) { result = it }
        val accepted = buildDiscoverResp(probeTag = 702L, hostId = unknownId, hostName = "Unknown")
        client.onDatagramReceived(accepted, 0, accepted.size, "192.168.1.99")
        val found = result as DiscoveryResult.Found
        assertEquals(unknownId, found.host.hostId)
    }

    @Test
    fun addressRanker_prefersUsbOverWifiOverBluetoothWithinWindow() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val ranks = mapOf(
            "10.176.234.68" to 0, // USB
            "10.11.223.163" to 1, // Wi-Fi
            "10.100.61.164" to 2, // Bluetooth
        )
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            probeTagProvider = { 0x55667788L },
            addressRanker = { ip -> ranks[ip] ?: 3 },
            rankWindowNs = 120_000_000L,
        )
        val trusted = makeTrustedHost("10.100.61.164:45821")
        val expectedId = HostIdHash.fromPublicKey(trusted.publicKey)
        val iface = InterfaceSubnet("wlan0", "10.11.223.1", "10.11.223.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(iface)) { result = it }

        // Bluetooth replies first -> waits for ranking window
        val btResp = buildDiscoverResp(probeTag = 0x55667788L, hostId = expectedId, hostName = "PC")
        client.onDatagramReceived(btResp, 0, btResp.size, "10.100.61.164")
        assertNull(result)

        // Wi-Fi replies next -> upgrades best candidate, still waits for USB
        val wifiResp = buildDiscoverResp(probeTag = 0x55667788L, hostId = expectedId, hostName = "PC")
        client.onDatagramReceived(wifiResp, 0, wifiResp.size, "10.11.223.163")
        assertNull(result)

        // USB replies -> rank 0 completes immediately
        val usbResp = buildDiscoverResp(probeTag = 0x55667788L, hostId = expectedId, hostName = "PC")
        client.onDatagramReceived(usbResp, 0, usbResp.size, "10.176.234.68")
        assertEquals("10.176.234.68", (result as DiscoveryResult.Found).host.address)

        // When only BT and Wi-Fi reply, window expiry picks Wi-Fi
        result = null
        client.start(listOf(trusted), listOf(iface)) { result = it }
        client.onDatagramReceived(btResp, 0, btResp.size, "10.100.61.164")
        client.onDatagramReceived(wifiResp, 0, wifiResp.size, "10.11.223.163")
        assertNull(result)
        clock.advanceNs(120_000_000L)
        assertEquals("10.11.223.163", (result as DiscoveryResult.Found).host.address)
    }

    @Test
    fun unicastBtReply_fansOutBroadcastSoHigherRankedHotspotCanWinWithin300msWindow() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val ranks = mapOf(
            "10.176.234.68" to 0, // USB
            "10.11.223.163" to 1, // Wi-Fi hotspot
            "10.100.61.164" to 2, // Bluetooth
        )
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            probeTagProvider = { 0x11223344L },
            addressRanker = { ip -> ranks[ip] ?: 3 },
            rankWindowNs = 300_000_000L,
        )
        val trusted = makeTrustedHost("10.100.61.164:45821")
        val expectedId = HostIdHash.fromPublicKey(trusted.publicKey)
        val hotspotIface = InterfaceSubnet("swlan0", "10.11.223.1", "10.11.223.255")
        var result: DiscoveryResult? = null

        client.start(listOf(trusted), listOf(hotspotIface)) { result = it }
        assertEquals(1, transport.sends.size)
        assertTrue(transport.sends[0] is RecordedSend.Unicast)

        // BT replies first on unicast -> triggers directed broadcast fan-out
        val btResp = buildDiscoverResp(probeTag = 0x11223344L, hostId = expectedId, hostName = "PC")
        client.onDatagramReceived(btResp, 0, btResp.size, "10.100.61.164")
        assertNull(result)
        assertEquals(2, transport.sends.size)
        assertTrue(transport.sends[1] is RecordedSend.Broadcast)

        // Hotspot replies 200ms later (inside 300ms window) -> wins on expiry
        clock.advanceNs(200_000_000L)
        assertNull(result)
        val hotspotResp = buildDiscoverResp(probeTag = 0x11223344L, hostId = expectedId, hostName = "PC")
        client.onDatagramReceived(hotspotResp, 0, hotspotResp.size, "10.11.223.163")
        assertNull(result)
        clock.advanceNs(100_000_000L)
        assertEquals("10.11.223.163", (result as DiscoveryResult.Found).host.address)
    }

    @Test
    fun broadcastRetry_recoversWhenFirstDirectedBroadcastIsDropped() {
        val clock = FakeClock()
        val transport = RecordingDiscoveryTransport()
        val client = DiscoveryClient(
            transport = transport,
            clock = clock,
            probeTagProvider = { 0xCAFEBABEL },
        )
        val iface = InterfaceSubnet("swlan0", "10.11.223.1", "10.11.223.255")
        val id = Bytes16(1L, 2L)
        var result: DiscoveryResult? = null

        client.start(emptyList(), listOf(iface)) { result = it }
        assertEquals(1, transport.sends.size)

        // First broadcast dropped; advance half the timeout -> retry sent
        clock.advanceNs(DiscoveryClient.DEFAULT_BROADCAST_TIMEOUT_NS / 2L)
        assertEquals(2, transport.sends.size)
        assertNull(result)

        val resp = buildDiscoverResp(probeTag = 0xCAFEBABEL, hostId = id, hostName = "PC")
        client.onDatagramReceived(resp, 0, resp.size, "10.11.223.163")
        val found = result as DiscoveryResult.Found
        assertEquals("10.11.223.163", found.host.address)
    }

    private fun makeTrustedHost(lastAddress: String): PairedHostRecord {
        val pub = SecureSession.generateStaticKeyPair().use { it.publicKey }
        return PairedHostRecord.create(
            name = "Gaming-PC",
            publicKey = pub,
            lastAddresses = mapOf(LinkKind.WIFI to lastAddress),
        )
    }

    private fun buildDiscoverResp(
        probeTag: Long,
        hostId: Bytes16,
        hostName: String,
        minVer: Int = 1,
        maxVer: Int = 1,
    ): ByteArray {
        val buf = ByteArray(ProtocolConstants.DISCOVER_RESP_MAX_FRAME_SIZE)
        val hdr = FrameHeader(ProtocolConstants.VERSION_1, MessageType.DISCOVER_RESP, FrameFlags.NONE, 0L, 0L)
        val payload = DiscoverRespPayload(
            minVersion = minVer,
            maxVersion = maxVer,
            udpPort = ProtocolConstants.DEFAULT_UDP_PORT,
            echoedProbeTag = probeTag,
            hostId = hostId,
            capabilities = ProtocolCapabilities.ENCRYPT or ProtocolCapabilities.TRANSPORT_UDP,
            busy = false,
            hostName = hostName,
        )
        val written = FrameWriter.tryWriteDiscoverResp(buf, 0, hdr, payload)
        assertTrue(written > 0)
        return buf.copyOf(written)
    }

    private sealed class RecordedSend {
        data class Unicast(val frame: ByteArray, val targetAddress: String, val port: Int) : RecordedSend()
        data class Broadcast(
            val frame: ByteArray,
            val localBindAddress: String,
            val broadcastAddress: String,
            val port: Int,
        ) : RecordedSend()
    }

    private class RecordingDiscoveryTransport : DiscoveryTransport {
        val sends = mutableListOf<RecordedSend>()

        override fun sendUnicast(frame: ByteArray, length: Int, targetAddress: String, port: Int) {
            sends.add(RecordedSend.Unicast(frame.copyOf(length), targetAddress, port))
        }

        override fun sendDirectedBroadcast(
            frame: ByteArray,
            length: Int,
            localBindAddress: String,
            broadcastAddress: String,
            port: Int,
        ) {
            sends.add(RecordedSend.Broadcast(frame.copyOf(length), localBindAddress, broadcastAddress, port))
        }
    }
}
