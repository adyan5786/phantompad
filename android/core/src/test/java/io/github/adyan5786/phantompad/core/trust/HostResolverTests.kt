package io.github.adyan5786.phantompad.core.trust

import io.github.adyan5786.phantompad.core.session.SecureSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostResolverTests {

    @Test
    fun sameHostReachedViaTwoDifferentIps_resolvesToSingleRecordAndKeepsBothHints() {
        val hostKp = SecureSession.generateStaticKeyPair()
        try {
            val initial = PairedHostRecord.create(
                name = "Desktop",
                publicKey = hostKp.publicKey,
                lastAddresses = mapOf(LinkKind.WIFI to "192.168.1.50:45821"),
            )
            val resolved = HostResolver.resolve(listOf(initial), discoveredHostId = null, pickedHostId = null)
            assertEquals(HostResolution.Resolved(initial), resolved)

            val afterUsb = initial.withAddressHint(LinkKind.USB, "192.168.42.10:45821")
            assertEquals(initial.hostId, afterUsb.hostId)
            assertEquals("192.168.42.10:45821", afterUsb.lastAddresses[LinkKind.USB])
            assertEquals("192.168.1.50:45821", afterUsb.lastAddresses[LinkKind.WIFI])
            assertEquals(listOf("192.168.42.10:45821", "192.168.1.50:45821"), afterUsb.addressHints())
        } finally {
            hostKp.close()
        }
    }

    @Test
    fun dhcpAddressChange_resolvesByHostIdAndReplacesWifiHint() {
        val hostKp = SecureSession.generateStaticKeyPair()
        try {
            val before = PairedHostRecord.create(
                name = "Desktop",
                publicKey = hostKp.publicKey,
                lastAddresses = mapOf(
                    LinkKind.USB to "192.168.42.10:45821",
                    LinkKind.WIFI to "192.168.1.50:45821",
                ),
            )
            val resolved = HostResolver.resolve(listOf(before), discoveredHostId = before.hostId, pickedHostId = null)
            assertEquals(HostResolution.Resolved(before), resolved)

            val afterDhcp = before.withAddressHint(LinkKind.WIFI, "192.168.1.99:45821")
            assertEquals(before.hostId, afterDhcp.hostId)
            assertEquals("192.168.42.10:45821", afterDhcp.lastAddresses[LinkKind.USB])
            assertEquals("192.168.1.99:45821", afterDhcp.lastAddresses[LinkKind.WIFI])
        } finally {
            hostKp.close()
        }
    }

    @Test
    fun twoPairedHosts_pickerDiscoveredPickedAndUnknownPick() {
        val kpA = SecureSession.generateStaticKeyPair()
        val kpB = SecureSession.generateStaticKeyPair()
        try {
            val hostA = PairedHostRecord.create("HostA", kpA.publicKey, mapOf(LinkKind.WIFI to "192.168.1.10:45821"))
            val hostB = PairedHostRecord.create("HostB", kpB.publicKey, mapOf(LinkKind.WIFI to "192.168.1.20:45821"))
            val hosts = listOf(hostA, hostB)

            assertEquals(HostResolution.NeedsPicker(hosts), HostResolver.resolve(hosts, null, null))
            assertEquals(HostResolution.Resolved(hostB), HostResolver.resolve(hosts, discoveredHostId = hostB.hostId, pickedHostId = null))
            assertEquals(HostResolution.Resolved(hostA), HostResolver.resolve(hosts, discoveredHostId = null, pickedHostId = hostA.hostId))
            assertEquals(HostResolution.NeedsPicker(hosts), HostResolver.resolve(hosts, discoveredHostId = null, pickedHostId = "NONEXISTENT"))
        } finally {
            kpA.close()
            kpB.close()
        }
    }

    @Test
    fun unknownDiscoveryHostId_returnsUnknownHostOrNotPaired() {
        val kp = SecureSession.generateStaticKeyPair()
        try {
            val host = PairedHostRecord.create("HostA", kp.publicKey)
            assertEquals(HostResolution.NotPaired, HostResolver.resolve(emptyList(), discoveredHostId = "UNKNOWN", pickedHostId = null))
            assertEquals(HostResolution.UnknownHost, HostResolver.resolve(listOf(host), discoveredHostId = "UNKNOWN", pickedHostId = null))
        } finally {
            kp.close()
        }
    }

    @Test
    fun revokedHost_returnsRevoked() {
        val kp = SecureSession.generateStaticKeyPair()
        try {
            val revoked = PairedHostRecord.create("HostA", kp.publicKey, revoked = true)
            assertEquals(HostResolution.Revoked(revoked), HostResolver.resolve(listOf(revoked), null, null))
            assertEquals(HostResolution.Revoked(revoked), HostResolver.resolve(listOf(revoked), discoveredHostId = revoked.hostId, pickedHostId = null))
            assertEquals(HostResolution.Revoked(revoked), HostResolver.resolve(listOf(revoked), discoveredHostId = null, pickedHostId = revoked.hostId))
        } finally {
            kp.close()
        }
    }

    @Test
    fun mismatchedHostId_isRejectedByInit() {
        val kp = SecureSession.generateStaticKeyPair()
        try {
            val threw = try {
                PairedHostRecord("WRONG_ID", "HostA", kp.publicKey)
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertTrue(threw)
        } finally {
            kp.close()
        }
    }
}
