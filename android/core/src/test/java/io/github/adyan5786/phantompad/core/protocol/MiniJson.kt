package io.github.adyan5786.phantompad.core.protocol

import java.io.File

internal sealed interface JsonVal {
    data class Obj(val map: Map<String, JsonVal>) : JsonVal
    data class Arr(val list: List<JsonVal>) : JsonVal
    data class Str(val value: String) : JsonVal
    data class Num(val raw: String) : JsonVal
    data class Bool(val value: Boolean) : JsonVal
    data object Null : JsonVal
}

internal fun JsonVal.asObj(): Map<String, JsonVal> = (this as JsonVal.Obj).map
internal fun JsonVal.asArr(): List<JsonVal> = (this as JsonVal.Arr).list
internal fun JsonVal.asStr(): String = (this as JsonVal.Str).value
internal fun JsonVal.asInt(): Int = (this as JsonVal.Num).raw.toInt()
internal fun JsonVal.asLong(): Long = (this as JsonVal.Num).raw.toLong()
internal fun JsonVal.asDouble(): Double = (this as JsonVal.Num).raw.toDouble()
internal fun JsonVal.asBool(): Boolean = (this as JsonVal.Bool).value
internal fun JsonVal.asU64Long(): Long = java.lang.Long.parseUnsignedLong((this as JsonVal.Num).raw)

internal fun Map<String, JsonVal>.str(k: String): String = getValue(k).asStr()
internal fun Map<String, JsonVal>.int(k: String): Int = getValue(k).asInt()
internal fun Map<String, JsonVal>.u32(k: String): Long = getValue(k).asLong()
internal fun Map<String, JsonVal>.u64(k: String): Long = getValue(k).asU64Long()

internal object MiniJson {
    fun parseObj(text: String): Map<String, JsonVal> = MiniJsonParser(text).parse().asObj()
}

internal object TestVectors {
    fun vectorsDir(): File {
        val prop = System.getProperty("phantompad.vectorsDir")
            ?: error("Missing system property phantompad.vectorsDir")
        return File(prop).also { check(it.isDirectory) { "Not a directory: ${it.absolutePath}" } }
    }

    fun readJsonFile(fileName: String): Map<String, JsonVal> =
        MiniJsonParser(File(vectorsDir(), fileName).readText(Charsets.UTF_8)).parse().asObj()

    fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}

private class MiniJsonParser(private val src: String) {
    private var i = 0

    fun parse(): JsonVal {
        skipWs()
        return parseVal()
    }

    private fun parseVal(): JsonVal {
        skipWs()
        return when (val c = src[i]) {
            '{' -> parseObj()
            '[' -> parseArr()
            '"' -> JsonVal.Str(parseStr())
            't' -> { i += 4; JsonVal.Bool(true) }
            'f' -> { i += 5; JsonVal.Bool(false) }
            'n' -> { i += 4; JsonVal.Null }
            '-', in '0'..'9' -> parseNum()
            else -> error("Unexpected char '$c' at $i")
        }
    }

    private fun parseObj(): JsonVal.Obj {
        i++ // '{'
        val map = LinkedHashMap<String, JsonVal>()
        skipWs()
        if (src[i] == '}') { i++; return JsonVal.Obj(map) }
        while (true) {
            skipWs()
            val key = parseStr()
            skipWs()
            require(src[i++] == ':')
            map[key] = parseVal()
            skipWs()
            if (src[i] == ',') { i++; continue }
            require(src[i++] == '}')
            return JsonVal.Obj(map)
        }
    }

    private fun parseArr(): JsonVal.Arr {
        i++ // '['
        val list = ArrayList<JsonVal>()
        skipWs()
        if (src[i] == ']') { i++; return JsonVal.Arr(list) }
        while (true) {
            list.add(parseVal())
            skipWs()
            if (src[i] == ',') { i++; continue }
            require(src[i++] == ']')
            return JsonVal.Arr(list)
        }
    }

    private fun parseStr(): String {
        require(src[i++] == '"')
        val sb = StringBuilder()
        while (true) {
            val c = src[i++]
            if (c == '"') return sb.toString()
            if (c == '\\') {
                when (val e = src[i++]) {
                    '"', '\\', '/' -> sb.append(e)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        sb.append(src.substring(i, i + 4).toInt(16).toChar())
                        i += 4
                    }
                    else -> error("Bad escape \\$e")
                }
            } else {
                sb.append(c)
            }
        }
    }

    private fun parseNum(): JsonVal.Num {
        val start = i
        if (src[i] == '-') i++
        while (i < src.length && src[i] in '0'..'9') i++
        if (i < src.length && src[i] == '.') {
            i++
            while (i < src.length && src[i] in '0'..'9') i++
        }
        if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
            i++
            if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
            while (i < src.length && src[i] in '0'..'9') i++
        }
        return JsonVal.Num(src.substring(start, i))
    }

    private fun skipWs() {
        while (i < src.length && src[i].isWhitespace()) i++
    }
}
