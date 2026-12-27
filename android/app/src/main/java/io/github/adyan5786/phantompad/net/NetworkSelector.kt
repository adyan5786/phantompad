package io.github.adyan5786.phantompad.net

import io.github.adyan5786.phantompad.core.trust.LinkKind

enum class InterfaceLabel(val displayName: String) {
    WIFI("wifi"),
    HOTSPOT("hotspot"),
    USB("usb"),
    BT("bt"),
    OTHER("other"),
}

enum class SocketBindMode {
    WIFI_NETWORK,
    INTERFACE_ADDRESS,
}

data class NetworkInterfaceCandidate(
    val name: String,
    val localAddress: String,
    val prefixLength: Int,
    val broadcastAddress: String? = null,
    val isUp: Boolean = true,
    val isLoopback: Boolean = false,
    val isWifiClient: Boolean = false,
    val isHotspot: Boolean = false,
    val isUsbTether: Boolean = false,
    val isBtPan: Boolean = false,
    val isCellular: Boolean = false,
    val networkHandle: Long? = null,
    val gatewayAddress: String? = null,
)

data class SelectedInterface(
    val candidate: NetworkInterfaceCandidate,
    val label: InterfaceLabel,
    val bindMode: SocketBindMode,
    val matchedSubnet: Boolean,
)

object NetworkSelector {
    const val API_LOCAL_NETWORK_PERMISSION: Int = 37
    const val PERMISSION_ACCESS_LOCAL_NETWORK: String = "android.permission.ACCESS_LOCAL_NETWORK"

    fun filterEligible(candidates: List<NetworkInterfaceCandidate>): List<NetworkInterfaceCandidate> {
        return candidates.filter { c ->
            c.isUp &&
                !c.isLoopback &&
                !c.isCellular &&
                !isCellularInterfaceName(c.name) &&
                c.prefixLength in 1..32 &&
                isPrivateIpv4(c.localAddress)
        }
    }

