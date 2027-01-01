package io.github.adyan5786.phantompad

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.consumeWindowInsets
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
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.DraftAutosaver
import io.github.adyan5786.phantompad.core.layout.FileLayoutDraftStore
import io.github.adyan5786.phantompad.core.layout.FileLayoutStore
import io.github.adyan5786.phantompad.core.layout.LayoutCodec
import io.github.adyan5786.phantompad.core.layout.LayoutCreationHelper
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutEncodeResult
import io.github.adyan5786.phantompad.core.layout.LayoutErrorMessages
import io.github.adyan5786.phantompad.core.layout.LayoutImportResult
import io.github.adyan5786.phantompad.core.layout.LayoutSaveResult
import io.github.adyan5786.phantompad.core.layout.LayoutTransfer
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import io.github.adyan5786.phantompad.ui.buildLastUsedHostsByLayoutId
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.protocol.KeyboardAction
import io.github.adyan5786.phantompad.core.protocol.KeyboardModifiers
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.session.SessionMessage
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.haptics.AndroidHaptics
import io.github.adyan5786.phantompad.motion.AndroidMotionSource
import io.github.adyan5786.phantompad.motion.PhoneMotionCoordinator
import io.github.adyan5786.phantompad.net.LanDiscoveryScanner
import io.github.adyan5786.phantompad.net.NetworkLayer
import io.github.adyan5786.phantompad.net.NetworkSelector
import io.github.adyan5786.phantompad.net.UdpPadClient
import io.github.adyan5786.phantompad.trust.AndroidKeyStore
import io.github.adyan5786.phantompad.ui.AutoDimTimeout
import io.github.adyan5786.phantompad.ui.ControllerScreen
import io.github.adyan5786.phantompad.ui.DiscoveredPairingHost
import io.github.adyan5786.phantompad.ui.DiscoveryScanGuard
import io.github.adyan5786.phantompad.ui.HomeScreen
import io.github.adyan5786.phantompad.ui.HostPickerDialog
import io.github.adyan5786.phantompad.ui.LayoutEditorScreen
import io.github.adyan5786.phantompad.ui.LayoutEditorViewModel
import io.github.adyan5786.phantompad.ui.MotionUiMode
import io.github.adyan5786.phantompad.ui.PREF_AUTO_DIM_TIMEOUT_SEC
import io.github.adyan5786.phantompad.ui.PREF_OLED_BURN_IN_PROTECTION
import io.github.adyan5786.phantompad.ui.PairingScreen
import io.github.adyan5786.phantompad.ui.PhoneTab
import io.github.adyan5786.phantompad.ui.formatFoundHostMessage
import io.github.adyan5786.phantompad.ui.formatLinkKindLabel
import io.github.adyan5786.phantompad.ui.formatTransportDisplayLabel
import io.github.adyan5786.phantompad.ui.resolveDrawerStatus
import io.github.adyan5786.phantompad.ui.resolvePrimaryPc
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.ui.upsertAndSortPairingHosts
import io.github.adyan5786.phantompad.ui.withActiveEndpoint
import io.github.adyan5786.phantompad.ui.theme.PhantomPadTheme
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    private val motionSource: AndroidMotionSource by lazy { AndroidMotionSource(this) }
    private val prefs by lazy { getSharedPreferences("phantompad_prefs", MODE_PRIVATE) }
    private val motionCoordinator: PhoneMotionCoordinator by lazy {
        PhoneMotionCoordinator(this, prefs, motionSource)
    }
    @Volatile private var rumbleStrengthAtomic: Int = 70
    private val udpClient: UdpPadClient by lazy {
        UdpPadClient(
            filesDir,
            networkLayer = networkLayer,
            rumbleSink = haptics,
            rumbleStrengthProvider = { rumbleStrengthAtomic },
            motionSource = motionSource,
            motionListener = motionCoordinator.pipeline,
        )
    }
    private val discoveryScanner by lazy { LanDiscoveryScanner(networkLayer = networkLayer) }
    private val discoveryScanGuard = DiscoveryScanGuard()
    private val keyStore by lazy { AndroidKeyStore(File(filesDir, "trust")) }
    private val layoutStore by lazy { FileLayoutStore(File(filesDir, "layouts")) }
    private val layoutDraftStore by lazy { FileLayoutDraftStore(File(filesDir, "layout_drafts")) }
    private val draftExecutor by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "phantompad-draft-autosave").apply { isDaemon = true }
        }
    }
    private val draftClock: IClock by lazy {
        object : IClock {
            override fun nowNs(): Long = System.nanoTime()
            override fun schedule(delayNs: Long, callback: Runnable): ScheduledTask {
                val future = draftExecutor.schedule(callback, delayNs.coerceAtLeast(0L), TimeUnit.NANOSECONDS)
                return ScheduledTask { future.cancel(false) }
            }
        }
    }
    private var pendingExportDocument: LayoutDocument? = null

    private val importLayoutLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            handleImportLayoutUri(uri)
        }
    }

    private val exportLayoutLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(LayoutTransfer.LAYOUT_MIME_TYPE),
    ) { uri ->
        val doc = pendingExportDocument
        pendingExportDocument = null
        if (uri != null && doc != null) {
            handleExportLayoutUri(uri, doc)
        }
    }

    private var hostInput by mutableStateOf("")
    private var pairingEndpoint by mutableStateOf("")
    private var selectedLayoutId by mutableStateOf(BuiltinLayouts.DEFAULT_ID)
    private var userLayouts by mutableStateOf<List<LayoutDocument>>(emptyList())
    private var editingViewModel by mutableStateOf<LayoutEditorViewModel?>(null)
    private var layoutStatusMessage by mutableStateOf<String?>(null)
    private var layoutErrorMessage by mutableStateOf<String?>(null)
    private var layoutPrefsVersion by mutableIntStateOf(0)
    private var isConnecting by mutableStateOf(false)
    private var isDiscovering by mutableStateOf(false)
    private var isConnected by mutableStateOf(false)
    private var isPairing by mutableStateOf(false)
    private var pairingActive by mutableStateOf(false)
    private var isPairingScanning by mutableStateOf(false)
    private var discoveredPairingHosts by mutableStateOf<List<DiscoveredPairingHost>>(emptyList())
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
    private var rumbleStrength by mutableIntStateOf(70)
    private var refreshRateCapHz by mutableIntStateOf(60)
    private var oledBurnInProtection by mutableStateOf(true)
    private var autoDimTimeout by mutableStateOf(AutoDimTimeout.OFF)
    private var hasExplicitAutoDimPref by mutableStateOf(false)
    private var isMotionCompanion by mutableStateOf(false)
    private var pcInputActive by mutableStateOf(false)
    private var controllerHardwareKeyHandler: ((keyCode: Int, isDown: Boolean) -> Boolean)? = null
    private var selectedTab by mutableStateOf(PhoneTab.CONNECT)
    private var pairedHosts by mutableStateOf<List<PairedHostRecord>>(emptyList())
    private var devOptionsUnlocked by mutableStateOf(false)
    private var showHitboxes by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pressHapticsStrength = prefs.getInt("press_haptics_strength", 50).coerceIn(0, 100)
        rumbleStrength = normalizeRumbleStrength(prefs.getInt("rumble_strength", 70))
        rumbleStrengthAtomic = rumbleStrength
        refreshRateCapHz = if (prefs.getInt("refresh_rate_cap_hz", 60) == 0) 0 else 60
        oledBurnInProtection = prefs.getBoolean(PREF_OLED_BURN_IN_PROTECTION, true)
        hasExplicitAutoDimPref = prefs.contains(PREF_AUTO_DIM_TIMEOUT_SEC)
        autoDimTimeout = AutoDimTimeout.fromSeconds(prefs.getInt(PREF_AUTO_DIM_TIMEOUT_SEC, 0))
        devOptionsUnlocked = false
        showHitboxes = false
        networkLayer.startMonitoring()
        keyStore.setCorruptionListener { warning ->
            runOnUiThread { errorMessage = warning.reason }
        }
        refreshPairedHosts()
        refreshUserLayouts()
        checkForRecoverableDraft()
        val initialHostId = if (savedInstanceState == null) {
            pairedHosts.filter { !it.revoked }.singleOrNull()?.let { host ->
                host.addressHints().firstOrNull()?.let { hostInput = it }
                host.hostId
            }
        } else {
            null
        }
        selectedLayoutId = loadRememberedLayoutId(initialHostId)
        motionCoordinator.selectActiveLayout(resolveLayoutById(selectedLayoutId))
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
                val activeEditor = editingViewModel
                if (activeEditor != null) {
                    LayoutEditorScreen(
                        viewModel = activeEditor,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (isConnected) {
                    val controllerActive = devLinkSelected ||
                        sessionState == PhoneSessionState.Active ||
                        sessionState == PhoneSessionState.Weak
                    val activeDoc = resolveLayoutById(selectedLayoutId)
                    val primaryPc = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId)
                    val pcName = if (devLinkSelected) {
                        "Dev link"
                    } else if (primaryPc.hasPairedPc) {
                        primaryPc.name
                    } else {
                        hostInput.ifBlank { "Connected PC" }
                    }
                    val linkLabel = if (devLinkSelected) {
                        "Local"
                    } else {
                        val ip = hostInput.trim().substringBefore(':')
                        val kind = ip.takeIf { it.isNotEmpty() }?.let { addr ->
                            networkLayer.selectInterfaceForTarget(addr)?.takeIf { it.matchedSubnet }?.label
                                ?.let(NetworkSelector::linkKindOrNullFor)
                        }
                        formatTransportDisplayLabel(kind)
                    }
                    val (statusLabel, statusColor) = resolveDrawerStatus(devLinkSelected, sessionState)
                    val allLayouts = remember(userLayouts) { userLayouts + BuiltinLayouts.ALL }
                    ControllerScreen(
                        layoutId = BuiltinLayouts.layoutIdFor(activeDoc),
                        layoutDocument = activeDoc,
                        onPadStateChanged = { buttons, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf ->
                            udpClient.submitInput(buttons, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf)
                        },
                        onDisconnect = { disconnectToHome() },
                        linkStats = linkStats,
                        isActive = controllerActive,
                        isPausedIdle = !devLinkSelected && sessionState == PhoneSessionState.Idle,
                        statusBanner = if (devLinkSelected) null else controllerBanner,
                        onResumeFromIdle = { udpClient.onUserTouch() },
                        devOptionsUnlocked = devOptionsUnlocked,
                        trafficClassEf = !BuildConfig.DEBUG || devTrafficClassEf,
                        onTrafficClassToggled = { enabled ->
                            if (BuildConfig.DEBUG) {
                                devTrafficClassEf = enabled
                                udpClient.setTrafficClassEf(enabled)
                            }
                        },
                        showHitboxes = showHitboxes,
                        onShowHitboxesChanged = { enabled ->
                            showHitboxes = enabled
                        },
                        onPressHaptic = { haptics.triggerPress(pressHapticsStrength) },
                        refreshRateCapHz = refreshRateCapHz,
                        motionPipeline = motionCoordinator.pipeline,
                        motionConfig = motionCoordinator.motionConfig,
                        pcInputActive = !devLinkSelected && pcInputActive,
                        onKeyboardEvent = { action, keyCode, modifiers ->
                            udpClient.submitKeyboard(action, keyCode, modifiers)
                        },
                        onMouseDelta = { dx, dy, scrollX, scrollY, buttons ->
                            udpClient.submitMouseDelta(dx, dy, scrollX, scrollY, buttons)
                        },
                        onMouseTap = { button ->
                            udpClient.submitMouseTap(button)
                        },
                        onReleaseAllPcInput = {
                            udpClient.releaseAllPcInput()
                        },
                        onRegisterHardwareKeyHandler = { handler ->
                            controllerHardwareKeyHandler = handler
                        },
                        pcName = pcName,
                        linkLabel = linkLabel,
                        statusLabel = statusLabel,
                        statusColor = statusColor,
                        allLayouts = allLayouts,
                        onLayoutSelected = { newLayoutId ->
                            val primaryHostId = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                            applyLayoutId(newLayoutId, persistHostId = primaryHostId)
                        },
                        hasGyroSensor = motionCoordinator.hasGyroSensor,
                        isMotionCompanion = isMotionCompanion,
                        userExplicitlySetAutoDim = hasExplicitAutoDimPref,
                        onToggleMotionCompanion = { enabled ->
                            isMotionCompanion = enabled
                            if (enabled) {
                                motionCoordinator.enterMotionCompanion()
                            } else {
                                motionCoordinator.exitMotionCompanion()
                            }
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onSelectMotionUiMode = { mode ->
                            when (mode) {
                                MotionUiMode.OFF -> motionCoordinator.selectMotionOff()
                                MotionUiMode.STICKS -> {
                                    motionCoordinator.updateMotionOutput(MotionOutput.STICK)
                                    val cfg = motionCoordinator.motionConfig
                                    if (cfg.gyroMode == GyroMode.OFF && !cfg.tiltEnabled) {
                                        if (motionCoordinator.hasGyroSensor) {
                                            motionCoordinator.updateGyroMode(GyroMode.ALWAYS)
                                        } else if (motionCoordinator.hasTiltSensor) {
                                            motionCoordinator.updateTiltEnabled(true)
                                        }
                                    }
                                }
                                MotionUiMode.NATIVE_DSU -> {
                                    motionCoordinator.updateMotionOutput(MotionOutput.DSU)
                                }
                            }
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onRecenterMotion = { motionCoordinator.recenterMotion() },
                        oledBurnInProtection = oledBurnInProtection,
                        autoDimTimeout = autoDimTimeout,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (isPairing) {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        PairingScreen(
                            hostEndpoint = pairingEndpoint,
                            onHostEndpointChange = { pairingEndpoint = it },
                            pairingActive = pairingActive,
                            isScanning = isPairingScanning,
                            discoveredHosts = discoveredPairingHosts,
                            onRescan = { scanForPairingHosts() },
                            onStartPairing = { endpoint -> startPairing(endpoint) },
                            code6 = pairingCode,
                            confirmSent = pairingConfirmSent,
                            onConfirm = {
                                pairingConfirmSent = true
                                udpClient.confirmPairing()
                            },
                            onCancel = {
                                discoveryScanner.close()
                                isPairingScanning = false
                                if (pairingActive) {
                                    udpClient.cancelPairing()
                                }
                                isPairing = false
                                pairingActive = false
                                pairingCode = null
                                pairingConfirmSent = false
                            },
                            modifier = Modifier
                                .padding(innerPadding)
                                .consumeWindowInsets(innerPadding),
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
                    val primaryPc = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId)
                    val lastConnHostId = primaryPc.hostId
                    val lastConnAtMs = lastConnHostId?.let { id ->
                        prefs.getLong("last_connected_at_$id", 0L).takeIf { it > 0L }
                    }
                    val lastConnKind = lastConnHostId?.let { id ->
                        prefs.getString("last_connected_kind_$id", null)?.let { name ->
                            LinkKind.entries.firstOrNull { it.name == name }
                        }
                    }
                    val knownLayoutIds = remember(userLayouts) {
                        (BuiltinLayouts.ALL + userLayouts).mapTo(HashSet()) { it.id }
                    }
                    val lastUsedHostsByLayoutId = remember(pairedHosts, userLayouts, layoutPrefsVersion) {
                        buildLastUsedHostsByLayoutId(
                            pairedHosts = pairedHosts,
                            prefEntries = prefs.all,
                            knownLayoutIds = knownLayoutIds,
                            prefKeyPrefix = LAST_LAYOUT_HOST_PREFIX,
                        )
                    }
                    HomeScreen(
                        selectedTab = selectedTab,
                        onTabSelected = { selectedTab = it },
                        pairedHosts = pairedHosts,
                        hostInput = hostInput,
                        onHostInputChange = {
                            hostInput = it
                            discoveredHostId = null
                            errorMessage = null
                            statusMessage = null
                        },
                        selectedHostId = discoveredHostId,
                        onSelectHost = { host ->
                            discoveredHostId = host.hostId
                            host.addressHints().firstOrNull()?.let { hostInput = it }
                            applyLayoutId(loadRememberedLayoutId(host.hostId), persistHostId = null)
                            errorMessage = null
                            statusMessage = null
                        },
                        selectedLayoutId = selectedLayoutId,
                        onLayoutSelected = { newLayoutId ->
                            val primaryHostId = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                            applyLayoutId(newLayoutId, persistHostId = primaryHostId)
                        },
                        userLayouts = userLayouts,
                        lastUsedHostsByLayoutId = lastUsedHostsByLayoutId,
                        onImportLayoutRequested = {
                            layoutErrorMessage = null
                            layoutStatusMessage = null
                            importLayoutLauncher.launch(arrayOf("*/*"))
                        },
                        onExportLayoutRequested = { doc ->
                            layoutErrorMessage = null
                            layoutStatusMessage = null
                            pendingExportDocument = doc
                            exportLayoutLauncher.launch(LayoutTransfer.suggestedExportFilename(doc))
                        },
                        onCreateNewLayout = { template, requestedName ->
                            createNewLayoutAndOpenEditor(template, requestedName)
                        },
                        onEditUserLayout = { doc ->
                            openLayoutEditor(doc)
                        },
                        onDuplicateLayout = { doc ->
                            duplicateLayout(doc, openInEditor = false)
                        },
                        onDuplicatePresetToEdit = { preset ->
                            duplicateLayout(preset, openInEditor = true)
                        },
                        onRenameUserLayout = { id, newName ->
                            renameUserLayout(id, newName)
                        },
                        onDeleteUserLayout = { id ->
                            deleteUserLayout(id)
                        },
                        layoutStatusMessage = layoutStatusMessage,
                        layoutErrorMessage = layoutErrorMessage,
                        pressHapticsStrength = pressHapticsStrength,
                        onPressHapticsStrengthChange = { strength ->
                            val clamped = strength.coerceIn(0, 100)
                            pressHapticsStrength = clamped
                            prefs.edit().putInt("press_haptics_strength", clamped).apply()
                        },
                        rumbleStrength = rumbleStrength,
                        onRumbleStrengthChange = { strength ->
                            val normalized = normalizeRumbleStrength(strength)
                            rumbleStrength = normalized
                            rumbleStrengthAtomic = normalized
                            prefs.edit().putInt("rumble_strength", normalized).apply()
                        },
                        refreshRateCapHz = refreshRateCapHz,
                        onRefreshRateCapChange = { capHz ->
                            val normalized = if (capHz == 0) 0 else 60
                            refreshRateCapHz = normalized
                            prefs.edit().putInt("refresh_rate_cap_hz", normalized).apply()
                        },
                        oledBurnInProtection = oledBurnInProtection,
                        onOledBurnInProtectionChange = { enabled ->
                            oledBurnInProtection = enabled
                            prefs.edit().putBoolean(PREF_OLED_BURN_IN_PROTECTION, enabled).apply()
                        },
                        autoDimTimeout = autoDimTimeout,
                        onAutoDimTimeoutChange = { timeout ->
                            autoDimTimeout = timeout
                            hasExplicitAutoDimPref = true
                            prefs.edit().putInt(PREF_AUTO_DIM_TIMEOUT_SEC, timeout.seconds).apply()
                        },
                        motionConfig = motionCoordinator.motionConfig,
                        activeLayoutName = motionCoordinator.activeLayout.name,
                        activeLayoutOrientation = motionCoordinator.activeLayout.orientation,
                        savedBias = motionCoordinator.savedBias,
                        calibrationResult = motionCoordinator.calibrationResult,
                        driftCheckResult = motionCoordinator.driftCheckResult,
                        hasGyroSensor = motionCoordinator.hasGyroSensor,
                        hasTiltSensor = motionCoordinator.hasTiltSensor,
                        onMotionOff = {
                            motionCoordinator.selectMotionOff()
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onMotionOutputChange = { output ->
                            motionCoordinator.updateMotionOutput(output)
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onGyroModeChange = { mode ->
                            motionCoordinator.updateGyroMode(mode)
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onSensitivityChange = { sens ->
                            motionCoordinator.updateSensitivity(sens)
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onTiltEnabledChange = { enabled ->
                            motionCoordinator.updateTiltEnabled(enabled)
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onTiltRangeChange = { rangeDeg ->
                            motionCoordinator.updateTiltRangeDegrees(rangeDeg)
                            udpClient.setMotionConfig(motionCoordinator.motionConfig)
                        },
                        onRecenterMotion = { motionCoordinator.recenterMotion() },
                        onStartCalibration = { motionCoordinator.startCalibration() },
                        onCancelCalibration = { motionCoordinator.cancelCalibration() },
                        onClearCalibration = { motionCoordinator.clearSavedBias() },
                        onStartDriftCheck = { motionCoordinator.startDriftCheck() },
                        onCancelDriftCheck = { motionCoordinator.cancelDriftCheck() },
                        onForgetHost = { hostId -> forgetPairedHost(hostId) },
                        isConnecting = isConnecting,
                        isDiscovering = isDiscovering,
                        errorMessage = errorMessage,
                        statusMessage = statusMessage,
                        lastConnectedAtMs = lastConnAtMs,
                        lastConnectedLinkKind = lastConnKind,
                        devOptionsUnlocked = devOptionsUnlocked,
                        onUnlockDevOptions = {
                            devOptionsUnlocked = true
                        },
                        onHideDevOptions = {
                            devOptionsUnlocked = false
                            showHitboxes = false
                        },
                        showHitboxes = showHitboxes,
                        onShowHitboxesChanged = { enabled ->
                            showHitboxes = enabled
                        },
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
                        onMotionCompanionRequested = { startConnect(startInMotionCompanion = true) },
                        onPairRequested = { openPairingScreen() },
                        onDiscoverRequested = { startDiscovery() },
                        onPermissionDenied = { msg -> errorMessage = msg },
                    )
                    if (hostChoices.isNotEmpty()) {
                        HostPickerDialog(
                            hosts = hostChoices,
                            onSelect = { chosen ->
                                hostChoices = emptyList()
                                discoveredHostId = chosen.hostId
                                chosen.addressHints().firstOrNull()?.let { hostInput = it }
                                startConnect(pickedHostId = chosen.hostId)
                            },
                            onDismiss = { hostChoices = emptyList() },
                        )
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

    override fun onPause() {
        restoreSystemBrightness()
        super.onPause()
    }

    override fun onStop() {
        restoreSystemBrightness()
        editingViewModel?.flushDraftNow()
        if (!isChangingConfigurations) {
            haptics.cancel()
            motionCoordinator.cancelDiagnostics()
            if (isConnected) {
                motionCoordinator.pipeline.reset()
                udpClient.submitInput(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
            }
            udpClient.releaseAllPcInput()
            udpClient.onAppBackground()
        }
        super.onStop()
    }

    private fun restoreSystemBrightness() {
        val attrs = window.attributes
        if (attrs.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
        }
    }

    override fun onDestroy() {
        editingViewModel?.flushDraftNow()
        draftExecutor.shutdownNow()
        haptics.cancel()
        discoveryScanGuard.cancel()
        discoveryScanner.close()
        udpClient.close()
        motionCoordinator.close()
        motionSource.close()
        networkLayer.close()
        super.onDestroy()
    }

    private fun startConnect(pickedHostId: String? = null, startInMotionCompanion: Boolean = false) {
        discoveryScanGuard.cancel()
        discoveryScanner.close()
        isDiscovering = false
        if (pickedHostId != null) {
            applyLayoutId(loadRememberedLayoutId(pickedHostId), persistHostId = null)
        }
        isMotionCompanion = startInMotionCompanion
        if (startInMotionCompanion) {
            motionCoordinator.enterMotionCompanion()
        } else {
            motionCoordinator.exitMotionCompanion()
        }
        motionCoordinator.cancelDiagnostics()
        udpClient.setMotionConfig(motionCoordinator.motionConfig)
        isConnecting = true
        pcInputActive = false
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
            onPcInputActiveChanged = { active ->
                pcInputActive = active
            },
            onPickHost = { choices ->
                isConnecting = false
                hostChoices = choices
            },
            onConnected = {
                isConnecting = false
                isConnected = true
                refreshPairedHosts()
                recordLastConnected(pickedHostId)
                val targetHostId = pickedHostId ?: resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                if (targetHostId != null) {
                    prefs.edit().putString("$LAST_LAYOUT_HOST_PREFIX$targetHostId", selectedLayoutId).apply()
                    layoutPrefsVersion++
                }
            },
            onError = { msg ->
                isConnecting = false
                isConnected = false
                isMotionCompanion = false
                motionCoordinator.exitMotionCompanion()
                pcInputActive = false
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
                        isMotionCompanion = false
                        motionCoordinator.exitMotionCompanion()
                        pcInputActive = false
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

    private fun openPairingScreen() {
        discoveryScanGuard.cancel()
        discoveryScanner.close()
        isDiscovering = false
        isPairing = true
        pairingActive = false
        pairingEndpoint = ""
        pairingCode = null
        pairingConfirmSent = false
        errorMessage = null
        statusMessage = null
        scanForPairingHosts()
    }

    private fun scanForPairingHosts() {
        isPairingScanning = true
        discoveredPairingHosts = emptyList()
        discoveryScanner.discoverAll(
            onHostFound = { host ->
                val endpoint = "${host.address}:${host.port}"
                val idHex = HostIdHash.toHex(host.hostId)
                val selected = networkLayer.selectInterfaceForTarget(host.address)
                val kind = selected?.takeIf { it.matchedSubnet }?.label?.let(NetworkSelector::linkKindOrNullFor)
                val linkLabel = formatTransportDisplayLabel(kind)
                val item = DiscoveredPairingHost(
                    hostId = idHex,
                    hostName = host.hostName,
                    endpoint = endpoint,
                    linkLabel = linkLabel,
                    linkKind = kind,
                )
                discoveredPairingHosts = upsertAndSortPairingHosts(discoveredPairingHosts, item)
            },
            onFinished = {
                isPairingScanning = false
            },
        )
    }

    private fun startPairing(endpoint: String) {
        discoveryScanner.close()
        isPairingScanning = false
        val trimmedEndpoint = endpoint.trim()
        pairingEndpoint = trimmedEndpoint
        isPairing = true
        pairingActive = true
        pairingCode = null
        pairingConfirmSent = false
        errorMessage = null
        statusMessage = null
        val deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Phone"
        udpClient.pair(
            endpoint = trimmedEndpoint,
            deviceName = deviceName,
            keyStore = keyStore,
            onCodeReady = { code6 ->
                pairingCode = code6
            },
            onPaired = { record ->
                isPairing = false
                pairingActive = false
                pairingCode = null
                pairingConfirmSent = false
                discoveredHostId = record.hostId
                hostInput = record.addressHints().firstOrNull() ?: trimmedEndpoint
                refreshPairedHosts()
                statusMessage = "Paired with ${record.name}"
            },
            onError = { msg ->
                isPairing = false
                pairingActive = false
                pairingCode = null
                pairingConfirmSent = false
                errorMessage = msg
            },
        )
    }

    private fun startDiscovery() {
        val scanGen = discoveryScanGuard.tryStart() ?: return
        isDiscovering = true
        errorMessage = null
        statusMessage = "Searching for host..."
        val activeHosts = keyStore.getPairedHosts().filter { !it.revoked }
        discoveryScanner.discover(activeHosts) { result ->
            if (!discoveryScanGuard.shouldAcceptResult(scanGen)) return@discover
            isDiscovering = false
            when (result) {
                is DiscoveryResult.Found -> {
                    val endpoint = "${result.host.address}:${result.host.port}"
                    val idHex = HostIdHash.toHex(result.host.hostId)
                    hostInput = endpoint
                    discoveredHostId = idHex
                    val existing = keyStore.getPairedHost(idHex)
                    val selected = networkLayer.selectInterfaceForTarget(result.host.address)
                    val kind = selected?.takeIf { it.matchedSubnet }?.label?.let(NetworkSelector::linkKindOrNullFor)
                    if (existing != null) {
                        keyStore.savePairedHost(existing.withActiveEndpoint(kind ?: LinkKind.WIFI, endpoint))
                        refreshPairedHosts()
                    }
                    statusMessage = formatFoundHostMessage(result.host.hostName, kind)
                }
                is DiscoveryResult.ManualEntryRequired -> {
                    discoveredHostId = null
                    statusMessage = result.reason
                }
            }
        }
    }

    private fun disconnectToHome() {
        restoreSystemBrightness()
        udpClient.releaseAllPcInput()
        udpClient.disconnectByUser()
        isConnecting = false
        isConnected = false
        isMotionCompanion = false
        motionCoordinator.exitMotionCompanion()
        pcInputActive = false
        sessionState = PhoneSessionState.Home
        controllerBanner = null
        linkStats = LinkStatsSnapshot.EMPTY
        statusMessage = "Disconnected."
    }

    private fun refreshPairedHosts() {
        pairedHosts = keyStore.getPairedHosts()
    }

    private fun refreshUserLayouts() {
        userLayouts = layoutStore.listUserLayouts()
    }

    private fun resolveLayoutById(id: String): LayoutDocument =
        userLayouts.firstOrNull { it.id == id } ?: BuiltinLayouts.byId(id)

    private fun isKnownLayoutId(id: String): Boolean =
        BuiltinLayouts.isPreset(id) || userLayouts.any { it.id == id }

    private fun handleImportLayoutUri(uri: Uri) {
        val bytes = try {
            val stream = contentResolver.openInputStream(uri)
            if (stream == null) {
                layoutErrorMessage = "Could not open selected file."
                layoutStatusMessage = null
                return
            }
            stream.use { LayoutTransfer.readBounded(it, LayoutCodec.MAX_FILE_BYTES) }
        } catch (e: Exception) {
            android.util.Log.w("PhantomPad", "Failed to read layout file", e)
            layoutErrorMessage = "Couldn't read that layout file. Please try again."
            layoutStatusMessage = null
            return
        }
        if (bytes == null) {
            layoutErrorMessage = "That layout file is too large (max 256 KB)."
            layoutStatusMessage = null
            return
        }
        val importResult = try {
            LayoutTransfer.importBytes(bytes, layoutStore)
        } catch (e: Exception) {
            android.util.Log.w("PhantomPad", "Unexpected error importing layout", e)
            layoutErrorMessage = LayoutErrorMessages.toPlainLanguage("Malformed layout JSON.")
            layoutStatusMessage = null
            return
        }
        when (importResult) {
            is LayoutImportResult.Failure -> {
                layoutErrorMessage = importResult.userMessage
                layoutStatusMessage = null
            }
            is LayoutImportResult.Success -> {
                if (importResult.replacedExisting) {
                    motionCoordinator.removeLayoutOverride(importResult.document.id)
                    layoutDraftStore.clearDraft(importResult.document.id)
                }
                refreshUserLayouts()
                val primaryHostId = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                applyLayoutId(importResult.document.id, persistHostId = primaryHostId)
                layoutErrorMessage = null
                layoutStatusMessage = if (importResult.renamedFromName != null) {
                    "Imported as \"${importResult.document.name}\" (renamed to avoid conflict)."
                } else {
                    "Imported \"${importResult.document.name}\"."
                }
            }
        }
    }

    private fun handleExportLayoutUri(uri: Uri, doc: LayoutDocument) {
        val encoded = when (val result = LayoutTransfer.exportBytes(doc)) {
            is LayoutEncodeResult.Failure -> {
                layoutErrorMessage = LayoutErrorMessages.toPlainLanguage(result.message)
                layoutStatusMessage = null
                return
            }
            is LayoutEncodeResult.Success -> result.json.encodeToByteArray()
        }
        try {
            val stream = contentResolver.openOutputStream(uri, "wt")
            if (stream == null) {
                layoutErrorMessage = "Could not open destination file for writing."
                layoutStatusMessage = null
                return
            }
            stream.use { out ->
                out.write(encoded)
                out.flush()
            }
            layoutErrorMessage = null
            layoutStatusMessage = "Exported \"${doc.name}\"."
        } catch (e: Exception) {
            android.util.Log.w("PhantomPad", "Failed to export layout", e)
            layoutErrorMessage = "Couldn't export this layout. Check available storage and try again."
            layoutStatusMessage = null
        }
    }

    private fun renameUserLayout(id: String, newName: String) {
        val takenNamesLower = (BuiltinLayouts.ALL + userLayouts.filter { it.id != id })
            .map { it.name.trim().lowercase() }
            .toSet()
        when (val result = layoutStore.rename(id, newName, takenNamesLower)) {
            is LayoutSaveResult.Failure -> {
                layoutErrorMessage = LayoutErrorMessages.toPlainLanguage(result.message)
                layoutStatusMessage = null
            }
            is LayoutSaveResult.Success -> {
                refreshUserLayouts()
                if (selectedLayoutId == id) {
                    motionCoordinator.selectActiveLayout(result.document)
                    udpClient.setMotionConfig(motionCoordinator.motionConfig)
                }
                layoutErrorMessage = null
                layoutStatusMessage = "Renamed to \"${result.document.name}\"."
            }
        }
    }

    private fun checkForRecoverableDraft() {
        val draftIds = layoutDraftStore.listDraftIds()
        for (draftId in draftIds) {
            val saved = userLayouts.firstOrNull { it.id == draftId }
            val draft = layoutDraftStore.loadDraft(draftId)
            if (draft == null) {
                layoutDraftStore.clearDraft(draftId)
                continue
            }
            if (saved == null) {
                openLayoutEditor(draft, recoveredDraft = draft, isRecoveredNewLayout = true)
                break
            }
            if (draft == saved) {
                layoutDraftStore.clearDraft(draftId)
                continue
            }
            openLayoutEditor(saved, recoveredDraft = draft)
            break
        }
    }

    private fun openLayoutEditor(
        doc: LayoutDocument,
        recoveredDraft: LayoutDocument? = null,
        isRecoveredNewLayout: Boolean = false,
    ) {
        layoutErrorMessage = null
        layoutStatusMessage = null
        val pendingDraft = recoveredDraft ?: layoutDraftStore.loadDraft(doc.id)?.takeIf { it != doc }
        val autosaver = DraftAutosaver(doc.id, layoutDraftStore, draftClock)
        editingViewModel = LayoutEditorViewModel(
            initialDocument = doc,
            store = layoutStore,
            presets = BuiltinLayouts.ALL,
            motionStore = motionCoordinator.motionStore,
            draftAutosaver = autosaver,
            recoveredDraft = pendingDraft,
            isRecoveredNewLayout = isRecoveredNewLayout,
            onSaved = { saved ->
                refreshUserLayouts()
                val primaryHostId = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                applyLayoutId(saved.id, persistHostId = primaryHostId)
                layoutErrorMessage = null
                layoutStatusMessage = "Saved \"${saved.name}\"."
            },
            onExit = {
                editingViewModel = null
            },
        )
    }

    private fun createNewLayoutAndOpenEditor(template: LayoutDocument?, requestedName: String?) {
        val result = if (template == null) {
            LayoutCreationHelper.createAndSaveBlank(layoutStore, requestedName, BuiltinLayouts.ALL)
        } else {
            LayoutCreationHelper.duplicateAndSave(template, layoutStore, requestedName, BuiltinLayouts.ALL)
        }
        when (result) {
            is LayoutSaveResult.Failure -> {
                layoutErrorMessage = LayoutErrorMessages.toPlainLanguage(result.message)
                layoutStatusMessage = null
            }
            is LayoutSaveResult.Success -> {
                refreshUserLayouts()
                openLayoutEditor(result.document)
            }
        }
    }

    private fun duplicateLayout(source: LayoutDocument, openInEditor: Boolean) {
        when (val saved = LayoutCreationHelper.duplicateAndSave(source, layoutStore, null, BuiltinLayouts.ALL)) {
            is LayoutSaveResult.Failure -> {
                layoutErrorMessage = LayoutErrorMessages.toPlainLanguage(saved.message)
                layoutStatusMessage = null
            }
            is LayoutSaveResult.Success -> {
                refreshUserLayouts()
                if (openInEditor) {
                    openLayoutEditor(saved.document)
                } else {
                    layoutErrorMessage = null
                    layoutStatusMessage = "Duplicated as \"${saved.document.name}\"."
                }
            }
        }
    }

    private fun deleteUserLayout(id: String) {
        if (layoutStore.delete(id)) {
            layoutDraftStore.clearDraft(id)
            motionCoordinator.removeLayoutOverride(id)
            val matchingKeys = hostLayoutPrefKeysMatching(prefs.all, id)
            if (matchingKeys.isNotEmpty()) {
                val editor = prefs.edit()
                for (key in matchingKeys) {
                    editor.remove(key)
                }
                editor.apply()
                layoutPrefsVersion++
            }
            refreshUserLayouts()
            if (selectedLayoutId == id) {
                val primaryHostId = resolvePrimaryPc(pairedHosts, hostInput, discoveredHostId).hostId
                applyLayoutId(BuiltinLayouts.DEFAULT_ID, persistHostId = primaryHostId)
            }
            layoutErrorMessage = null
            layoutStatusMessage = "Layout deleted."
        } else {
            layoutErrorMessage = "Could not delete layout."
        }
    }

    private fun forgetPairedHost(hostId: String) {
        if (keyStore.forgetHost(hostId)) {
            if (discoveredHostId == hostId) {
                discoveredHostId = null
            }
            refreshPairedHosts()
            if (pairedHosts.none { !it.revoked }) {
                hostInput = ""
            }
            statusMessage = "PC removed."
        }
    }

    private fun handleForegroundOrScreenOn() {
        if (networkLayer.isScreenInteractive()) {
            udpClient.onAppForeground()
        }
    }

    private fun handleNetworkChanged() {
        if (isPairing) {
            discoveryScanner.close()
            isPairingScanning = false
            udpClient.close()
            isConnecting = false
            isConnected = false
            isPairing = false
            pairingActive = false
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

    private fun recordLastConnected(pickedHostId: String?) {
        val primary = resolvePrimaryPc(pairedHosts, hostInput, pickedHostId ?: discoveredHostId)
        val hostId = primary.hostId ?: return
        val endpoint = hostInput.trim()
        val host = pairedHosts.firstOrNull { it.hostId == hostId }
        val liveKind = endpoint.substringBefore(':').takeIf { it.isNotEmpty() }?.let { ip ->
            networkLayer.selectInterfaceForTarget(ip)?.takeIf { it.matchedSubnet }?.label
                ?.let(NetworkSelector::linkKindOrNullFor)
        }
        val kind = liveKind
            ?: host?.lastAddresses?.entries?.firstOrNull { it.value == endpoint }?.key
        val editor = prefs.edit().putLong("last_connected_at_$hostId", System.currentTimeMillis())
        if (kind != null) {
            editor.putString("last_connected_kind_$hostId", kind.name)
        } else {
            editor.remove("last_connected_kind_$hostId")
        }
        editor.apply()
    }

    private fun loadRememberedLayoutId(hostId: String?): String {
        val perHost = hostId?.let { prefs.getString("last_layout_host_$it", null) }
        val candidate = perHost ?: prefs.getString("last_layout_id", null)
        return if (candidate != null && isKnownLayoutId(candidate)) {
            candidate
        } else {
            BuiltinLayouts.DEFAULT_ID
        }
    }

    private fun applyLayoutId(newLayoutId: String, persistHostId: String?) {
        val resolved = if (isKnownLayoutId(newLayoutId)) newLayoutId else BuiltinLayouts.DEFAULT_ID
        selectedLayoutId = resolved
        isMotionCompanion = false
        val editor = prefs.edit().putString("last_layout_id", resolved)
        if (persistHostId != null) {
            editor.putString("$LAST_LAYOUT_HOST_PREFIX$persistHostId", resolved)
            layoutPrefsVersion++
        }
        editor.apply()
        motionCoordinator.selectActiveLayout(resolveLayoutById(resolved))
        udpClient.setMotionConfig(motionCoordinator.motionConfig)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val controllerActive = editingViewModel == null && isConnected &&
            (devLinkSelected || sessionState == PhoneSessionState.Active || sessionState == PhoneSessionState.Weak)
        val activeDoc = if (controllerActive) resolveLayoutById(selectedLayoutId) else null
        when (val decision = resolveControllerKeyDispatch(
            androidKeyCode = event.keyCode,
            androidAction = event.action,
            repeatCount = event.repeatCount,
            activeBindings = activeDoc?.hardwareBindings ?: emptyList(),
            isConnected = isConnected,
            isControllerActive = controllerActive,
            isMotionCompanion = isMotionCompanion,
        )) {
            ControllerKeyDispatch.PassThrough -> return super.dispatchKeyEvent(event)
            ControllerKeyDispatch.ConsumeRepeat -> return true
            is ControllerKeyDispatch.LayoutBinding -> {
                val handled = controllerHardwareKeyHandler?.invoke(decision.keyCode, decision.isDown) == true
                return if (handled) true else super.dispatchKeyEvent(event)
            }
        }
    }

    private fun normalizeRumbleStrength(value: Int): Int =
        if (value <= 0) 0 else value.coerceIn(10, 100)
}

internal sealed interface ControllerKeyDispatch {
    data object PassThrough : ControllerKeyDispatch
    data object ConsumeRepeat : ControllerKeyDispatch
    data class LayoutBinding(val keyCode: Int, val isDown: Boolean) : ControllerKeyDispatch
}

internal fun resolveControllerKeyDispatch(
    androidKeyCode: Int,
    androidAction: Int,
    repeatCount: Int,
    activeBindings: List<io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding>,
    isConnected: Boolean,
    isControllerActive: Boolean,
    isMotionCompanion: Boolean = false,
): ControllerKeyDispatch {
    if (!isConnected || !isControllerActive || isMotionCompanion) return ControllerKeyDispatch.PassThrough
    val isBoundInLayout = activeBindings.any { it.keyCode == androidKeyCode }
    if (!isBoundInLayout) return ControllerKeyDispatch.PassThrough
    if (androidAction != KeyEvent.ACTION_DOWN && androidAction != KeyEvent.ACTION_UP) {
        return ControllerKeyDispatch.PassThrough
    }
    if (repeatCount > 0) return ControllerKeyDispatch.ConsumeRepeat
    return ControllerKeyDispatch.LayoutBinding(
        keyCode = androidKeyCode,
        isDown = androidAction == KeyEvent.ACTION_DOWN,
    )
}

internal const val LAST_LAYOUT_HOST_PREFIX: String = "last_layout_host_"

internal fun hostLayoutPrefKeysMatching(entries: Map<String, *>, deletedLayoutId: String): List<String> =
    entries.entries
        .filter { (key, value) -> key.startsWith(LAST_LAYOUT_HOST_PREFIX) && value == deletedLayoutId }
        .map { it.key }
