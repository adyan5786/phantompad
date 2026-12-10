using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using NSec.Cryptography;
using Torann;

static byte[] Hex(string s) => Convert.FromHexString(s);
static string ToHex(ReadOnlySpan<byte> b) => Convert.ToHexString(b).ToLowerInvariant();

if (args.Length > 0 && args[0] == "--interop")
{
    RunInteropResponder();
    return;
}

var vectorPath = args.Length > 0
    ? args[0]
    : Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "vectors", "xx_ik_25519_chachapoly_sha256.json"));

var doc = JsonDocument.Parse(File.ReadAllText(vectorPath));
var vectors = doc.RootElement.GetProperty("vectors");

Console.WriteLine("=== 1. Torann 0.3.2 (C#) ===");
TestTorannVectors(vectors);
TestTorannLiveAndUdpReordering();

Console.WriteLine("\n=== 2. Noise.NET 1.0.0 (C#) ===");
TestNoiseNet(vectors);

Console.WriteLine("\n=== 3. NSec.Cryptography 26.4.0 / libsodium (C# fallback) ===");
TestNSecFallback();

static void SetTorannFixedEphemeral(HandshakeState hs, byte[] priv)
{
    var field = typeof(HandshakeState).GetField("FixedEphemeral", BindingFlags.Instance | BindingFlags.NonPublic)
        ?? throw new InvalidOperationException("FixedEphemeral field not found");
    field.SetValue(hs, (byte[])priv.Clone());
}

static void TestTorannVectors(JsonElement vectors)
{
    foreach (var v in vectors.EnumerateArray())
    {
        var name = v.GetProperty("protocol_name").GetString()!;
        var proto = NoiseProtocol.Parse(name);
        var initPrologue = Hex(v.GetProperty("init_prologue").GetString()!);
        var respPrologue = Hex(v.GetProperty("resp_prologue").GetString()!);

        using var initStatic = proto.CreateKeyPair(Hex(v.GetProperty("init_static").GetString()!));
        using var respStatic = proto.CreateKeyPair(Hex(v.GetProperty("resp_static").GetString()!));
        byte[]? initRemoteStatic = v.TryGetProperty("init_remote_static", out var irs) ? Hex(irs.GetString()!) : null;

        using var initHs = proto.CreateHandshake(true, initPrologue, initStatic, initRemoteStatic);
        using var respHs = proto.CreateHandshake(false, respPrologue, respStatic, null);
        SetTorannFixedEphemeral(initHs, Hex(v.GetProperty("init_ephemeral").GetString()!));
        SetTorannFixedEphemeral(respHs, Hex(v.GetProperty("resp_ephemeral").GetString()!));

        Transport? initTx = null;
        Transport? respTx = null;
        byte[]? initHash = null;
        byte[]? respHash = null;

        var buf = new byte[65535];
        var ptBuf = new byte[65535];
        int idx = 0;

        foreach (var m in v.GetProperty("messages").EnumerateArray())
        {
            var payload = Hex(m.GetProperty("payload").GetString()!);
            var expectedCt = Hex(m.GetProperty("ciphertext").GetString()!);

            if (initTx == null)
            {
                bool initSends = (idx % 2 == 0);
                var writer = initSends ? initHs : respHs;
                var reader = initSends ? respHs : initHs;

                var (written, wHash, wTx) = writer.WriteMessage(payload, buf);
                var actualCt = buf.AsSpan(0, written);
                if (!actualCt.SequenceEqual(expectedCt))
                    throw new Exception($"{name} msg {idx} ct mismatch");

                var (readLen, rHash, rTx) = reader.ReadMessage(actualCt, ptBuf);
                if (!ptBuf.AsSpan(0, readLen).SequenceEqual(payload))
                    throw new Exception($"{name} msg {idx} pt mismatch");

                if (wTx != null)
                {
                    if (initSends) { initTx = wTx; initHash = wHash; respTx = rTx; respHash = rHash; }
                    else { respTx = wTx; respHash = wHash; initTx = rTx; initHash = rHash; }
                }
            }
            else
            {
                bool initSends = (idx % 2 == 0);
                var sender = initSends ? initTx : respTx!;
                var receiver = initSends ? respTx! : initTx;

                int written = sender.WriteMessage(payload, buf);
                var actualCt = buf.AsSpan(0, written);
                if (!actualCt.SequenceEqual(expectedCt))
                    throw new Exception($"{name} transport msg {idx} ct mismatch");

                int readLen = receiver.ReadMessage(actualCt, ptBuf);
                if (!ptBuf.AsSpan(0, readLen).SequenceEqual(payload))
                    throw new Exception($"{name} transport msg {idx} pt mismatch");
            }
            idx++;
        }

        var expectedHash = Hex(v.GetProperty("handshake_hash").GetString()!);
        if (!initHash!.AsSpan().SequenceEqual(expectedHash) || !respHash!.AsSpan().SequenceEqual(expectedHash))
            throw new Exception($"{name} handshake_hash mismatch");

        initTx?.Dispose();
        respTx?.Dispose();
        Console.WriteLine($"  PASS vector: {name} ({idx} msgs, handshake_hash={ToHex(expectedHash)[..16]}...)");
    }
}

