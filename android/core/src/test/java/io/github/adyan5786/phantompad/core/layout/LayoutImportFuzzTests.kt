package io.github.adyan5786.phantompad.core.layout

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.util.Random

/**
 * Seeded fuzz tests over [LayoutTransfer.readBounded] and [LayoutTransfer.importBytes].
 * Mutates valid built-in preset JSONs, random bytes, and adversarial structures to guarantee
 * the import path never crashes, hangs, corrupts the store, or returns blank/jargon errors.
 */
class LayoutImportFuzzTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun seededMutatedPresetsAndAdversarialInputsNeverCrashOrHang() {
        val dir = tempFolder.newFolder("fuzz_layouts")
        val codec = LayoutCodec()
        val store = FileLayoutStore(dir, codec)
        val rng = Random(0x5048_414E_544F_4DL)

        val seeds = BuiltinLayouts.ALL.mapNotNull { doc ->
            (LayoutTransfer.exportBytes(doc, codec) as? LayoutEncodeResult.Success)?.json?.encodeToByteArray()
        }
        assertTrue("Expected built-in preset seeds", seeds.isNotEmpty())

        val startNs = System.nanoTime()
        // 30 s budget catches true hangs/catastrophic backtracking while tolerating CPU/disk
        // contention on shared CI runners across 1,500 iterations with file-store I/O.
        val maxDurationNs = 30_000_000_000L

