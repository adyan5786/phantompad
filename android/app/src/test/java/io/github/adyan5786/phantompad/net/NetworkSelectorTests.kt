package io.github.adyan5786.phantompad.net

import io.github.adyan5786.phantompad.core.trust.LinkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSelectorTests {

    @Test
    fun filterEligible_keepsOnlyUpNonLoopbackPrivateIpv4() {
        val candidates = listOf(
            NetworkInterfaceCandidate("lo", "127.0.0.1", 8, isUp = true, isLoopback = true),
            NetworkInterfaceCandidate("wlan0", "192.168.1.10", 24, isUp = false, isLoopback = false),
            NetworkInterfaceCandidate("rmnet0", "100.64.1.2", 24, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("eth0", "8.8.8.8", 24, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("eth1", "169.254.10.5", 16, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("wlan1", "192.168.1.20", 0, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("wlan2", "10.0.0.5", 8, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("ap0", "172.16.5.1", 16, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("usb0", "192.168.42.129", 24, isUp = true, isLoopback = false),
            NetworkInterfaceCandidate("pub172", "172.32.0.1", 16, isUp = true, isLoopback = false),
        )

        val eligible = NetworkSelector.filterEligible(candidates)
        assertEquals(listOf("wlan2", "ap0", "usb0"), eligible.map { it.name })
    }

    @Test
    fun selectForTarget_matchesHotspotAndUsbTetherSubnets() {
        val candidates = listOf(
            NetworkInterfaceCandidate(
                name = "wlan0",
                localAddress = "192.168.1.45",
                prefixLength = 24,
                isWifiClient = true,
            ),
            NetworkInterfaceCandidate(
                name = "ap0",
                localAddress = "192.168.43.1",
                prefixLength = 24,
                isHotspot = true,
            ),
            NetworkInterfaceCandidate(
                name = "rndis0",
                localAddress = "192.168.42.129",
                prefixLength = 24,
                isUsbTether = true,
            ),
        )

        val hotspotSelected = NetworkSelector.selectForTarget(candidates, "192.168.43.88")
        assertNotNull(hotspotSelected)
        assertEquals("ap0", hotspotSelected!!.candidate.name)
        assertEquals(InterfaceLabel.HOTSPOT, hotspotSelected.label)
        assertEquals(SocketBindMode.INTERFACE_ADDRESS, hotspotSelected.bindMode)
        assertTrue(hotspotSelected.matchedSubnet)

        val usbSelected = NetworkSelector.selectForTarget(candidates, "192.168.42.77")
        assertNotNull(usbSelected)
        assertEquals("rndis0", usbSelected!!.candidate.name)
        assertEquals(InterfaceLabel.USB, usbSelected.label)
        assertEquals(SocketBindMode.INTERFACE_ADDRESS, usbSelected.bindMode)
        assertTrue(usbSelected.matchedSubnet)

        val wifiSelected = NetworkSelector.selectForTarget(candidates, "192.168.1.100")
        assertNotNull(wifiSelected)
        assertEquals("wlan0", wifiSelected!!.candidate.name)
        assertEquals(InterfaceLabel.WIFI, wifiSelected.label)
        assertEquals(SocketBindMode.WIFI_NETWORK, wifiSelected.bindMode)
        assertTrue(wifiSelected.matchedSubnet)
    }

    @Test
    fun selectForTarget_choosesBySubnetNeverByInterfaceName() {
        val candidates = listOf(
            NetworkInterfaceCandidate(
                name = "wlan0",
                localAddress = "10.0.0.2",
                prefixLength = 24,
                isWifiClient = true,
            ),
            NetworkInterfaceCandidate(
                name = "weird_if_99",
                localAddress = "172.20.10.2",
                prefixLength = 28,
                isUsbTether = true,
            ),
        )

        val selected = NetworkSelector.selectForTarget(candidates, "172.20.10.5")
        assertNotNull(selected)
        assertEquals("weird_if_99", selected!!.candidate.name)
        assertEquals(SocketBindMode.INTERFACE_ADDRESS, selected.bindMode)
        assertTrue(selected.matchedSubnet)
    }

    @Test
    fun selectForTarget_prefersLongestPrefixOnOverlap() {
        val candidates = listOf(
            NetworkInterfaceCandidate("if8", "10.0.0.1", 8),
            NetworkInterfaceCandidate("if24", "10.10.5.2", 24),
        )

        val selected = NetworkSelector.selectForTarget(candidates, "10.10.5.99")
        assertNotNull(selected)
        assertEquals("if24", selected!!.candidate.name)
        assertTrue(selected.matchedSubnet)
    }

    @Test
    fun selectForTarget_fallbackPreferenceOrder_wifiHotspotUsbBtOther() {
        val bt = NetworkInterfaceCandidate("bt-pan", "192.168.44.1", 24, isBtPan = true)
        val usb = NetworkInterfaceCandidate("rndis0", "192.168.42.129", 24, isUsbTether = true)
        val hotspot = NetworkInterfaceCandidate("ap0", "192.168.43.1", 24, isHotspot = true)
        val wifi = NetworkInterfaceCandidate("wlan0", "192.168.1.10", 24, isWifiClient = true)
        val other = NetworkInterfaceCandidate("eth0", "10.1.2.3", 24)

        val noMatchTarget = "10.99.99.99"

        val s1 = NetworkSelector.selectForTarget(listOf(other, bt, usb, hotspot, wifi), noMatchTarget)
        assertEquals("wlan0", s1!!.candidate.name)
        assertFalse(s1.matchedSubnet)

        val s2 = NetworkSelector.selectForTarget(listOf(other, bt, usb, hotspot), noMatchTarget)
        assertEquals("ap0", s2!!.candidate.name)

        val s3 = NetworkSelector.selectForTarget(listOf(other, bt, usb), noMatchTarget)
        assertEquals("rndis0", s3!!.candidate.name)

        val s4 = NetworkSelector.selectForTarget(listOf(other, bt), noMatchTarget)
        assertEquals("bt-pan", s4!!.candidate.name)

        assertNull(NetworkSelector.selectForTarget(emptyList(), noMatchTarget))
    }

    @Test
    fun labelForDisplay_labelsWifiHotspotUsbBtAndOther() {
        assertEquals(InterfaceLabel.WIFI, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("wlan0", "192.168.1.2", 24)))
        assertEquals(InterfaceLabel.HOTSPOT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("ap0", "192.168.43.1", 24)))
        assertEquals(InterfaceLabel.HOTSPOT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("swlan0", "10.11.223.1", 24)))
        assertEquals(InterfaceLabel.HOTSPOT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("softap0", "10.11.223.2", 24)))
        assertEquals(InterfaceLabel.HOTSPOT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("wlan1", "10.11.223.3", 24)))
        assertEquals(InterfaceLabel.HOTSPOT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("wl0.1", "10.11.223.4", 24)))
        assertEquals(InterfaceLabel.USB, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("rndis0", "192.168.42.129", 24)))
        assertEquals(InterfaceLabel.USB, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("usb0", "192.168.42.130", 24)))
        assertEquals(InterfaceLabel.USB, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("ncm0", "192.168.42.131", 24)))
        assertEquals(InterfaceLabel.BT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("bt-pan", "192.168.44.1", 24)))
        assertEquals(InterfaceLabel.BT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("bnep0", "10.100.61.1", 24)))
        assertEquals(InterfaceLabel.BT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("pan0", "10.100.61.2", 24)))
        assertEquals(InterfaceLabel.BT, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("eth9", "10.100.61.3", 24, isBtPan = true)))
        assertEquals(InterfaceLabel.OTHER, NetworkSelector.labelForDisplay(NetworkInterfaceCandidate("eth0", "10.0.0.2", 24)))

        assertEquals(LinkKind.HOTSPOT, NetworkSelector.linkKindOrNullFor(InterfaceLabel.HOTSPOT))
        assertTrue(NetworkSelector.isHotspotInterfaceName("swlan0", isWifiClient = false))
        assertFalse(NetworkSelector.isHotspotInterfaceName("swlan0", isWifiClient = true))
        assertFalse(NetworkSelector.isHotspotInterfaceName("rndis0"))
        assertFalse(NetworkSelector.isHotspotInterfaceName("bnep0"))
    }

    @Test
    fun linkKindFor_mapsUsbHotspotBtAndFallbackWifi() {
        assertEquals(LinkKind.USB, NetworkSelector.linkKindFor(InterfaceLabel.USB))
        assertEquals(LinkKind.HOTSPOT, NetworkSelector.linkKindFor(InterfaceLabel.HOTSPOT))
        assertEquals(LinkKind.BLUETOOTH, NetworkSelector.linkKindFor(InterfaceLabel.BT))
        assertEquals(LinkKind.WIFI, NetworkSelector.linkKindFor(InterfaceLabel.WIFI))
        assertEquals(LinkKind.WIFI, NetworkSelector.linkKindFor(InterfaceLabel.OTHER))
        assertEquals(LinkKind.WIFI, NetworkSelector.linkKindFor(null))

        assertEquals(LinkKind.BLUETOOTH, NetworkSelector.linkKindOrNullFor(InterfaceLabel.BT))
        assertNull(NetworkSelector.linkKindOrNullFor(InterfaceLabel.OTHER))
        assertNull(NetworkSelector.linkKindOrNullFor(null))
    }

    @Test
    fun transportRank_ordersUsbThenWifiThenBluetoothThenUnknown() {
        assertTrue(NetworkSelector.transportRank(LinkKind.USB) < NetworkSelector.transportRank(LinkKind.WIFI))
        assertEquals(NetworkSelector.transportRank(LinkKind.WIFI), NetworkSelector.transportRank(LinkKind.HOTSPOT))
        assertTrue(NetworkSelector.transportRank(LinkKind.WIFI) < NetworkSelector.transportRank(LinkKind.BLUETOOTH))
        assertTrue(NetworkSelector.transportRank(LinkKind.BLUETOOTH) < NetworkSelector.transportRank(null))
    }

    @Test
    fun diagnoseNoResponseError_detectsMissingLocalNetworkPermissionOnApi37Plus() {
        val defaultMsg = "Connection timed out waiting for host"
        val diagnosed = NetworkSelector.diagnoseNoResponseError(
            defaultMessage = defaultMsg,
            sdkInt = 37,
            hasLocalNetworkPermission = false,
            framesSent = 5L,
            framesReceived = 0L,
        )
        assertTrue(diagnosed.contains("ACCESS_LOCAL_NETWORK"))

        assertEquals(
            defaultMsg,
            NetworkSelector.diagnoseNoResponseError(defaultMsg, 36, false, 5L, 0L),
        )
        assertEquals(
            defaultMsg,
            NetworkSelector.diagnoseNoResponseError(defaultMsg, 37, true, 5L, 0L),
        )
        assertEquals(
            defaultMsg,
            NetworkSelector.diagnoseNoResponseError(defaultMsg, 37, false, 0L, 0L),
        )
        assertEquals(
            defaultMsg,
            NetworkSelector.diagnoseNoResponseError(defaultMsg, 37, false, 5L, 1L),
        )
    }

    @Test
    fun filterEligible_excludesCellularInterfaces() {
        val candidates = listOf(
            NetworkInterfaceCandidate("rmnet_data0", "10.123.45.67", 24, isUp = true),
            NetworkInterfaceCandidate("ccmni0", "10.0.0.5", 24, isUp = true),
            NetworkInterfaceCandidate("pdp0", "192.168.100.2", 24, isUp = true),
            NetworkInterfaceCandidate("wwan0", "172.16.1.2", 24, isUp = true),
            NetworkInterfaceCandidate("v4-rmnet0", "192.0.0.4", 24, isUp = true),
            NetworkInterfaceCandidate("eth9", "192.168.1.99", 24, isUp = true, isCellular = true),
            NetworkInterfaceCandidate("wlan0", "192.168.1.10", 24, isUp = true, isWifiClient = true),
        )

        val eligible = NetworkSelector.filterEligible(candidates)
        assertEquals(listOf("wlan0"), eligible.map { it.name })
    }

    @Test
    fun shouldEmitNetworkChanged_ignoresCellularToggleWhileActiveLanInterfaceValid() {
        val wifi = NetworkInterfaceCandidate("wlan0", "192.168.1.10", 24, isWifiClient = true)
        val hotspot = NetworkInterfaceCandidate("ap0", "192.168.43.1", 24, isHotspot = true)
        val usb = NetworkInterfaceCandidate("rndis0", "192.168.42.129", 24, isUsbTether = true)
        val prevSig = NetworkSelector.computeInterfaceSignature(listOf(wifi))

        // Cellular toggle while active Wi-Fi LAN interface and IP remain valid -> ignore
        assertFalse(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = prevSig,
                candidates = listOf(wifi),
                activeIfName = "wlan0",
                activeLocalIp = "192.168.1.10",
                isCellularEvent = true,
            )
        )

        // Cellular toggle while active hotspot interface and IP remain valid -> ignore
        val hotspotSig = NetworkSelector.computeInterfaceSignature(listOf(hotspot))
        assertFalse(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = hotspotSig,
                candidates = listOf(hotspot),
                activeIfName = "ap0",
                activeLocalIp = "192.168.43.1",
                isCellularEvent = true,
            )
        )

        // Cellular toggle while active USB tether interface and IP remain valid -> ignore
        val usbSig = NetworkSelector.computeInterfaceSignature(listOf(usb))
        assertFalse(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = usbSig,
                candidates = listOf(usb),
                activeIfName = "rndis0",
                activeLocalIp = "192.168.42.129",
                isCellularEvent = true,
            )
        )

        // If signature changed due to adapter churn, emit even on a cellular event
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = prevSig,
                candidates = listOf(wifi, usb),
                activeIfName = "wlan0",
                activeLocalIp = "192.168.1.10",
                isCellularEvent = true,
            )
        )

        // If active LAN IP changed, emit even if triggered alongside a cellular event
        val wifiNewIp = wifi.copy(localAddress = "192.168.1.25")
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = prevSig,
                candidates = listOf(wifiNewIp),
                activeIfName = "wlan0",
                activeLocalIp = "192.168.1.10",
                isCellularEvent = true,
            )
        )

        // Non-cellular LAN change emits normally
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = prevSig,
                candidates = listOf(wifiNewIp),
                activeIfName = "wlan0",
                activeLocalIp = "192.168.1.10",
                isCellularEvent = false,
            )
        )
    }

    @Test
    fun computeInterfaceSignature_detectsSameIpWifiSwitchViaHandleGatewayClassAndWifiHandles() {
        val baseWifi = NetworkInterfaceCandidate(
            name = "wlan0",
            localAddress = "192.168.1.10",
            prefixLength = 24,
            isWifiClient = true,
            networkHandle = 1001L,
            gatewayAddress = "192.168.1.1",
        )
        val baseSig = NetworkSelector.computeInterfaceSignature(listOf(baseWifi), setOf(1001L))

        // Same IP/prefix, different network handle -> must emit
        val diffHandle = baseWifi.copy(networkHandle = 2002L)
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = baseSig,
                candidates = listOf(diffHandle),
                wifiNetworkHandles = setOf(2002L),
            )
        )

        // Same IP/prefix/handle, different gateway -> must emit
        val diffGateway = baseWifi.copy(gatewayAddress = "192.168.1.254")
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = baseSig,
                candidates = listOf(diffGateway),
                wifiNetworkHandles = setOf(1001L),
            )
        )

        // Same IP/prefix/handle/gateway, wifi -> hotspot classification change -> must emit
        val asHotspot = baseWifi.copy(isWifiClient = false, isHotspot = true)
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = baseSig,
                candidates = listOf(asHotspot),
                wifiNetworkHandles = setOf(1001L),
            )
        )

        // Same candidate fields, different wifiNetworkHandles set -> must emit
        assertTrue(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = baseSig,
                candidates = listOf(baseWifi),
                wifiNetworkHandles = setOf(1001L, 3003L),
            )
        )

        // Identical candidate + wifiNetworkHandles -> cellular event suppressed
        assertFalse(
            NetworkSelector.shouldEmitNetworkChanged(
                previousSig = baseSig,
                candidates = listOf(baseWifi),
                isCellularEvent = true,
                wifiNetworkHandles = setOf(1001L),
            )
        )
    }
}