static void TestTorannLiveAndUdpReordering()
{
    var xx = NoiseProtocol.Parse("Noise_XX_25519_ChaChaPoly_SHA256");
    using var phoneStatic = xx.GenerateKeyPair();
    using var hostStatic = xx.GenerateKeyPair();

    using var phoneXx = xx.CreateHandshake(true, s: phoneStatic);
    using var hostXx = xx.CreateHandshake(false, s: hostStatic);

    var m1 = new byte[512];
    var m2 = new byte[512];
    var m3 = new byte[512];
    var pt = new byte[512];

    var (n1, _, _) = phoneXx.WriteMessage(default, m1);
    hostXx.ReadMessage(m1.AsSpan(0, n1), pt);
    var (n2, _, _) = hostXx.WriteMessage(default, m2);
    phoneXx.ReadMessage(m2.AsSpan(0, n2), pt);
    var (n3, hPhoneXx, txPhoneXx) = phoneXx.WriteMessage(default, m3);
    var (_, hHostXx, txHostXx) = hostXx.ReadMessage(m3.AsSpan(0, n3), pt);

    if (!hPhoneXx!.SequenceEqual(hHostXx!) ||
        !phoneXx.RemoteStaticPublicKey!.SequenceEqual(hostStatic.PublicKey) ||
        !hostXx.RemoteStaticPublicKey!.SequenceEqual(phoneStatic.PublicKey))
        throw new Exception("XX live key pinning failed");

    txPhoneXx!.Dispose();
    txHostXx!.Dispose();

    // IK reconnect using pinned static key
    var ik = NoiseProtocol.Parse("Noise_IK_25519_ChaChaPoly_SHA256");
    using var phoneIk = ik.CreateHandshake(true, s: phoneStatic, remoteStatic: hostStatic.PublicKey);
    using var hostIk = ik.CreateHandshake(false, s: hostStatic);

    var (ik1, _, _) = phoneIk.WriteMessage(Encoding.UTF8.GetBytes("hello-ik"), m1);
    var (ik1Pt, _, _) = hostIk.ReadMessage(m1.AsSpan(0, ik1), pt);
    var (ik2, hPhoneIk, txPhoneIk) = hostIk.WriteMessage(Encoding.UTF8.GetBytes("ok-ik"), m2);
    var (ik2Pt, hHostIk, txHostIk) = phoneIk.ReadMessage(m2.AsSpan(0, ik2), pt);

    using var pTx = txPhoneIk!;
    using var hTx = txHostIk!;

    // Out-of-order & packet loss simulation (nonces 10, 11, 12, 13; drop 11, deliver 10, 13, 12)
    var pkts = new Dictionary<ulong, byte[]>();
    foreach (ulong seq in new ulong[] { 10, 11, 12, 13 })
    {
        pTx.SetSendNonce(seq);
        var msg = Encoding.UTF8.GetBytes($"state-{seq}");
        var outBuf = new byte[msg.Length + Transport.TagSize];
        int len = pTx.WriteMessage(msg, outBuf);
        pkts[seq] = outBuf[..len];
    }

    foreach (ulong seq in new ulong[] { 10UL, 13UL, 12UL })
    {
        hTx.SetReceiveNonce(seq);
        int len = hTx.ReadMessage(pkts[seq], pt);
        var decoded = Encoding.UTF8.GetString(pt, 0, len);
        if (decoded != $"state-{seq}")
            throw new Exception($"Reordered decrypt mismatch for {seq}: {decoded}");
    }
    Console.WriteLine("  PASS live XX+IK + explicit SetSendNonce/SetReceiveNonce out-of-order (10, drop 11, 13, 12)");
}

