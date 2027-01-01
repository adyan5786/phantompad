package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.net.NetworkSelector
import kotlin.math.max

enum class PhoneTab {
    CONNECT,
    LAYOUTS,
    SETTINGS,
}

data class PrimaryPcSummary(
    val hostId: String?,
    val name: String,
    val lastConnectionInfo: String,
    val endpointHint: String?,
    val hasPairedPc: Boolean,
    val pairedCount: Int,
)

fun formatLinkKindLabel(kind: LinkKind): String = when (kind) {
    LinkKind.USB -> "USB tethering"
    LinkKind.HOTSPOT -> "Wi-Fi hotspot"
    LinkKind.WIFI -> "Wi-Fi"
    LinkKind.BLUETOOTH -> "Bluetooth tethering"
}

fun formatTransportDisplayLabel(kind: LinkKind?): String = when (kind) {
    LinkKind.USB -> "USB tethering"
    LinkKind.HOTSPOT -> "Wi-Fi hotspot"
    LinkKind.WIFI -> "Wi-Fi"
    LinkKind.BLUETOOTH -> "Bluetooth tethering"
    null -> "Local network"
}

fun formatFoundHostMessage(
    hostName: String,
    linkKind: LinkKind?,
): String = when (linkKind) {
    LinkKind.USB -> "Found $hostName over USB tethering"
    LinkKind.WIFI -> "Found $hostName over Wi-Fi"
    LinkKind.HOTSPOT -> "Found $hostName over Wi-Fi hotspot"
    LinkKind.BLUETOOTH -> "Found $hostName over Bluetooth tethering"
    null -> "Found $hostName"
}

class DiscoveryScanGuard {
    private val gate = Any()
    private var generation: Long = 0L
    private var inFlightGeneration: Long? = null

    fun tryStart(): Long? = synchronized(gate) {
        if (inFlightGeneration != null) return null
        val gen = ++generation
        inFlightGeneration = gen
        gen
    }

    fun shouldAcceptResult(gen: Long): Boolean = synchronized(gate) {
        if (inFlightGeneration != gen) return false
        inFlightGeneration = null
        true
    }

    fun cancel() = synchronized(gate) {
        generation++
        inFlightGeneration = null
    }
}

fun upsertAndSortPairingHosts(
    existing: List<DiscoveredPairingHost>,
    incoming: DiscoveredPairingHost,
): List<DiscoveredPairingHost> {
    val updated = existing.filterNot { it.hostId == incoming.hostId && it.endpoint == incoming.endpoint } + incoming
    return updated.sortedWith(
        compareBy<DiscoveredPairingHost> { NetworkSelector.transportRank(it.linkKind) }
            .thenBy { it.hostName }
            .thenBy { it.endpoint },
    )
}

fun formatHostConnectionInfo(
    host: PairedHostRecord,
    activeEndpoint: String? = null,
): String {
    val trimmedActive = activeEndpoint?.trim()?.takeIf { it.isNotEmpty() }
    if (trimmedActive != null) {
        val matchedKind = LinkKind.entries.firstOrNull { host.lastAddresses[it] == trimmedActive }
        if (matchedKind != null) {
            return "${formatLinkKindLabel(matchedKind)} · $trimmedActive"
        }
    }
    val preferredOrder = LinkKind.entries
    for (kind in preferredOrder) {
        val addr = host.lastAddresses[kind]
        if (!addr.isNullOrBlank()) {
            return "${formatLinkKindLabel(kind)} · $addr"
        }
    }
    return "ID: ${host.hostId.take(8)}"
}

fun PairedHostRecord.withActiveEndpoint(kind: LinkKind, endpoint: String): PairedHostRecord {
    val trimmed = endpoint.trim()
    if (trimmed.isEmpty()) return this
    return copy(lastAddresses = mapOf(kind to trimmed))
}

