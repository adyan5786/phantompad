package io.github.adyan5786.phantompad

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.adyan5786.phantompad.core.discovery.DiscoveryResult
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.net.LanDiscoveryScanner
import io.github.adyan5786.phantompad.net.NetworkLayer
import io.github.adyan5786.phantompad.net.UdpPadClient
import io.github.adyan5786.phantompad.trust.AndroidKeyStore
import io.github.adyan5786.phantompad.ui.ControllerScreen
import io.github.adyan5786.phantompad.ui.HomeScreen
import io.github.adyan5786.phantompad.ui.PairingScreen
import io.github.adyan5786.phantompad.ui.theme.PhantomPadTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val networkLayer by lazy { NetworkLayer(this) { handleNetworkChanged() } }
    private val udpClient by lazy { UdpPadClient(filesDir, networkLayer = networkLayer) }
    private val discoveryScanner by lazy { LanDiscoveryScanner(networkLayer = networkLayer) }
    private val keyStore by lazy { AndroidKeyStore(File(filesDir, "trust")) }

    private var hostInput by mutableStateOf("192.168.1.100:45821")
    private var selectedLayout by mutableStateOf(LayoutId.WIDE)
    private var isConnecting by mutableStateOf(false)
    private var isDiscovering by mutableStateOf(false)
    private var isConnected by mutableStateOf(false)
    private var isPairing by mutableStateOf(false)
    private var devLinkSelected by mutableStateOf(false)
    private var pairingCode by mutableStateOf<String?>(null)
    private var pairingConfirmSent by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var statusMessage by mutableStateOf<String?>(null)
    private var linkStats by mutableStateOf(LinkStatsSnapshot.EMPTY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        networkLayer.startMonitoring()
        if (intent?.getBooleanExtra("dev_link", false) == true) {
            if (BuildConfig.DEBUG) {
                devLinkSelected = true
            } else {
                errorMessage = "Plaintext dev-link is disabled in Release builds."
            }
        }
        enableEdgeToEdge()
        setContent {
            PhantomPadTheme {
                if (isConnected) {
                    ControllerScreen(
                        layoutId = selectedLayout,
                        onPadStateChanged = { buttons, lx, ly, rx, ry, lt, rt ->
                            udpClient.submitInput(buttons, lx, ly, rx, ry, lt, rt)
                        },
                        onDisconnect = { disconnectToHome() },
                        linkStats = linkStats,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (isPairing) {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        PairingScreen(
                            hostEndpoint = hostInput,
                            code6 = pairingCode,
                            confirmSent = pairingConfirmSent,
                            onConfirm = {
                                pairingConfirmSent = true
                                udpClient.confirmPairing()
                            },
                            onCancel = {
                                udpClient.cancelPairing()
                                isPairing = false
                                pairingCode = null
                                pairingConfirmSent = false
                            },
                            modifier = Modifier.padding(innerPadding),
                        )
                    }
                } else {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        HomeScreen(
                            hostInput = hostInput,
                            onHostInputChange = {
                                hostInput = it
                                errorMessage = null
                                statusMessage = null
                            },
                            selectedLayout = selectedLayout,
                            onLayoutSelected = { selectedLayout = it },
                            isConnecting = isConnecting,
                            isDiscovering = isDiscovering,
                            errorMessage = errorMessage,
                            statusMessage = statusMessage,
                            showDevLinkOption = BuildConfig.DEBUG,
                            devLinkSelected = BuildConfig.DEBUG && devLinkSelected,
                            onDevLinkToggled = { enabled ->
                                devLinkSelected = BuildConfig.DEBUG && enabled
                            },
                            onConnectRequested = { startConnect() },
                            onPairRequested = { startPairing() },
                            onDiscoverRequested = { startDiscovery() },
                            onPermissionDenied = { msg -> errorMessage = msg },
                            modifier = Modifier.padding(innerPadding),
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        discoveryScanner.close()
        udpClient.close()
        networkLayer.close()
        super.onDestroy()
    }

    private fun startConnect() {
        isConnecting = true
        errorMessage = null
        statusMessage = null
        linkStats = LinkStatsSnapshot.EMPTY
        udpClient.connect(
            endpoint = hostInput,
            keyStore = keyStore,
            onConnected = {
                isConnecting = false
                isConnected = true
            },
            onError = { msg ->
                isConnecting = false
                isConnected = false
                errorMessage = msg
            },
            onStatsUpdated = { snapshot ->
                linkStats = snapshot
            },
            devLink = BuildConfig.DEBUG && devLinkSelected,
        )
    }

    private fun startPairing() {
        isPairing = true
        pairingCode = null
        pairingConfirmSent = false
        errorMessage = null
        statusMessage = null
        val deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Phone"
        udpClient.pair(
            endpoint = hostInput,
            deviceName = deviceName,
            keyStore = keyStore,
            onCodeReady = { code6 ->
                pairingCode = code6
            },
            onPaired = { record ->
                isPairing = false
                pairingCode = null
                pairingConfirmSent = false
                statusMessage = "Paired with ${record.name}"
            },
            onError = { msg ->
                isPairing = false
                pairingCode = null
                pairingConfirmSent = false
                errorMessage = msg
            },
        )
    }

    private fun startDiscovery() {
        isDiscovering = true
        errorMessage = null
        statusMessage = "Searching for host..."
        val trustedHost = keyStore.getPairedHosts().firstOrNull { !it.revoked }
        discoveryScanner.discover(trustedHost) { result ->
            isDiscovering = false
            when (result) {
                is DiscoveryResult.Found -> {
                    hostInput = "${result.host.address}:${result.host.port}"
                    statusMessage = "Found ${result.host.hostName} (${result.host.address})"
                }
                is DiscoveryResult.ManualEntryRequired -> {
                    statusMessage = result.reason
                }
            }
        }
    }

    private fun disconnectToHome() {
        udpClient.close()
        isConnecting = false
        isConnected = false
        linkStats = LinkStatsSnapshot.EMPTY
    }

    private fun handleNetworkChanged() {
        if (isConnected || isConnecting || isPairing) {
            udpClient.close()
            isConnecting = false
            isConnected = false
            isPairing = false
            pairingCode = null
            pairingConfirmSent = false
            linkStats = LinkStatsSnapshot.EMPTY
            statusMessage = "Network changed. Reconnect to continue."
        }
    }
}
