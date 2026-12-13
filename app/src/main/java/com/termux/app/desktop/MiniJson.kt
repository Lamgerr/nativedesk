package com.termux.app.desktop

/**
 * Small JSON reader/writer used by the on-disk state and health files.
 *
 * Android's org.json is not available to plain JVM unit tests, and the files
 * only need objects, arrays, strings, numbers, booleans and null.
 */
object MiniJson {
    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Byte, is Short, is Int, is Long -> value.toString()
        is Float -> if (value.isFinite()) value.toString() else "null"
        is Double -> if (value.isFinite()) value.toString() else "null"
        is Map<*, *> -> value.entries.joinToString(prefix = "{", postfix = "}") { (key, item) ->
            quote(key.toString()) + ":" + stringify(item)
        }
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]") { stringify(it) }
        is Array<*> -> value.joinToString(prefix = "[", postfix = "]") { stringify(it) }
        else -> quote(value.toString())
    }

    fun parse(text: String): Any? = Parser(text).parse()

    @Suppress("UNCHECKED_CAST")
    fun objectOrEmpty(value: Any?): Map<String, Any?> =
        value as? Map<String, Any?> ?: emptyMap()

    fun listOrEmpty(value: Any?): List<Any?> = value as? List<Any?> ?: emptyList()

    fun string(value: Any?, fallback: String = ""): String = value as? String ?: fallback

    fun long(value: Any?, fallback: Long = 0L): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: fallback
        else -> fallback
    }

    fun int(value: Any?, fallback: Int = 0): Int = long(value, fallback.toLong()).toInt()

    fun boolean(value: Any?, fallback: Boolean = false): Boolean = when (value) {
        is Boolean -> value
        is String -> value.equals("true", ignoreCase = true)
        else -> fallback
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (character in value) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (character < ' ') append("\\u%04x".format(character.code)) else append(character)
            }
        }
        append('"')
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = readValue()
            skipWhitespace()
            require(index == text.length) { "Trailing JSON at $index" }
            return value
        }

        private fun readValue(): Any? {
            skipWhitespace()
            require(index < text.length) { "Unexpected end of JSON" }
            return when (val character = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> {
                    require(character == '-' || character.isDigit()) { "Unexpected JSON character '$character'" }
                    readNumber()
                }
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                index++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                result[key] = readValue()
                skipWhitespace()
                when {
                    peek(',') -> index++
                    peek('}') -> { index++; return result }
                    else -> error("Expected ',' or '}' at $index")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                index++
                return result
            }
            while (true) {
                result += readValue()
                skipWhitespace()
                when {
                    peek(',') -> index++
                    peek(']') -> { index++; return result }
                    else -> error("Expected ',' or ']' at $index")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val result = StringBuilder()
            while (index < text.length) {
                val character = text[index++]
                when (character) {
                    '"' -> return result.toString()
                    '\\' -> {
                        require(index < text.length) { "Unterminated escape" }
                        when (val escaped = text[index++]) {
                            '"' -> result.append('"')
                            '\\' -> result.append('\\')
                            '/' -> result.append('/')
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length) { "Short unicode escape" }
                                result.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> error("Invalid escape \\$escaped")
                        }
                    }
                    else -> result.append(character)
                }
            }
            error("Unterminated string")
        }

        private fun readNumber(): Number {
            val start = index
            if (peek('-')) index++
            while (index < text.length && text[index].isDigit()) index++
            var floating = false
            if (peek('.')) {
                floating = true
                index++
                while (index < text.length && text[index].isDigit()) index++
            }
            if (peek('e') || peek('E')) {
                floating = true
                index++
                if (peek('+') || peek('-')) index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val number = text.substring(start, index)
            return if (floating) number.toDouble() else number.toLong()
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            require(text.startsWith(literal, index)) { "Expected $literal at $index" }
            index += literal.length
            return value
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun expect(character: Char) {
            require(index < text.length && text[index] == character) { "Expected '$character' at $index" }
            index++
        }

        private fun peek(character: Char): Boolean = index < text.length && text[index] == character
    }
}