fun resolvePrimaryPc(
    pairedHosts: List<PairedHostRecord>,
    hostInput: String,
    selectedHostId: String? = null,
): PrimaryPcSummary {
    val activeHosts = pairedHosts.filter { !it.revoked }
    val trimmedInput = hostInput.trim()
    if (activeHosts.isEmpty()) {
        return PrimaryPcSummary(
            hostId = null,
            name = "No PC paired",
            lastConnectionInfo = if (trimmedInput.isNotEmpty()) trimmedInput else "Pair a PC to get started",
            endpointHint = trimmedInput.takeIf { it.isNotEmpty() },
            hasPairedPc = false,
            pairedCount = 0,
        )
    }

    val matched = selectedHostId?.let { id ->
        activeHosts.firstOrNull { it.hostId == id }
    } ?: activeHosts.firstOrNull { host ->
        trimmedInput.isNotEmpty() && host.addressHints().any { it == trimmedInput }
    } ?: activeHosts.first()

    val baseInfo = formatHostConnectionInfo(matched, hostInput)
    val info = if (activeHosts.size > 1) {
        "$baseInfo · +${activeHosts.size - 1} more"
    } else {
        baseInfo
    }

    return PrimaryPcSummary(
        hostId = matched.hostId,
        name = matched.name,
        lastConnectionInfo = info,
        endpointHint = matched.addressHints().firstOrNull() ?: trimmedInput.takeIf { it.isNotEmpty() },
        hasPairedPc = true,
        pairedCount = activeHosts.size,
    )
}

enum class ConnectConnectionState {
    UNPAIRED,
    PAIRED_IDLE,
    CONNECTING,
    CONNECTED,
    ERROR,
}