    fun isCellularInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("rmnet") ||
            lower.startsWith("ccmni") ||
            lower.startsWith("pdp") ||
            lower.startsWith("wwan") ||
            lower.startsWith("clat") ||
            lower.startsWith("v4-rmnet") ||
            lower.startsWith("v4-ccmni")
    }

    fun computeInterfaceSignature(
        candidates: List<NetworkInterfaceCandidate>,
        wifiNetworkHandles: Set<Long> = emptySet(),
    ): List<String> {
        val entries = candidates.map { c ->
            val label = labelForDisplay(c).name
            val kindFlags = "w=${if (c.isWifiClient) 1 else 0},h=${if (c.isHotspot) 1 else 0}"
            val handle = c.networkHandle?.toString() ?: ""
            val gw = c.gatewayAddress ?: ""
            "${c.name}:${c.localAddress}/${c.prefixLength}:$label:$kindFlags:nh=$handle:gw=$gw"
        }.toMutableList()
        if (wifiNetworkHandles.isNotEmpty()) {
            val handles = wifiNetworkHandles.sorted().joinToString(",")
            entries.add("wifiHandles:$handles")
        }
        return entries.sorted()
    }

    fun isActiveInterfaceStillValid(
        activeIfName: String?,
        activeLocalIp: String?,
        candidates: List<NetworkInterfaceCandidate>,
    ): Boolean {
        if (activeIfName.isNullOrEmpty() || activeLocalIp.isNullOrEmpty()) return false
        return filterEligible(candidates).any { c ->
            c.name == activeIfName && c.localAddress == activeLocalIp
        }
    }

    fun shouldEmitNetworkChanged(
        previousSig: List<String>?,
        candidates: List<NetworkInterfaceCandidate>,
        activeIfName: String? = null,
        activeLocalIp: String? = null,
        isCellularEvent: Boolean = false,
        wifiNetworkHandles: Set<Long> = emptySet(),
    ): Boolean {
        val currentSig = computeInterfaceSignature(candidates, wifiNetworkHandles)
        if (previousSig == currentSig) {
            return false
        }
        if (isCellularEvent && currentSig == previousSig) {
            return false
        }
        return true
    }

    fun selectForTarget(
        candidates: List<NetworkInterfaceCandidate>,
        targetHostIp: String?,
    ): SelectedInterface? {
        val eligible = filterEligible(candidates)
        if (eligible.isEmpty()) return null

        val targetInt = targetHostIp?.let(::parseIpv4ToInt)
        if (targetInt != null) {
            val subnetMatches = eligible.filter { c ->
                val localInt = parseIpv4ToInt(c.localAddress) ?: return@filter false
                subnetContains(localInt, c.prefixLength, targetInt)
            }
            if (subnetMatches.isNotEmpty()) {
                val best = subnetMatches.sortedWith(
                    compareByDescending<NetworkInterfaceCandidate> { it.prefixLength }
                        .thenBy { preferenceRank(it) }
                ).first()
                return SelectedInterface(
                    candidate = best,
                    label = labelForDisplay(best),
                    bindMode = bindModeFor(best),
                    matchedSubnet = true,
                )
            }
        }

        val fallback = eligible.sortedWith(
            compareBy<NetworkInterfaceCandidate> { preferenceRank(it) }
                .thenByDescending { it.prefixLength }
        ).first()
        return SelectedInterface(
            candidate = fallback,
            label = labelForDisplay(fallback),
            bindMode = bindModeFor(fallback),
            matchedSubnet = false,
        )
    }

    fun isUsbInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("rndis") || lower.startsWith("usb") || lower.startsWith("ncm")
    }

    fun isBluetoothInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("bt-pan") ||
            lower.startsWith("bnep") ||
            (lower.startsWith("pan") && lower.length <= 5)
    }

    fun isHotspotInterfaceName(name: String, isWifiClient: Boolean = false): Boolean {
        if (isWifiClient || isUsbInterfaceName(name) || isBluetoothInterfaceName(name)) return false
        val lower = name.lowercase()
        return lower.startsWith("swlan") ||
            lower.startsWith("ap") ||
            lower.contains("softap") ||
            (lower.startsWith("wlan") && lower != "wlan0") ||
            (lower.startsWith("wl") && !lower.startsWith("wlan"))
    }

    fun labelForDisplay(candidate: NetworkInterfaceCandidate): InterfaceLabel {
        if (candidate.isUsbTether) return InterfaceLabel.USB
        if (candidate.isBtPan) return InterfaceLabel.BT
        if (candidate.isHotspot) return InterfaceLabel.HOTSPOT
        if (candidate.isWifiClient) return InterfaceLabel.WIFI

        val name = candidate.name
        val lower = name.lowercase()
        return when {
            isUsbInterfaceName(name) -> InterfaceLabel.USB
            isBluetoothInterfaceName(name) -> InterfaceLabel.BT
            isHotspotInterfaceName(name, candidate.isWifiClient) -> InterfaceLabel.HOTSPOT
            lower.startsWith("wlan") || lower.contains("wifi") -> InterfaceLabel.WIFI
            else -> InterfaceLabel.OTHER
        }
    }

    fun linkKindFor(label: InterfaceLabel?): LinkKind = when (label) {
        InterfaceLabel.USB -> LinkKind.USB
        InterfaceLabel.HOTSPOT -> LinkKind.HOTSPOT
        InterfaceLabel.BT -> LinkKind.BLUETOOTH
        else -> LinkKind.WIFI
    }

    fun linkKindOrNullFor(label: InterfaceLabel?): LinkKind? = when (label) {
        InterfaceLabel.USB -> LinkKind.USB
        InterfaceLabel.HOTSPOT -> LinkKind.HOTSPOT
        InterfaceLabel.WIFI -> LinkKind.WIFI
        InterfaceLabel.BT -> LinkKind.BLUETOOTH
        InterfaceLabel.OTHER, null -> null
    }

    fun transportRank(kind: LinkKind?): Int = when (kind) {
        LinkKind.USB -> 0
        LinkKind.WIFI, LinkKind.HOTSPOT -> 1
        LinkKind.BLUETOOTH -> 2
        null -> 3
    }

    fun bindModeFor(candidate: NetworkInterfaceCandidate): SocketBindMode {
        return if (candidate.isWifiClient && !candidate.isHotspot && !candidate.isUsbTether) {
            SocketBindMode.WIFI_NETWORK
        } else {
            SocketBindMode.INTERFACE_ADDRESS
        }
    }

    fun diagnoseNoResponseError(
        defaultMessage: String,
        sdkInt: Int,
        hasLocalNetworkPermission: Boolean,
        framesSent: Long,
        framesReceived: Long,
    ): String {
        if (sdkInt >= API_LOCAL_NETWORK_PERMISSION &&
            !hasLocalNetworkPermission &&
            framesSent > 0L &&
            framesReceived == 0L
        ) {
            return "No response from host. Local network permission (ACCESS_LOCAL_NETWORK) is missing."
        }
        return defaultMessage
    }

    fun isPrivateIpv4(ip: String): Boolean {
        val value = parseIpv4ToInt(ip) ?: return false
        val b0 = (value ushr 24) and 0xFF
        val b1 = (value ushr 16) and 0xFF
        return when {
            b0 == 10 -> true
            b0 == 172 && b1 in 16..31 -> true
            b0 == 192 && b1 == 168 -> true
            else -> false
        }
    }

    fun subnetContains(localIpInt: Int, prefixLength: Int, targetIpInt: Int): Boolean {
        if (prefixLength !in 1..32) return false
        val mask = (-1L shl (32 - prefixLength)).toInt()
        return (localIpInt and mask) == (targetIpInt and mask)
    }

    fun parseIpv4ToInt(ip: String): Int? {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('.')
        if (parts.size != 4) return null
        var result = 0
        for (part in parts) {
            if (part.isEmpty() || part.length > 3) return null
            val num = part.toIntOrNull() ?: return null
            if (num !in 0..255) return null
            result = (result shl 8) or num
        }
        return result
    }

    private fun preferenceRank(candidate: NetworkInterfaceCandidate): Int {
        return when {
            candidate.isWifiClient -> 0
            candidate.isHotspot -> 1
            candidate.isUsbTether -> 2
            candidate.isBtPan -> 3
            else -> 4
        }
    }
}
