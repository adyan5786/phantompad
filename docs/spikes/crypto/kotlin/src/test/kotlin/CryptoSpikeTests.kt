import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import com.goterl.lazysodium.interfaces.AEAD
import com.goterl.lazysodium.interfaces.Hash
import com.goterl.lazysodium.interfaces.DiffieHellman
import com.southernstorm.noise.protocol.CipherStatePair
import com.southernstorm.noise.protocol.DHState
import com.southernstorm.noise.protocol.HandshakeState as EmeraldHandshake
import com.southernstorm.noise.protocol.Noise
import com.stonygrey.torann.HandshakeState as TorannHandshake
import com.stonygrey.torann.NoiseProtocol
import com.stonygrey.torann.Transport
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun hex(s: String): ByteArray {
    check(s.length % 2 == 0)
    return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

private fun loadVectors(): List<JSONObject> {
    val file = File(System.getProperty("vectorsFile"))
    val arr = JSONObject(file.readText()).getJSONArray("vectors")
    return List(arr.length()) { arr.getJSONObject(it) }
}

private fun setTorannFixedEphemeral(hs: TorannHandshake, priv: ByteArray) {
    val field = TorannHandshake::class.java.getDeclaredField("fixedEphemeral")
    field.isAccessible = true
    field.set(hs, priv.copyOf())
}

private fun setEmeraldEphemeral(hs: EmeraldHandshake, priv: ByteArray) {
    hs.fixedEphemeralKey.setPrivateKey(priv, 0)
}

class CryptoSpikeTests {
    @Test
    fun torannPassesOfficialVectorsAndOutOfOrderUdp() {
        for (v in loadVectors()) {
            val name = v.getString("protocol_name")
            val proto = NoiseProtocol.parse(name)
            val initStatic = proto.createKeyPair(hex(v.getString("init_static")))
            val respStatic = proto.createKeyPair(hex(v.getString("resp_static")))
            val initRs = if (v.has("init_remote_static")) hex(v.getString("init_remote_static")) else null
            val initHs = proto.createHandshake(true, hex(v.getString("init_prologue")), initStatic, initRs)
            val respHs = proto.createHandshake(false, hex(v.getString("resp_prologue")), respStatic, null)
            setTorannFixedEphemeral(initHs, hex(v.getString("init_ephemeral")))
            setTorannFixedEphemeral(respHs, hex(v.getString("resp_ephemeral")))

            var initTx: Transport? = null
            var respTx: Transport? = null
            var initHash: ByteArray? = null
            var respHash: ByteArray? = null

            val msgs = v.getJSONArray("messages")
            for (i in 0 until msgs.length()) {
                val m = msgs.getJSONObject(i)
                val payload = hex(m.getString("payload"))
                val expectedCt = hex(m.getString("ciphertext"))
                val initSends = (i % 2 == 0)

                if (initTx == null) {
                    val writer = if (initSends) initHs else respHs
                    val reader = if (initSends) respHs else initHs
                    val wRes = writer.writeMessage(payload)
                    assertArrayEquals("$name msg $i ct", expectedCt, wRes.message)
                    val rRes = reader.readMessage(wRes.message)
                    assertArrayEquals("$name msg $i pt", payload, rRes.payload)
                    if (wRes.transport != null) {
                        if (initSends) {
                            initTx = wRes.transport; initHash = wRes.handshakeHash
                            respTx = rRes.transport; respHash = rRes.handshakeHash
                        } else {
                            respTx = wRes.transport; respHash = wRes.handshakeHash
                            initTx = rRes.transport; initHash = rRes.handshakeHash
                        }
                    }
                } else {
                    val sender = if (initSends) initTx else respTx!!
                    val receiver = if (initSends) respTx!! else initTx
                    val ct = sender.writeMessage(payload)
                    assertArrayEquals("$name tx msg $i ct", expectedCt, ct)
                    val pt = receiver.readMessage(ct)
                    assertArrayEquals("$name tx msg $i pt", payload, pt)
                }
            }
            val expectedHash = hex(v.getString("handshake_hash"))
            assertArrayEquals("$name initHash", expectedHash, initHash)
            assertArrayEquals("$name respHash", expectedHash, respHash)
            initTx?.close(); respTx?.close()
            initHs.close(); respHs.close()
            initStatic.close(); respStatic.close()
            println("Torann Kotlin PASS vector: $name (${msgs.length()} msgs)")
        }

        // Live XX + IK + out-of-order UDP nonces
        val xx = NoiseProtocol.parse("Noise_XX_25519_ChaChaPoly_SHA256")
        val phoneStatic = xx.generateKeyPair()
        val hostStatic = xx.generateKeyPair()
        val pXx = xx.createHandshake(true, localStatic = phoneStatic)
        val hXx = xx.createHandshake(false, localStatic = hostStatic)
        hXx.readMessage(pXx.writeMessage().message)
        pXx.readMessage(hXx.writeMessage().message)
        val pDone = pXx.writeMessage()
        val hDone = hXx.readMessage(pDone.message)
        assertArrayEquals(hostStatic.publicKey, pXx.remoteStaticPublicKey)
        assertArrayEquals(phoneStatic.publicKey, hXx.remoteStaticPublicKey)
        pDone.transport?.close(); hDone.transport?.close()

        val ik = NoiseProtocol.parse("Noise_IK_25519_ChaChaPoly_SHA256")
        val pIk = ik.createHandshake(true, localStatic = phoneStatic, remoteStatic = hostStatic.publicKey)
        val hIk = ik.createHandshake(false, localStatic = hostStatic)
        hIk.readMessage(pIk.writeMessage("hello".toByteArray()).message)
        val hIkDone = hIk.writeMessage("ok".toByteArray())
        val pIkDone = pIk.readMessage(hIkDone.message)
        val pTx = pIkDone.transport!!
        val hTx = hIkDone.transport!!

        val pkts = listOf(10UL, 11UL, 12UL, 13UL).associateWith { seq ->
            pTx.setSendNonce(seq)
            pTx.writeMessage("state-$seq".toByteArray())
        }
        for (seq in listOf(10UL, 13UL, 12UL)) {
            hTx.setReceiveNonce(seq)
            assertEquals("state-$seq", hTx.readMessage(pkts.getValue(seq)).decodeToString())
        }
        pTx.close(); hTx.close()
        phoneStatic.close(); hostStatic.close()
        println("Torann Kotlin PASS live XX+IK + out-of-order UDP nonces (10, drop 11, 13, 12)")
    }

    @Test
    fun emeraldpayNoiseJavaVectorsAndNonceTest() {
        for (v in loadVectors()) {
            val name = v.getString("protocol_name")
            val initHs = EmeraldHandshake(name, EmeraldHandshake.INITIATOR)
            val respHs = EmeraldHandshake(name, EmeraldHandshake.RESPONDER)
            initHs.setPrologue(hex(v.getString("init_prologue")), 0, hex(v.getString("init_prologue")).size)
            respHs.setPrologue(hex(v.getString("resp_prologue")), 0, hex(v.getString("resp_prologue")).size)
            initHs.localKeyPair.setPrivateKey(hex(v.getString("init_static")), 0)
            respHs.localKeyPair.setPrivateKey(hex(v.getString("resp_static")), 0)
            if (v.has("init_remote_static")) {
                initHs.remotePublicKey.setPublicKey(hex(v.getString("init_remote_static")), 0)
            }
            setEmeraldEphemeral(initHs, hex(v.getString("init_ephemeral")))
            setEmeraldEphemeral(respHs, hex(v.getString("resp_ephemeral")))
            initHs.start()
            respHs.start()

            var initPair: CipherStatePair? = null
            var respPair: CipherStatePair? = null
            val buf = ByteArray(65535)
            val ptBuf = ByteArray(65535)
            val msgs = v.getJSONArray("messages")
            for (i in 0 until msgs.length()) {
                val m = msgs.getJSONObject(i)
                val payload = hex(m.getString("payload"))
                val expectedCt = hex(m.getString("ciphertext"))
                val initSends = (i % 2 == 0)
                if (initPair == null) {
                    val writer = if (initSends) initHs else respHs
                    val reader = if (initSends) respHs else initHs
                    val wLen = writer.writeMessage(buf, 0, payload, 0, payload.size)
                    assertArrayEquals("$name msg $i ct", expectedCt, buf.copyOf(wLen))
                    val rLen = reader.readMessage(buf, 0, wLen, ptBuf, 0)
                    assertArrayEquals("$name msg $i pt", payload, ptBuf.copyOf(rLen))
                    if (writer.action == EmeraldHandshake.SPLIT) {
                        initPair = initHs.split()
                        respPair = respHs.split()
                    }
                } else {
                    val sender = if (initSends) initPair.sender else respPair!!.sender
                    val receiver = if (initSends) respPair!!.receiver else initPair.receiver
                    val wLen = sender.encryptWithAd(null, payload, 0, buf, 0, payload.size)
                    assertArrayEquals("$name tx msg $i ct", expectedCt, buf.copyOf(wLen))
                    val rLen = receiver.decryptWithAd(null, buf, 0, ptBuf, 0, wLen)
                    assertArrayEquals("$name tx msg $i pt", payload, ptBuf.copyOf(rLen))
                }
            }
            assertArrayEquals("$name handshake_hash", hex(v.getString("handshake_hash")), initHs.handshakeHash)
            assertArrayEquals("$name handshake_hash", hex(v.getString("handshake_hash")), respHs.handshakeHash)

            // Test backwards nonce (10, drop 11, 13, 12)
            val pkts = listOf(10L, 11L, 12L, 13L).associateWith { seq ->
                initPair!!.sender.setNonce(seq)
                val msg = "state-$seq".toByteArray()
                val out = ByteArray(msg.size + 16)
                val n = initPair.sender.encryptWithAd(null, msg, 0, out, 0, msg.size)
                out.copyOf(n)
            }
            for (seq in listOf(10L, 13L, 12L)) {
                respPair!!.receiver.setNonce(seq)
                val pt = ByteArray(64)
                val n = respPair.receiver.decryptWithAd(null, pkts.getValue(seq), 0, pt, 0, pkts.getValue(seq).size)
                assertEquals("state-$seq", pt.copyOf(n).decodeToString())
            }
            println("emeraldpay noise-java PASS vector + out-of-order setNonce: $name")
        }
    }

    @Test
    fun lazysodiumPrimitivesFallback() {
        val sodiumPath = File("../dotnet/bin/Release/net10.0/runtimes/win-x64/native/libsodium.dll")
            .takeIf { it.exists() }?.absolutePath
        val ls = LazySodiumJava(if (sodiumPath != null) SodiumJava(sodiumPath) else SodiumJava())
        val aPriv = ByteArray(DiffieHellman.SCALARMULT_CURVE25519_SCALARBYTES).also { ls.randomBytesBuf(it.size).copyInto(it) }
        val aPub = ByteArray(DiffieHellman.SCALARMULT_CURVE25519_BYTES)
        ls.cryptoScalarMultBase(aPub, aPriv)
        val bPriv = ByteArray(DiffieHellman.SCALARMULT_CURVE25519_SCALARBYTES).also { ls.randomBytesBuf(it.size).copyInto(it) }
        val bPub = ByteArray(DiffieHellman.SCALARMULT_CURVE25519_BYTES)
        ls.cryptoScalarMultBase(bPub, bPriv)
        val ss = ByteArray(DiffieHellman.SCALARMULT_CURVE25519_BYTES)
        ls.cryptoScalarMult(ss, aPriv, bPub)
        val key = ByteArray(Hash.SHA256_BYTES)
        ls.cryptoHashSha256(key, ss, ss.size.toLong())

        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(4, 10L).array()
        val pt = "lazysodium-explicit-nonce".toByteArray()
        val ct = ByteArray(pt.size + AEAD.CHACHA20POLY1305_IETF_ABYTES)
        val ctLen = longArrayOf(0)
        ls.cryptoAeadChaCha20Poly1305IetfEncrypt(ct, ctLen, pt, pt.size.toLong(), null, 0, null, nonce, key)
        val dec = ByteArray(pt.size)
        val decLen = longArrayOf(0)
        ls.cryptoAeadChaCha20Poly1305IetfDecrypt(dec, decLen, null, ct, ctLen[0], null, 0, nonce, key)
        assertEquals("lazysodium-explicit-nonce", dec.decodeToString())
        println("lazysodium-java PASS X25519 + SHA256 + ChaCha20Poly1305-IETF explicit nonce (no Noise state machine)")
    }

    @Test
    fun torannCrossPlatformInteropKotlinToDotnet() {
        val dll = File("../dotnet/bin/Release/net10.0/CryptoSpike.dll")
        check(dll.exists()) { "Build CryptoSpike.csproj first: ${dll.absolutePath}" }
        val proc = ProcessBuilder("dotnet", dll.absolutePath, "--interop")
            .redirectErrorStream(true)
            .start()
        val reader = proc.inputStream.bufferedReader()
        val writer = proc.outputStream.bufferedWriter()
        fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        val hostPubHex = reader.readLine()!!
        val xx = NoiseProtocol.parse("Noise_XX_25519_ChaChaPoly_SHA256")
        val phoneStatic = xx.generateKeyPair()
        val phoneXx = xx.createHandshake(true, localStatic = phoneStatic)

        writer.write(phoneXx.writeMessage().message.toHex()); writer.newLine(); writer.flush()
        phoneXx.readMessage(hex(reader.readLine()!!))
        val xxDone = phoneXx.writeMessage()
        writer.write(xxDone.message.toHex()); writer.newLine(); writer.flush()
        xxDone.transport?.close()

        val (hostHashXx, phonePubAtHost) = reader.readLine()!!.split(":")
        assertEquals(xxDone.handshakeHash!!.toHex(), hostHashXx)
        assertEquals(phoneStatic.publicKey.toHex(), phonePubAtHost)
        assertEquals(hostPubHex, phoneXx.remoteStaticPublicKey!!.toHex())

        // IK reconnect Kotlin initiator <-> C# responder
        val ik = NoiseProtocol.parse("Noise_IK_25519_ChaChaPoly_SHA256")
        val phoneIk = ik.createHandshake(true, localStatic = phoneStatic, remoteStatic = hex(hostPubHex))
        writer.write(phoneIk.writeMessage("phone-hi".toByteArray()).message.toHex()); writer.newLine(); writer.flush()
        val (ik2Hex, hostHashIk, ik1Plain) = reader.readLine()!!.split(":")
        assertEquals("phone-hi", ik1Plain)
        val ikDone = phoneIk.readMessage(hex(ik2Hex))
        assertEquals("host-ok", ikDone.payload.decodeToString())
        assertEquals(ikDone.handshakeHash!!.toHex(), hostHashIk)

        val pTx = ikDone.transport!!
        val pkts = listOf(10UL, 11UL, 12UL, 13UL).associateWith { seq ->
            pTx.setSendNonce(seq)
            pTx.writeMessage("pad-$seq".toByteArray())
        }
        for (seq in listOf(10UL, 13UL, 12UL)) {
            writer.write("$seq:${pkts.getValue(seq).toHex()}"); writer.newLine(); writer.flush()
            assertEquals("pad-$seq", reader.readLine())
        }
        pTx.close(); phoneStatic.close(); phoneXx.close(); phoneIk.close()
        assertEquals(0, proc.waitFor())
        println("Torann Cross-Platform Interop (Kotlin <-> C#) PASS: XX + IK + out-of-order UDP nonces")
    }
}
