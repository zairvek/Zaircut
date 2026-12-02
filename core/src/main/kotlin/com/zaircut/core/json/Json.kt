package com.zaircut.core.json

/**
 * Minimal JSON reader/writer with no external dependencies.
 *
 * Values are represented as: null, Boolean, Long, Double, String, List<Any?>, Map<String, Any?>.
 * Kept dependency-free so the core module compiles and is tested on any JVM.
 */
object Json {

    fun parse(text: String): Any? = Parser(text).parseDocument()

    fun stringify(value: Any?, indent: Int = 0): String {
        val sb = StringBuilder()
        write(sb, value, indent, 0)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, value: Any?, indent: Int, level: Int) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(value.toString())
            is Float -> writeDouble(sb, value.toDouble())
            is Double -> writeDouble(sb, value)
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    newline(sb, indent, level + 1)
                    writeString(sb, k.toString())
                    sb.append(if (indent > 0) ": " else ":")
                    write(sb, v, indent, level + 1)
                }
                if (!first) newline(sb, indent, level)
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (v in value) {
                    if (!first) sb.append(',')
                    first = false
                    newline(sb, indent, level + 1)
                    write(sb, v, indent, level + 1)
                }
                if (!first) newline(sb, indent, level)
                sb.append(']')
            }
            is FloatArray -> write(sb, value.toList(), indent, level)
            is IntArray -> write(sb, value.toList(), indent, level)
            is LongArray -> write(sb, value.toList(), indent, level)
            else -> writeString(sb, value.toString())
        }
    }

    private fun newline(sb: StringBuilder, indent: Int, level: Int) {
        if (indent <= 0) return
        sb.append('\n')
        repeat(indent * level) { sb.append(' ') }
    }

    private fun writeDouble(sb: StringBuilder, d: Double) {
        if (d.isNaN() || d.isInfinite()) {
            sb.append("null")
        } else if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) {
            sb.append(d.toLong().toString())
        } else {
            sb.append(d.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') {
                    sb.append("\\u")
                    sb.append(String.format("%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    class ParseException(message: String) : RuntimeException(message)

    private class Parser(private val s: String) {
        private var i = 0

        fun parseDocument(): Any? {
            skipWs()
            val v = parseValue()
            skipWs()
            if (i != s.length) throw ParseException("Unexpected trailing data at $i")
            return v
        }

        private fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) throw ParseException("Unexpected end of input")
            return when (val c = s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) parseNumber() else throw ParseException("Unexpected '$c' at $i")
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) throw ParseException("Expected $word at $i")
            i += word.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            skipWs()
            if (peek() == '}') { i++; return map }
            while (true) {
                skipWs()
                if (peek() != '"') throw ParseException("Expected key at $i")
                val key = parseString()
                skipWs()
                if (peek() != ':') throw ParseException("Expected ':' at $i")
                i++
                map[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> throw ParseException("Expected ',' or '}' at $i")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            i++ // [
            skipWs()
            if (peek() == ']') { i++; return list }
            while (true) {
                list.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> throw ParseException("Expected ',' or ']' at $i")
                }
            }
        }

        private fun parseString(): String {
            val sb = StringBuilder()
            i++ // opening quote
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw ParseException("Bad escape")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw ParseException("Bad unicode escape")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> throw ParseException("Bad escape '\\$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw ParseException("Unterminated string")
        }

        private fun parseNumber(): Any {
            val start = i
            if (peek() == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var isDouble = false
            if (i < s.length && s[i] == '.') {
                isDouble = true
                i++
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isDouble = true
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val token = s.substring(start, i)
            return if (isDouble) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }
    }
}

/** Typed, defaulting accessors over a parsed JSON object. Unknown/missing keys fall back to defaults. */
class JsonObj(val map: Map<String, Any?>) {
    fun has(key: String) = map.containsKey(key) && map[key] != null
    fun str(key: String, def: String = ""): String = map[key] as? String ?: def
    fun strOrNull(key: String): String? = map[key] as? String
    fun long(key: String, def: Long = 0L): Long = (map[key] as? Number)?.toLong() ?: def
    fun int(key: String, def: Int = 0): Int = (map[key] as? Number)?.toInt() ?: def
    fun float(key: String, def: Float = 0f): Float = (map[key] as? Number)?.toFloat() ?: def
    fun bool(key: String, def: Boolean = false): Boolean = map[key] as? Boolean ?: def
    fun obj(key: String): JsonObj? = (map[key] as? Map<*, *>)?.let { JsonObj(it.toStringKeyed()) }
    fun objs(key: String): List<JsonObj> =
        (map[key] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let { m -> JsonObj(m.toStringKeyed()) } } ?: emptyList()
    fun floats(key: String): List<Float> = (map[key] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() } ?: emptyList()
    fun strings(key: String): List<String> = (map[key] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    inline fun <reified E : Enum<E>> enum(key: String, def: E): E {
        val name = map[key] as? String ?: return def
        return enumValues<E>().firstOrNull { it.name == name } ?: def
    }

    companion object {
        fun parse(text: String): JsonObj {
            val v = Json.parse(text) as? Map<*, *> ?: throw Json.ParseException("Root is not an object")
            return JsonObj(v.toStringKeyed())
        }
    }
}

private fun Map<*, *>.toStringKeyed(): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>(size)
    for ((k, v) in this) out[k.toString()] = v
    return out
}