static void TestNoiseNet(JsonElement vectors)
{
    foreach (var v in vectors.EnumerateArray())
    {
        var name = v.GetProperty("protocol_name").GetString()!;
        var pattern = name.Contains("_XX_") ? Noise.HandshakePattern.XX : Noise.HandshakePattern.IK;
        var proto = new Noise.Protocol(pattern, Noise.CipherFunction.ChaChaPoly, Noise.HashFunction.Sha256);

        var initS = Hex(v.GetProperty("init_static").GetString()!);
        var respS = Hex(v.GetProperty("resp_static").GetString()!);
        byte[]? initRs = v.TryGetProperty("init_remote_static", out var irs) ? Hex(irs.GetString()!) : null;
        var prologue = Hex(v.GetProperty("init_prologue").GetString()!);

        using var initHs = proto.Create(true, prologue, initS, initRs);
        using var respHs = proto.Create(false, prologue, respS, null);

        // Set internal ephemeral keys if possible via reflection to verify vectors
        var eProp = initHs.GetType().GetField("e", BindingFlags.Instance | BindingFlags.NonPublic);
        Console.WriteLine($"  Noise.NET HandshakeState internal 'e' field found={eProp != null}");

        // Check Transport public API for SetNonce or key export
        var transportMethods = typeof(Noise.Transport).GetMethods().Select(m => m.Name).ToArray();
        Console.WriteLine($"  Noise.NET Transport public methods: {string.Join(", ", transportMethods)}");

        // Run live handshake with Noise.NET to verify XX/IK work
        using var kpI = Noise.KeyPair.Generate();
        using var kpR = Noise.KeyPair.Generate();
        using var iHs = proto.Create(true, prologue, kpI.PrivateKey, pattern == Noise.HandshakePattern.IK ? kpR.PublicKey : null);
        using var rHs = proto.Create(false, prologue, kpR.PrivateKey, null);

        var buf = new byte[512];
        var pt = new byte[512];
        var (w1, _, _) = iHs.WriteMessage(default, buf);
        rHs.ReadMessage(buf.AsSpan(0, w1), pt);
        var (w2, hR, tR) = rHs.WriteMessage(default, buf);
        var (_, hI, tI) = iHs.ReadMessage(buf.AsSpan(0, w2), pt);
        if (pattern == Noise.HandshakePattern.XX)
        {
            var (w3, hI3, tI3) = iHs.WriteMessage(default, buf);
            var (_, hR3, tR3) = rHs.ReadMessage(buf.AsSpan(0, w3), pt);
            tI = tI3; tR = tR3; hI = hI3; hR = hR3;
        }
        using var ti = tI!;
        using var tr = tR!;
        int c1 = ti.WriteMessage(Encoding.UTF8.GetBytes("ping"), buf);
        int p1 = tr.ReadMessage(buf.AsSpan(0, c1), pt);
        Console.WriteLine($"  Noise.NET live {name} OK; explicit nonce/key export supported = FALSE (strictly sequential Transport)");
        break; // one check of Transport API suffices, let's test both patterns live
    }
    // Verify both XX and IK live in Noise.NET
    foreach (var pat in new[] { Noise.HandshakePattern.XX, Noise.HandshakePattern.IK })
    {
        var proto = new Noise.Protocol(pat, Noise.CipherFunction.ChaChaPoly, Noise.HashFunction.Sha256);
        using var kpI = Noise.KeyPair.Generate();
        using var kpR = Noise.KeyPair.Generate();
        using var iHs = proto.Create(true, null, kpI.PrivateKey, pat == Noise.HandshakePattern.IK ? kpR.PublicKey : null);
        using var rHs = proto.Create(false, null, kpR.PrivateKey, null);
        var buf = new byte[512];
        var pt = new byte[512];
        var (w1, _, _) = iHs.WriteMessage(default, buf);
        rHs.ReadMessage(buf.AsSpan(0, w1), pt);
        var (w2, _, tR) = rHs.WriteMessage(default, buf);
        var (_, _, tI) = iHs.ReadMessage(buf.AsSpan(0, w2), pt);
        if (pat == Noise.HandshakePattern.XX)
        {
            var (w3, _, tI3) = iHs.WriteMessage(default, buf);
            var (_, _, tR3) = rHs.ReadMessage(buf.AsSpan(0, w3), pt);
            tI = tI3; tR = tR3;
        }
        tI!.Dispose();
        tR!.Dispose();
        Console.WriteLine($"  PASS live {pat} (rev 33; no SetNonce/key-export)");
    }
}