        val adversarial = listOf(
            ByteArray(0),
            "{".encodeToByteArray(),
            "[]".encodeToByteArray(),
            "null".encodeToByteArray(),
            "\"string\"".encodeToByteArray(),
            "\uFEFF{}".encodeToByteArray(),
            "{\"schemaVersion\":1}".encodeToByteArray(),
            "{\"schemaVersion\":\"1\"}".encodeToByteArray(),
            "{\"schemaVersion\":999,\"id\":\"x\",\"name\":\"X\"}".encodeToByteArray(),
            "{\"schemaVersion\":1,\"id\":\"../bad\",\"name\":\"Bad\",\"widgets\":[]}".encodeToByteArray(),
            "{\"schemaVersion\":1,\"id\":\"ok\",\"name\":\"a\\u0000b\",\"widgets\":[]}".encodeToByteArray(),
            ("{\"a\":".repeat(80) + "1" + "}".repeat(80)).encodeToByteArray(),
            ("[".repeat(120) + "]".repeat(120)).encodeToByteArray(),
            byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xC0.toByte(), 0xAF.toByte()),
            ByteArray(LayoutCodec.MAX_FILE_BYTES + 32) { 'a'.code.toByte() },
        )

        for (payload in adversarial) {
            exerciseImport(payload, store, codec)
        }

        val iterations = 1_500
        for (i in 0 until iterations) {
            if (i % 100 == 0 && System.nanoTime() - startNs > maxDurationNs) {
                throw AssertionError("Layout import fuzz exceeded time budget at iteration $i")
            }
            val input = when (i % 5) {
                0, 1 -> mutatePresetJson(seeds[rng.nextInt(seeds.size)], rng)
                2 -> mutateBytes(seeds[rng.nextInt(seeds.size)], rng)
                3 -> randomJsonLikeBytes(rng)
                else -> randomRawBytes(rng)
            }
            exerciseImport(input, store, codec)
            // Also keep store below 100-layout cap across long fuzz runs so valid mutants still test save path.
            if (store.listUserLayouts().size > 20) {
                for (saved in store.listUserLayouts()) {
                    store.delete(saved.id)
                }
            }
        }

        // Verify store remains readable and contains only valid user layouts.
        for (doc in store.listUserLayouts()) {
            assertTrue(
                "Saved layout '${doc.id}' must be valid",
                LayoutValidator.validate(doc).isValid,
            )
            assertFalse("Must never overwrite built-in preset", BuiltinLayouts.isPreset(doc.id))
        }
    }

    private fun exerciseImport(payload: ByteArray, store: FileLayoutStore, codec: LayoutCodec) {
        val bounded = LayoutTransfer.readBounded(ByteArrayInputStream(payload), LayoutCodec.MAX_FILE_BYTES)
        if (payload.size > LayoutCodec.MAX_FILE_BYTES) {
            assertTrue("Oversize payload must be rejected by readBounded", bounded == null)
            val direct = LayoutTransfer.importBytes(payload, store, ImportConflictStrategy.RENAME, codec)
            assertTrue(direct is LayoutImportResult.Failure)
            return
        }
        assertTrue(bounded != null)
        val result = LayoutTransfer.importBytes(bounded!!, store, ImportConflictStrategy.RENAME, codec)
        when (result) {
            is LayoutImportResult.Success -> {
                assertTrue(LayoutValidator.validate(result.document).isValid)
                assertFalse(BuiltinLayouts.isPreset(result.document.id))
            }
            is LayoutImportResult.Failure -> {
                assertTrue("userMessage must not be blank", result.userMessage.isNotBlank())
                assertFalse(
                    "userMessage must not leak kotlinx serialization internals: ${result.userMessage}",
                    result.userMessage.contains("kotlinx.serialization"),
                )
            }
        }
    }

    private fun mutatePresetJson(seed: ByteArray, rng: Random): ByteArray {
        val text = seed.decodeToString()
        val mutated = when (rng.nextInt(10)) {
            0 -> text.replace("\"schemaVersion\":1", "\"schemaVersion\":${rng.nextInt(10) - 2}")
            1 -> text.replace(Regex("[0-9]+\\.[0-9]+")) {
                when (rng.nextInt(5)) {
                    0 -> "-1.5"
                    1 -> "999999.0"
                    2 -> "0.0"
                    3 -> "1e308"
                    else -> "null"
                }
            }
            2 -> text.replace("\"LEFT\"", "\"UNKNOWN_TARGET\"")
            3 -> text.replace("\"BUTTON\"", "\"INVALID_TYPE\"")
            4 -> text.replace("\"id\":\"", "\"id\":\"../")
            5 -> text.substring(0, rng.nextInt(text.length.coerceAtLeast(1)))
            6 -> text + text
            7 -> text.replace(",", if (rng.nextBoolean()) ",," else "")
            8 -> text.replaceFirst("\"name\":\"", "\"name\":\"" + "x".repeat(100))
            else -> text.replace(Regex("\"x\":[0-9.]+"), "\"x\":${(rng.nextDouble() * 4.0) - 2.0}")
        }
        return mutated.encodeToByteArray()
    }

    private fun mutateBytes(seed: ByteArray, rng: Random): ByteArray {
        val copy = seed.copyOf()
        if (copy.isEmpty()) return copy
        val flips = 1 + rng.nextInt(minOf(12, copy.size))
        repeat(flips) {
            val idx = rng.nextInt(copy.size)
            copy[idx] = when (rng.nextInt(3)) {
                0 -> rng.nextInt(256).toByte()
                1 -> (copy[idx].toInt() xor (1 shl rng.nextInt(8))).toByte()
                else -> 0x00
            }
        }
        return copy
    }

    private fun randomJsonLikeBytes(rng: Random): ByteArray {
        val tokens = arrayOf("{", "}", "[", "]", "\"", ":", ",", "schemaVersion", "id", "name", "widgets", "1", "true", "null", "0.5", "-9e9")
        val sb = StringBuilder()
        val count = 1 + rng.nextInt(64)
        repeat(count) {
            sb.append(tokens[rng.nextInt(tokens.size)])
        }
        return sb.toString().encodeToByteArray()
    }

    private fun randomRawBytes(rng: Random): ByteArray {
        val len = rng.nextInt(512)
        return ByteArray(len).also { rng.nextBytes(it) }
    }
}
