package io.github.adyan5786.phantompad.core.session

import io.github.adyan5786.phantompad.core.discovery.DiscoveryClient
import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.protocol.Bytes16
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange

/**
 * Companion to a Noise IK attempt: a DISCOVER_REQ sent to the same address. If the host there answers
 * with a hostId other than the paired one, the app can say so instead of timing out.
 */
class HostIdentityProbe(
    expectedPublicKey: ByteArray,
    probeTag: Long,
    versionRange: ProtocolVersionRange = ProtocolVersionRange.CURRENT,
) {
    enum class Verdict { IGNORED, MATCH, MISMATCH }

    private val expectedHostId: Bytes16 = HostIdHash.fromPublicKey(expectedPublicKey)
    private val tag = probeTag and 0xFFFF_FFFFL

    val requestFrame: ByteArray = DiscoveryClient.buildDiscoverReqFrame(versionRange, tag)

    fun check(frame: ByteArray, length: Int): Verdict {
        val resp = DiscoveryClient.tryParseDiscoverResp(frame, 0, length) ?: return Verdict.IGNORED
        if (resp.echoedProbeTag != tag) return Verdict.IGNORED
        return if (resp.hostId == expectedHostId) Verdict.MATCH else Verdict.MISMATCH
    }
}
