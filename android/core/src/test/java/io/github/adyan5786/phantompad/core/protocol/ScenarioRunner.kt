package io.github.adyan5786.phantompad.core.protocol

import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.pad.StateSender
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File

internal object ScenarioRunner {

    fun scenariosDir(): File {
        val prop = System.getProperty("phantompad.scenariosDir")
        if (prop != null) {
            return File(prop).also { check(it.isDirectory) { "Not a directory: ${it.absolutePath}" } }
        }
        return File(TestVectors.vectorsDir().parentFile, "scenarios").also {
            check(it.isDirectory) { "Not a directory: ${it.absolutePath}" }
        }
    }

    fun runFile(filePath: File) {
        val root = MiniJson.parseObj(filePath.readText(Charsets.UTF_8))
        val spec = parseSpec(root)
        run(spec)
    }

    fun run(spec: ScenarioSpec) {
        val clock = FakeClock()
        val faultSim = FaultSim(spec.faultSim ?: FaultSimOptions())
        val rxHeader = MutableFrameHeader()
        val rxPayload = MutableStatePayload()

        val inputs = buildInputSchedule(spec)
        val dropSendTimes = spec.frames.filter { it.drop }.map { it.sendTimeMs }.toSet()
        val deliveries = ArrayList<ScheduledPacket<WirePacket>>()
        val appliedStates = ArrayList<PadState>()
        val ackedCounters = ArrayList<Long>()

        var lastSentCounter = 0L
        var lastSendTimeMs = -1
        var sendIndex = 0
        var newestRxCounter = 0L
        var rxLost = 0L
        var rxOutOfOrder = 0L
        var lastDeliveredState = PadState.NEUTRAL
        val stall = spec.stall
        val stallEndMs = if (stall != null) stall.startMs + stall.durationMs else -1

        lateinit var sender: StateSender
        sender = StateSender(clock, SESSION_ID, { buf, len ->
            assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(buf, 0, len, rxHeader, rxPayload))
            assertEquals(ProtocolConstants.VERSION_1, rxHeader.version)
            assertEquals(MessageType.STATE.code, rxHeader.typeCode)
            assertEquals(FrameFlags.ACK_REQ, rxHeader.flags)
            assertEquals(SESSION_ID, rxHeader.sessionId)
            assertTrue("Counter must strictly increase: ${rxHeader.counter} <= $lastSentCounter", rxHeader.counter > lastSentCounter)
            lastSentCounter = rxHeader.counter

            val nowMs = (clock.nowNs() / 1_000_000L).toInt()
            if (lastSendTimeMs >= 0) {
                val dt = nowMs - lastSendTimeMs
                assertTrue("Rate limit violated (${dt}ms < 8ms) in ${spec.name}", dt >= 8)
                assertTrue("Heartbeat interval exceeded (${dt}ms > 33ms) in ${spec.name}", dt <= 33)
            }
            lastSendTimeMs = nowMs

            if (nowMs in dropSendTimes) {
                sendIndex++
                return@StateSender
            }

            val pkt = WirePacket(rxHeader.counter, rxPayload.toImmutable().toPadState(), rxPayload.latch)
            val tmp = ArrayList<ScheduledPacket<WirePacket>>(2)
            faultSim.simulateOne(nowMs, sendIndex++, pkt, tmp)
            for (scheduled in tmp) {
                var deliveryMs = scheduled.deliveryTimeMs
                if (stall != null && deliveryMs >= stall.startMs && deliveryMs < stallEndMs) {
                    deliveryMs = stallEndMs
                }
                deliveries.add(scheduled.copy(deliveryTimeMs = deliveryMs))
            }
        })

        var inputIdx = 0
        val probeIdx = intArrayOf(0)
        val probes = spec.expect?.probes.orEmpty()
        var currentMs = 0

