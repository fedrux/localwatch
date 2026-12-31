package org.localwatch.core.backup

/**
 * Minimal, dependency-free JSON model + parser/writer.
 *
 * LocalWatch core intentionally has zero third-party dependencies so that the
 * privacy surface stays small and auditable. This parser is strict (no
 * comments, no trailing commas, no trailing garbage) and depth-limited.
 */
sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue

    data class Arr(val items: List<JsonValue>) : JsonValue

    data class Str(val value: String) : JsonValue

    data class Num(val value: Double) : JsonValue

    data class Bool(val value: Boolean) : JsonValue

    data object Null : JsonValue
}

fun JsonValue?.asObj(): JsonValue.Obj? = this as? JsonValue.Obj

fun JsonValue?.asArr(): JsonValue.Arr? = this as? JsonValue.Arr

fun JsonValue?.asStr(): String? = (this as? JsonValue.Str)?.value

fun JsonValue?.asNum(): Double? = (this as? JsonValue.Num)?.value

fun JsonValue?.asBool(): Boolean? = (this as? JsonValue.Bool)?.value

fun JsonValue?.field(name: String): JsonValue? = asObj()?.fields?.get(name)

fun JsonValue?.isNull(): Boolean = this == null || this is JsonValue.Null

class JsonParseException(message: String) : Exception(message)

object MiniJson {
    private const val MAX_DEPTH = 64

    fun parse(text: String): JsonValue = Parser(text).parse()

    fun stringify(value: JsonValue): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(out: StringBuilder, value: JsonValue) {
        when (value) {
            is JsonValue.Obj -> {
                out.append('{')
                var first = true
                for ((key, item) in value.fields) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, key)
                    out.append(':')
                    write(out, item)
                }
                out.append('}')
            }
            is JsonValue.Arr -> {
                out.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    write(out, item)
                }
                out.append(']')
            }
            is JsonValue.Str -> writeString(out, value.value)
            is JsonValue.Num -> {
                val number = value.value
                require(number.isFinite()) { "cannot serialize a non-finite number" }
                if (number == Math.floor(number) && Math.abs(number) < 1e15) {
                    out.append(number.toLong().toString())
                } else {
                    out.append(number.toString())
                }
            }
            is JsonValue.Bool -> out.append(value.value.toString())
            JsonValue.Null -> out.append("null")
        }
    }

    private fun writeString(out: StringBuilder, text: String) {
        out.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun parse(): JsonValue {
            skipWhitespace()
            val value = parseValue(0)
            skipWhitespace()
            if (pos != text.length) fail("unexpected trailing characters")
            return value
        }

        private fun parseValue(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) fail("JSON is nested too deeply")
            if (pos >= text.length) fail("unexpected end of input")
            return when (val ch = text[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> JsonValue.Str(parseString())
                't' -> {
                    expectLiteral("true")
                    JsonValue.Bool(true)
                }
                'f' -> {
                    expectLiteral("false")
                    JsonValue.Bool(false)
                }
                'n' -> {
                    expectLiteral("null")
                    JsonValue.Null
                }
                else -> if (ch == '-' || ch in '0'..'9') parseNumber() else fail("unexpected character '$ch'")
            }
        }

        private fun parseObject(depth: Int): JsonValue.Obj {
            expect('{')
            skipWhitespace()
            val fields = LinkedHashMap<String, JsonValue>()
            if (peek() == '}') {
                pos++
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') fail("expected a string key")
                val key = parseString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                fields[key] = parseValue(depth + 1)
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonValue.Obj(fields)
                    }
                    else -> fail("expected ',' or '}' in object")
                }
            }
        }

        private fun parseArray(depth: Int): JsonValue.Arr {
            expect('[')
            skipWhitespace()
            val items = ArrayList<JsonValue>()
            if (peek() == ']') {
                pos++
                return JsonValue.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items.add(parseValue(depth + 1))
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonValue.Arr(items)
                    }
                    else -> fail("expected ',' or ']' in array")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val builder = StringBuilder()
            while (true) {
                if (pos >= text.length) fail("unterminated string")
                val ch = text[pos++]
                when (ch) {
                    '"' -> return builder.toString()
                    '\\' -> {
                        if (pos >= text.length) fail("unterminated escape")
                        when (val escape = text[pos++]) {
                            '"' -> builder.append('"')
                            '\\' -> builder.append('\\')
                            '/' -> builder.append('/')
                            'b' -> builder.append('\b')
                            'f' -> builder.append('\u000C')
                            'n' -> builder.append('\n')
                            'r' -> builder.append('\r')
                            't' -> builder.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail("invalid unicode escape")
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: fail("invalid unicode escape")
                                builder.append(code.toChar())
                                pos += 4
                            }
                            else -> fail("invalid escape '\\$escape'")
                        }
                    }
                    else -> {
                        if (ch < ' ') fail("unescaped control character in string")
                        builder.append(ch)
                    }
                }
            }
        }

        private fun parseNumber(): JsonValue.Num {
            val start = pos
            if (peek() == '-') pos++
            val digitsStart = pos
            while (peek() in '0'..'9') pos++
            if (pos == digitsStart) fail("invalid number")
            if (peek() == '.') {
                pos++
                val fractionStart = pos
                while (peek() in '0'..'9') pos++
                if (pos == fractionStart) fail("invalid number")
            }
            if (peek() == 'e' || peek() == 'E') {
                pos++
                if (peek() == '+' || peek() == '-') pos++
                val exponentStart = pos
                while (peek() in '0'..'9') pos++
                if (pos == exponentStart) fail("invalid number")
            }
            val value = text.substring(start, pos).toDoubleOrNull()?.takeIf { it.isFinite() }
                ?: fail("invalid number")
            return JsonValue.Num(value)
        }

        private fun expectLiteral(literal: String) {
            if (!text.startsWith(literal, pos)) fail("invalid literal")
            pos += literal.length
        }

        private fun expect(ch: Char) {
            if (peek() != ch) fail("expected '$ch'")
            pos++
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun fail(message: String): Nothing = throw JsonParseException("$message at position $pos")
    }
}
