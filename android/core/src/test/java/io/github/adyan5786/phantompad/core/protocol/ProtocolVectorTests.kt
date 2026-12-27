package io.github.adyan5786.phantompad.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolVectorTests {

    private val validVectorFiles = listOf(
        "input.json",
        "pc-input.json",
        "link.json",
        "handshake.json",
        "discovery.json",
        "control.json",
    )

    private val malformedVectorFiles = listOf(
        "malformed.json",
        "pc-input.json",
    )

    @Test
    fun validVectors_decodeMatchFields_andReencodeIdentically() {
        val prevDevLink = ProtocolConstants.devLinkEnabled
        ProtocolConstants.devLinkEnabled = true
        try {
            val headerRes = MutableHeaderResult()
        val streamRes = MutableStreamResult()
        val reencoded = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)
        val reencodedStream = ByteArray(ProtocolConstants.MAX_FRAME_SIZE + 2)

        for (file in validVectorFiles) {
            val root = TestVectors.readJsonFile(file)
            for (vecVal in root.getValue("vectors").asArr()) {
                val vec = vecVal.asObj()
                val name = vec.str("name")
                val frameBytes = TestVectors.hexToBytes(vec.str("frameHex"))
                assertEquals("$file/$name frameBytes", vec.int("frameBytes"), frameBytes.size)

                assertEquals("$file/$name readHeader", ProtocolErrorCode.NONE, FrameReader.tryReadHeader(frameBytes, 0, frameBytes.size, headerRes))
                assertHeaderMatches(name, vec.getValue("header").asObj(), headerRes.header)

                assertEquals("$file/$name unwrapReliable", ProtocolErrorCode.NONE, FrameReader.tryUnwrapReliable(frameBytes, headerRes))
                val relJson = vec["reliablePrefix"]?.asObj()
                val reliable = if (relJson != null) {
                    assertTrue("$file/$name expected reliable", headerRes.hasReliable)
                    assertEquals(relJson.int("msgId"), headerRes.reliable.msgId)
                    assertEquals(relJson.int("attempt"), headerRes.reliable.attempt)
                    assertEquals(relJson.int("reserved"), headerRes.reliable.reserved)
                    headerRes.reliable.toImmutable()
                } else {
                    assertTrue("$file/$name unexpected reliable", !headerRes.hasReliable)
                    null
                }

                val written = assertPayloadAndReencode(
                    headerRes.header.toImmutable(),
                    reliable,
                    frameBytes,
                    headerRes.bodyOffset,
                    headerRes.bodyLength,
                    vec.getValue("payload").asObj(),
                    reencoded,
                )
                assertTrue("$file/$name reencode mismatch", frameBytes.contentEquals(reencoded.copyOf(written)))

                val streamHex = vec["streamFrameHex"]?.asStr()
                if (streamHex != null) {
                    val streamBytes = TestVectors.hexToBytes(streamHex)
                    assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStreamFrame(streamBytes, 0, streamBytes.size, streamRes))
                    assertEquals(streamBytes.size, streamRes.bytesConsumed)
                    assertTrue(frameBytes.contentEquals(streamBytes.copyOfRange(streamRes.frameOffset, streamRes.frameOffset + streamRes.frameLength)))

                    val streamWritten = FrameWriter.tryWriteStreamFrame(reencodedStream, 0, reencoded, 0, written)
                    assertTrue(streamWritten > 0)
                    assertTrue(streamBytes.contentEquals(reencodedStream.copyOf(streamWritten)))
                }
            }
        }
        } finally {
            ProtocolConstants.devLinkEnabled = prevDevLink
        }
    }

    @Test
    fun validVectors_truncatedCopies_areAllRejected() {
        val prevDevLink = ProtocolConstants.devLinkEnabled
        ProtocolConstants.devLinkEnabled = true
        try {
            val streamRes = MutableStreamResult()
        for (file in validVectorFiles) {
            val root = TestVectors.readJsonFile(file)
            for (vecVal in root.getValue("vectors").asArr()) {
                val vec = vecVal.asObj()
                val name = vec.str("name")
                val frameBytes = TestVectors.hexToBytes(vec.str("frameHex"))
                for (len in 0 until frameBytes.size) {
                    val err = tryParseFullFrame(frameBytes, 0, len)
                    assertEquals("$file/$name truncated $len/${frameBytes.size}", ProtocolErrorCode.MALFORMED_FRAME, err)
                }

                val streamHex = vec["streamFrameHex"]?.asStr()
                if (streamHex != null) {
                    val streamBytes = TestVectors.hexToBytes(streamHex)
                    for (len in 0 until streamBytes.size) {
                        val err = FrameReader.tryReadStreamFrame(streamBytes, 0, len, streamRes)
                        assertEquals("$file/$name stream truncated $len", ProtocolErrorCode.MALFORMED_FRAME, err)
                    }
                }
            }
        }
        } finally {
            ProtocolConstants.devLinkEnabled = prevDevLink
        }
    }

    @Test
    fun devLinkDisabledByDefault_refusesHelloAndHelloAck() {
        val root = TestVectors.readJsonFile("handshake.json")
        val headerRes = MutableHeaderResult()
        for (vecVal in root.getValue("vectors").asArr()) {
            val vec = vecVal.asObj()
            val type = vec.str("type")
            if (type == "HELLO" || type == "HELLO_ACK") {
                val frameBytes = TestVectors.hexToBytes(vec.str("frameHex"))
                assertEquals(ProtocolErrorCode.UNKNOWN_TYPE, FrameReader.tryReadHeader(frameBytes, 0, frameBytes.size, headerRes))
            }
        }
    }

    @Test
    fun malformedVectors_areRejectedWithExpectedError() {
        val headerRes = MutableHeaderResult()
        val streamRes = MutableStreamResult()
        val replyBuf = ByteArray(ProtocolConstants.MAX_FRAME_SIZE)

        for (file in malformedVectorFiles) {
            val root = TestVectors.readJsonFile(file)
            for (caseVal in root.getValue("cases").asArr()) {
                val c = caseVal.asObj()
                val name = c.str("name")
                val expected = ProtocolErrorCode.fromCode(c.int("expectedErrorCode"))!!
                if (c.str("transport") == "stream") {
                    val prefix = TestVectors.hexToBytes(c.str("streamPrefixHex"))
                    val err = FrameReader.tryReadStreamLength(prefix, 0, prefix.size, streamRes)
                    assertEquals(name, expected, err)
                    assertEquals(name, c.int("declaredFrameBytes"), streamRes.frameLength)
                    continue
                }

                val frameBytes = TestVectors.hexToBytes(c.str("frameHex"))
                assertEquals(name, c.int("frameBytes"), frameBytes.size)

                val headerErr = FrameReader.tryReadHeader(frameBytes, 0, frameBytes.size, headerRes)
                if (headerErr != ProtocolErrorCode.NONE) {
                    assertEquals(name, expected, headerErr)
                    val replyHex = c["expectedReplyHex"]?.asStr()
                    if (replyHex != null) {
                        val replyHeader = FrameHeader(ProtocolConstants.VERSION_1, MessageType.ERROR, FrameFlags.NONE, 0L, 0L)
                        val errPayload = ErrorPayload(
                            errorCode = headerErr.code,
                            offendingType = headerRes.header.typeCode,
                            offendingVersion = headerRes.header.version,
                            minVersion = ProtocolConstants.VERSION_1,
                            maxVersion = ProtocolConstants.VERSION_1,
                            detail = 0,
                            offendingCounterLow = headerRes.header.counter and 0xFFFF_FFFFL,
                        )
                        val written = FrameWriter.tryWriteError(replyBuf, 0, replyHeader, errPayload)
                        assertTrue(written > 0)
                        assertTrue(TestVectors.hexToBytes(replyHex).contentEquals(replyBuf.copyOf(written)))
                    }
                    continue
                }

                val payloadErr = tryParsePayload(frameBytes, headerRes)
                assertEquals(name, expected, payloadErr)
            }
        }
    }

    private fun assertHeaderMatches(name: String, expected: Map<String, JsonVal>, actual: MutableFrameHeader) {
        assertEquals("$name version", expected.int("version"), actual.version)
        assertEquals("$name type", expected.int("type"), actual.typeCode)
        assertEquals("$name flags", expected.int("flags"), actual.flags)
        assertEquals("$name sessionId", expected.u32("sessionId"), actual.sessionId)
        assertEquals("$name counter", expected.u64("counter"), actual.counter)
    }
}
