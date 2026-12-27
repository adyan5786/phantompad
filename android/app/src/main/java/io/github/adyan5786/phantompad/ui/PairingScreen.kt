package io.github.adyan5786.phantompad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.ui.theme.GeistMonoFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class DiscoveredPairingHost(
    val hostId: String,
    val hostName: String,
    val endpoint: String,
    val linkLabel: String,
    val linkKind: LinkKind? = null,
)

@Composable
fun PairingScreen(
    hostEndpoint: String,
    onHostEndpointChange: (String) -> Unit,
    pairingActive: Boolean,
    isScanning: Boolean,
    discoveredHosts: List<DiscoveredPairingHost>,
    onRescan: () -> Unit,
    onStartPairing: (String) -> Unit,
    code6: String?,
    confirmSent: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onCancel)

    if (!pairingActive) {
        val bringIntoViewRequester = remember { BringIntoViewRequester() }
        val coroutineScope = rememberCoroutineScope()
        Column(
            modifier = modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Pair a new PC",
                style = MaterialTheme.typography.headlineMedium,
                color = DesignColors.TextPrimary,
            )
            Text(
                text = "Open PhantomPad on your PC and click Start pairing.",
                style = MaterialTheme.typography.bodyMedium,
                color = DesignColors.TextSecondary,
            )

            FlatCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isScanning) "Scanning local network..." else "Available PCs",
                        style = MaterialTheme.typography.titleMedium,
                        color = DesignColors.TextPrimary,
                    )
                    if (isScanning) {
                        CircularProgressIndicator(
                            color = DesignColors.Accent,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        TextButton(onClick = onRescan) {
                            Text("Rescan", color = DesignColors.TextPrimary)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (discoveredHosts.isEmpty()) {
                    Text(
                        text = if (isScanning) {
                            "Looking for PCs ready to pair..."
                        } else {
                            "No PCs found automatically. Make sure Pairing is open on your PC, or enter its address below."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = DesignColors.TextSecondary,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        discoveredHosts.forEach { host ->
                            OutlinedButton(
                                onClick = { onStartPairing(host.endpoint) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, DesignColors.Outline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = DesignColors.SurfaceRaised,
                                    contentColor = DesignColors.TextPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.Start,
                                ) {
                                    Text(
                                        text = host.hostName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = DesignColors.TextPrimary,
                                    )
                                    Text(
                                        text = "${host.linkLabel} · ${host.endpoint}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = GeistMonoFamily),
                                        color = DesignColors.TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            FlatCard {
                Text(
                    text = "Manual address",
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = hostEndpoint,
                    onValueChange = onHostEndpointChange,
                    label = { Text("PC IP:port") },
                    placeholder = { Text(ConnectTabUiState.ADDRESS_HINT) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = GeistMonoFamily),
                    singleLine = true,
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
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (hostEndpoint.isNotBlank()) onStartPairing(hostEndpoint)
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(bringIntoViewRequester)
                        .onFocusEvent { focusState ->
                            if (focusState.isFocused) {
                                coroutineScope.launch {
                                    delay(150L)
                                    bringIntoViewRequester.bringIntoView()
                                }
                            }
                        },
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { onStartPairing(hostEndpoint) },
                    enabled = hostEndpoint.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DesignColors.Accent,
                        contentColor = DesignColors.OnAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Pair")
                }
            }

            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DesignColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DesignColors.TextPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Cancel")
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Pair with PC",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = hostEndpoint,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = GeistMonoFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(24.dp))

        if (code6 == null) {
            CircularProgressIndicator(modifier = Modifier.size(36.dp))
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Exchanging keys with host...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(24.dp))
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Text("Cancel")
            }
        } else {
            Text(
                text = "Verify this 6-digit code matches your PC:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                color = DesignColors.Surface,
                border = BorderStroke(1.dp, DesignColors.Outline),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = if (code6.length == 6) "${code6.substring(0, 3)} ${code6.substring(3, 6)}" else code6,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontFamily = GeistMonoFamily,
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp),
                )
            }
            Spacer(modifier = Modifier.height(24.dp))

            if (confirmSent) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Confirmed. Waiting for host...",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Cancel")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(0.85f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onConfirm,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text("Confirm")
                    }
                }
            }
        }
    }
}
