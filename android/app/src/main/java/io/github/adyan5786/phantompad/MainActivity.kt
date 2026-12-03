package io.github.adyan5786.phantompad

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
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.stats.LinkStatsSnapshot
import io.github.adyan5786.phantompad.net.UdpPadClient
import io.github.adyan5786.phantompad.ui.ControllerScreen
import io.github.adyan5786.phantompad.ui.HomeScreen
import io.github.adyan5786.phantompad.ui.theme.PhantomPadTheme

class MainActivity : ComponentActivity() {

    private val udpClient by lazy { UdpPadClient(filesDir) }

    private var hostInput by mutableStateOf("192.168.1.100:45821")
    private var selectedLayout by mutableStateOf(LayoutId.WIDE)
    private var isConnecting by mutableStateOf(false)
    private var isConnected by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var linkStats by mutableStateOf(LinkStatsSnapshot.EMPTY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                } else {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        HomeScreen(
                            hostInput = hostInput,
                            onHostInputChange = {
                                hostInput = it
                                errorMessage = null
                            },
                            selectedLayout = selectedLayout,
                            onLayoutSelected = { selectedLayout = it },
                            isConnecting = isConnecting,
                            errorMessage = errorMessage,
                            onConnectRequested = { startConnect() },
                            onPermissionDenied = { msg -> errorMessage = msg },
                            modifier = Modifier.padding(innerPadding),
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        udpClient.close()
        super.onDestroy()
    }

    private fun startConnect() {
        isConnecting = true
        errorMessage = null
        linkStats = LinkStatsSnapshot.EMPTY
        udpClient.connect(
            endpoint = hostInput,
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
        )
    }

    private fun disconnectToHome() {
        udpClient.close()
        isConnecting = false
        isConnected = false
        linkStats = LinkStatsSnapshot.EMPTY
    }
}
