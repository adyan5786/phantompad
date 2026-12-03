package io.github.adyan5786.phantompad.core.time

fun interface ScheduledTask {
    fun cancel()
}

interface IClock {
    fun nowNs(): Long

    fun schedule(delayNs: Long, callback: Runnable): ScheduledTask
}
