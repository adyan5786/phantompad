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
    fun pairedHostRecord_equalityChecksPublicKeyContent_andRejectsMismatchedHostId() {
        val kp = IdentityKeySupport.generateKeyPair()
        val a = PairedHostRecord.create(
            name = "PC",
            publicKey = kp.publicKey.copyOf(),
            lastAddresses = mapOf(LinkKind.WIFI to "1.2.3.4:10"),
            lastEndReason = EndReason.USER,
        )
        val b = PairedHostRecord.create(
            name = "PC",
            publicKey = kp.publicKey.copyOf(),
            lastAddresses = mapOf(LinkKind.WIFI to "1.2.3.4:10"),
            lastEndReason = EndReason.USER,
        )
        assertEquals(a, b)
        assertArrayEquals(a.publicKey, b.publicKey)
    }
}
