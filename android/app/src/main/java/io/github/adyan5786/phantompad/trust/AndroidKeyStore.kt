package io.github.adyan5786.phantompad.trust

import io.github.adyan5786.phantompad.core.session.SecureSession
import io.github.adyan5786.phantompad.core.trust.IKeyStore
import io.github.adyan5786.phantompad.core.trust.IdentityKeyPair
import io.github.adyan5786.phantompad.core.trust.IdentityKeySupport
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionListener
import io.github.adyan5786.phantompad.core.trust.KeyStoreCorruptionWarning
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class AndroidKeyStore(
    private val storeDirectory: File,
    private val keyWrapper: KeyWrapper = AndroidKeystoreAesGcmWrapper(),
    private val currentTimeMs: () -> Long = System::currentTimeMillis,
) : IKeyStore {

    private val identityGate = Any()
    private val hostsGate = Any()

    @Volatile
    private var corruptionListener: KeyStoreCorruptionListener? = null

    val identityFile: File = File(storeDirectory, IDENTITY_FILE_NAME)
    val hostsFile: File = File(storeDirectory, HOSTS_FILE_NAME)

    override fun setCorruptionListener(listener: KeyStoreCorruptionListener?) {
        corruptionListener = listener
    }

    override fun getIdentityKeyPair(): IdentityKeyPair? {
        var warning: KeyStoreCorruptionWarning? = null
        val result = synchronized(identityGate) {
            val loaded = loadIdentityLocked()
            warning = loaded.warning
            loaded.identity
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
        return result
    }

    override fun saveIdentityKeyPair(identity: IdentityKeyPair) {
        synchronized(identityGate) {
            saveIdentityLocked(identity)
        }
    }

    override fun getOrCreateIdentityKeyPair(): IdentityKeyPair {
        var warning: KeyStoreCorruptionWarning? = null
        val result = synchronized(identityGate) {
            val loaded = loadIdentityLocked()
            warning = loaded.warning
            loaded.identity ?: IdentityKeySupport.generateKeyPair().also { generated ->
                saveIdentityLocked(generated)
            }
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
        return result
    }

    override fun deleteIdentityKeyPair(): Boolean = synchronized(identityGate) {
        identityFile.exists() && identityFile.delete()
    }

    override fun getPairedHosts(): List<PairedHostRecord> {
        var warning: KeyStoreCorruptionWarning? = null
        val hosts = synchronized(hostsGate) {
            val loaded = loadHostsLocked()
            warning = loaded.warning
            loaded.hosts
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
        return hosts
    }

    override fun getPairedHost(hostId: String): PairedHostRecord? {
        if (hostId.isBlank()) return null
        return getPairedHosts().firstOrNull { it.hostId == hostId }
    }

    override fun findPairedHostByPublicKey(publicKey: ByteArray): PairedHostRecord? {
        if (publicKey.size != SecureSession.STATIC_KEY_SIZE) return null
        return getPairedHosts().firstOrNull { it.publicKey.contentEquals(publicKey) }
    }

    override fun savePairedHost(host: PairedHostRecord) {
        var warning: KeyStoreCorruptionWarning? = null
        synchronized(hostsGate) {
            val loaded = loadHostsLocked()
            warning = loaded.warning
            val updated = loaded.hosts.toMutableList()
            val idx = updated.indexOfFirst { it.hostId == host.hostId }
            if (idx >= 0) {
                updated[idx] = host
            } else {
                updated.add(host)
            }
            saveHostsLocked(updated)
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
    }

    override fun revokeHost(hostId: String): Boolean {
        if (hostId.isBlank()) return false
        var warning: KeyStoreCorruptionWarning? = null
        val found = synchronized(hostsGate) {
            val loaded = loadHostsLocked()
            warning = loaded.warning
            val updated = loaded.hosts.toMutableList()
            val idx = updated.indexOfFirst { it.hostId == hostId }
            if (idx >= 0) {
                if (!updated[idx].revoked) {
                    updated[idx] = updated[idx].copy(revoked = true)
                    saveHostsLocked(updated)
                }
                true
            } else {
                false
            }
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
        return found
    }

    override fun forgetHost(hostId: String): Boolean {
        if (hostId.isBlank()) return false
        var warning: KeyStoreCorruptionWarning? = null
        val removed = synchronized(hostsGate) {
            val loaded = loadHostsLocked()
            warning = loaded.warning
            val updated = loaded.hosts.toMutableList()
            val idx = updated.indexOfFirst { it.hostId == hostId }
            if (idx >= 0) {
                updated.removeAt(idx)
                saveHostsLocked(updated)
                true
            } else {
                false
            }
        }
        warning?.let { corruptionListener?.onCorrupted(it) }
        return removed
    }

    private fun loadIdentityLocked(): IdentityLoadResult {
        val raw = readBoundedBytes(identityFile, MAX_IDENTITY_FILE_BYTES)
            ?: return if (identityFile.exists()) {
                IdentityLoadResult(null, quarantineCorruptFile(identityFile, "Invalid identity file size or unreadable"))
            } else {
                IdentityLoadResult(null, null)
            }

        val decoded = KeyStoreBinaryCodec.decodeIdentity(raw)
            ?: return IdentityLoadResult(null, quarantineCorruptFile(identityFile, "Corrupt identity file header or checksum"))

        val privateKey = keyWrapper.unwrap(decoded.wrappedPrivateKey)
            ?: return IdentityLoadResult(null, quarantineCorruptFile(identityFile, "Failed to unwrap phone identity private key"))

        return try {
            if (!IdentityKeySupport.isValidKeyPair(decoded.publicKey, privateKey)) {
                IdentityLoadResult(null, quarantineCorruptFile(identityFile, "Identity public/private key mismatch"))
            } else {
                IdentityLoadResult(IdentityKeyPair(decoded.publicKey, privateKey), null)
            }
        } finally {
            privateKey.fill(0)
        }
    }

    private fun saveIdentityLocked(identity: IdentityKeyPair) {
        val privateKey = identity.privateKey
        try {
            val wrapped = keyWrapper.wrap(privateKey)
            val encoded = KeyStoreBinaryCodec.encodeIdentity(identity.publicKey, wrapped)
            writeFileAtomically(identityFile, encoded)
        } finally {
            privateKey.fill(0)
        }
    }

    private fun loadHostsLocked(): HostsLoadResult {
        val raw = readBoundedBytes(hostsFile, MAX_HOSTS_FILE_BYTES)
            ?: return if (hostsFile.exists()) {
                HostsLoadResult(emptyList(), quarantineCorruptFile(hostsFile, "Invalid paired hosts file size or unreadable"))
            } else {
                HostsLoadResult(emptyList(), null)
            }

        val hosts = KeyStoreBinaryCodec.decodeHosts(raw)
            ?: return HostsLoadResult(emptyList(), quarantineCorruptFile(hostsFile, "Corrupt paired hosts file header or checksum"))

        return HostsLoadResult(hosts, null)
    }

    private fun saveHostsLocked(hosts: List<PairedHostRecord>) {
        val encoded = KeyStoreBinaryCodec.encodeHosts(hosts)
        writeFileAtomically(hostsFile, encoded)
    }

    private fun readBoundedBytes(file: File, maxBytes: Int): ByteArray? {
        if (!file.exists()) return null
        val len = file.length()
        if (len <= 0L || len > maxBytes.toLong()) return null
        return try {
            file.readBytes()
        } catch (_: IOException) {
            null
        }
    }

    private fun quarantineCorruptFile(file: File, reason: String): KeyStoreCorruptionWarning {
        val fmt = SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val stamp = fmt.format(Date(currentTimeMs()))
        val backup = File(file.parentFile, "${file.name}.corrupt-$stamp-${UUID.randomUUID()}.bak")
        val movedPath = try {
            Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            backup.absolutePath
        } catch (_: IOException) {
            if (file.renameTo(backup)) backup.absolutePath else null
        }
        return KeyStoreCorruptionWarning(file.absolutePath, movedPath, reason)
    }

    private fun writeFileAtomically(target: File, data: ByteArray) {
        storeDirectory.mkdirs()
        val temp = File(storeDirectory, "${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { fos ->
                fos.write(data)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private data class IdentityLoadResult(val identity: IdentityKeyPair?, val warning: KeyStoreCorruptionWarning?)
    private data class HostsLoadResult(val hosts: List<PairedHostRecord>, val warning: KeyStoreCorruptionWarning?)

    companion object {
        const val IDENTITY_FILE_NAME = "phone-identity.dat"
        const val HOSTS_FILE_NAME = "paired-hosts.dat"
        const val MAX_IDENTITY_FILE_BYTES = 16 * 1024
        const val MAX_HOSTS_FILE_BYTES = 4 * 1024 * 1024
    }
}
