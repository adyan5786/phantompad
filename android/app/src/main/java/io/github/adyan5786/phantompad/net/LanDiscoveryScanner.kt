package io.github.adyan5786.phantompad.net

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import io.github.adyan5786.phantompad.core.discovery.DiscoveredHost
import io.github.adyan5786.phantompad.core.discovery.DiscoveryClient
import io.github.adyan5786.phantompad.core.discovery.DiscoveryResult
import io.github.adyan5786.phantompad.core.discovery.DiscoveryStep
import io.github.adyan5786.phantompad.core.discovery.DiscoveryTransport
import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.discovery.InterfaceSubnet
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolVersionRange
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class LanDiscoveryScanner(
    private val networkLayer: NetworkLayer? = null,
) : Closeable {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sockets = CopyOnWriteArrayList<DatagramSocket>()
    private val rxThreads = CopyOnWriteArrayList<Thread>()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var activeClient: DiscoveryClient? = null

    private val scanGeneration = AtomicLong(0L)

    @Volatile
    private var closed = false

    fun discover(
        pairedHosts: List<PairedHostRecord>,
        onResult: (DiscoveryResult) -> Unit,
    ) {
        close()
        val gen = scanGeneration.incrementAndGet()
        closed = false

        val thread = HandlerThread("PhantomPad-Discover")
        thread.start()
        val handler = Handler(thread.looper)
        workerThread = thread
        workerHandler = handler

        val clock = HandlerClock(handler)
        val client = DiscoveryClient(
            transport = SocketTransport(handler, gen),
            clock = clock,
            addressRanker = { ip ->
                val kind = networkLayer?.selectInterfaceForTarget(ip)
                    ?.takeIf { it.matchedSubnet }
                    ?.label
                    ?.let(NetworkSelector::linkKindOrNullFor)
                NetworkSelector.transportRank(kind)
            },
            rankWindowNs = RANK_WINDOW_NS,
        )
        activeClient = client

        handler.post {
            if (closed || scanGeneration.get() != gen) return@post
            val interfaces = networkLayer?.enumerateDiscoverySubnets() ?: enumerateIpv4Subnets()
            client.start(pairedHosts, interfaces) { result ->
                if (closed || scanGeneration.get() != gen) return@start
                closeSocketsOnly()
                mainHandler.post {
                    if (!closed && scanGeneration.get() == gen) {
                        onResult(result)
                    }
                }
            }
        }
    }

    fun discoverAll(
        onHostFound: (DiscoveredHost) -> Unit,
        onFinished: () -> Unit,
    ) {
        close()
        val gen = scanGeneration.incrementAndGet()
        closed = false

        val thread = HandlerThread("PhantomPad-DiscoverAll")
        thread.start()
        val handler = Handler(thread.looper)
        workerThread = thread
        workerHandler = handler

        handler.post {
            if (closed || scanGeneration.get() != gen) return@post
            val interfaces = networkLayer?.enumerateDiscoverySubnets() ?: enumerateIpv4Subnets()
            if (interfaces.isEmpty()) {
                mainHandler.post { if (!closed && scanGeneration.get() == gen) onFinished() }
                return@post
            }

            val probeTag = SecureRandom().nextInt().toLong() and 0xFFFF_FFFFL
            val frame = DiscoveryClient.buildDiscoverReqFrame(ProtocolVersionRange.CURRENT, probeTag)
            val seenEndpoints = HashSet<String>()
            val transport = SocketTransport(handler, gen)

            // Register handler before sending broadcasts so fast replies are never missed.
            discoverAllHandler = { copy, srcAddr ->
                if (!closed && scanGeneration.get() == gen) {
                    val resp = DiscoveryClient.tryParseDiscoverResp(copy, 0, copy.size)
                    if (resp != null && resp.echoedProbeTag == probeTag) {
                        val peerRange = ProtocolVersionRange(resp.minVersion, resp.maxVersion)
                        if (ProtocolVersionRange.CURRENT.negotiate(peerRange) != null) {
                            val idHex = HostIdHash.toHex(resp.hostId)
                            val resolvedPort = if (resp.udpPort in 1..65535) {
                                resp.udpPort
                            } else {
                                ProtocolConstants.DEFAULT_UDP_PORT
                            }
                            if (seenEndpoints.add("$idHex@$srcAddr:$resolvedPort")) {
                                val host = DiscoveredHost(
                                    address = srcAddr,
                                    port = resolvedPort,
                                    hostId = resp.hostId,
                                    hostName = resp.hostName,
                                    capabilities = resp.capabilities,
                                    minVersion = resp.minVersion,
                                    maxVersion = resp.maxVersion,
                                    busy = resp.busy,
                                    step = DiscoveryStep.DIRECTED_BROADCAST,
                                )
                                mainHandler.post { if (!closed && scanGeneration.get() == gen) onHostFound(host) }
                            }
                        }
                    }
                }
            }

            for (iface in interfaces) {
                transport.sendDirectedBroadcast(
                    frame = frame,
                    length = frame.size,
                    localBindAddress = iface.localAddress,
                    broadcastAddress = iface.broadcastAddress,
                    port = ProtocolConstants.DEFAULT_UDP_PORT,
                )
            }

            val timeoutMs = DiscoveryClient.DEFAULT_BROADCAST_TIMEOUT_NS / 1_000_000L
            handler.postDelayed(
                {
                    if (closed || scanGeneration.get() != gen) return@postDelayed
                    discoverAllHandler = null
                    closeSocketsOnly()
                    mainHandler.post { if (!closed && scanGeneration.get() == gen) onFinished() }
                },
                timeoutMs,
            )
        }
    }

    @Volatile
    private var discoverAllHandler: ((ByteArray, String) -> Unit)? = null

    override fun close() {
        closed = true
        scanGeneration.incrementAndGet()
        discoverAllHandler = null
        activeClient?.cancel()
        activeClient = null
        closeSocketsOnly()
        workerThread?.quitSafely()
        workerThread = null
        workerHandler = null
    }

    private fun closeSocketsOnly() {
        for (sock in sockets) {
            try {
                sock.close()
            } catch (_: Exception) {
            }
        }
        sockets.clear()
        rxThreads.clear()
    }

    private inner class SocketTransport(
        private val handler: Handler,
        private val gen: Long,
    ) : DiscoveryTransport {
        override fun sendUnicast(frame: ByteArray, length: Int, targetAddress: String, port: Int) {
            if (closed || scanGeneration.get() != gen) return
            try {
                val sock = networkLayer?.createBoundSocket(targetAddress) ?: DatagramSocket()
                sock.soTimeout = 200
                sockets.add(sock)
                startReceiveLoop(sock, handler, gen)
                val target = InetAddress.getByName(targetAddress)
                sock.send(DatagramPacket(frame, length, target, port))
            } catch (_: IOException) {
            }
        }

        override fun sendDirectedBroadcast(
            frame: ByteArray,
            length: Int,
            localBindAddress: String,
            broadcastAddress: String,
            port: Int,
        ) {
            if (closed || scanGeneration.get() != gen) return
            try {
                val bindAddr = InetAddress.getByName(localBindAddress)
                val sock = DatagramSocket(0, bindAddr)
                sock.broadcast = true
                sock.soTimeout = 200
                sockets.add(sock)
                startReceiveLoop(sock, handler, gen)
                val bcastAddr = InetAddress.getByName(broadcastAddress)
                sock.send(DatagramPacket(frame, length, bcastAddr, port))
            } catch (_: IOException) {
            }
        }
    }

    private fun startReceiveLoop(sock: DatagramSocket, handler: Handler, gen: Long) {
        val t = Thread({
            val buf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
            val pkt = DatagramPacket(buf, buf.size)
            while (!closed && scanGeneration.get() == gen && !sock.isClosed) {
                try {
                    sock.receive(pkt)
                    val copy = buf.copyOf(pkt.length)
                    val srcAddr = pkt.address?.hostAddress ?: continue
                    handler.post {
                        if (closed || scanGeneration.get() != gen) return@post
                        discoverAllHandler?.invoke(copy, srcAddr)
                        activeClient?.onDatagramReceived(copy, 0, copy.size, srcAddr)
                    }
                } catch (_: SocketTimeoutException) {
                    // Continue until closed or timed out.
                } catch (_: IOException) {
                    break
                }
            }
        }, "PhantomPad-DiscoverRx")
        t.isDaemon = true
        rxThreads.add(t)
        t.start()
    }

    private class HandlerClock(private val handler: Handler) : IClock {
        override fun nowNs(): Long = System.nanoTime()

        override fun schedule(delayNs: Long, task: Runnable): ScheduledTask {
            val delayMs = (delayNs / 1_000_000L).coerceAtLeast(0L)
            handler.postDelayed(task, delayMs)
            return object : ScheduledTask {
                override fun cancel() {
                    handler.removeCallbacks(task)
                }
            }
        }
    }

    companion object {
        private const val RANK_WINDOW_NS = 300_000_000L

        fun enumerateIpv4Subnets(): List<InterfaceSubnet> {
            val result = mutableListOf<InterfaceSubnet>()
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                val up = try {
                    nif.isUp && !nif.isLoopback
                } catch (_: Exception) {
                    false
                }
                if (!up) continue

                for (ifAddr in nif.interfaceAddresses) {
                    val addr = ifAddr.address
                    val bcast = ifAddr.broadcast
                    if (addr is Inet4Address && bcast is Inet4Address) {
                        val localIp = addr.hostAddress ?: continue
                        val bcastIp = bcast.hostAddress ?: continue
                        result.add(InterfaceSubnet(nif.name, localIp, bcastIp))
                    }
                }
            }
            return result
        }
    }
}
