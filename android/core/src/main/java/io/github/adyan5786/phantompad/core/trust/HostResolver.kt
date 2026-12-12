package io.github.adyan5786.phantompad.core.trust

sealed class HostResolution {
    data class Resolved(val host: PairedHostRecord) : HostResolution()
    data class NeedsPicker(val candidates: List<PairedHostRecord>) : HostResolution()
    data class Revoked(val host: PairedHostRecord) : HostResolution()
    object NotPaired : HostResolution()
    object UnknownHost : HostResolution()
}

/** Chooses which paired host to run Noise IK against. Addresses are never consulted. */
object HostResolver {
    const val WRONG_HOST_MESSAGE = "This is not the host you paired with"
    const val NOT_PAIRED_MESSAGE = "No paired host. Tap Pair Host first."
    const val REVOKED_MESSAGE = "Host key is revoked. Pair again."
    const val PICK_HOST_MESSAGE = "Choose which paired host to connect to."
    const val UNKNOWN_HOST_MESSAGE = "A host answered that you have not paired with. Pair it first."

    fun resolve(
        hosts: List<PairedHostRecord>,
        discoveredHostId: String?,
        pickedHostId: String?,
    ): HostResolution {
        val active = hosts.filter { !it.revoked }
        if (discoveredHostId != null) {
            val match = hosts.firstOrNull { it.hostId == discoveredHostId }
                ?: return if (active.isEmpty()) HostResolution.NotPaired else HostResolution.UnknownHost
            return if (match.revoked) HostResolution.Revoked(match) else HostResolution.Resolved(match)
        }
        if (pickedHostId != null) {
            val match = hosts.firstOrNull { it.hostId == pickedHostId }
            if (match != null) {
                return if (match.revoked) HostResolution.Revoked(match) else HostResolution.Resolved(match)
            }
            return if (active.isEmpty()) HostResolution.NotPaired else HostResolution.NeedsPicker(active)
        }
        return when (active.size) {
            0 -> if (hosts.isEmpty()) HostResolution.NotPaired else HostResolution.Revoked(hosts.first())
            1 -> HostResolution.Resolved(active[0])
            else -> HostResolution.NeedsPicker(active)
        }
    }
}
