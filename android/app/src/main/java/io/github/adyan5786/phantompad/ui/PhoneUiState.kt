package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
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
    LinkKind.USB -> "USB"
    LinkKind.HOTSPOT -> "Hotspot"
    LinkKind.WIFI -> "Wi-Fi"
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
        when (v.label) {
            "START" -> startRect = r
            "BACK" -> backRect = r
            "GYRO" -> gyroRect = r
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
