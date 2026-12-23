package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUiStateTests {

    private fun host(
        seed: Byte,
        name: String,
        addresses: Map<LinkKind, String> = emptyMap(),
        revoked: Boolean = false,
    ): PairedHostRecord {
        val pubKey = ByteArray(32) { seed }
        return PairedHostRecord.create(
            name = name,
            publicKey = pubKey,
            lastAddresses = addresses,
            revoked = revoked,
        )
    }

    @Test
    fun resolvePrimaryPc_emptyOrRevokedOnly_returnsFirstRunState() {
        val revokedHost = host(1, "Old PC", mapOf(LinkKind.WIFI to "192.168.1.50:45821"), revoked = true)
        val summary = resolvePrimaryPc(listOf(revokedHost), "192.168.1.100:45821")

        assertFalse(summary.hasPairedPc)
        assertNull(summary.hostId)
        assertEquals("No PC paired", summary.name)
        assertEquals("192.168.1.100:45821", summary.lastConnectionInfo)
        assertEquals(0, summary.pairedCount)
    }

    @Test
    fun resolvePrimaryPc_matchesAddressHintAndFormatsConnectionInfo() {
        val pc1 = host(1, "Desk PC", mapOf(LinkKind.WIFI to "192.168.1.10:45821"))
        val pc2 = host(2, "Living Room", mapOf(LinkKind.USB to "192.168.42.10:45821"))

        val summary = resolvePrimaryPc(listOf(pc1, pc2), "192.168.42.10:45821")

        assertTrue(summary.hasPairedPc)
        assertEquals(pc2.hostId, summary.hostId)
        assertEquals("Living Room", summary.name)
        assertEquals("USB tethering · 192.168.42.10:45821 · +1 more", summary.lastConnectionInfo)
        assertEquals(2, summary.pairedCount)
    }

    @Test
    fun developerUnlock_requiresSevenTapsAndStaysUnlocked() {
        var state = DeveloperUnlockState()
        assertFalse(state.unlocked)
        assertNull(state.hintText())

        state = state.onVersionTap().onVersionTap()
        assertFalse(state.unlocked)
        assertNull(state.hintText())

        state = state.onVersionTap() // 3rd tap
        assertFalse(state.unlocked)
        assertEquals("4 more taps for developer options", state.hintText())

        repeat(4) { state = state.onVersionTap() }
        assertTrue(state.unlocked)
        assertEquals(0, state.remainingTaps())
        assertEquals("Developer options unlocked", state.hintText())

        val afterExtra = state.onVersionTap()
        assertEquals(state, afterExtra)
    }

    @Test
    fun forgetPcConfirmation_tracksPendingDismissAndConfirm() {
        val pc = host(3, "Gaming PC")
        var state = ForgetPcConfirmation()
        assertNull(state.pendingHost)

        state = state.requestForget(pc)
        assertEquals(pc, state.pendingHost)

        val dismissed = state.dismiss()
        assertNull(dismissed.pendingHost)

        val (afterConfirm, hostId) = state.confirm()
        assertNull(afterConfirm.pendingHost)
        assertEquals(pc.hostId, hostId)
    }

    @Test
    fun controllerTelemetryHud_hidesDeveloperControlsUntilUnlocked() {
        val lockedHud = ControllerTelemetryHudState(devOptionsUnlocked = false)
        assertFalse(lockedHud.showDeveloperControls)

        var unlock = DeveloperUnlockState()
        repeat(DeveloperUnlockState.REQUIRED_TAPS - 1) {
            unlock = unlock.onVersionTap()
            assertFalse(ControllerTelemetryHudState(unlock.unlocked).showDeveloperControls)
        }

        unlock = unlock.onVersionTap()
        val unlockedHud = ControllerTelemetryHudState(devOptionsUnlocked = unlock.unlocked)
        assertTrue(unlockedHud.showDeveloperControls)
    }

    @Test
    fun developerUnlock_lockResetsUnlockedAndTapCount() {
        var state = DeveloperUnlockState()
        repeat(DeveloperUnlockState.REQUIRED_TAPS) { state = state.onVersionTap() }
        assertTrue(state.unlocked)

        val locked = state.lock()
        assertFalse(locked.unlocked)
        assertEquals(0, locked.tapCount)
        assertNull(locked.hintText())
    }

    @Test
    fun withActiveEndpoint_replacesOldLinkAndUpdatesConnectAndSettingsDisplay() {
        val usbHost = host(5, "Desk PC", mapOf(LinkKind.USB to "10.37.1.2:45821"))
        assertEquals("USB tethering · 10.37.1.2:45821", formatHostConnectionInfo(usbHost))

        val wifiHost = usbHost.withActiveEndpoint(LinkKind.WIFI, "10.70.2.5:45821")
        assertEquals("Wi-Fi · 10.70.2.5:45821", formatHostConnectionInfo(wifiHost))
        assertEquals(listOf("10.70.2.5:45821"), wifiHost.addressHints())

        val summary = resolvePrimaryPc(listOf(wifiHost), "10.70.2.5:45821")
        assertEquals("Wi-Fi · 10.70.2.5:45821", summary.lastConnectionInfo)
        assertEquals("10.70.2.5:45821", summary.endpointHint)
    }

    @Test
    fun resolvePrimaryPc_selectedHostIdSwitchesBetweenMultiplePairedPcs() {
        val sharedIp = "192.168.42.10:45821"
        val pc1 = host(1, "Desk PC", mapOf(LinkKind.USB to sharedIp))
        val pc2 = host(2, "Living Room", mapOf(LinkKind.USB to sharedIp))

        val selectedSecond = resolvePrimaryPc(listOf(pc1, pc2), sharedIp, selectedHostId = pc2.hostId)
        assertTrue(selectedSecond.hasPairedPc)
        assertEquals(pc2.hostId, selectedSecond.hostId)
        assertEquals("Living Room", selectedSecond.name)
        assertEquals("USB tethering · $sharedIp · +1 more", selectedSecond.lastConnectionInfo)
        assertEquals(2, selectedSecond.pairedCount)

        val selectedFirst = resolvePrimaryPc(listOf(pc1, pc2), sharedIp, selectedHostId = pc1.hostId)
        assertEquals(pc1.hostId, selectedFirst.hostId)
        assertEquals("Desk PC", selectedFirst.name)
    }

    @Test
    fun resolvePrimaryPc_multiPcDiscoveryUpdatesActiveCardAndKeepsPairedStatus() {
        val pc1 = host(1, "Desk PC", mapOf(LinkKind.USB to "10.37.1.2:45821"))
        val pc2 = host(2, "Living Room", mapOf(LinkKind.USB to "192.168.42.10:45821"))
        val updatedPc2 = pc2.withActiveEndpoint(LinkKind.WIFI, "10.70.2.5:45821")

        val summary = resolvePrimaryPc(
            pairedHosts = listOf(pc1, updatedPc2),
            hostInput = "10.70.2.5:45821",
            selectedHostId = updatedPc2.hostId,
        )

        assertTrue(summary.hasPairedPc)
        assertEquals(updatedPc2.hostId, summary.hostId)
        assertEquals("Living Room", summary.name)
        assertEquals("Wi-Fi · 10.70.2.5:45821 · +1 more", summary.lastConnectionInfo)
        assertEquals(2, summary.pairedCount)
    }

    @Test
    fun telemetryHudPlacement_wideAndXbox_neverOverlapStartGyroOrBack() {
        val safeBounds = RectZone(30f, 16f, 2370f, 1064f)
        val densityPx = 3f
        val lockedHeightPx = 36f * densityPx
        val unlockedHeightPx = 56f * densityPx

        for (layoutId in listOf(LayoutId.WIDE, LayoutId.XBOX)) {
            val layout = ControllerWidgetLayout.build(layoutId, safeBounds, hitPadPx = 8f * densityPx)
            val placement = computeTelemetryHudPlacement(layout, densityPx)
            assertTrue("maxWidthPx should be positive for $layoutId", placement.maxWidthPx > 0f)

            val hudLeft = placement.centerX - placement.maxWidthPx * 0.5f
            val hudRight = placement.centerX + placement.maxWidthPx * 0.5f
            val hudTop = placement.topY
            val hudBottomLocked = hudTop + lockedHeightPx
            val hudBottomUnlocked = hudTop + unlockedHeightPx

            for (v in layout.visuals) {
                if (v.label !in setOf("START", "GYRO", "BACK", "+", "-", "LS", "RS")) continue
                val r = v.shape as? RectZone ?: continue
                assertFalse(
                    "$layoutId locked HUD overlaps ${v.label}",
                    rectsOverlap(hudLeft, hudTop, hudRight, hudBottomLocked, r),
                )
                assertFalse(
                    "$layoutId unlocked HUD overlaps ${v.label}",
                    rectsOverlap(hudLeft, hudTop, hudRight, hudBottomUnlocked, r),
                )
            }
        }
    }

    @Test
    fun connectTabState_unpaired_showsPairButtonAndNoConnectOrAddress() {
        val state = resolveConnectTabState(
            pairedHosts = emptyList(),
            hostInput = "",
        )

        assertEquals(ConnectConnectionState.UNPAIRED, state.connectionState)
        assertEquals("No PC paired", state.title)
        assertEquals("Pair a PC to get started", state.statusLine)
        assertEquals(ConnectStatusTone.NEUTRAL, state.statusTone)
        assertEquals("Pair a new PC", state.primaryActionLabel)
        assertTrue(state.primaryActionOpensPairing)
        assertTrue(state.primaryActionEnabled)
        assertFalse(state.showConnectButton)
        assertFalse(state.showSecondaryActions)
        assertTrue(state.showFirstRunGuide)
        assertEquals("for example 192.168.1.20:45821", state.addressPlaceholder)
    }

    @Test
    fun connectTabState_pairedIdle_showsPcNameStatusAndConnectButton() {
        val pc = host(10, "Gaming PC", mapOf(LinkKind.WIFI to "192.168.1.20:45821"))
        val state = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "192.168.1.20:45821",
        )

        assertEquals(ConnectConnectionState.PAIRED_IDLE, state.connectionState)
        assertEquals("Gaming PC", state.title)
        assertEquals("Wi-Fi · 192.168.1.20:45821", state.subtitle)
        assertEquals("Ready to connect", state.statusLine)
        assertEquals(ConnectStatusTone.NEUTRAL, state.statusTone)
        assertEquals("Connect", state.primaryActionLabel)
        assertFalse(state.primaryActionOpensPairing)
        assertTrue(state.primaryActionEnabled)
        assertTrue(state.showConnectButton)
        assertTrue(state.showSecondaryActions)
        assertFalse(state.showFirstRunGuide)
    }

    @Test
    fun connectTabState_pairedIdle_formatsLastConnectedSubtitleOverWifiAndUsb() {
        val pc = host(10, "Gaming PC", mapOf(LinkKind.WIFI to "192.168.1.20:45821"))
        val nowMs = 1_000_000_000L
        val wifiState = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "192.168.1.20:45821",
            lastConnectedAtMs = nowMs - 5 * 60_000L,
            lastConnectedLinkKind = LinkKind.WIFI,
            nowMs = nowMs,
        )
        assertEquals("Ready to connect", wifiState.statusLine)
        assertEquals("Last connected 5m ago over Wi-Fi", wifiState.subtitle)

        val usbState = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "192.168.42.10:45821",
            lastConnectedAtMs = nowMs - 15_000L,
            lastConnectedLinkKind = LinkKind.USB,
            nowMs = nowMs,
        )
        assertEquals("Ready to connect", usbState.statusLine)
        assertEquals("Last connected just now over USB tethering", usbState.subtitle)

        val btState = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "10.100.61.164:45821",
            lastConnectedAtMs = nowMs - 10_000L,
            lastConnectedLinkKind = LinkKind.BLUETOOTH,
            nowMs = nowMs,
        )
        assertEquals("Last connected just now over Bluetooth tethering", btState.subtitle)

        val unknownState = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "10.0.0.10:45821",
            lastConnectedAtMs = nowMs - 10_000L,
            lastConnectedLinkKind = null,
            nowMs = nowMs,
        )
        assertEquals("Last connected just now", unknownState.subtitle)
    }

    @Test
    fun formatFoundHostMessage_omitsIpAndFormatsTransportOrFallback() {
        assertEquals(
            "Found DESKTOP-FHURI9L over USB tethering",
            formatFoundHostMessage("DESKTOP-FHURI9L", LinkKind.USB),
        )
        assertEquals(
            "Found DESKTOP-FHURI9L over Wi-Fi",
            formatFoundHostMessage("DESKTOP-FHURI9L", LinkKind.WIFI),
        )
        assertEquals(
            "Found DESKTOP-FHURI9L over Wi-Fi hotspot",
            formatFoundHostMessage("DESKTOP-FHURI9L", LinkKind.HOTSPOT),
        )
        assertEquals(
            "Found DESKTOP-FHURI9L over Bluetooth tethering",
            formatFoundHostMessage("DESKTOP-FHURI9L", LinkKind.BLUETOOTH),
        )
        assertEquals(
            "Found DESKTOP-FHURI9L",
            formatFoundHostMessage("DESKTOP-FHURI9L", null),
        )
    }

    @Test
    fun discoveryScanGuard_preventsOverlappingTapsAndDropsStaleResults() {
        val guard = DiscoveryScanGuard()
        val g1 = guard.tryStart()
        assertTrue(g1 != null)
        // Rapid second tap while in flight is ignored.
        assertNull(guard.tryStart())

        // Cancel invalidates g1 so stale callbacks are dropped.
        guard.cancel()
        assertFalse(guard.shouldAcceptResult(g1!!))

        val g2 = guard.tryStart()
        assertTrue(g2 != null && g2 != g1)
        assertFalse(guard.shouldAcceptResult(g1))
        assertTrue(guard.shouldAcceptResult(g2!!))
        // Duplicate delivery for same scan is dropped.
        assertFalse(guard.shouldAcceptResult(g2))
    }

    @Test
    fun upsertAndSortPairingHosts_keepsDistinctEndpointsAndSortsUsbWifiBluetooth() {
        val bt = DiscoveredPairingHost("id1", "PC", "10.100.61.164:45821", "Bluetooth tethering", LinkKind.BLUETOOTH)
        val wifi = DiscoveredPairingHost("id1", "PC", "10.11.223.163:45821", "Wi-Fi", LinkKind.WIFI)
        val usb = DiscoveredPairingHost("id1", "PC", "10.176.234.68:45821", "USB tethering", LinkKind.USB)

        var list = emptyList<DiscoveredPairingHost>()
        list = upsertAndSortPairingHosts(list, bt)
        list = upsertAndSortPairingHosts(list, wifi)
        list = upsertAndSortPairingHosts(list, usb)
        list = upsertAndSortPairingHosts(list, wifi.copy(hostName = "PC"))

        assertEquals(listOf(usb, wifi, bt), list)
    }

    @Test
    fun connectTabState_connecting_showsConnectingStatusAndDisablesPrimaryButton() {
        val pc = host(11, "Gaming PC", mapOf(LinkKind.USB to "10.37.1.2:45821"))
        val state = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "10.37.1.2:45821",
            isConnecting = true,
        )

        assertEquals(ConnectConnectionState.CONNECTING, state.connectionState)
        assertEquals("Gaming PC", state.title)
        assertEquals("Connecting...", state.statusLine)
        assertEquals(ConnectStatusTone.INFO, state.statusTone)
        assertEquals("Connecting...", state.primaryActionLabel)
        assertFalse(state.primaryActionEnabled)
        assertTrue(state.showConnectButton)
    }

    @Test
    fun connectTabState_connected_showsConnectedSuccessLine() {
        val pc = host(12, "Gaming PC", mapOf(LinkKind.WIFI to "192.168.1.20:45821"))
        val state = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "192.168.1.20:45821",
            isConnected = true,
        )

        assertEquals(ConnectConnectionState.CONNECTED, state.connectionState)
        assertEquals("Gaming PC", state.title)
        assertEquals("Connected", state.statusLine)
        assertEquals(ConnectStatusTone.SUCCESS, state.statusTone)
        assertTrue(state.showConnectButton)
    }

    @Test
    fun connectTabState_error_showsErrorUnderPcNameForPairedAndUnpaired() {
        val pc = host(13, "Gaming PC", mapOf(LinkKind.WIFI to "192.168.1.20:45821"))
        val pairedError = resolveConnectTabState(
            pairedHosts = listOf(pc),
            hostInput = "192.168.1.20:45821",
            errorMessage = "Host did not respond.",
        )

        assertEquals(ConnectConnectionState.ERROR, pairedError.connectionState)
        assertEquals("Gaming PC", pairedError.title)
        assertEquals("Host did not respond.", pairedError.statusLine)
        assertEquals(ConnectStatusTone.ERROR, pairedError.statusTone)
        assertTrue(pairedError.showConnectButton)

        val unpairedError = resolveConnectTabState(
            pairedHosts = emptyList(),
            hostInput = "",
            errorMessage = "Pairing timed out.",
        )

        assertEquals(ConnectConnectionState.ERROR, unpairedError.connectionState)
        assertEquals("No PC paired", unpairedError.title)
        assertEquals("Pairing timed out.", unpairedError.statusLine)
        assertEquals(ConnectStatusTone.ERROR, unpairedError.statusTone)
        assertFalse(unpairedError.showConnectButton)
        assertEquals("Pair a new PC", unpairedError.primaryActionLabel)
    }

    private fun rectsOverlap(l: Float, t: Float, r: Float, b: Float, zone: RectZone): Boolean {
        return l < zone.right && r > zone.left && t < zone.bottom && b > zone.top
    }
}
