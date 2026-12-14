package com.suyi.fit.data.backup

/**
 * 零第三方依赖的严格 JSON 读写。
 * 只服务本地备份/导入：不追求完整性，只追求"坏数据必须失败而不是猜"。
 */
sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val value: Double) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

object Json {

    fun obj(vararg pairs: Pair<String, JsonValue>): JsonValue.Obj = JsonValue.Obj(linkedMapOf(*pairs))

    fun arr(items: List<JsonValue>): JsonValue.Arr = JsonValue.Arr(items)

    fun str(value: String?): JsonValue = if (value == null) JsonValue.Null else JsonValue.Str(value)

    fun num(value: Double?): JsonValue = if (value == null || !value.isFinite()) JsonValue.Null else JsonValue.Num(value)

    fun int(value: Int?): JsonValue = num(value?.toDouble())

    fun long(value: Long?): JsonValue = num(value?.toDouble())

    fun bool(value: Boolean): JsonValue = JsonValue.Bool(value)

    fun parse(text: String): JsonValue? {
        if (text.isBlank()) return null
        val reader = Reader(text)
        return try {
            val value = reader.readValue(0)
            reader.skipWhitespace()
            if (!reader.atEnd()) null else value
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun write(value: JsonValue): String {
        val builder = StringBuilder(256)
        writeValue(builder, value)
        return builder.toString()
    }

    private fun writeValue(out: StringBuilder, value: JsonValue) {
        when (value) {
            is JsonValue.Obj -> {
                out.append('{')
                var first = true
                for ((key, child) in value.fields) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, key)
                    out.append(':')
                    writeValue(out, child)
                }
                out.append('}')
            }
            is JsonValue.Arr -> {
                out.append('[')
                value.items.forEachIndexed { index, child ->
                    if (index > 0) out.append(',')
                    writeValue(out, child)
                }
                out.append(']')
            }
            is JsonValue.Str -> writeString(out, value.value)
            is JsonValue.Num -> {
                val number = value.value
                if (number == number.toLong().toDouble()) out.append(number.toLong()) else out.append(number)
            }
            is JsonValue.Bool -> out.append(if (value.value) "true" else "false")
            JsonValue.Null -> out.append("null")
        }
    }

    private fun writeString(out: StringBuilder, value: String) {
        out.append('"')
        for (char in value) {
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') {
                    out.append("\\u").append(char.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(char)
                }
            }
        }
        out.append('"')
    }

    private class Reader(private val text: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun readValue(depth: Int): JsonValue {
            if (depth > 64) throw IllegalArgumentException("too deep")
            skipWhitespace()
            if (index >= text.length) throw IllegalArgumentException("unexpected end")
            return when (val char = text[index]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> JsonValue.Str(readString())
                't' -> readLiteral("true", JsonValue.Bool(true))
                'f' -> readLiteral("false", JsonValue.Bool(false))
                'n' -> readLiteral("null", JsonValue.Null)
                else -> if (char == '-' || char.isDigit()) readNumber() else throw IllegalArgumentException("bad char")
            }
        }

        private fun readLiteral(literal: String, value: JsonValue): JsonValue {
            if (!text.startsWith(literal, index)) throw IllegalArgumentException("bad literal")
            index += literal.length
            return value
        }

        private fun readObject(depth: Int): JsonValue {
            index++
            val fields = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                if (index >= text.length || text[index] != ':') throw IllegalArgumentException("missing colon")
                index++
                fields[key] = readValue(depth + 1)
                skipWhitespace()
                if (index >= text.length) throw IllegalArgumentException("unterminated object")
                when (text[index]) {
                    ',' -> index++
                    '}' -> { index++; return JsonValue.Obj(fields) }
                    else -> throw IllegalArgumentException("bad object")
                }
            }
        }

        private fun readArray(depth: Int): JsonValue {
            index++
            val items = ArrayList<JsonValue>()
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                return JsonValue.Arr(items)
            }
            while (true) {
                items.add(readValue(depth + 1))
                skipWhitespace()
                if (index >= text.length) throw IllegalArgumentException("unterminated array")
                when (text[index]) {
                    ',' -> index++
                    ']' -> { index++; return JsonValue.Arr(items) }
                    else -> throw IllegalArgumentException("bad array")
                }
            }
        }

        private fun readString(): String {
            if (index >= text.length || text[index] != '"') throw IllegalArgumentException("expected string")
            index++
            val builder = StringBuilder()
            while (true) {
                if (index >= text.length) throw IllegalArgumentException("unterminated string")
                val char = text[index++]
                when (char) {
                    '"' -> return builder.toString()
                    '\\' -> {
                        if (index >= text.length) throw IllegalArgumentException("bad escape")
                        when (val escaped = text[index++]) {
                            '"' -> builder.append('"')
                            '\\' -> builder.append('\\')
                            '/' -> builder.append('/')
                            'b' -> builder.append('\b')
                            'f' -> builder.append('\u000C')
                            'n' -> builder.append('\n')
                            'r' -> builder.append('\r')
                            't' -> builder.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) throw IllegalArgumentException("bad unicode")
                                val hex = text.substring(index, index + 4)
                                index += 4
                                builder.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("bad escape: " + escaped)
                        }
                    }
                    else -> builder.append(char)
                }
            }
        }

        private fun readNumber(): JsonValue {
            val start = index
            if (index < text.length && text[index] == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] == '.' || text[index] == 'e' || text[index] == 'E' || text[index] == '+' || text[index] == '-')) {
                index++
            }
            val raw = text.substring(start, index)
            val value = raw.toDoubleOrNull() ?: throw IllegalArgumentException("bad number")
            if (!value.isFinite()) throw IllegalArgumentException("non finite")
            return JsonValue.Num(value)
        }
    }
}

// ---- 安全取值助手：任何类型不符都返回 null，绝不抛异常 ----

fun JsonValue?.asObject(): JsonValue.Obj? = this as? JsonValue.Obj
fun JsonValue?.asArray(): List<JsonValue> = (this as? JsonValue.Arr)?.items ?: emptyList()
fun JsonValue?.asStringOrNull(): String? = (this as? JsonValue.Str)?.value
fun JsonValue?.asBoolOrNull(): Boolean? = (this as? JsonValue.Bool)?.value
fun JsonValue?.asLongOrNull(): Long? = (this as? JsonValue.Num)?.value?.toLong()
fun JsonValue?.asIntOrNull(): Int? = (this as? JsonValue.Num)?.value?.toInt()
fun JsonValue?.asDoubleOrNull(): Double? = (this as? JsonValue.Num)?.value?.takeIf { it.isFinite() }

fun JsonValue.Obj.field(name: String): JsonValue? = fields[name]
fun JsonValue.Obj.string(name: String): String? = fields[name].asStringOrNull()
fun JsonValue.Obj.long(name: String): Long? = fields[name].asLongOrNull()
fun JsonValue.Obj.int(name: String): Int? = fields[name].asIntOrNull()
fun JsonValue.Obj.double(name: String): Double? = fields[name].asDoubleOrNull()
fun JsonValue.Obj.bool(name: String): Boolean? = fields[name].asBoolOrNull()
fun JsonValue.Obj.obj(name: String): JsonValue.Obj? = fields[name].asObject()
fun JsonValue.Obj.array(name: String): List<JsonValue> = fields[name].asArray()
