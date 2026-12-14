package io.github.adyan5786.phantompad.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.adyan5786.phantompad.core.pad.LayoutId

private const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val API_LOCAL_NETWORK_PERMISSION = 37

@Composable
fun HomeScreen(
    hostInput: String,
    onHostInputChange: (String) -> Unit,
    selectedLayout: LayoutId,
    onLayoutSelected: (LayoutId) -> Unit,
    pressHapticsStrength: Int = 50,
    onPressHapticsStrengthChange: (Int) -> Unit = {},
    refreshRateCapHz: Int = 60,
    onRefreshRateCapChange: (Int) -> Unit = {},
    isConnecting: Boolean,
    isDiscovering: Boolean = false,
    errorMessage: String?,
    statusMessage: String? = null,
    showDevLinkOption: Boolean = false,
    devLinkSelected: Boolean = false,
    onDevLinkToggled: (Boolean) -> Unit = {},
    trafficClassEf: Boolean = true,
    onTrafficClassToggled: (Boolean) -> Unit = {},
    onConnectRequested: () -> Unit,
    onPairRequested: () -> Unit = {},
    onDiscoverRequested: () -> Unit = {},
    onPermissionDenied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableIntStateOf(0) } // 0 = connect, 1 = pair, 2 = discover
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            when (pendingAction) {
                1 -> onPairRequested()
                2 -> onDiscoverRequested()
                else -> onConnectRequested()
            }
        } else {
            onPermissionDenied("Local network permission is required to reach the host.")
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
                else -> onConnectRequested()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (showDevLinkOption) "PhantomPad (Debug)" else "PhantomPad",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Enter host IP:port (default port 45821)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedTextField(
            value = hostInput,
            onValueChange = onHostInputChange,
            label = { Text("Host IP:port") },
            placeholder = { Text("192.168.1.100:45821") },
            singleLine = true,
            enabled = !isConnecting && !isDiscovering,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { triggerAction(0) }),
            modifier = Modifier.fillMaxWidth(0.85f),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Layout:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            FilterChip(
                selected = selectedLayout == LayoutId.WIDE,
                onClick = { onLayoutSelected(LayoutId.WIDE) },
                enabled = !isConnecting,
                label = { Text("Wide") },
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilterChip(
                selected = selectedLayout == LayoutId.XBOX,
                onClick = { onLayoutSelected(LayoutId.XBOX) },
                enabled = !isConnecting,
                label = { Text("Xbox") },
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(0.85f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (pressHapticsStrength <= 0) "Press haptics: Off" else "Press haptics: $pressHapticsStrength%",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilterChip(
                selected = pressHapticsStrength <= 0,
                onClick = {
                    onPressHapticsStrengthChange(if (pressHapticsStrength <= 0) 50 else 0)
                },
                enabled = !isConnecting,
                label = { Text("Off") },
            )
        }
        Slider(
            value = pressHapticsStrength.coerceIn(0, 100).toFloat(),
            onValueChange = { onPressHapticsStrengthChange(it.roundToInt().coerceIn(0, 100)) },
            valueRange = 0f..100f,
            enabled = !isConnecting,
            modifier = Modifier.fillMaxWidth(0.85f),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Refresh:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            FilterChip(
                selected = refreshRateCapHz == 60,
                onClick = { onRefreshRateCapChange(60) },
                enabled = !isConnecting,
                label = { Text("60 Hz") },
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilterChip(
                selected = refreshRateCapHz == 0,
                onClick = { onRefreshRateCapChange(0) },
                enabled = !isConnecting,
                label = { Text("Native") },
            )
        }
        if (showDevLinkOption) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = devLinkSelected,
                    onClick = { onDevLinkToggled(!devLinkSelected) },
                    enabled = !isConnecting,
                    label = { Text("Dev Link (insecure)") },
                )
                FilterChip(
                    selected = trafficClassEf,
                    onClick = { onTrafficClassToggled(!trafficClassEf) },
                    enabled = !isConnecting,
                    label = { Text(if (trafficClassEf) "Traffic: EF" else "Traffic: Off") },
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { triggerAction(0) },
            enabled = !isConnecting && !isDiscovering && hostInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth(0.85f),
        ) {
            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Text(text = "  Connecting...")
            } else {
                Text(text = "Connect")
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(0.85f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { triggerAction(1) },
                enabled = !isConnecting && !isDiscovering && hostInput.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) {
                Text(text = "Pair Host")
            }
            OutlinedButton(
                onClick = { triggerAction(2) },
                enabled = !isConnecting && !isDiscovering,
                modifier = Modifier.weight(1f),
            ) {
                Text(text = if (isDiscovering) "Scanning..." else "Find Host")
            }
        }
        if (statusMessage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = statusMessage,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