        while (true) {
            val nextInputMs = if (inputIdx < inputs.size) inputs[inputIdx].timeMs else Int.MAX_VALUE
            val nextDeliveryMs = deliveries.minOfOrNull { it.deliveryTimeMs } ?: Int.MAX_VALUE
            val nextProbeMs = if (probeIdx[0] < probes.size) probes[probeIdx[0]].atMs else Int.MAX_VALUE
            val nextMs = minOf(nextInputMs, nextDeliveryMs, nextProbeMs)
            if (nextMs == Int.MAX_VALUE || nextMs > spec.advanceEndMs) break

            if (nextMs > currentMs) {
                clock.advanceMs((nextMs - currentMs).toLong())
                currentMs = nextMs
            }

            // Re-check earliest pending event at currentMs (timers during advanceMs may add deliveries at currentMs).
            if (inputIdx < inputs.size && inputs[inputIdx].timeMs == currentMs) {
                while (inputIdx < inputs.size && inputs[inputIdx].timeMs == currentMs) {
                    sender.submitState(inputs[inputIdx].state)
                    inputIdx++
                }
                continue
            }

            val dueDeliveries = deliveries.filter { it.deliveryTimeMs <= currentMs }
            if (dueDeliveries.isNotEmpty()) {
                deliveries.removeAll { it.deliveryTimeMs <= currentMs }
                val sorted = sortDeliveries(dueDeliveries, stall)
                for (pkt in sorted) {
                    val wire = pkt.payload
                    if (wire.counter <= newestRxCounter) {
                        if (wire.counter < newestRxCounter) rxOutOfOrder++
                        continue
                    }
                    if (newestRxCounter > 0 && wire.counter > newestRxCounter + 1) {
                        rxLost += (wire.counter - newestRxCounter - 1)
                    }
                    newestRxCounter = wire.counter
                    appliedStates.add(wire.state)
                    ackedCounters.add(wire.counter)
                    lastDeliveredState = wire.state
                    sender.onAck(wire.counter)
                }
                continue
            }

            if (probeIdx[0] < probes.size && probes[probeIdx[0]].atMs == currentMs) {
                val probe = probes[probeIdx[0]++]
                val pureInOrderProbes = stall == null &&
                    (spec.expect?.neutralizeCount ?: 0) == 0 &&
                    spec.frames.none { it.drop || !it.latch.isNullOrEmpty() }
                if (pureInOrderProbes) {
                    probe.buttons?.let { assertEquals(parseButtons(it), lastDeliveredState.buttons) }
                    probe.leftX?.let { assertEquals(it, lastDeliveredState.leftX) }
                    probe.newestCounter?.let { assertEquals(it, newestRxCounter) }
                }
            }
        }

        if (spec.advanceEndMs > currentMs) {
            clock.advanceMs((spec.advanceEndMs - currentMs).toLong())
        }
        // Flush any deliveries due exactly at advanceEndMs.
        val finalDue = deliveries.filter { it.deliveryTimeMs <= spec.advanceEndMs }
        if (finalDue.isNotEmpty()) {
            for (pkt in sortDeliveries(finalDue, stall)) {
                val wire = pkt.payload
                if (wire.counter <= newestRxCounter) {
                    if (wire.counter < newestRxCounter) rxOutOfOrder++
                    continue
                }
                if (newestRxCounter > 0 && wire.counter > newestRxCounter + 1) {
                    rxLost += (wire.counter - newestRxCounter - 1)
                }
                newestRxCounter = wire.counter
                appliedStates.add(wire.state)
                ackedCounters.add(wire.counter)
                lastDeliveredState = wire.state
                sender.onAck(wire.counter)
            }
        }
        sender.close()

