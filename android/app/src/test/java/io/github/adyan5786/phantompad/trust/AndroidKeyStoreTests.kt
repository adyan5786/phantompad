package io.github.adyan5786.phantompad.trust

import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.session.EndReason
import io.github.adyan5786.phantompad.core.session.SecureSession
import io.github.adyan5786.phantompad.core.trust.IdentityKeySupport
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionWarning
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AndroidKeyStoreTests {

    private lateinit var tempDir: File
    private lateinit var fakeWrapper: FakeAesGcmKeyWrapper
    private var fakeTimeMs: Long = 1_765_422_900_000L

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("phantompad-android-keystore-test").toFile()
        fakeWrapper = FakeAesGcmKeyWrapper()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun identityKeyPair_getOrCreateSaveLoadAndDelete_wrapsPrivateKey() {
        val store1 = createStore()
        assertNull(store1.getIdentityKeyPair())

        val created = store1.getOrCreateIdentityKeyPair()
        assertEquals(SecureSession.STATIC_KEY_SIZE, created.publicKey.size)
        assertEquals(SecureSession.STATIC_KEY_SIZE, created.privateKey.size)
        assertTrue(IdentityKeySupport.isValidKeyPair(created.publicKey, created.privateKey))

        val rawDiskBytes = store1.identityFile.readBytes()
        assertFalse(containsSubarray(rawDiskBytes, created.privateKey))

        val store2 = createStore()
        val reloaded = store2.getIdentityKeyPair()
        assertNotNull(reloaded)
        assertArrayEquals(created.publicKey, reloaded!!.publicKey)
        assertArrayEquals(created.privateKey, reloaded.privateKey)

        assertTrue(store2.deleteIdentityKeyPair())
        assertFalse(store2.deleteIdentityKeyPair())
        assertNull(store2.getIdentityKeyPair())
    }

    @Test
    fun pairedHosts_saveLoadAndUpsert_roundTripsAllFields() {
        val host1 = IdentityKeySupport.generateKeyPair()
        val host2 = IdentityKeySupport.generateKeyPair()
        val id1 = HostIdHash.hexFromPublicKey(host1.publicKey)
        val id2 = HostIdHash.hexFromPublicKey(host2.publicKey)
        val writer = createStore()
        writer.savePairedHost(
            PairedHostRecord.create(
                name = "Desktop PC",
                publicKey = host1.publicKey,
                lastAddresses = mapOf(LinkKind.WIFI to "192.168.1.50:49730"),
                lastEndReason = EndReason.USER,
                revoked = false,
            ),
        )
        writer.savePairedHost(
            PairedHostRecord.create(
                name = "Laptop",
                publicKey = host2.publicKey,
                lastAddresses = mapOf(LinkKind.HOTSPOT to "192.168.43.10:49730"),
                lastEndReason = EndReason.LINK_LOSS,
                revoked = true,
            ),
        )
        writer.savePairedHost(
            PairedHostRecord.create(
                name = "Desktop PC Updated",
                publicKey = host1.publicKey,
                lastAddresses = mapOf(
                    LinkKind.USB to "192.168.42.10:49730",
                    LinkKind.WIFI to "192.168.1.51:49730",
                ),
                lastEndReason = EndReason.IDLE,
                revoked = false,
            ),
        )

        val reader = createStore()
        val all = reader.getPairedHosts()
        assertEquals(2, all.size)

        val loaded1 = reader.getPairedHost(id1)
        assertNotNull(loaded1)
        assertEquals("Desktop PC Updated", loaded1!!.name)
        assertArrayEquals(host1.publicKey, loaded1.publicKey)
        assertEquals("192.168.42.10:49730", loaded1.lastAddresses[LinkKind.USB])
        assertEquals("192.168.1.51:49730", loaded1.lastAddresses[LinkKind.WIFI])
        assertEquals(EndReason.IDLE, loaded1.lastEndReason)
        assertFalse(loaded1.revoked)

        val byKey = reader.findPairedHostByPublicKey(host2.publicKey)
        assertNotNull(byKey)
        assertEquals(id2, byKey!!.hostId)
        assertEquals("192.168.43.10:49730", byKey.lastAddresses[LinkKind.HOTSPOT])
        assertEquals(EndReason.LINK_LOSS, byKey.lastEndReason)
        assertTrue(byKey.revoked)
    }

    @Test
    fun legacyV1HostsFile_recomputesHostIdAndMapsAddressToWifiHint() {
        val host = IdentityKeySupport.generateKeyPair()
        val expectedId = HostIdHash.hexFromPublicKey(host.publicKey)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('P'.code.toByte(), 'P'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte()))
        out.write(1) // v1
        out.write(byteArrayOf(0, 0, 0, 1)) // count = 1
        fun writeUtf8(s: String) {
            val b = s.toByteArray(StandardCharsets.UTF_8)
            out.write((b.size ushr 8) and 0xFF)
            out.write(b.size and 0xFF)
            out.write(b)
        }
        writeUtf8("legacy-host-id")
        writeUtf8("Old PC")
        out.write(host.publicKey)
        out.write(1) // legacy TransportKind.UDP
        writeUtf8("192.168.1.50:45821")
        out.write(0) // hasEndReason = false
        out.write(0)
        out.write(0) // revoked = false
        val body = out.toByteArray()
        val crc = CRC32().apply { update(body, 0, body.size) }.value.toInt()
        out.write((crc ushr 24) and 0xFF)
        out.write((crc ushr 16) and 0xFF)
        out.write((crc ushr 8) and 0xFF)
        out.write(crc and 0xFF)

        val store = createStore()
        store.hostsFile.writeBytes(out.toByteArray())
        val loaded = store.getPairedHosts()
        assertEquals(1, loaded.size)
        assertEquals(expectedId, loaded[0].hostId)
        assertEquals("Old PC", loaded[0].name)
        assertEquals(mapOf(LinkKind.WIFI to "192.168.1.50:45821"), loaded[0].lastAddresses)
    }

    @Test
    fun revokeAndForgetHost_updateAndDeleteRecords() {
        val host = IdentityKeySupport.generateKeyPair()
        val hostId = HostIdHash.hexFromPublicKey(host.publicKey)
        val store = createStore()
        store.savePairedHost(
            PairedHostRecord.create(
                name = "Gaming Rig",
                publicKey = host.publicKey,
                lastAddresses = mapOf(LinkKind.WIFI to "10.0.0.5:49730"),
                lastEndReason = null,
            ),
        )

        assertFalse(store.revokeHost("missing"))
        assertTrue(store.revokeHost(hostId))

        val reloaded = createStore()
        val revoked = reloaded.getPairedHost(hostId)
        assertNotNull(revoked)
        assertTrue(revoked!!.revoked)

        assertFalse(reloaded.forgetHost("missing"))
        assertTrue(reloaded.forgetHost(hostId))

        val afterForget = createStore()
        assertTrue(afterForget.getPairedHosts().isEmpty())
        assertNull(afterForget.getPairedHost(hostId))
    }

    @Test
    fun corruptHostsFile_isBackedUp_notifiesListener_andRecoversEmpty() {
        val host = IdentityKeySupport.generateKeyPair()
        val store = createStore()
        store.savePairedHost(
            PairedHostRecord.create(
                name = "PC",
                publicKey = host.publicKey,
            ),
        )

        val raw = store.hostsFile.readBytes()
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        store.hostsFile.writeBytes(raw)

        val warnings = mutableListOf<KeyStoreCorruptionWarning>()
        store.setCorruptionListener { warnings.add(it) }

        assertTrue(store.getPairedHosts().isEmpty())
        assertEquals(1, warnings.size)
        assertEquals(store.hostsFile.absolutePath, warnings[0].filePath)
        assertEquals("Pairing data was unreadable; please pair again", warnings[0].reason)
        val expectedBackup = File(tempDir, "paired-hosts.dat.corrupt")
        assertEquals(expectedBackup.absolutePath, warnings[0].backupPath)
        assertTrue(expectedBackup.exists())
        assertFalse(store.hostsFile.exists())

        // Second corruption keeps a single paired-hosts.dat.corrupt copy.
        store.hostsFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(store.getPairedHosts().isEmpty())
        assertEquals(2, warnings.size)
        val corruptFiles = tempDir.listFiles { _, name -> name.contains(".corrupt") } ?: emptyArray()
        assertEquals(1, corruptFiles.size)
        assertEquals("paired-hosts.dat.corrupt", corruptFiles[0].name)

        store.savePairedHost(PairedHostRecord.create("PC2", host.publicKey))
        assertEquals(1, store.getPairedHosts().size)
    }

    @Test
    fun corruptIdentityOrUnwrapFailure_isBackedUp_notifiesListener_andRecovers() {
        val store = createStore()
        val original = store.getOrCreateIdentityKeyPair()

        val raw = store.identityFile.readBytes()
        raw[raw.size / 2] = (raw[raw.size / 2].toInt() xor 0xFF).toByte()
        store.identityFile.writeBytes(raw)

        val warnings = mutableListOf<KeyStoreCorruptionWarning>()
        store.setCorruptionListener { warnings.add(it) }

        assertNull(store.getIdentityKeyPair())
        assertEquals(1, warnings.size)
        assertEquals(store.identityFile.absolutePath, warnings[0].filePath)
        assertTrue(File(warnings[0].backupPath!!).exists())

        val regenerated = store.getOrCreateIdentityKeyPair()
        assertFalse(regenerated.publicKey.contentEquals(original.publicKey))
    }

    @Test
    fun corruptWrappedKeyInsideValidCrcEnvelope_isBackedUp_andRecovers() {
        val store = createStore()
        val kp = IdentityKeySupport.generateKeyPair()
        val encodedWithGarbageWrapped = KeyStoreBinaryCodec.encodeIdentity(kp.publicKey, byteArrayOf(1, 2, 3, 4))
        store.identityFile.writeBytes(encodedWithGarbageWrapped)

        val warnings = mutableListOf<KeyStoreCorruptionWarning>()
        store.setCorruptionListener { warnings.add(it) }

        assertNull(store.getIdentityKeyPair())
        assertEquals(1, warnings.size)
        assertTrue(File(warnings[0].backupPath!!).exists())
    }

    @Test
    fun concurrentWrites_preserveAllHostsAndSingleIdentity_withNoTempFiles() {
        val store = createStore()
        val workerCount = 12
        val hostKeys = Array(workerCount) { IdentityKeySupport.generateKeyPair() }
        val pool = Executors.newFixedThreadPool(8)
        val gate = CountDownLatch(1)

        try {
            val hostFutures = (0 until workerCount).map { idx ->
                pool.submit(
                    Callable {
                        gate.await(5, TimeUnit.SECONDS)
                        store.savePairedHost(
                            PairedHostRecord.create(
                                name = "Host $idx",
                                publicKey = hostKeys[idx].publicKey,
                                lastAddresses = mapOf(LinkKind.WIFI to "192.168.1.${10 + idx}:49730"),
                                lastEndReason = EndReason.USER,
                            ),
                        )
                    },
                )
            }
            val idFutures = (0 until 6).map {
                pool.submit(
                    Callable {
                        gate.await(5, TimeUnit.SECONDS)
                        store.getOrCreateIdentityKeyPair()
                    },
                )
            }

            gate.countDown()
            hostFutures.forEach { it.get(10, TimeUnit.SECONDS) }
            val identities = idFutures.map { it.get(10, TimeUnit.SECONDS) }

            val reloaded = createStore().getPairedHosts()
            assertEquals(workerCount, reloaded.size)
            for (i in 0 until workerCount) {
                val expectedId = HostIdHash.hexFromPublicKey(hostKeys[i].publicKey)
                assertTrue(reloaded.any { it.hostId == expectedId })
            }

            val firstId = identities.first()
            identities.forEach {
                assertArrayEquals(firstId.publicKey, it.publicKey)
                assertArrayEquals(firstId.privateKey, it.privateKey)
            }

            val leftoverTmp = tempDir.listFiles { _, name -> name.endsWith(".tmp") } ?: emptyArray()
            assertEquals(0, leftoverTmp.size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun enumCodes_arePinnedToExplicitStableValues() {
        assertEquals(listOf(0, 1, 2, 3), LinkKind.entries.map { it.code })
        assertEquals(0, LinkKind.USB.code)
        assertEquals(1, LinkKind.HOTSPOT.code)
        assertEquals(2, LinkKind.WIFI.code)
        assertEquals(3, LinkKind.BLUETOOTH.code)
        assertEquals(LinkKind.USB, LinkKind.fromCode(0))
        assertEquals(LinkKind.HOTSPOT, LinkKind.fromCode(1))
        assertEquals(LinkKind.WIFI, LinkKind.fromCode(2))
        assertEquals(LinkKind.BLUETOOTH, LinkKind.fromCode(3))
        assertNull(LinkKind.fromCode(-1))
        assertNull(LinkKind.fromCode(99))

        assertEquals(listOf(0, 1, 2, 3, 4, 5), EndReason.entries.map { it.code })
        assertEquals(0, EndReason.USER.code)
        assertEquals(1, EndReason.SUSPEND.code)
        assertEquals(2, EndReason.IDLE.code)
        assertEquals(3, EndReason.LINK_LOSS.code)
        assertEquals(4, EndReason.NETWORK_CHANGE.code)
        assertEquals(5, EndReason.HANDSHAKE_FAILED.code)
        for (reason in EndReason.entries) {
            assertEquals(reason, EndReason.fromCode(reason.code))
        }
        assertNull(EndReason.fromCode(-1))
        assertNull(EndReason.fromCode(99))
    }

    @Test
    fun v2HostsFile_stillDecodesCorrectly() {
        val host = IdentityKeySupport.generateKeyPair()
        val hostId = HostIdHash.hexFromPublicKey(host.publicKey)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('P'.code.toByte(), 'P'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte()))
        out.write(2) // v2
        out.write(byteArrayOf(0, 0, 0, 1)) // count = 1
        fun writeUtf8(s: String) {
            val b = s.toByteArray(StandardCharsets.UTF_8)
            out.write((b.size ushr 8) and 0xFF)
            out.write(b.size and 0xFF)
            out.write(b)
        }
        writeUtf8(hostId)
        writeUtf8("V2 Host")
        out.write(host.publicKey)
        out.write(2) // 2 hints
        out.write(LinkKind.USB.code)
        writeUtf8("192.168.42.10:49730")
        out.write(LinkKind.WIFI.code)
        writeUtf8("192.168.1.50:49730")
        out.write(1) // hasEndReason
        out.write(EndReason.LINK_LOSS.code)
        out.write(1) // revoked = true
        val body = out.toByteArray()
        val crc = CRC32().apply { update(body, 0, body.size) }.value.toInt()
        out.write((crc ushr 24) and 0xFF)
        out.write((crc ushr 16) and 0xFF)
        out.write((crc ushr 8) and 0xFF)
        out.write(crc and 0xFF)

        val decoded = KeyStoreBinaryCodec.decodeHosts(out.toByteArray())
        assertNotNull(decoded)
        assertEquals(1, decoded!!.size)
        val rec = decoded[0]
        assertEquals(hostId, rec.hostId)
        assertEquals("V2 Host", rec.name)
        assertArrayEquals(host.publicKey, rec.publicKey)
        assertEquals(
            mapOf(LinkKind.USB to "192.168.42.10:49730", LinkKind.WIFI to "192.168.1.50:49730"),
            rec.lastAddresses,
        )
        assertEquals(EndReason.LINK_LOSS, rec.lastEndReason)
        assertTrue(rec.revoked)
    }

    @Test
    fun v3HostsCodec_writesVersion3AndRoundTripsAllFields() {
        val host = IdentityKeySupport.generateKeyPair()
        val record = PairedHostRecord.create(
            name = "V3 Host",
            publicKey = host.publicKey,
            lastAddresses = mapOf(
                LinkKind.USB to "192.168.42.2:49730",
                LinkKind.HOTSPOT to "192.168.43.2:49730",
                LinkKind.WIFI to "192.168.1.2:49730",
            ),
            lastEndReason = EndReason.HANDSHAKE_FAILED,
            revoked = true,
        )
        val encoded = KeyStoreBinaryCodec.encodeHosts(listOf(record))
        assertEquals(3.toByte(), encoded[4])

        val decoded = KeyStoreBinaryCodec.decodeHosts(encoded)
        assertNotNull(decoded)
        assertEquals(listOf(record), decoded)
    }

    @Test
    fun encodeHosts_rejectsInconsistentRecordBeforeWriting() {
        val host = IdentityKeySupport.generateKeyPair()
        val record = PairedHostRecord.create(name = "Mutated", publicKey = host.publicKey)
        // Mutate the underlying key array so hostId no longer matches publicKey.
        record.publicKey[0] = (record.publicKey[0].toInt() xor 0xFF).toByte()

        var threw = false
        try {
            KeyStoreBinaryCodec.encodeHosts(listOf(record))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException for inconsistent hostId/publicKey", threw)
    }

    @Test
    fun decode_1000SeededRandomAndMutatedBuffers_neverThrows() {
        val rng = Random(0x5EED1234L)
        val host = IdentityKeySupport.generateKeyPair()
        val validHosts = KeyStoreBinaryCodec.encodeHosts(
            listOf(
                PairedHostRecord.create(
                    name = "Seed Host",
                    publicKey = host.publicKey,
                    lastAddresses = mapOf(LinkKind.WIFI to "192.168.1.10:49730"),
                    lastEndReason = EndReason.USER,
                ),
            ),
        )
        val validIdentity = KeyStoreBinaryCodec.encodeIdentity(host.publicKey, byteArrayOf(1, 2, 3, 4))

        for (i in 0 until 500) {
            val len = rng.nextInt(513)
            val randomBuf = ByteArray(len).also { rng.nextBytes(it) }
            KeyStoreBinaryCodec.decodeHosts(randomBuf)
            KeyStoreBinaryCodec.decodeIdentity(randomBuf)
        }

        for (i in 0 until 500) {
            val base = if (i % 2 == 0) validHosts else validIdentity
            val mutated = when (rng.nextInt(3)) {
                0 -> base.copyOf(rng.nextInt(base.size + 1))
                1 -> base.copyOf().also { buf ->
                    val flips = 1 + rng.nextInt(4)
                    repeat(flips) {
                        val idx = rng.nextInt(buf.size)
                        buf[idx] = (buf[idx].toInt() xor (1 + rng.nextInt(255))).toByte()
                    }
                }
                else -> base.copyOf().also { buf ->
                    if (buf.size > 4) {
                        val idx = rng.nextInt(buf.size - 4)
                        buf[idx] = (buf[idx].toInt() xor 0x5A).toByte()
                        val crc = CRC32().apply { update(buf, 0, buf.size - 4) }.value.toInt()
                        buf[buf.size - 4] = ((crc ushr 24) and 0xFF).toByte()
                        buf[buf.size - 3] = ((crc ushr 16) and 0xFF).toByte()
                        buf[buf.size - 2] = ((crc ushr 8) and 0xFF).toByte()
                        buf[buf.size - 1] = (crc and 0xFF).toByte()
                    }
                }
            }
            KeyStoreBinaryCodec.decodeHosts(mutated)
            KeyStoreBinaryCodec.decodeIdentity(mutated)
        }
    }

    private fun createStore(): AndroidKeyStore = AndroidKeyStore(tempDir, fakeWrapper) { fakeTimeMs }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    private class FakeAesGcmKeyWrapper : KeyWrapper {
        private val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private val rng = SecureRandom()

        override fun wrap(plaintext: ByteArray): ByteArray {
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plaintext)
            return iv + ct
        }

        override fun unwrap(wrapped: ByteArray): ByteArray? {
            if (wrapped.size <= 12 + 16) return null
            return try {
                val iv = wrapped.copyOfRange(0, 12)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
                cipher.doFinal(wrapped, 12, wrapped.size - 12)
            } catch (_: Exception) {
                null
            }
        }
    }
}
