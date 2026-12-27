package io.github.adyan5786.phantompad.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.adyan5786.phantompad.core.discovery.InterfaceSubnet
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

class NetworkLayer(
    context: Context,
    private val onNetworkChanged: (() -> Unit)? = null,
    private val onScreenOff: (() -> Unit)? = null,
    private val onScreenOn: (() -> Unit)? = null,
) : Closeable {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private data class WifiNetworkMeta(
        val interfaceName: String?,
        val networkHandle: Long,
        val gatewayAddress: String?,
    )

    private val wifiNetworks = ConcurrentHashMap<Network, WifiNetworkMeta>()
    private val btNetworks = ConcurrentHashMap<Network, String?>()
    private val cellularNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val lockStateLock = Any()
    private val signatureLock = Any()

    @Volatile
    private var activeLanInterfaceName: String? = null

    @Volatile
    private var activeLanLocalIp: String? = null

    @Volatile
    private var isSessionActive = false

    @Volatile
    private var isScreenOn = powerManager?.isInteractive ?: true

    @Volatile
    private var monitoringStarted = false

    private var lastInterfaceSignature: List<String>? = null

    private var wifiLock: WifiManager.WifiLock? = null

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val lp = connectivityManager?.getLinkProperties(network)
            wifiNetworks[network] = WifiNetworkMeta(
                interfaceName = lp?.interfaceName,
                networkHandle = network.networkHandle,
                gatewayAddress = extractIpv4Gateway(lp),
            )
            checkAndEmitNetworkChanged()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            wifiNetworks[network] = WifiNetworkMeta(
                interfaceName = linkProperties.interfaceName,
                networkHandle = network.networkHandle,
                gatewayAddress = extractIpv4Gateway(linkProperties),
            )
            checkAndEmitNetworkChanged()
        }

        override fun onLost(network: Network) {
            wifiNetworks.remove(network)
            checkAndEmitNetworkChanged()
        }
    }

    private val btCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val lp = connectivityManager?.getLinkProperties(network)
            btNetworks[network] = lp?.interfaceName
            checkAndEmitNetworkChanged()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            btNetworks[network] = linkProperties.interfaceName
            checkAndEmitNetworkChanged()
        }

        override fun onLost(network: Network) {
            btNetworks.remove(network)
            checkAndEmitNetworkChanged()
        }
    }

    private val generalCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val cellular = isCellularOnlyNetwork(network)
            if (cellular) cellularNetworks.add(network)
            checkAndEmitNetworkChanged(isCellularEvent = cellular)
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val cellular = isCellularOnlyNetwork(network) || cellularNetworks.contains(network)
            if (cellular) cellularNetworks.add(network)
            checkAndEmitNetworkChanged(isCellularEvent = cellular)
        }

        override fun onLost(network: Network) {
            val cellular = cellularNetworks.remove(network)
            checkAndEmitNetworkChanged(isCellularEvent = cellular)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    updateWifiLock()
                    val callback = onScreenOn
                    if (callback != null) {
                        mainHandler.post { callback() }
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    updateWifiLock()
                    val callback = onScreenOff
                    if (callback != null) {
                        mainHandler.post { callback() }
                    }
                }
                ACTION_TETHER_STATE_CHANGED,
                ACTION_WIFI_AP_STATE_CHANGED -> {
                    checkAndEmitNetworkChanged()
                }
            }
        }
    }

    fun startMonitoring() {
        if (monitoringStarted) return
        monitoringStarted = true
        isScreenOn = powerManager?.isInteractive ?: true
        val initialCandidates = enumerateCandidates()
        val initialWifiHandles = currentWifiNetworkHandles()
        synchronized(signatureLock) {
            lastInterfaceSignature = NetworkSelector.computeInterfaceSignature(
                initialCandidates,
                initialWifiHandles,
            )
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(ACTION_TETHER_STATE_CHANGED)
            addAction(ACTION_WIFI_AP_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            appContext,
            systemReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val cm = connectivityManager ?: return
        try {
            val wifiReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(wifiReq, wifiCallback)

            val btReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_BLUETOOTH)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(btReq, btCallback)

            val allReq = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(allReq, generalCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callbacks: ${e.message}")
        }
    }

    fun isScreenInteractive(): Boolean = powerManager?.isInteractive ?: isScreenOn

    fun setSessionActive(active: Boolean) {
        isSessionActive = active
        if (!active) {
            activeLanInterfaceName = null
            activeLanLocalIp = null
        }
        updateWifiLock()
    }

    fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < NetworkSelector.API_LOCAL_NETWORK_PERMISSION) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            appContext,
            NetworkSelector.PERMISSION_ACCESS_LOCAL_NETWORK,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun diagnoseNoResponse(
        defaultMessage: String,
        framesSent: Long,
        framesReceived: Long,
    ): String {
        return NetworkSelector.diagnoseNoResponseError(
            defaultMessage = defaultMessage,
            sdkInt = Build.VERSION.SDK_INT,
            hasLocalNetworkPermission = hasLocalNetworkPermission(),
            framesSent = framesSent,
            framesReceived = framesReceived,
        )
    }

    fun enumerateCandidates(): List<NetworkInterfaceCandidate> {
        val wifiMetaByIf = wifiNetworks.values
            .filter { it.interfaceName != null }
            .associateBy { it.interfaceName!! }
        val wifiIfNames = wifiMetaByIf.keys
        val btIfNames = btNetworks.values.filterNotNull().toSet()
        val raw = mutableListOf<NetworkInterfaceCandidate>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }

        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement()
            val isUp = try {
                nif.isUp
            } catch (_: Exception) {
                false
            }
            val isLoopback = try {
                nif.isLoopback
            } catch (_: Exception) {
                true
            }
            if (!isUp || isLoopback) continue

            val ifName = nif.name ?: continue
            val wifiMeta = wifiMetaByIf[ifName]
            val isWifiClient = wifiIfNames.contains(ifName)
            val isUsbTether = !isWifiClient && NetworkSelector.isUsbInterfaceName(ifName)
            val isBtPan = !isWifiClient && (
                btIfNames.contains(ifName) ||
                    NetworkSelector.isBluetoothInterfaceName(ifName)
                )
            val isHotspot = !isUsbTether && !isBtPan && NetworkSelector.isHotspotInterfaceName(ifName, isWifiClient)

            for (ifAddr in nif.interfaceAddresses) {
                val addr = ifAddr.address
                if (addr !is Inet4Address) continue
                val localIp = addr.hostAddress ?: continue
                val prefixLen = ifAddr.networkPrefixLength.toInt()
                val bcastIp = (ifAddr.broadcast as? Inet4Address)?.hostAddress
                raw.add(
                    NetworkInterfaceCandidate(
                        name = ifName,
                        localAddress = localIp,
                        prefixLength = prefixLen,
                        broadcastAddress = bcastIp,
                        isUp = true,
                        isLoopback = false,
                        isWifiClient = isWifiClient,
                        isHotspot = isHotspot,
                        isUsbTether = isUsbTether,
                        isBtPan = isBtPan,
                        isCellular = NetworkSelector.isCellularInterfaceName(ifName),
                        networkHandle = wifiMeta?.networkHandle,
                        gatewayAddress = wifiMeta?.gatewayAddress,
                    )
                )
            }
        }
        return NetworkSelector.filterEligible(raw)
    }

    fun enumerateDiscoverySubnets(): List<InterfaceSubnet> {
        return enumerateCandidates().mapNotNull { candidate ->
            val bcast = candidate.broadcastAddress ?: return@mapNotNull null
            InterfaceSubnet(
                interfaceName = candidate.name,
                localAddress = candidate.localAddress,
                broadcastAddress = bcast,
            )
        }
    }

    fun selectInterfaceForTarget(targetHostIp: String?): SelectedInterface? {
        return NetworkSelector.selectForTarget(enumerateCandidates(), targetHostIp)
    }

    fun createBoundSocket(targetHostIp: String?): DatagramSocket {
        val selected = selectInterfaceForTarget(targetHostIp) ?: return DatagramSocket()
        activeLanInterfaceName = selected.candidate.name
        activeLanLocalIp = selected.candidate.localAddress
        if (selected.bindMode == SocketBindMode.WIFI_NETWORK) {
            val wifiNet = findWifiNetworkForInterface(selected.candidate.name)
            if (wifiNet != null) {
                val sock = DatagramSocket()
                try {
                    wifiNet.bindSocket(sock)
                    return sock
                } catch (e: IOException) {
                    Log.w(TAG, "bindSocket on Wi-Fi network failed: ${e.message}")
                    sock.close()
                }
            }
        }
        return try {
            val bindAddr = InetAddress.getByName(selected.candidate.localAddress)
            DatagramSocket(0, bindAddr)
        } catch (e: Exception) {
            Log.w(TAG, "Binding socket to ${selected.candidate.localAddress} failed: ${e.message}")
            DatagramSocket()
        }
    }

    override fun close() {
        setSessionActive(false)
        if (!monitoringStarted) return
        monitoringStarted = false
        try {
            appContext.unregisterReceiver(systemReceiver)
        } catch (_: Exception) {
        }
        val cm = connectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(wifiCallback)
        } catch (_: Exception) {
        }
        try {
            cm.unregisterNetworkCallback(btCallback)
        } catch (_: Exception) {
        }
        try {
            cm.unregisterNetworkCallback(generalCallback)
        } catch (_: Exception) {
        }
        wifiNetworks.clear()
        btNetworks.clear()
        cellularNetworks.clear()
        activeLanInterfaceName = null
        activeLanLocalIp = null
    }

    private fun isCellularOnlyNetwork(network: Network): Boolean {
        val caps = connectivityManager?.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)
    }

    private fun findWifiNetworkForInterface(interfaceName: String): Network? {
        for ((network, meta) in wifiNetworks) {
            if (meta.interfaceName == interfaceName) return network
        }
        return wifiNetworks.keys.firstOrNull()
    }

    private fun currentWifiNetworkHandles(): Set<Long> {
        return wifiNetworks.values.map { it.networkHandle }.toSet()
    }

    private fun extractIpv4Gateway(lp: LinkProperties?): String? {
        if (lp == null) return null
        return lp.routes.firstOrNull { route ->
            route.isDefaultRoute && route.gateway is Inet4Address
        }?.gateway?.hostAddress
    }

    private fun updateWifiLock() {
        val shouldHold = isSessionActive && isScreenOn
        synchronized(lockStateLock) {
            if (shouldHold) {
                if (wifiLock == null) {
                    wifiLock = wifiManager?.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                        WIFI_LOCK_TAG,
                    )?.apply {
                        setReferenceCounted(false)
                    }
                }
                val lock = wifiLock
                if (lock == null) {
                    Log.w(TAG, "System declined WIFI_MODE_FULL_LOW_LATENCY WifiLock (WifiManager unavailable)")
                    return
                }
                if (!lock.isHeld) {
                    try {
                        lock.acquire()
                        if (!lock.isHeld) {
                            Log.w(TAG, "System declined WIFI_MODE_FULL_LOW_LATENCY WifiLock (not held after acquire)")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "System declined WIFI_MODE_FULL_LOW_LATENCY WifiLock: ${e.message}")
                    }
                }
            } else {
                val lock = wifiLock
                if (lock != null && lock.isHeld) {
                    try {
                        lock.release()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun checkAndEmitNetworkChanged(isCellularEvent: Boolean = false) {
        val candidates = enumerateCandidates()
        val wifiHandles = currentWifiNetworkHandles()
        val sig = NetworkSelector.computeInterfaceSignature(candidates, wifiHandles)
        val shouldEmit = synchronized(signatureLock) {
            val emit = NetworkSelector.shouldEmitNetworkChanged(
                previousSig = lastInterfaceSignature,
                candidates = candidates,
                activeIfName = activeLanInterfaceName,
                activeLocalIp = activeLanLocalIp,
                isCellularEvent = isCellularEvent,
                wifiNetworkHandles = wifiHandles,
            )
            if (emit) {
                lastInterfaceSignature = sig
            }
            emit
        }
        if (shouldEmit) {
            val callback = onNetworkChanged ?: return
            mainHandler.post { callback() }
        }
    }

    companion object {
        private const val TAG = "PhantomPad"
        private const val WIFI_LOCK_TAG = "PhantomPad:LowLatency"
        private const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        private const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    }
}