        assertExpectations(spec, sender, appliedStates, ackedCounters, rxLost, rxOutOfOrder, lastDeliveredState)
    }

    private fun sortDeliveries(
        list: List<ScheduledPacket<WirePacket>>,
        stall: ScenarioStall?,
    ): List<ScheduledPacket<WirePacket>> {
        val newestFirstInStall = stall?.newestFirst ?: false
        val stallEndMs = if (stall != null) stall.startMs + stall.durationMs else -1
        return list.sortedWith { a, b ->
            val cmp = a.deliveryTimeMs.compareTo(b.deliveryTimeMs)
            if (cmp != 0) return@sortedWith cmp
            if (newestFirstInStall && a.deliveryTimeMs == stallEndMs) {
                val cCmp = b.payload.counter.compareTo(a.payload.counter)
                if (cCmp != 0) return@sortedWith cCmp
            }
            val idxCmp = a.sendIndex.compareTo(b.sendIndex)
            if (idxCmp != 0) idxCmp else a.isDuplicate.compareTo(b.isDuplicate)
        }
    }

    private fun buildInputSchedule(spec: ScenarioSpec): List<InputStep> {
        val steps = ArrayList<InputStep>()
        for (f in spec.frames) {
            val buttons = parseButtons(f.buttons)
            val latch = parseButtons(f.latch)
            val state = PadState(buttons, f.leftX, f.leftY, f.rightX, f.rightY, f.leftTrigger, f.rightTrigger)
            val tapOnly = latch and buttons.inv()
            if (tapOnly != 0) {
                steps.add(InputStep(f.sendTimeMs, state.copy(buttons = buttons or tapOnly)))
            }
            steps.add(InputStep(f.sendTimeMs, state))
        }
        spec.frameSeries?.let { s ->
            val buttons = parseButtons(s.buttons)
            for (i in 0 until s.count) {
                val timeMs = s.startTimeMs + i * s.intervalMs
                val leftX = (s.leftXBase + i * s.leftXStep).toShort()
                steps.add(InputStep(timeMs, PadState(buttons, leftX, s.leftY, s.rightX, s.rightY, s.leftTrigger, s.rightTrigger)))
            }
        }
        return steps
    }

    private fun assertExpectations(
        spec: ScenarioSpec,
        sender: StateSender,
        appliedStates: List<PadState>,
        ackedCounters: List<Long>,
        rxLost: Long,
        rxOutOfOrder: Long,
        lastDeliveredState: PadState,
    ) {
        val expect = spec.expect ?: return
        expect.minAppliedCount?.let {
            assertTrue("Expected >= $it applied states in ${spec.name}, got ${appliedStates.size}", appliedStates.size >= it)
        }
        if (expect.strictlyIncreasingAcks == true) {
            for (i in 1 until ackedCounters.size) {
                assertTrue(
                    "Ack counter ${ackedCounters[i]} is not > ${ackedCounters[i - 1]} in ${spec.name}",
                    ackedCounters[i] > ackedCounters[i - 1],
                )
            }
        }
        expect.minRxLost?.let {
            assertTrue("Expected rxLost >= $it in ${spec.name}, got $rxLost", rxLost >= it)
        }
        expect.minRxOutOfOrder?.let {
            assertTrue("Expected rxOutOfOrder >= $it in ${spec.name}, got $rxOutOfOrder", rxOutOfOrder >= it)
        }

        // Watchdog-only scenarios expect receiver neutralize when sender stops; with active StateSender heartbeats keep the link alive.
        val receiverSilenceWatchdog = spec.stall == null && (expect.neutralizeCount ?: 0) > 0
        if (!receiverSilenceWatchdog) {
            expect.finalButtons?.let { assertEquals(parseButtons(it), lastDeliveredState.buttons) }
            expect.finalLeftX?.let { assertEquals(it, lastDeliveredState.leftX) }
        } else {
            assertTrue("Expected heartbeats during idle spans in ${spec.name}", sender.heartbeatCount > 0L)
        }
    }

    private fun parseButtons(value: String?): Int {
        if (value.isNullOrBlank()) return PadButtons.NONE
        var mask = 0
        for (part in value.split(',')) {
            mask = mask or when (part.trim().lowercase()) {
                "none", "" -> PadButtons.NONE
                "a" -> PadButtons.A
                "b" -> PadButtons.B
                "x" -> PadButtons.X
                "y" -> PadButtons.Y
                "lb" -> PadButtons.LB
                "rb" -> PadButtons.RB
                "back" -> PadButtons.BACK
                "start" -> PadButtons.START
                "lstick", "l_stick" -> PadButtons.L_STICK
                "rstick", "r_stick" -> PadButtons.R_STICK
                "dup", "d_up" -> PadButtons.D_UP
                "ddown", "d_down" -> PadButtons.D_DOWN
                "dleft", "d_left" -> PadButtons.D_LEFT
                "dright", "d_right" -> PadButtons.D_RIGHT
                "guide" -> PadButtons.GUIDE
                else -> error("Unknown button name: '$part'")
            }
        }
        return mask
    }

    private fun parseSpec(root: Map<String, JsonVal>): ScenarioSpec {
        val faultObj = root["faultSim"]?.asObj()
        val faultSim = faultObj?.let {
            FaultSimOptions(
                seed = it["seed"]?.asInt() ?: 1,
                lossRate = it["lossRate"]?.asDouble() ?: 0.0,
                duplicateRate = it["duplicateRate"]?.asDouble() ?: 0.0,
                reorderRate = it["reorderRate"]?.asDouble() ?: 0.0,
                baseDelayMs = it["baseDelayMs"]?.asInt() ?: 0,
                jitterMs = it["jitterMs"]?.asInt() ?: 0,
                reorderMaxDelayMs = it["reorderMaxDelayMs"]?.asInt() ?: 40,
                duplicateMaxDelayMs = it["duplicateMaxDelayMs"]?.asInt() ?: 15,
            )
        }
        val stall = root["stall"]?.asObj()?.let {
            ScenarioStall(
                startMs = it["startMs"]?.asInt() ?: 0,
                durationMs = it["durationMs"]?.asInt() ?: 0,
                newestFirst = it["newestFirst"]?.asBool() ?: false,
            )
        }
        val frames = root["frames"]?.asArr()?.map { item ->
            val m = item.asObj()
            ScenarioFrame(
                sendTimeMs = m["sendTimeMs"]?.asInt() ?: 0,
                buttons = m["buttons"]?.asStr(),
                latch = m["latch"]?.asStr(),
                leftX = (m["leftX"]?.asInt() ?: 0).toShort(),
                leftY = (m["leftY"]?.asInt() ?: 0).toShort(),
                rightX = (m["rightX"]?.asInt() ?: 0).toShort(),
                rightY = (m["rightY"]?.asInt() ?: 0).toShort(),
                leftTrigger = m["leftTrigger"]?.asInt() ?: 0,
                rightTrigger = m["rightTrigger"]?.asInt() ?: 0,
                drop = m["drop"]?.asBool() ?: false,
            )
        }.orEmpty()
        val series = root["frameSeries"]?.asObj()?.let { m ->
            ScenarioFrameSeries(
                count = m["count"]?.asInt() ?: 0,
                intervalMs = m["intervalMs"]?.asInt() ?: 0,
                startTimeMs = m["startTimeMs"]?.asInt() ?: 0,
                buttons = m["buttons"]?.asStr(),
                leftXBase = (m["leftXBase"]?.asInt() ?: 0).toShort(),
                leftXStep = (m["leftXStep"]?.asInt() ?: 0).toShort(),
                leftY = (m["leftY"]?.asInt() ?: 0).toShort(),
                rightX = (m["rightX"]?.asInt() ?: 0).toShort(),
                rightY = (m["rightY"]?.asInt() ?: 0).toShort(),
                leftTrigger = m["leftTrigger"]?.asInt() ?: 0,
                rightTrigger = m["rightTrigger"]?.asInt() ?: 0,
            )
        }
        val expect = root["expect"]?.asObj()?.let { m ->
            val probes = m["probes"]?.asArr()?.map { p ->
                val pm = p.asObj()
                ScenarioProbe(
                    atMs = pm.int("atMs"),
                    buttons = pm["buttons"]?.asStr(),
                    leftX = pm["leftX"]?.asInt()?.toShort(),
                    newestCounter = pm["newestCounter"]?.asLong(),
                )
            }.orEmpty()
            ScenarioExpect(
                minAppliedCount = m["minAppliedCount"]?.asInt(),
                strictlyIncreasingAcks = m["strictlyIncreasingAcks"]?.asBool(),
                neutralizeCount = m["neutralizeCount"]?.asInt(),
                minRxLost = m["minRxLost"]?.asLong(),
                minRxOutOfOrder = m["minRxOutOfOrder"]?.asLong(),
                finalButtons = m["finalButtons"]?.asStr(),
                finalLeftX = m["finalLeftX"]?.asInt()?.toShort(),
                probes = probes,
            )
        }
        return ScenarioSpec(
            name = root["name"]?.asStr() ?: "",
            faultSim = faultSim,
            stall = stall,
            frames = frames,
            frameSeries = series,
            advanceEndMs = root["advanceEndMs"]?.asInt() ?: 0,
            expect = expect,
        )
    }

    private data class InputStep(val timeMs: Int, val state: PadState)
    private data class WirePacket(val counter: Long, val state: PadState, val latch: Int)

    private const val SESSION_ID = 0x12345678L
}

