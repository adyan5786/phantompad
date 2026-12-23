package io.github.adyan5786.phantompad.core.trust

import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.session.EndReason
import io.github.adyan5786.phantompad.core.session.SecureSession

enum class LinkKind(val code: Int) {
    USB(0),
    HOTSPOT(1),
    WIFI(2),
    BLUETOOTH(3);

    companion object {
        fun fromCode(code: Int): LinkKind? = entries.firstOrNull { it.code == code }
    }
}

class IdentityKeyPair(
    publicKey: ByteArray,
    privateKey: ByteArray,
) {
    init {
        require(publicKey.size == SecureSession.STATIC_KEY_SIZE) {
            "publicKey must be ${SecureSession.STATIC_KEY_SIZE} bytes"
        }
        require(privateKey.size == SecureSession.STATIC_KEY_SIZE) {
            "privateKey must be ${SecureSession.STATIC_KEY_SIZE} bytes"
        }
    }

    private val _publicKey: ByteArray = publicKey.copyOf()
    private val _privateKey: ByteArray = privateKey.copyOf()

    val publicKey: ByteArray
        get() = _publicKey.copyOf()

    val privateKey: ByteArray
        get() = _privateKey.copyOf()

    fun zeroPrivateKey() {
        _privateKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IdentityKeyPair) return false
        return _publicKey.contentEquals(other._publicKey) &&
            _privateKey.contentEquals(other._privateKey)
    }

    override fun hashCode(): Int {
        var result = _publicKey.contentHashCode()
        result = 31 * result + _privateKey.contentHashCode()
        return result
    }
}

data class PairedHostRecord(
    val hostId: String,
    val name: String,
    val publicKey: ByteArray,
    val lastAddresses: Map<LinkKind, String> = emptyMap(),
    val lastEndReason: EndReason? = null,
    val revoked: Boolean = false,
) {
    init {
        require(publicKey.size == SecureSession.STATIC_KEY_SIZE) {
            "publicKey must be ${SecureSession.STATIC_KEY_SIZE} bytes"
        }
        require(hostId == HostIdHash.hexFromPublicKey(publicKey)) {
            "hostId must be the hash of the host static public key"
        }
    }

    /** Replaces the per-transport address hint. Hints never identify the host. */
    fun withAddressHint(kind: LinkKind, address: String): PairedHostRecord {
        if (address.isBlank()) return this
        return copy(lastAddresses = lastAddresses + (kind to address))
    }

    fun addressHints(): List<String> =
        LinkKind.entries.mapNotNull { lastAddresses[it] }.filter { it.isNotBlank() }.distinct()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairedHostRecord) return false
        return hostId == other.hostId &&
            name == other.name &&
            publicKey.contentEquals(other.publicKey) &&
            lastAddresses == other.lastAddresses &&
            lastEndReason == other.lastEndReason &&
            revoked == other.revoked
    }

    override fun hashCode(): Int {
        var result = hostId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + publicKey.contentHashCode()
        result = 31 * result + lastAddresses.hashCode()
        result = 31 * result + (lastEndReason?.hashCode() ?: 0)
        result = 31 * result + revoked.hashCode()
        return result
    }

    companion object {
        fun create(
            name: String,
            publicKey: ByteArray,
            lastAddresses: Map<LinkKind, String> = emptyMap(),
            lastEndReason: EndReason? = null,
            revoked: Boolean = false,
        ): PairedHostRecord = PairedHostRecord(
            hostId = HostIdHash.hexFromPublicKey(publicKey),
            name = name,
            publicKey = publicKey,
            lastAddresses = lastAddresses,
            lastEndReason = lastEndReason,
            revoked = revoked,
        )
    }
}
data class KeyStoreCorruptionWarning(
    val filePath: String,
    val backupPath: String?,
    val reason: String,
)

fun interface KeyStoreCorruptionListener {
    fun onCorrupted(warning: KeyStoreCorruptionWarning)
}

object IdentityKeySupport {
    fun generateKeyPair(): IdentityKeyPair {
        return SecureSession.generateStaticKeyPair().use { kp ->
            IdentityKeyPair(kp.publicKey, kp.privateKey)
        }
    }

    fun isValidKeyPair(publicKey: ByteArray, privateKey: ByteArray): Boolean {
        if (publicKey.size != SecureSession.STATIC_KEY_SIZE ||
            privateKey.size != SecureSession.STATIC_KEY_SIZE
        ) {
            return false
        }
        return try {
            SecureSession.createStaticKeyPair(privateKey).use { kp ->
                kp.publicKey.contentEquals(publicKey)
            }
        } catch (_: Exception) {
            false
        }
    }
}
