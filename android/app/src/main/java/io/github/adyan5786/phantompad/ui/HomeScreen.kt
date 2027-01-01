package io.github.adyan5786.phantompad.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroCalibrationResult
import io.github.adyan5786.phantompad.core.motion.GyroDriftCheckResult
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.ui.theme.GeistMonoFamily

private const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val API_LOCAL_NETWORK_PERMISSION = 37

@Composable
fun HomeScreen(
    selectedTab: PhoneTab,
    onTabSelected: (PhoneTab) -> Unit,
    pairedHosts: List<PairedHostRecord>,
    hostInput: String,
    onHostInputChange: (String) -> Unit,
    selectedHostId: String? = null,
    onSelectHost: (PairedHostRecord) -> Unit = {},
    selectedLayoutId: String = BuiltinLayouts.DEFAULT_ID,
    onLayoutSelected: (String) -> Unit,
    userLayouts: List<LayoutDocument> = emptyList(),
    lastUsedHostsByLayoutId: Map<String, List<String>> = emptyMap(),
    onImportLayoutRequested: () -> Unit = {},
    onExportLayoutRequested: (LayoutDocument) -> Unit = {},
    onCreateNewLayout: (template: LayoutDocument?, requestedName: String?) -> Unit = { _, _ -> },
    onEditUserLayout: (LayoutDocument) -> Unit = {},
    onDuplicateLayout: (LayoutDocument) -> Unit = {},
    onDuplicatePresetToEdit: (LayoutDocument) -> Unit = {},
    onRenameUserLayout: (String, String) -> Unit = { _, _ -> },
    onDeleteUserLayout: (String) -> Unit = {},
    layoutStatusMessage: String? = null,
    layoutErrorMessage: String? = null,
    pressHapticsStrength: Int = 50,
    onPressHapticsStrengthChange: (Int) -> Unit = {},
    rumbleStrength: Int = 70,
    onRumbleStrengthChange: (Int) -> Unit = {},
    refreshRateCapHz: Int = 60,
    onRefreshRateCapChange: (Int) -> Unit = {},
    oledBurnInProtection: Boolean = true,
    onOledBurnInProtectionChange: (Boolean) -> Unit = {},
    autoDimTimeout: AutoDimTimeout = AutoDimTimeout.OFF,
    onAutoDimTimeoutChange: (AutoDimTimeout) -> Unit = {},
    motionConfig: MotionConfig = MotionConfig.OFF,
    activeLayoutName: String = (userLayouts.firstOrNull { it.id == selectedLayoutId } ?: BuiltinLayouts.byId(selectedLayoutId)).name,
    activeLayoutOrientation: LayoutOrientation = (userLayouts.firstOrNull { it.id == selectedLayoutId } ?: BuiltinLayouts.byId(selectedLayoutId)).orientation,
    savedBias: GyroBias? = null,
    calibrationResult: GyroCalibrationResult = GyroCalibrationResult.Idle,
    driftCheckResult: GyroDriftCheckResult = GyroDriftCheckResult.Idle,
    hasGyroSensor: Boolean = false,
    hasTiltSensor: Boolean = false,
    onMotionOff: () -> Unit = {},
    onMotionOutputChange: (MotionOutput) -> Unit = {},
    onGyroModeChange: (GyroMode) -> Unit = {},
    onSensitivityChange: (Float) -> Unit = {},
    onTiltEnabledChange: (Boolean) -> Unit = {},
    onTiltRangeChange: (Float) -> Unit = {},
    onRecenterMotion: () -> Unit = {},
    onStartCalibration: () -> Unit = {},
    onCancelCalibration: () -> Unit = {},
    onClearCalibration: () -> Unit = {},
    onStartDriftCheck: () -> Unit = {},
    onCancelDriftCheck: () -> Unit = {},
    onForgetHost: (String) -> Unit = {},
    isConnecting: Boolean,
    isDiscovering: Boolean = false,
    errorMessage: String?,
    statusMessage: String? = null,
    lastConnectedAtMs: Long? = null,
    lastConnectedLinkKind: LinkKind? = null,
    devOptionsUnlocked: Boolean = false,
    onUnlockDevOptions: () -> Unit = {},
    onHideDevOptions: () -> Unit = {},
    showHitboxes: Boolean = false,
    onShowHitboxesChanged: (Boolean) -> Unit = {},
    showDevLinkOption: Boolean = false,
    devLinkSelected: Boolean = false,
    onDevLinkToggled: (Boolean) -> Unit = {},
    trafficClassEf: Boolean = true,
    onTrafficClassToggled: (Boolean) -> Unit = {},
    onConnectRequested: () -> Unit,
    onMotionCompanionRequested: () -> Unit = {},
    onPairRequested: () -> Unit = {},
    onDiscoverRequested: () -> Unit = {},
    onPermissionDenied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableIntStateOf(0) } // 0 = connect, 1 = pair, 2 = discover, 3 = companion
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            when (pendingAction) {
                1 -> onPairRequested()
                2 -> onDiscoverRequested()
                3 -> onMotionCompanionRequested()
                else -> onConnectRequested()
            }
        } else {
            onPermissionDenied("Local network permission is required to reach the PC.")
        }
        pendingAction = 0
    }

    fun triggerAction(action: Int) {
        if (isConnecting || isDiscovering) return
        if (Build.VERSION.SDK_INT >= API_LOCAL_NETWORK_PERMISSION &&
            ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            permissionLauncher.launch(PERMISSION_ACCESS_LOCAL_NETWORK)
        } else {
            when (action) {
                1 -> onPairRequested()
                2 -> onDiscoverRequested()
                3 -> onMotionCompanionRequested()
                else -> onConnectRequested()
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = DesignColors.Bg,
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 1.dp, color = DesignColors.Outline)
                NavigationBar(
                    containerColor = DesignColors.Surface,
                    tonalElevation = 0.dp,
                ) {
                    val itemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = DesignColors.Accent,
                        selectedTextColor = DesignColors.TextPrimary,
                        unselectedIconColor = DesignColors.TextSecondary,
                        unselectedTextColor = DesignColors.TextSecondary,
                        indicatorColor = DesignColors.SurfaceRaised,
                    )
                    NavigationBarItem(
                        selected = selectedTab == PhoneTab.CONNECT,
                        onClick = { onTabSelected(PhoneTab.CONNECT) },
                        icon = {
                            ConnectLineIcon(
                                tint = if (selectedTab == PhoneTab.CONNECT) DesignColors.Accent else DesignColors.TextSecondary,
                            )
                        },
                        label = { Text("Connect") },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == PhoneTab.LAYOUTS,
                        onClick = { onTabSelected(PhoneTab.LAYOUTS) },
                        icon = {
                            LayoutsLineIcon(
                                tint = if (selectedTab == PhoneTab.LAYOUTS) DesignColors.Accent else DesignColors.TextSecondary,
                            )
                        },
                        label = { Text("Layouts") },
                        colors = itemColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == PhoneTab.SETTINGS,
                        onClick = { onTabSelected(PhoneTab.SETTINGS) },
                        icon = {
                            SettingsLineIcon(
                                tint = if (selectedTab == PhoneTab.SETTINGS) DesignColors.Accent else DesignColors.TextSecondary,
                            )
                        },
                        label = { Text("Settings") },
                        colors = itemColors,
                    )
                }
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            PhoneTab.CONNECT -> ConnectTabContent(
                pairedHosts = pairedHosts,
                hostInput = hostInput,
                onHostInputChange = onHostInputChange,
                selectedHostId = selectedHostId,
                selectedLayoutId = selectedLayoutId,
                allLayouts = userLayouts + BuiltinLayouts.ALL,
                onLayoutSelected = onLayoutSelected,
                onChangeLayout = { onTabSelected(PhoneTab.LAYOUTS) },
                isConnecting = isConnecting,
                isDiscovering = isDiscovering,
                errorMessage = errorMessage,
                statusMessage = statusMessage,
                lastConnectedAtMs = lastConnectedAtMs,
                lastConnectedLinkKind = lastConnectedLinkKind,
                onConnectRequested = { triggerAction(0) },
                onMotionCompanionRequested = { triggerAction(3) },
                onPairRequested = { triggerAction(1) },
                onDiscoverRequested = { triggerAction(2) },
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            )
            PhoneTab.LAYOUTS -> LayoutsTab(
                selectedLayoutId = selectedLayoutId,
                onLayoutSelected = onLayoutSelected,
                enabled = !isConnecting,
                userLayouts = userLayouts,
                lastUsedHostsByLayoutId = lastUsedHostsByLayoutId,
                onImportRequested = onImportLayoutRequested,
                onExportRequested = onExportLayoutRequested,
                onCreateNewLayout = onCreateNewLayout,
                onEditUserLayout = onEditUserLayout,
                onDuplicateLayout = onDuplicateLayout,
                onDuplicatePresetToEdit = onDuplicatePresetToEdit,
                onRenameUserLayout = onRenameUserLayout,
                onDeleteUserLayout = onDeleteUserLayout,
                layoutStatusMessage = layoutStatusMessage,
                layoutErrorMessage = layoutErrorMessage,
                modifier = Modifier.padding(innerPadding),
            )
            PhoneTab.SETTINGS -> SettingsTab(
                pressHapticsStrength = pressHapticsStrength,
                onPressHapticsStrengthChange = onPressHapticsStrengthChange,
                rumbleStrength = rumbleStrength,
                onRumbleStrengthChange = onRumbleStrengthChange,
                refreshRateCapHz = refreshRateCapHz,
                onRefreshRateCapChange = onRefreshRateCapChange,
                oledBurnInProtection = oledBurnInProtection,
                onOledBurnInProtectionChange = onOledBurnInProtectionChange,
                autoDimTimeout = autoDimTimeout,
                onAutoDimTimeoutChange = onAutoDimTimeoutChange,
                motionConfig = motionConfig,
                activeLayoutName = activeLayoutName,
                activeLayoutOrientation = activeLayoutOrientation,
                savedBias = savedBias,
                calibrationResult = calibrationResult,
                driftCheckResult = driftCheckResult,
                hasGyroSensor = hasGyroSensor,
                hasTiltSensor = hasTiltSensor,
                onMotionOff = onMotionOff,
                onMotionOutputChange = onMotionOutputChange,
                onGyroModeChange = onGyroModeChange,
                onSensitivityChange = onSensitivityChange,
                onTiltEnabledChange = onTiltEnabledChange,
                onTiltRangeChange = onTiltRangeChange,
                onRecenterMotion = onRecenterMotion,
                onStartCalibration = onStartCalibration,
                onCancelCalibration = onCancelCalibration,
                onClearCalibration = onClearCalibration,
                onStartDriftCheck = onStartDriftCheck,
                onCancelDriftCheck = onCancelDriftCheck,
                pairedHosts = pairedHosts,
                activeEndpoint = hostInput,
                selectedHostId = selectedHostId,
                onSelectHost = onSelectHost,
                onForgetHost = onForgetHost,
                devOptionsUnlocked = devOptionsUnlocked,
                onUnlockDevOptions = onUnlockDevOptions,
                onHideDevOptions = onHideDevOptions,
                showHitboxes = showHitboxes,
                onShowHitboxesChanged = onShowHitboxesChanged,
                showDevLinkOption = showDevLinkOption,
                devLinkSelected = devLinkSelected,
                onDevLinkToggled = onDevLinkToggled,
                trafficClassEf = trafficClassEf,
                onTrafficClassToggled = onTrafficClassToggled,
                enabled = !isConnecting,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

@Composable
private fun ConnectTabContent(
    pairedHosts: List<PairedHostRecord>,
    hostInput: String,
    onHostInputChange: (String) -> Unit,
    selectedHostId: String?,
    selectedLayoutId: String,
    allLayouts: List<LayoutDocument>,
    onLayoutSelected: (String) -> Unit,
    onChangeLayout: () -> Unit,
    isConnecting: Boolean,
    isDiscovering: Boolean,
    errorMessage: String?,
    statusMessage: String?,
    lastConnectedAtMs: Long?,
    lastConnectedLinkKind: LinkKind?,
    onConnectRequested: () -> Unit,
    onMotionCompanionRequested: () -> Unit = {},
    onPairRequested: () -> Unit,
    onDiscoverRequested: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val connectState = remember(
        pairedHosts,
        hostInput,
        selectedHostId,
        isConnecting,
        isDiscovering,
        errorMessage,
        statusMessage,
        lastConnectedAtMs,
        lastConnectedLinkKind,
    ) {
        resolveConnectTabState(
            pairedHosts = pairedHosts,
            hostInput = hostInput,
            selectedHostId = selectedHostId,
            isConnecting = isConnecting,
            isDiscovering = isDiscovering,
            errorMessage = errorMessage,
            statusMessage = statusMessage,
            lastConnectedAtMs = lastConnectedAtMs,
            lastConnectedLinkKind = lastConnectedLinkKind,
            nowMs = System.currentTimeMillis(),
        )
    }
    var advancedExpanded by remember { mutableStateOf(false) }
    val addressBringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DesignColors.Bg),
    ) {
        TabTopHeader(title = "PhantomPad")
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

        if (connectState.showFirstRunGuide) {
            FlatCard {
                Box(
                    modifier = Modifier
                        .background(DesignColors.SurfaceRaised, RoundedCornerShape(6.dp))
                        .border(1.dp, DesignColors.Outline, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "First run",
                        style = MaterialTheme.typography.labelSmall,
                        color = DesignColors.TextSecondary,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "1. Open PhantomPad on your PC (connected via USB tethering or shared Wi-Fi hotspot).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesignColors.TextPrimary,
                    )
                    Text(
                        text = "2. Tap Pair a new PC below, select your PC, and click Start pairing on your PC.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesignColors.TextPrimary,
                    )
                    Text(
                        text = "3. Confirm the 6-digit code matches on both screens, then tap Connect to open the controller.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesignColors.TextPrimary,
                    )
                }
            }
        }

        val alertTone = when (connectState.statusTone) {
            ConnectStatusTone.ERROR -> BannerTone.ERROR
            ConnectStatusTone.WARNING -> BannerTone.WARNING
            ConnectStatusTone.SUCCESS -> BannerTone.SUCCESS
            ConnectStatusTone.INFO -> BannerTone.INFO
            ConnectStatusTone.NEUTRAL -> null
        }

        FlatCard {
            Text(
                text = connectState.title,
                style = MaterialTheme.typography.headlineMedium,
                color = DesignColors.TextPrimary,
            )
            connectState.subtitle?.let { sub ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextSecondary,
                )
            }
            if (alertTone != null) {
                Spacer(modifier = Modifier.height(8.dp))
                InlineAlertBox(
                    tone = alertTone,
                    message = connectState.statusLine,
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = connectState.statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = DesignColors.TextSecondary,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = if (connectState.primaryActionOpensPairing) onPairRequested else onConnectRequested,
                enabled = connectState.primaryActionEnabled,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DesignColors.Accent,
                    contentColor = DesignColors.OnAccent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp),
            ) {
                if (connectState.connectionState == ConnectConnectionState.CONNECTING) {
                    CircularProgressIndicator(
                        color = DesignColors.OnAccent,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text("  ${connectState.primaryActionLabel}")
                } else {
                    Text(connectState.primaryActionLabel, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (connectState.showMotionCompanionButton) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onMotionCompanionRequested,
                    enabled = connectState.primaryActionEnabled,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DesignColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Motion Companion", style = MaterialTheme.typography.titleSmall)
                }
            }
        }

        if (connectState.showSecondaryActions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(
                        onClick = onPairRequested,
                        enabled = !isConnecting && !isDiscovering,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DesignColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Pair a new PC")
                    }
                    Text(
                        text = "First time with this PC",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextMuted,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(
                        onClick = onDiscoverRequested,
                        enabled = !isConnecting && !isDiscovering,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DesignColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(if (isDiscovering) "Scanning..." else "Find PC")
                    }
                    Text(
                        text = "Look for your PC on the network",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextMuted,
                    )
                }
            }
        }

        FlatCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Layout",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextSecondary,
                    )
                    Text(
                        text = (allLayouts.firstOrNull { it.id == selectedLayoutId } ?: BuiltinLayouts.byId(selectedLayoutId)).name,
                        style = MaterialTheme.typography.titleMedium,
                        color = DesignColors.TextPrimary,
                    )
                }
                TextButton(
                    onClick = onChangeLayout,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("All presets", color = DesignColors.TextPrimary)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            val layoutListState = rememberLazyListState()
            LaunchedEffect(selectedLayoutId, allLayouts) {
                val targetIndex = selectedLayoutScrollIndex(allLayouts, selectedLayoutId)
                if (targetIndex >= 0) {
                    layoutListState.animateScrollToItem(targetIndex)
                }
            }
            LazyRow(
                state = layoutListState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = allLayouts, key = { it.id }) { preset ->
                    val active = preset.id == selectedLayoutId
                    Surface(
                        color = if (active) DesignColors.Accent else DesignColors.SurfaceRaised,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (active) DesignColors.Accent else DesignColors.Outline),
                        modifier = Modifier.clickable(enabled = !isConnecting) {
                            onLayoutSelected(preset.id)
                        },
                    ) {
                        Text(
                            text = preset.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) DesignColors.OnAccent else DesignColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        FlatCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { advancedExpanded = !advancedExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Advanced",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                ChevronLineIcon(
                    tint = DesignColors.TextSecondary,
                    expanded = advancedExpanded,
                )
            }
            if (advancedExpanded) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = onHostInputChange,
                    label = { Text("PC IP:port") },
                    placeholder = { Text(ConnectTabUiState.ADDRESS_HINT) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = GeistMonoFamily),
                    singleLine = true,
                    enabled = !isConnecting && !isDiscovering,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DesignColors.Accent,
                        unfocusedBorderColor = DesignColors.Outline,
                        focusedTextColor = DesignColors.TextPrimary,
                        unfocusedTextColor = DesignColors.TextPrimary,
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onConnectRequested() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(addressBringIntoViewRequester)
                        .onFocusEvent { focusState ->
                            if (focusState.isFocused) {
                                coroutineScope.launch {
                                    delay(150L)
                                    addressBringIntoViewRequester.bringIntoView()
                                }
                            }
                        },
                )
            }
        }
        }
    }
}

internal fun selectedLayoutScrollIndex(layouts: List<LayoutDocument>, selectedLayoutId: String): Int =
    layouts.indexOfFirst { it.id == selectedLayoutId }