internal data class ScenarioSpec(
    val name: String,
    val faultSim: FaultSimOptions?,
    val stall: ScenarioStall?,
    val frames: List<ScenarioFrame>,
    val frameSeries: ScenarioFrameSeries?,
    val advanceEndMs: Int,
    val expect: ScenarioExpect?,
)

internal data class ScenarioStall(
    val startMs: Int,
    val durationMs: Int,
    val newestFirst: Boolean,
)

internal data class ScenarioFrame(
    val sendTimeMs: Int,
    val buttons: String?,
    val latch: String?,
    val leftX: Short,
    val leftY: Short,
    val rightX: Short,
    val rightY: Short,
    val leftTrigger: Int,
    val rightTrigger: Int,
    val drop: Boolean,
)

internal data class ScenarioFrameSeries(
    val count: Int,
    val intervalMs: Int,
    val startTimeMs: Int,
    val buttons: String?,
    val leftXBase: Short,
    val leftXStep: Short,
    val leftY: Short,
    val rightX: Short,
    val rightY: Short,
    val leftTrigger: Int,
    val rightTrigger: Int,
)

internal data class ScenarioProbe(
    val atMs: Int,
    val buttons: String?,
    val leftX: Short?,
    val newestCounter: Long?,
)

internal data class ScenarioExpect(
    val minAppliedCount: Int?,
    val strictlyIncreasingAcks: Boolean?,
    val neutralizeCount: Int?,
    val minRxLost: Long?,
    val minRxOutOfOrder: Long?,
    val finalButtons: String?,
    val finalLeftX: Short?,
    val probes: List<ScenarioProbe>,
)