enum class ConnectStatusTone {
    NEUTRAL,
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

fun formatLastConnectedLine(
    lastConnectedAtMs: Long,
    linkKind: LinkKind?,
    nowMs: Long,
): String {
    val elapsedMs = (nowMs - lastConnectedAtMs).coerceAtLeast(0L)
    val timeAgo = when {
        elapsedMs < 60_000L -> "just now"
        elapsedMs < 3_600_000L -> "${elapsedMs / 60_000L}m ago"
        elapsedMs < 86_400_000L -> "${elapsedMs / 3_600_000L}h ago"
        else -> "${elapsedMs / 86_400_000L}d ago"
    }
    val medium = when (linkKind) {
        LinkKind.USB -> "USB tethering"
        LinkKind.WIFI -> "Wi-Fi"
        LinkKind.HOTSPOT -> "Wi-Fi hotspot"
        LinkKind.BLUETOOTH -> "Bluetooth tethering"
        null -> return "Last connected $timeAgo"
    }
    return "Last connected $timeAgo over $medium"
}

data class ConnectTabUiState(
    val connectionState: ConnectConnectionState,
    val title: String,
    val subtitle: String? = null,
    val statusLine: String,
    val statusTone: ConnectStatusTone,
    val primaryActionLabel: String,
    val primaryActionOpensPairing: Boolean,
    val primaryActionEnabled: Boolean,
    val showSecondaryActions: Boolean,
    val showFirstRunGuide: Boolean,
    val showConnectButton: Boolean,
    val showMotionCompanionButton: Boolean = false,
    val addressPlaceholder: String = ADDRESS_HINT,
) {
    companion object {
        const val ADDRESS_HINT = "for example 192.168.1.20:45821"
    }
}

fun resolveConnectTabState(
    pairedHosts: List<PairedHostRecord>,
    hostInput: String,
    selectedHostId: String? = null,
    isConnecting: Boolean = false,
    isDiscovering: Boolean = false,
    isConnected: Boolean = false,
    errorMessage: String? = null,
    statusMessage: String? = null,
    lastConnectedAtMs: Long? = null,
    lastConnectedLinkKind: LinkKind? = null,
    nowMs: Long = 0L,
): ConnectTabUiState {
    val primaryPc = resolvePrimaryPc(pairedHosts, hostInput, selectedHostId)
    val trimmedError = errorMessage?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedStatus = statusMessage?.trim()?.takeIf { it.isNotEmpty() }

    if (!primaryPc.hasPairedPc) {
        val state = if (trimmedError != null) ConnectConnectionState.ERROR else ConnectConnectionState.UNPAIRED
        return ConnectTabUiState(
            connectionState = state,
            title = primaryPc.name,
            statusLine = trimmedError ?: trimmedStatus ?: "Pair a PC to get started",
            statusTone = if (trimmedError != null) ConnectStatusTone.ERROR else ConnectStatusTone.NEUTRAL,
            primaryActionLabel = "Pair a new PC",
            primaryActionOpensPairing = true,
            primaryActionEnabled = !isConnecting && !isDiscovering,
            showSecondaryActions = false,
            showFirstRunGuide = true,
            showConnectButton = false,
            showMotionCompanionButton = false,
        )
    }

    val state = when {
        trimmedError != null -> ConnectConnectionState.ERROR
        isConnected -> ConnectConnectionState.CONNECTED
        isConnecting -> ConnectConnectionState.CONNECTING
        else -> ConnectConnectionState.PAIRED_IDLE
    }
    val (statusLine, statusTone) = when (state) {
        ConnectConnectionState.ERROR -> trimmedError!! to ConnectStatusTone.ERROR
        ConnectConnectionState.CONNECTED -> "Connected" to ConnectStatusTone.SUCCESS
        ConnectConnectionState.CONNECTING -> "Connecting..." to ConnectStatusTone.INFO
        ConnectConnectionState.PAIRED_IDLE -> {
            if (trimmedStatus != null) {
                val tone = when {
                    trimmedStatus.startsWith("Paired", ignoreCase = true) ||
                        trimmedStatus.startsWith("Found", ignoreCase = true) -> ConnectStatusTone.SUCCESS
                    trimmedStatus.startsWith("Disconnected", ignoreCase = true) ||
                        trimmedStatus.startsWith("Paused", ignoreCase = true) -> ConnectStatusTone.WARNING
                    else -> ConnectStatusTone.INFO
                }
                trimmedStatus to tone
            } else {
                "Ready to connect" to ConnectStatusTone.NEUTRAL
            }
        }
        ConnectConnectionState.UNPAIRED -> "Pair a PC to get started" to ConnectStatusTone.NEUTRAL
    }
    val subtitle = if (lastConnectedAtMs != null && lastConnectedAtMs > 0L) {
        formatLastConnectedLine(lastConnectedAtMs, lastConnectedLinkKind, nowMs)
    } else {
        primaryPc.lastConnectionInfo
    }

    return ConnectTabUiState(
        connectionState = state,
        title = primaryPc.name,
        subtitle = subtitle,
        statusLine = statusLine,
        statusTone = statusTone,
        primaryActionLabel = if (isConnecting) "Connecting..." else "Connect",
        primaryActionOpensPairing = false,
        primaryActionEnabled = !isConnecting && !isDiscovering && hostInput.isNotBlank(),
        showSecondaryActions = true,
        showFirstRunGuide = false,
        showConnectButton = true,
        showMotionCompanionButton = true,
    )
}

data class DeveloperUnlockState(
    val tapCount: Int = 0,
    val unlocked: Boolean = false,
) {
    fun onVersionTap(): DeveloperUnlockState {
        if (unlocked) return this
        val next = tapCount + 1
        return if (next >= REQUIRED_TAPS) {
            DeveloperUnlockState(tapCount = REQUIRED_TAPS, unlocked = true)
        } else {
            copy(tapCount = next)
        }
    }

    fun lock(): DeveloperUnlockState = DeveloperUnlockState(tapCount = 0, unlocked = false)

    fun remainingTaps(): Int = (REQUIRED_TAPS - tapCount).coerceAtLeast(0)

    fun hintText(): String? = when {
        unlocked -> "Developer options unlocked"
        tapCount >= HINT_THRESHOLD_TAPS -> "${remainingTaps()} more taps for developer options"
        else -> null
    }

    companion object {
        const val REQUIRED_TAPS = 7
        const val HINT_THRESHOLD_TAPS = 3
    }
}

data class ForgetPcConfirmation(
    val pendingHost: PairedHostRecord? = null,
) {
    fun requestForget(host: PairedHostRecord): ForgetPcConfirmation = copy(pendingHost = host)

    fun dismiss(): ForgetPcConfirmation = copy(pendingHost = null)

    fun confirm(): Pair<ForgetPcConfirmation, String?> = copy(pendingHost = null) to pendingHost?.hostId
}

data class ControllerTelemetryHudState(
    val devOptionsUnlocked: Boolean = false,
) {
    val showDeveloperControls: Boolean
        get() = devOptionsUnlocked
}

data class TelemetryHudPlacement(
    val centerX: Float,
    val topY: Float,
    val maxWidthPx: Float,
)

fun computeTelemetryHudPlacement(
    layout: ControllerWidgetLayout,
    densityPx: Float,
): TelemetryHudPlacement {
    val safe = layout.safeBounds
    if (safe.width <= 0f || safe.height <= 0f) {
        return TelemetryHudPlacement(centerX = 0f, topY = 0f, maxWidthPx = 0f)
    }
    val gapPx = 6f * densityPx.coerceAtLeast(1f)
    var startRect: RectZone? = null
    var backRect: RectZone? = null
    var gyroRect: RectZone? = null

    for (v in layout.visuals) {
        val r = v.shape as? RectZone ?: continue
        when {
            v.buttonMask == PadButtons.START -> startRect = r
            v.buttonMask == PadButtons.BACK -> backRect = r
            v.isGyroControl -> gyroRect = r
        }
    }

    if (gyroRect != null && startRect != null && backRect != null) {
        val leftBound = minOf(startRect.right, backRect.right) + gapPx
        val rightBound = maxOf(startRect.left, backRect.left) - gapPx
        val span = (rightBound - leftBound).coerceAtLeast(0f)
        return TelemetryHudPlacement(
            centerX = (leftBound + rightBound) * 0.5f,
            topY = gyroRect.bottom + gapPx,
            maxWidthPx = span,
        )
    }

    val topAnchorBottom = max(
        backRect?.bottom ?: safe.top,
        startRect?.bottom ?: safe.top,
    )
    return TelemetryHudPlacement(
        centerX = (safe.left + safe.right) * 0.5f,
        topY = topAnchorBottom + gapPx,
        maxWidthPx = (safe.width * 0.52f).coerceAtLeast(0f),
    )
}

/**
 * Maps each known layout id to the friendly names of non-revoked paired hosts
 * that last used it. Deleted/unknown layouts and revoked hosts are skipped.
 */
fun buildLastUsedHostsByLayoutId(
    pairedHosts: List<PairedHostRecord>,
    prefEntries: Map<String, *>,
    knownLayoutIds: Set<String>,
    prefKeyPrefix: String = "last_layout_host_",
): Map<String, List<String>> {
    val activeHosts = pairedHosts.filter { !it.revoked }
    if (activeHosts.isEmpty()) return emptyMap()
    val result = LinkedHashMap<String, MutableList<String>>()
    for (host in activeHosts) {
        val layoutId = prefEntries["$prefKeyPrefix${host.hostId}"] as? String ?: continue
        if (layoutId !in knownLayoutIds) continue
        val friendlyName = host.name.trim().ifEmpty { "PC" }
        result.getOrPut(layoutId) { mutableListOf() }.add(friendlyName)
    }
    return result
}

fun formatLastUsedOnHosts(hostNames: List<String>): String? {
    if (hostNames.isEmpty()) return null
    return "Last used on ${hostNames.joinToString(", ")}"
}
