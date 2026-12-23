package io.github.adyan5786.phantompad.core.discovery

import io.github.adyan5786.phantompad.core.protocol.Bytes16
import io.github.adyan5786.phantompad.core.protocol.DiscoverReqPayload
import io.github.adyan5786.phantompad.core.protocol.DiscoverRespPayload
import io.github.adyan5786.phantompad.core.protocol.FrameFlags
import io.github.adyan5786.phantompad.core.protocol.FrameHeader
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.FrameReaderPayloads
import io.github.adyan5786.phantompad.core.protocol.FrameWriter
import io.github.adyan5786.phantompad.core.protocol.MessageType
import io.github.adyan5786.phantompad.core.protocol.MutableHeaderResult
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.security.SecureRandom

class DiscoveryClient(
    private val transport: DiscoveryTransport,
    private val clock: IClock,
    private val versionRange: ProtocolVersionRange = ProtocolVersionRange.CURRENT,
    private val port: Int = ProtocolConstants.DEFAULT_UDP_PORT,
    private val unicastTimeoutNs: Long = DEFAULT_UNICAST_TIMEOUT_NS,
    private val broadcastTimeoutNs: Long = DEFAULT_BROADCAST_TIMEOUT_NS,
    private val probeTagProvider: () -> Long = { nextRandomProbeTag() },
    private val addressRanker: ((String) -> Int)? = null,
    private val rankWindowNs: Long = 0L,
) {
    init {
        require(versionRange.isValid) { "Invalid protocol version range" }
        require(port in 1..65535) { "Invalid port: $port" }
    }

    private val gate = Any()
    private var stage: DiscoveryStep? = null
    private var expectedHostIds: Set<Bytes16> = emptySet()
    private var activeProbeTag: Long = 0L
    private var pendingInterfaces: List<InterfaceSubnet> = emptyList()
    private var activeTimer: ScheduledTask? = null
    private var retryTimer: ScheduledTask? = null
    private var rankTimer: ScheduledTask? = null
    private var broadcastSentForGen: Boolean = false
    private var bestFound: DiscoveryResult.Found? = null
    private var bestRank: Int = Int.MAX_VALUE
    private var resultCallback: ((DiscoveryResult) -> Unit)? = null
    private var generation: Long = 0L

    fun start(
        pairedHosts: List<PairedHostRecord>,
        interfaces: List<InterfaceSubnet>,
        onResult: (DiscoveryResult) -> Unit,
    ) {
        var unicastTargets: List<Pair<String, Int>> = emptyList()
        var unicastFrame: ByteArray? = null
        var broadcastFrames: List<Pair<InterfaceSubnet, ByteArray>>? = null
        var immediateManual: DiscoveryResult.ManualEntryRequired? = null

        synchronized(gate) {
            cancelLocked()
            val gen = ++generation
            resultCallback = onResult
            val active = pairedHosts.filter { !it.revoked }
            expectedHostIds = active.map { HostIdHash.fromPublicKey(it.publicKey) }.toSet()
            pendingInterfaces = interfaces

            val parsedUnicast = active.flatMap { it.addressHints() }.mapNotNull { parseHostPort(it, port) }.distinct()
            if (parsedUnicast.isNotEmpty()) {
                stage = DiscoveryStep.UNICAST_TRUSTED
                val tag = probeTagProvider() and 0xFFFF_FFFFL
                activeProbeTag = tag
                unicastTargets = parsedUnicast
                unicastFrame = buildDiscoverReqFrame(tag)
                activeTimer = clock.schedule(unicastTimeoutNs) { onUnicastTimeout(gen) }
            } else {
                val started = beginBroadcastLocked(gen)
                if (started == null) {
                    stage = DiscoveryStep.MANUAL_IP
                    resultCallback = null
                    immediateManual = DiscoveryResult.ManualEntryRequired(
                        "No local network interface available; enter host IP manually.",
                    )
                } else {
                    broadcastFrames = started
                }
            }
        }

        if (unicastTargets.isNotEmpty() && unicastFrame != null) {
            for ((addr, targetPort) in unicastTargets) {
                transport.sendUnicast(unicastFrame!!, unicastFrame!!.size, addr, targetPort)
            }
        } else if (broadcastFrames != null) {
            for ((iface, frame) in broadcastFrames!!) {
                transport.sendDirectedBroadcast(frame, frame.size, iface.localAddress, iface.broadcastAddress, port)
            }
        } else if (immediateManual != null) {
            onResult(immediateManual!!)
        }
    }

    fun onDatagramReceived(frame: ByteArray, offset: Int, length: Int, sourceAddress: String) {
        val resp = tryParseDiscoverResp(frame, offset, length) ?: return

        val peerRange = ProtocolVersionRange(resp.minVersion, resp.maxVersion)
        if (versionRange.negotiate(peerRange) == null) return

        var callback: ((DiscoveryResult) -> Unit)? = null
        var found: DiscoveryResult.Found? = null
        var fanoutBroadcasts: List<Pair<InterfaceSubnet, ByteArray>>? = null

        synchronized(gate) {
            val currentStage = stage ?: return
            if (currentStage == DiscoveryStep.MANUAL_IP) return
            if (resp.echoedProbeTag != activeProbeTag) return
            if (expectedHostIds.isNotEmpty() && resp.hostId !in expectedHostIds) return

            val resolvedPort = if (resp.udpPort in 1..65535) resp.udpPort else port
            val candidate = DiscoveryResult.Found(
                DiscoveredHost(
                    address = sourceAddress,
                    port = resolvedPort,
                    hostId = resp.hostId,
                    hostName = resp.hostName,
                    capabilities = resp.capabilities,
                    minVersion = resp.minVersion,
                    maxVersion = resp.maxVersion,
                    busy = resp.busy,
                    step = currentStage,
                ),
            )
            val ranker = addressRanker
            if (ranker != null && rankWindowNs > 0L) {
                val rank = ranker(sourceAddress)
                if (rank < bestRank) {
                    bestRank = rank
                    bestFound = candidate
                }
                if (rank == 0) {
                    found = bestFound
                    callback = resultCallback
                    cancelLocked()
                } else {
                    if (currentStage == DiscoveryStep.UNICAST_TRUSTED &&
                        !broadcastSentForGen &&
                        pendingInterfaces.isNotEmpty()
                    ) {
                        broadcastSentForGen = true
                        val frame = buildDiscoverReqFrame(activeProbeTag)
                        fanoutBroadcasts = pendingInterfaces.map { it to frame }
                    }
                    if (rankTimer == null) {
                        val gen = generation
                        rankTimer = clock.schedule(rankWindowNs) { onRankWindowTimeout(gen) }
                    }
                }
            } else {
                found = candidate
                callback = resultCallback
                cancelLocked()
            }
        }

        if (fanoutBroadcasts != null) {
            for ((iface, frame) in fanoutBroadcasts!!) {
                transport.sendDirectedBroadcast(frame, frame.size, iface.localAddress, iface.broadcastAddress, port)
            }
        }
        if (found != null && callback != null) {
            callback!!(found!!)
        }
    }

    fun cancel() {
        synchronized(gate) {
            generation++
            cancelLocked()
        }
    }

    private fun onUnicastTimeout(gen: Long) {
        var broadcastFrames: List<Pair<InterfaceSubnet, ByteArray>>? = null
        var deliveredFound: DiscoveryResult.Found? = null
        var manualResult: DiscoveryResult.ManualEntryRequired? = null
        var callback: ((DiscoveryResult) -> Unit)? = null

        synchronized(gate) {
            if (gen != generation || stage != DiscoveryStep.UNICAST_TRUSTED) return
            activeTimer = null
            if (bestFound != null) {
                deliveredFound = bestFound
                callback = resultCallback
                cancelLocked()
            } else {
                broadcastFrames = beginBroadcastLocked(gen)
                if (broadcastFrames == null) {
                    stage = DiscoveryStep.MANUAL_IP
                    callback = resultCallback
                    cancelLocked()
                    manualResult = DiscoveryResult.ManualEntryRequired(
                        "Host not found at last address and no interface available; enter host IP manually.",
                    )
                }
            }
        }

        if (deliveredFound != null && callback != null) {
            callback!!(deliveredFound!!)
        } else if (broadcastFrames != null) {
            for ((iface, frame) in broadcastFrames!!) {
                transport.sendDirectedBroadcast(frame, frame.size, iface.localAddress, iface.broadcastAddress, port)
            }
        } else if (manualResult != null && callback != null) {
            callback!!(manualResult!!)
        }
    }

    private fun onBroadcastTimeout(gen: Long) {
        var callback: ((DiscoveryResult) -> Unit)? = null
        var deliveredFound: DiscoveryResult.Found? = null
        var manualResult: DiscoveryResult.ManualEntryRequired? = null

        synchronized(gate) {
            if (gen != generation || stage != DiscoveryStep.DIRECTED_BROADCAST) return
            if (bestFound != null) {
                deliveredFound = bestFound
                callback = resultCallback
                cancelLocked()
            } else {
                stage = DiscoveryStep.MANUAL_IP
                callback = resultCallback
                cancelLocked()
                manualResult = DiscoveryResult.ManualEntryRequired(
                    "Host not found on local network; enter host IP manually.",
                )
            }
        }

        if (deliveredFound != null && callback != null) {
            callback!!(deliveredFound!!)
        } else if (manualResult != null && callback != null) {
            callback!!(manualResult!!)
        }
    }

    private fun onRankWindowTimeout(gen: Long) {
        var callback: ((DiscoveryResult) -> Unit)? = null
        var deliveredFound: DiscoveryResult.Found? = null

        synchronized(gate) {
            if (gen != generation) return
            rankTimer = null
            deliveredFound = bestFound ?: return
            callback = resultCallback
            cancelLocked()
        }

        if (deliveredFound != null && callback != null) {
            callback!!(deliveredFound!!)
        }
    }

    private fun beginBroadcastLocked(gen: Long): List<Pair<InterfaceSubnet, ByteArray>>? {
        if (pendingInterfaces.isEmpty()) return null
        stage = DiscoveryStep.DIRECTED_BROADCAST
        broadcastSentForGen = true
        val tag = probeTagProvider() and 0xFFFF_FFFFL
        activeProbeTag = tag
        val frame = buildDiscoverReqFrame(tag)
        activeTimer = clock.schedule(broadcastTimeoutNs) { onBroadcastTimeout(gen) }
        val retryDelayNs = broadcastTimeoutNs / 2L
        if (retryDelayNs > 0L) {
            retryTimer = clock.schedule(retryDelayNs) { onBroadcastRetry(gen, tag, frame) }
        }
        return pendingInterfaces.map { it to frame }
    }

    private fun onBroadcastRetry(gen: Long, tag: Long, frame: ByteArray) {
        val targets: List<InterfaceSubnet>
        synchronized(gate) {
            if (gen != generation || stage != DiscoveryStep.DIRECTED_BROADCAST || bestFound != null || activeProbeTag != tag) {
                return
            }
            retryTimer = null
            targets = pendingInterfaces
        }
        for (iface in targets) {
            transport.sendDirectedBroadcast(frame, frame.size, iface.localAddress, iface.broadcastAddress, port)
        }
    }

    private fun cancelLocked() {
        activeTimer?.cancel()
        activeTimer = null
        retryTimer?.cancel()
        retryTimer = null
        rankTimer?.cancel()
        rankTimer = null
        broadcastSentForGen = false
        bestFound = null
        bestRank = Int.MAX_VALUE
        stage = null
        resultCallback = null
    }

    private fun buildDiscoverReqFrame(probeTag: Long): ByteArray = buildDiscoverReqFrame(versionRange, probeTag)

    companion object {
        fun buildDiscoverReqFrame(versionRange: ProtocolVersionRange, probeTag: Long): ByteArray {
            val buf = ByteArray(ProtocolConstants.DISCOVER_REQ_MIN_FRAME_SIZE)
            val header = FrameHeader(
                version = ProtocolConstants.VERSION_1,
                type = MessageType.DISCOVER_REQ,
                flags = FrameFlags.NONE,
                sessionId = 0L,
                counter = 0L,
            )
            val payload = DiscoverReqPayload(
                minVersion = versionRange.minVersion,
                maxVersion = versionRange.maxVersion,
                reserved = 0,
                probeTag = probeTag,
            )
            val written = FrameWriter.tryWriteDiscoverReq(buf, 0, header, payload)
            check(written == ProtocolConstants.DISCOVER_REQ_MIN_FRAME_SIZE)
            return buf
        }

        fun tryParseDiscoverResp(frame: ByteArray, offset: Int, length: Int): DiscoverRespPayload? {
            val headerRes = MutableHeaderResult()
            if (FrameReader.tryReadHeader(frame, offset, length, headerRes) != ProtocolErrorCode.NONE) return null
            val hdr = headerRes.header
            if (hdr.type != MessageType.DISCOVER_RESP || hdr.sessionId != 0L || (hdr.flags and FrameFlags.ENCRYPTED) != 0) return null
            if (FrameReader.tryUnwrapReliable(frame, headerRes) != ProtocolErrorCode.NONE || headerRes.hasReliable) return null
            val respRes = FrameReaderPayloads.tryReadDiscoverResp(frame, headerRes.bodyOffset, headerRes.bodyLength)
            return if (respRes.isOk) respRes.value else null
        }
        const val DEFAULT_UNICAST_TIMEOUT_NS: Long = 350_000_000L
        const val DEFAULT_BROADCAST_TIMEOUT_NS: Long = 1_200_000_000L

        private val random = SecureRandom()

        private fun nextRandomProbeTag(): Long = random.nextInt().toLong() and 0xFFFF_FFFFL

        internal fun parseHostPort(raw: String, defaultPort: Int): Pair<String, Int>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx <= 0) return trimmed to defaultPort
            val host = trimmed.substring(0, colonIdx).trim()
            val portVal = trimmed.substring(colonIdx + 1).toIntOrNull()
            return if (host.isNotEmpty() && portVal != null && portVal in 1..65535) {
                host to portVal
            } else {
                null
            }
        }
    }
}
