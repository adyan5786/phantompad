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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    isConnecting: Boolean,
    errorMessage: String?,
    statusMessage: String? = null,
    showDevLinkOption: Boolean = false,
    devLinkSelected: Boolean = false,
    onDevLinkToggled: (Boolean) -> Unit = {},
    onConnectRequested: () -> Unit,
    onPairRequested: () -> Unit = {},
    onPermissionDenied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingPairAfterPermission = false
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (pendingPairAfterPermission) {
                onPairRequested()
            } else {
                onConnectRequested()
            }
        } else {
            onPermissionDenied("Local network permission is required to reach the host.")
        }
        pendingPairAfterPermission = false
    }

    fun triggerAction(isPair: Boolean) {
        if (isConnecting) return
        if (Build.VERSION.SDK_INT >= API_LOCAL_NETWORK_PERMISSION &&
            ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingPairAfterPermission = isPair
            permissionLauncher.launch(PERMISSION_ACCESS_LOCAL_NETWORK)
        } else if (isPair) {
            onPairRequested()
        } else {
            onConnectRequested()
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
            enabled = !isConnecting,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { triggerAction(isPair = false) }),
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
        if (showDevLinkOption) {
            Spacer(modifier = Modifier.height(8.dp))
            FilterChip(
                selected = devLinkSelected,
                onClick = { onDevLinkToggled(!devLinkSelected) },
                enabled = !isConnecting,
                label = { Text("Dev Link (insecure)") },
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { triggerAction(isPair = false) },
            enabled = !isConnecting && hostInput.isNotBlank(),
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
        OutlinedButton(
            onClick = { triggerAction(isPair = true) },
            enabled = !isConnecting && hostInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth(0.85f),
        ) {
            Text(text = "Pair Host")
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