static void TestNSecFallback()
{
    using var a = Key.Create(KeyAgreementAlgorithm.X25519);
    using var b = Key.Create(KeyAgreementAlgorithm.X25519);
    using var ss1 = KeyAgreementAlgorithm.X25519.Agree(a, b.PublicKey)!;
    using var symKey = KeyDerivationAlgorithm.HkdfSha256.DeriveKey(
        ss1, ReadOnlySpan<byte>.Empty, ReadOnlySpan<byte>.Empty, AeadAlgorithm.ChaCha20Poly1305);

    var nonce10 = new byte[12];
    BitConverter.TryWriteBytes(nonce10.AsSpan(4, 8), 10UL);
    var ct = AeadAlgorithm.ChaCha20Poly1305.Encrypt(symKey, nonce10, ReadOnlySpan<byte>.Empty, Encoding.UTF8.GetBytes("nsec-explicit-nonce"));
    var pt = AeadAlgorithm.ChaCha20Poly1305.Decrypt(symKey, nonce10, ReadOnlySpan<byte>.Empty, ct);
    Console.WriteLine($"  PASS NSec X25519 + HKDF-SHA256 + ChaCha20Poly1305 explicit nonce -> \"{Encoding.UTF8.GetString(pt!)}\" (no Noise handshake state machine)");
}

static void RunInteropResponder()
{
    var xx = NoiseProtocol.Parse("Noise_XX_25519_ChaChaPoly_SHA256");
    using var hostStatic = xx.GenerateKeyPair();
    Console.WriteLine(Convert.ToHexString(hostStatic.PublicKey).ToLowerInvariant());

    // 1. XX handshake (host = responder)
    using var hostXx = xx.CreateHandshake(false, s: hostStatic);
    var buf = new byte[4096];
    var pt = new byte[4096];
    var m1 = Convert.FromHexString(Console.ReadLine()!);
    hostXx.ReadMessage(m1, pt);
    var (n2, _, _) = hostXx.WriteMessage(default, buf);
    Console.WriteLine(Convert.ToHexString(buf.AsSpan(0, n2)).ToLowerInvariant());
    var m3 = Convert.FromHexString(Console.ReadLine()!);
    var (_, hXx, txXx) = hostXx.ReadMessage(m3, pt);
    var phonePub = hostXx.RemoteStaticPublicKey!;
    txXx!.Dispose();
    Console.WriteLine($"{Convert.ToHexString(hXx!).ToLowerInvariant()}:{Convert.ToHexString(phonePub).ToLowerInvariant()}");

    // 2. IK handshake (host = responder)
    var ik = NoiseProtocol.Parse("Noise_IK_25519_ChaChaPoly_SHA256");
    using var hostIk = ik.CreateHandshake(false, s: hostStatic);
    var ik1 = Convert.FromHexString(Console.ReadLine()!);
    var (ik1Len, _, _) = hostIk.ReadMessage(ik1, pt);
    var (ik2Len, hIk, txIk) = hostIk.WriteMessage(Encoding.UTF8.GetBytes("host-ok"), buf);
    Console.WriteLine($"{Convert.ToHexString(buf.AsSpan(0, ik2Len)).ToLowerInvariant()}:{Convert.ToHexString(hIk!).ToLowerInvariant()}:{Encoding.UTF8.GetString(pt, 0, ik1Len)}");

    using var hTx = txIk!;
    for (int i = 0; i < 3; i++)
    {
        var line = Console.ReadLine()!.Split(':');
        ulong seq = ulong.Parse(line[0]);
        var ct = Convert.FromHexString(line[1]);
        hTx.SetReceiveNonce(seq);
        int pLen = hTx.ReadMessage(ct, pt);
        Console.WriteLine(Encoding.UTF8.GetString(pt, 0, pLen));
    }
}
