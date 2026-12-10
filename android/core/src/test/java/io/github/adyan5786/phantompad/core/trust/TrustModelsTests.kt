package io.github.adyan5786.phantompad.core.trust

import io.github.adyan5786.phantompad.core.session.EndReason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustModelsTests {

    @Test
    fun identityKeySupport_generatesAndValidatesKeyPair() {
        val kp = IdentityKeySupport.generateKeyPair()
        assertTrue(IdentityKeySupport.isValidKeyPair(kp.publicKey, kp.privateKey))

        val badPub = kp.publicKey.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse(IdentityKeySupport.isValidKeyPair(badPub, kp.privateKey))

        kp.zeroPrivateKey()
        assertTrue(kp.privateKey.all { it == 0.toByte() })
    }

    @Test
    fun pairedHostRecord_equalityChecksPublicKeyContent() {
        val kp = IdentityKeySupport.generateKeyPair()
        val a = PairedHostRecord("h1", "PC", kp.publicKey.copyOf(), TransportKind.UDP, "1.2.3.4:10", EndReason.USER)
        val b = PairedHostRecord("h1", "PC", kp.publicKey.copyOf(), TransportKind.UDP, "1.2.3.4:10", EndReason.USER)
        assertEquals(a, b)
        assertArrayEquals(a.publicKey, b.publicKey)
    }
}
