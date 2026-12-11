package io.github.adyan5786.phantompad.core.discovery

import io.github.adyan5786.phantompad.core.protocol.Bytes16
import io.github.adyan5786.phantompad.core.session.SecureSession
import java.security.MessageDigest

object HostIdHash {
    fun fromPublicKey(publicKey: ByteArray): Bytes16 {
        require(publicKey.size == SecureSession.STATIC_KEY_SIZE) {
            "publicKey must be ${SecureSession.STATIC_KEY_SIZE} bytes"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return Bytes16.tryFrom(digest, 0, Bytes16.SIZE)!!
    }
}

data class InterfaceSubnet(
    val interfaceName: String,
    val localAddress: String,
    val broadcastAddress: String,
)

enum class DiscoveryStep {
    UNICAST_TRUSTED,
    DIRECTED_BROADCAST,
    MANUAL_IP,
}

data class DiscoveredHost(
    val address: String,
    val port: Int,
    val hostId: Bytes16,
    val hostName: String,
    val capabilities: Int,
    val minVersion: Int,
    val maxVersion: Int,
    val busy: Boolean,
    val step: DiscoveryStep,
)

sealed class DiscoveryResult {
    data class Found(val host: DiscoveredHost) : DiscoveryResult()
    data class ManualEntryRequired(val reason: String) : DiscoveryResult()
}

interface DiscoveryTransport {
    fun sendUnicast(
        frame: ByteArray,
        length: Int,
        targetAddress: String,
        port: Int,
    )

    fun sendDirectedBroadcast(
        frame: ByteArray,
        length: Int,
        localBindAddress: String,
        broadcastAddress: String,
        port: Int,
    )
}
