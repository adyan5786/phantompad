package io.github.adyan5786.phantompad.core.time

class FakeClock(initialNs: Long = 0L) : IClock {
    private val active = ArrayList<ScheduledItem>()
    private val pool = ArrayDeque<ScheduledItem>()
    private var nowNs: Long = initialNs
    private var nextSequence: Long = 0L

    var callbackInvocations: Long = 0L
        private set

    val pendingCount: Int
        get() {
            var count = 0
            for (i in 0 until active.size) {
                if (!active[i].cancelled) count++
            }
            return count
        }

    override fun nowNs(): Long = nowNs

    override fun schedule(delayNs: Long, callback: Runnable): ScheduledTask {
        val clamped = if (delayNs < 0L) 0L else delayNs
        val item = if (pool.isNotEmpty()) pool.removeLast() else ScheduledItem()
        item.dueNs = nowNs + clamped
        item.sequence = nextSequence++
        item.callback = callback
        item.cancelled = false
        active.add(item)
        return item
    }

    fun advanceMs(deltaMs: Long) {
        advanceNs(deltaMs * 1_000_000L)
    }

    fun advanceNs(deltaNs: Long) {
        require(deltaNs >= 0L) { "Cannot advance backwards: $deltaNs" }
        val target = nowNs + deltaNs
        while (true) {
            var nextIdx = -1
            var nextItem: ScheduledItem? = null
            var i = 0
            while (i < active.size) {
                val candidate = active[i]
                if (candidate.cancelled) {
                    removeAndRecycle(i)
                    continue
                }
                if (candidate.dueNs <= target) {
                    if (nextItem == null ||
                        candidate.dueNs < nextItem.dueNs ||
                        (candidate.dueNs == nextItem.dueNs && candidate.sequence < nextItem.sequence)
                    ) {
                        nextItem = candidate
                        nextIdx = i
                    }
                }
                i++
            }
            if (nextItem == null) break

            val cb = nextItem.callback!!
            removeAndRecycle(nextIdx)
            nowNs = nextItem.dueNs
            callbackInvocations++
            cb.run()
        }
        nowNs = target
    }

    private fun removeAndRecycle(index: Int) {
        val last = active.size - 1
        val removed = active[index]
        if (index != last) {
            active[index] = active[last]
        }
        active.removeAt(last)
        removed.callback = null
        removed.cancelled = true
        pool.addLast(removed)
    }

    private class ScheduledItem : ScheduledTask {
        var dueNs: Long = 0L
        var sequence: Long = 0L
        var callback: Runnable? = null
        var cancelled: Boolean = false

        override fun cancel() {
            cancelled = true
        }
    }
}
