package de.klangraum.sued.data

import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.DurableState
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind

/**
 * Minimal, dependency-free JSON codec for [DurableState].
 *
 * The durable snapshot is stored as JSON text in app-private SharedPreferences.
 * A small hand-rolled codec keeps this pure JVM (no Android `org.json` runtime
 * dependency), so StateStore logic stays testable without a device.
 */
internal object DurableCodec {

    fun encode(state: DurableState): String = buildString {
        append('{')
        append("\"v\":1,")
        append("\"deviceId\":").append(quote(state.deviceId)).append(',')
        append("\"snapshot\":").append(encodeReading(state.snapshot)).append(',')
        append("\"lastAppWrite\":").append(encodeChange(state.lastAppWrite))
        append('}')
    }

    fun decode(text: String?): DurableState? {
        if (text.isNullOrBlank()) return null
        return try {
            val root = Parser(text).parse() as? Map<*, *> ?: return null
            val deviceId = root["deviceId"] as? String
            val snapshot = (root["snapshot"] as? Map<*, *>)?.let(::decodeReading)
            val lastAppWrite = (root["lastAppWrite"] as? Map<*, *>)?.let(::decodeChange)
            DurableState(deviceId, snapshot, lastAppWrite)
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeReading(reading: DeviceReading?): String {
        if (reading == null) return "null"
        return buildString {
            append('{')
            append("\"deviceId\":").append(quote(reading.deviceId)).append(',')
            append("\"mode\":").append(quote(reading.mode.name)).append(',')
            append("\"attenuation\":").append(reading.attenuation?.toString() ?: "null").append(',')
            append("\"eq\":").append(encodeEq(reading.eq)).append(',')
            append("\"kind\":").append(quote(reading.kind.name))
            append('}')
        }
    }

    private fun encodeChange(change: ProfileChange?): String {
        if (change == null) return "null"
        return buildString {
            append('{')
            append("\"mode\":").append(change.mode?.let { quote(it.name) } ?: "null").append(',')
            append("\"attenuation\":").append(change.attenuation?.toString() ?: "null").append(',')
            append("\"eq\":").append(encodeEq(change.eq))
            append('}')
        }
    }

    private fun encodeEq(eq: Map<EqBand, Int>): String = buildString {
        append('{')
        var first = true
        for (band in EqBand.entries) {
            val value = eq[band] ?: continue
            if (!first) append(',')
            first = false
            append(quote(band.name)).append(':').append(value)
        }
        append('}')
    }

    private fun decodeReading(map: Map<*, *>): DeviceReading? {
        val deviceId = map["deviceId"] as? String ?: return null
        val mode = (map["mode"] as? String)
            ?.let { runCatching { Mode.valueOf(it) }.getOrNull() } ?: return null
        val attenuation = (map["attenuation"] as? Number)?.toInt()
        val eq = decodeEq(map["eq"] as? Map<*, *>) ?: return null
        val kind = (map["kind"] as? String)
            ?.let { runCatching { ProfileKind.valueOf(it) }.getOrNull() } ?: return null
        return DeviceReading(deviceId, mode, attenuation, eq, kind)
    }

    private fun decodeChange(map: Map<*, *>): ProfileChange {
        val mode = (map["mode"] as? String)
            ?.let { runCatching { Mode.valueOf(it) }.getOrNull() }
        val attenuation = (map["attenuation"] as? Number)?.toInt()
        val eq = decodeEq(map["eq"] as? Map<*, *>) ?: emptyMap()
        return ProfileChange(mode, attenuation, eq)
    }

    private fun decodeEq(map: Map<*, *>?): Map<EqBand, Int>? {
        if (map == null) return null
        val result = mutableMapOf<EqBand, Int>()
        for ((key, value) in map) {
            val band = (key as? String)
                ?.let { runCatching { EqBand.valueOf(it) }.getOrNull() } ?: continue
            val intValue = (value as? Number)?.toInt() ?: continue
            result[band] = intValue
        }
        return result
    }

    private fun quote(value: String?): String {
        if (value == null) return "null"
        val out = StringBuilder(value.length + 2).append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch < ' ') {
                    out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(ch)
                }
            }
        }
        return out.append('"').toString()
    }

    /** Strict JSON reader for the subset emitted by [encode] (objects, strings, numbers, null, booleans). */
    private class Parser(private val text: String) {
        private var index = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = readValue()
            skipWhitespace()
            return value
        }

        private fun readValue(): Any? {
            skipWhitespace()
            if (index >= text.length) throw IllegalArgumentException("unexpected end of JSON")
            return when (val c = text[index]) {
                '{' -> readObject()
                '"' -> readString()
                'n' -> {
                    expect("null")
                    null
                }
                't' -> {
                    expect("true")
                    true
                }
                'f' -> {
                    expect("false")
                    false
                }
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("unexpected character $c")
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect("{")
            skipWhitespace()
            val map = linkedMapOf<String, Any?>()
            if (peek('}')) {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(":")
                skipWhitespace()
                map[key] = readValue()
                skipWhitespace()
                when {
                    peek(',') -> {
                        index++
                        continue
                    }
                    peek('}') -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("malformed object")
                }
            }
        }

        private fun readString(): String {
            expect("\"")
            val out = StringBuilder()
            while (index < text.length) {
                when (val c = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= text.length) throw IllegalArgumentException("bad escape")
                        when (val escaped = text[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (index + 4 > text.length) throw IllegalArgumentException("bad unicode escape")
                                out.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("bad escape \\$escaped")
                        }
                    }
                    else -> out.append(c)
                }
            }
            throw IllegalArgumentException("unterminated string")
        }

        private fun readNumber(): Number {
            val start = index
            if (peek('-')) index++
            while (index < text.length && text[index].isDigit()) index++
            if (index < text.length && text[index] == '.') {
                index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val token = text.substring(start, index)
            return if (token.contains('.')) token.toDouble() else token.toLong()
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun peek(c: Char): Boolean = index < text.length && text[index] == c

        private fun expect(token: String) {
            if (!text.startsWith(token, index)) throw IllegalArgumentException("expected $token")
            index += token.length
        }
    }
}