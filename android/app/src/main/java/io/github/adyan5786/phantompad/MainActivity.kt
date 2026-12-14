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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.adyan5786.phantompad.core.discovery.DiscoveryResult
import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.session.SessionMessage
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.haptics.AndroidHaptics
import io.github.adyan5786.phantompad.net.LanDiscoveryScanner
import io.github.adyan5786.phantompad.net.NetworkLayer
import io.github.adyan5786.phantompad.net.UdpPadClient
import io.github.adyan5786.phantompad.trust.AndroidKeyStore
import io.github.adyan5786.phantompad.ui.ControllerScreen
import io.github.adyan5786.phantompad.ui.HomeScreen
import io.github.adyan5786.phantompad.ui.HostPickerDialog
import io.github.adyan5786.phantompad.ui.PairingScreen
import io.github.adyan5786.phantompad.ui.theme.PhantomPadTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val networkLayer: NetworkLayer by lazy {
        NetworkLayer(
            context = this,
            onNetworkChanged = { handleNetworkChanged() },
            onScreenOff = { udpClient.onScreenOff() },
            onScreenOn = { handleForegroundOrScreenOn() },
        )
    }
    private val haptics: AndroidHaptics by lazy { AndroidHaptics(this) }
    private val udpClient: UdpPadClient by lazy { UdpPadClient(filesDir, networkLayer = networkLayer, rumbleSink = haptics) }
    private val prefs by lazy { getSharedPreferences("phantompad_prefs", MODE_PRIVATE) }
    private val discoveryScanner by lazy { LanDiscoveryScanner(networkLayer = networkLayer) }
    private val keyStore by lazy { AndroidKeyStore(File(filesDir, "trust")) }

    private var hostInput by mutableStateOf("192.168.1.100:45821")
    private var selectedLayout by mutableStateOf(LayoutId.WIDE)
    private var isConnecting by mutableStateOf(false)
    private var isDiscovering by mutableStateOf(false)
    private var isConnected by mutableStateOf(false)
    private var isPairing by mutableStateOf(false)
    private var devLinkSelected by mutableStateOf(false)
    private var devTrafficClassEf by mutableStateOf(true)
    private var pairingCode by mutableStateOf<String?>(null)
    private var pairingConfirmSent by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var statusMessage by mutableStateOf<String?>(null)
    private var sessionState by mutableStateOf<PhoneSessionState>(PhoneSessionState.Home)
    private var controllerBanner by mutableStateOf<String?>(null)
    private var linkStats by mutableStateOf(LinkStatsSnapshot.EMPTY)
    private var discoveredHostId by mutableStateOf<String?>(null)
    private var hostChoices by mutableStateOf<List<PairedHostRecord>>(emptyList())
    private var pressHapticsStrength by mutableIntStateOf(50)
    private var refreshRateCapHz by mutableIntStateOf(60)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pressHapticsStrength = prefs.getInt("press_haptics_strength", 50).coerceIn(0, 100)
        refreshRateCapHz = if (prefs.getInt("refresh_rate_cap_hz", 60) == 0) 0 else 60
        networkLayer.startMonitoring()
        keyStore.setCorruptionListener { warning ->
            runOnUiThread { errorMessage = warning.reason }
        }
        if (savedInstanceState == null) {
            keyStore.getPairedHosts().filter { !it.revoked }.singleOrNull()?.addressHints()?.firstOrNull()?.let {
                hostInput = it
            }
        }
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
                    val controllerActive = devLinkSelected ||
                        sessionState == PhoneSessionState.Active ||
                        sessionState == PhoneSessionState.Weak
                    ControllerScreen(
                        layoutId = selectedLayout,
                        onPadStateChanged = { buttons, lx, ly, rx, ry, lt, rt ->
                            udpClient.submitInput(buttons, lx, ly, rx, ry, lt, rt)
                        },
                        onDisconnect = { disconnectToHome() },
                        linkStats = linkStats,
                        isActive = controllerActive,
                        isPausedIdle = !devLinkSelected && sessionState == PhoneSessionState.Idle,
                        statusBanner = if (devLinkSelected) null else controllerBanner,
                        onResumeFromIdle = { udpClient.onUserTouch() },
                        trafficClassEf = !BuildConfig.DEBUG || devTrafficClassEf,
                        onTrafficClassToggled = { enabled ->
                            if (BuildConfig.DEBUG) {
                                devTrafficClassEf = enabled
                                udpClient.setTrafficClassEf(enabled)
                            }
                        },
                        onPressHaptic = { haptics.triggerPress(pressHapticsStrength) },
                        refreshRateCapHz = refreshRateCapHz,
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
                        if (hostChoices.isNotEmpty()) {
                            HostPickerDialog(
                                hosts = hostChoices,
                                onSelect = { chosen ->
                                    hostChoices = emptyList()
                                    startConnect(pickedHostId = chosen.hostId)
                                },
                                onDismiss = { hostChoices = emptyList() },
                            )
                        }
                    }
                } else {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        HomeScreen(
                            hostInput = hostInput,
                            onHostInputChange = {
                                hostInput = it
                                discoveredHostId = null
                                errorMessage = null
                                statusMessage = null
                            },
                            selectedLayout = selectedLayout,
                            onLayoutSelected = { selectedLayout = it },
                            pressHapticsStrength = pressHapticsStrength,
                            onPressHapticsStrengthChange = { strength ->
                                val clamped = strength.coerceIn(0, 100)
                                pressHapticsStrength = clamped
                                prefs.edit().putInt("press_haptics_strength", clamped).apply()
                            },
                            refreshRateCapHz = refreshRateCapHz,
                            onRefreshRateCapChange = { capHz ->
                                val normalized = if (capHz == 0) 0 else 60
                                refreshRateCapHz = normalized
                                prefs.edit().putInt("refresh_rate_cap_hz", normalized).apply()
                            },
                            isConnecting = isConnecting,
                            isDiscovering = isDiscovering,
                            errorMessage = errorMessage,
                            statusMessage = statusMessage,
                            showDevLinkOption = BuildConfig.DEBUG,
                            devLinkSelected = BuildConfig.DEBUG && devLinkSelected,
                            onDevLinkToggled = { enabled ->
                                devLinkSelected = BuildConfig.DEBUG && enabled
                            },
                            trafficClassEf = !BuildConfig.DEBUG || devTrafficClassEf,
                            onTrafficClassToggled = { enabled ->
                                if (BuildConfig.DEBUG) {
                                    devTrafficClassEf = enabled
                                    udpClient.setTrafficClassEf(enabled)
                                }
                            },
                            onConnectRequested = { startConnect() },
                            onPairRequested = { startPairing() },
                            onDiscoverRequested = { startDiscovery() },
                            onPermissionDenied = { msg -> errorMessage = msg },
                            modifier = Modifier.padding(innerPadding),
                        )
                        if (hostChoices.isNotEmpty()) {
                            HostPickerDialog(
                                hosts = hostChoices,
                                onSelect = { chosen ->
                                    hostChoices = emptyList()
                                    startConnect(pickedHostId = chosen.hostId)
                                },
                                onDismiss = { hostChoices = emptyList() },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        handleForegroundOrScreenOn()
    }

    override fun onResume() {
        super.onResume()
        handleForegroundOrScreenOn()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            haptics.cancel()
            udpClient.onAppBackground()
        }
        super.onStop()
    }

    override fun onDestroy() {
        haptics.cancel()
        discoveryScanner.close()
        udpClient.close()
        networkLayer.close()
        super.onDestroy()
    }

    private fun startConnect(pickedHostId: String? = null) {
        isConnecting = true
        errorMessage = null
        statusMessage = null
        controllerBanner = null
        sessionState = PhoneSessionState.Home
        linkStats = LinkStatsSnapshot.EMPTY
        udpClient.connect(
            endpoint = hostInput,
            keyStore = keyStore,
            discoveredHostId = discoveredHostId,
            pickedHostId = pickedHostId,
            onPickHost = { choices ->
                isConnecting = false
                hostChoices = choices
            },
            onConnected = {
                isConnecting = false
                isConnected = true
            },
            onError = { msg ->
                isConnecting = false
                isConnected = false
                sessionState = PhoneSessionState.Home
                controllerBanner = null
                errorMessage = msg
            },
            onStatsUpdated = { snapshot ->
                linkStats = snapshot
            },
            devLink = BuildConfig.DEBUG && devLinkSelected,
            onSessionStateChanged = { newState ->
                sessionState = newState
                when (newState) {
                    PhoneSessionState.Active -> controllerBanner = null
                    PhoneSessionState.Weak -> controllerBanner = "Connection weak"
                    PhoneSessionState.Reconnecting -> controllerBanner = "Reconnecting..."
                    PhoneSessionState.Suspended -> controllerBanner = "Suspended"
                    PhoneSessionState.Connecting -> if (isConnected) controllerBanner = "Resuming..."
                    PhoneSessionState.Home,
                    is PhoneSessionState.Failed -> {
                        isConnecting = false
                        isConnected = false
                        controllerBanner = null
                        linkStats = LinkStatsSnapshot.EMPTY
                    }
                    else -> Unit
                }
            },
            onSessionMessage = { msg, text ->
                when (msg) {
                    SessionMessage.RECONNECT_TIMED_OUT,
                    SessionMessage.NETWORK_RETRY_FAILED,
                    SessionMessage.FAST_RECONNECT_FAILED,
                    null -> statusMessage = text
                    SessionMessage.CONNECTION_WEAK,
                    SessionMessage.NETWORK_CHANGED -> controllerBanner = text
                    else -> Unit
                }
            },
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
                discoveredHostId = record.hostId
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
        val activeHosts = keyStore.getPairedHosts().filter { !it.revoked }
        discoveryScanner.discover(activeHosts) { result ->
            isDiscovering = false
            when (result) {
                is DiscoveryResult.Found -> {
                    hostInput = "${result.host.address}:${result.host.port}"
                    discoveredHostId = HostIdHash.toHex(result.host.hostId)
                    statusMessage = "Found ${result.host.hostName} (${result.host.address})"
                }
                is DiscoveryResult.ManualEntryRequired -> {
                    discoveredHostId = null
                    statusMessage = result.reason
                }
            }
        }
    }

    private fun disconnectToHome() {
        udpClient.disconnectByUser()
        isConnecting = false
        isConnected = false
        sessionState = PhoneSessionState.Home
        controllerBanner = null
        linkStats = LinkStatsSnapshot.EMPTY
        statusMessage = "Disconnected."
    }

    private fun handleForegroundOrScreenOn() {
        if (networkLayer.isScreenInteractive()) {
            udpClient.onAppForeground()
        }
    }

    private fun handleNetworkChanged() {
        if (isPairing) {
            udpClient.close()
            isConnecting = false
            isConnected = false
            isPairing = false
            pairingCode = null
            pairingConfirmSent = false
            sessionState = PhoneSessionState.Home
            controllerBanner = null
            linkStats = LinkStatsSnapshot.EMPTY
            statusMessage = "Network changed. Reconnect to continue."
        } else if (!devLinkSelected && isConnected) {
            udpClient.onNetworkChanged()
        } else if (isConnected || isConnecting) {
            udpClient.close()
            isConnecting = false
            isConnected = false
            sessionState = PhoneSessionState.Home
            controllerBanner = null
            linkStats = LinkStatsSnapshot.EMPTY
            statusMessage = "Network changed. Reconnect to continue."
        }
    }
}
