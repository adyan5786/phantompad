import com.noise.protocol.crypto.CipherSuite
import com.noise.protocol.crypto.NoiseKeyPair
import com.noise.protocol.pattern.HandshakePattern
import com.noise.protocol.state.HandshakeState
import com.noise.protocol.state.TransportState
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

private fun hex(s: String): ByteArray {
    check(s.length % 2 == 0)
    return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

class TranceeSpikeTests {
    @Test
    fun tranceePassesOfficialVectorsAndOutOfOrderUdp() {
        val arr = JSONObject(File(System.getProperty("vectorsFile")).readText()).getJSONArray("vectors")
        for (vi in 0 until arr.length()) {
            val v = arr.getJSONObject(vi)
            val name = v.getString("protocol_name")
            val pat = if (name.contains("_XX_")) HandshakePattern.XX else HandshakePattern.IK
            val initRs = if (v.has("init_remote_static")) hex(v.getString("init_remote_static")) else null
            val initHs = HandshakeState(
                pattern = pat,
                initiator = true,
                suite = CipherSuite.NOISE_25519_CHACHAPOLY_SHA256,
                prologue = hex(v.getString("init_prologue")),
                s = NoiseKeyPair.fromPrivateKey(hex(v.getString("init_static"))),
                e = NoiseKeyPair.fromPrivateKey(hex(v.getString("init_ephemeral"))),
                rs = initRs,
            )
            val respHs = HandshakeState(
                pattern = pat,
                initiator = false,
                suite = CipherSuite.NOISE_25519_CHACHAPOLY_SHA256,
                prologue = hex(v.getString("resp_prologue")),
                s = NoiseKeyPair.fromPrivateKey(hex(v.getString("resp_static"))),
                e = NoiseKeyPair.fromPrivateKey(hex(v.getString("resp_ephemeral"))),
            )

            var initTx: TransportState? = null
            var respTx: TransportState? = null
            val msgs = v.getJSONArray("messages")
            for (i in 0 until msgs.length()) {
                val m = msgs.getJSONObject(i)
                val payload = hex(m.getString("payload"))
                val expectedCt = hex(m.getString("ciphertext"))
                val initSends = (i % 2 == 0)
                if (initTx == null) {
                    val writer = if (initSends) initHs else respHs
                    val reader = if (initSends) respHs else initHs
                    val (wMsg, wTx) = writer.writeMessage(payload)
                    assertArrayEquals("$name msg $i ct", expectedCt, wMsg)
                    val (rPt, rTx) = reader.readMessage(wMsg)
                    assertArrayEquals("$name msg $i pt", payload, rPt)
                    if (wTx != null) {
                        if (initSends) { initTx = wTx; respTx = rTx } else { respTx = wTx; initTx = rTx }
                    }
                } else {
                    val sender = if (initSends) initTx.sendCipher else respTx!!.sendCipher
                    val receiver = if (initSends) respTx!!.receiveCipher else initTx.receiveCipher
                    val ct = sender.encryptWithAd(ByteArray(0), payload)
                    assertArrayEquals("$name tx msg $i ct", expectedCt, ct)
                    val pt = receiver.decryptWithAd(ByteArray(0), ct)
                    assertArrayEquals("$name tx msg $i pt", payload, pt)
                }
            }
            val expectedHash = hex(v.getString("handshake_hash"))
            assertArrayEquals("$name initHash", expectedHash, initTx!!.handshakeHash)
            assertArrayEquals("$name respHash", expectedHash, respTx!!.handshakeHash)

            // Out-of-order UDP nonces (10, drop 11, 13, 12)
            val pkts = listOf(10L, 11L, 12L, 13L).associateWith { seq ->
                initTx.sendCipher.setNonce(seq)
                initTx.sendCipher.encryptWithAd(ByteArray(0), "state-$seq".toByteArray())
            }
            for (seq in listOf(10L, 13L, 12L)) {
                respTx.receiveCipher.setNonce(seq)
                assertEquals("state-$seq", respTx.receiveCipher.decryptWithAd(ByteArray(0), pkts.getValue(seq)).decodeToString())
            }
            println("ch.trancee:noise-protocol PASS vector + out-of-order setNonce: $name")
        }
    }
}
