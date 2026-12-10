package io.github.adyan5786.phantompad.core.session

/**
 * 64-entry anti-replay sliding window over strictly positive 64-bit frame counters.
 */
class ReplayWindow {
    var highestCounter: Long = 0L
        private set

    private var bitmap: Long = 0L

    fun canAccept(counter: Long): Boolean {
        if (counter == 0L || counter == -1L) {
            return false
        }

        val c = counter.toULong()
        val h = highestCounter.toULong()
        if (h == 0uL || c > h) {
            return true
        }

        val diff = h - c
        if (diff >= SIZE.toULong()) {
            return false
        }

        return (bitmap and (1L shl diff.toInt())) == 0L
    }

    fun markAccepted(counter: Long) {
        if (counter == 0L || counter == -1L) {
            return
        }

        val c = counter.toULong()
        val h = highestCounter.toULong()
        if (c > h) {
            val shift = c - h
            bitmap = if (shift >= SIZE.toULong()) 1L else ((bitmap shl shift.toInt()) or 1L)
            highestCounter = counter
            return
        }

        val diff = h - c
        if (diff < SIZE.toULong()) {
            bitmap = bitmap or (1L shl diff.toInt())
        }
    }

    companion object {
        const val SIZE: Int = 64
    }
}
