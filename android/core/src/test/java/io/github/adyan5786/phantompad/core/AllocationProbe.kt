package io.github.adyan5786.phantompad.core

import org.junit.Assert.fail
import java.lang.management.ManagementFactory

object AllocationProbe {
    inline fun minAllocatedBytes(
        warmup: Int = 20_000,
        rounds: Int = 5,
        iterations: Int = 2_000,
        block: () -> Unit,
    ): Long {
        val mxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        if (mxBean == null || !mxBean.isThreadAllocatedMemorySupported) {
            fail("com.sun.management.ThreadMXBean thread allocated memory counter is not supported on this JVM.")
            return -1L
        }
        if (!mxBean.isThreadAllocatedMemoryEnabled) {
            mxBean.isThreadAllocatedMemoryEnabled = true
        }
        require(warmup >= 0) { "warmup must be >= 0" }
        require(rounds > 0) { "rounds must be > 0" }
        require(iterations > 0) { "iterations must be > 0" }

        for (i in 0 until warmup) {
            block()
        }

        var minBytes = Long.MAX_VALUE
        for (r in 0 until rounds) {
            val before = mxBean.currentThreadAllocatedBytes
            for (i in 0 until iterations) {
                block()
            }
            val delta = mxBean.currentThreadAllocatedBytes - before
            if (delta < minBytes) {
                minBytes = delta
            }
        }
        return minBytes
    }
}
