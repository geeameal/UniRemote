package com.geeameal.uniremote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Locale

/**
 * Minimal, bounded protobuf wire codec for the Android TV Remote v2 messages.
 * Protocol field numbers documented by androidtvremote2 and Google's Polo protocol;
 * this implementation is original, with only the required wire fields supported.
 */
internal object TvWire {
    private const val LIMIT = 65536

    fun varint(n: Int): ByteArray {
        require(n >= 0)
        var v = n
        val out = ByteArrayOutputStream()
        do {
            val b = v and 127
            v = v ushr 7
            out.write(b or if (v != 0) 128 else 0)
        } while (v != 0)
        return out.toByteArray()
    }
    private fun readVarint(input: InputStream): Long {
        var value = 0L
        repeat(10) { i ->
            val b = input.read()
            require(b >= 0) { "Incomplete protocol frame" }
            if (i == 9) require(b <= 1)
            value = value or ((b and 127).toLong() shl (i * 7))
            if (b and 128 == 0) return value
        }
        error("Invalid protocol varint")
    }
    fun num(field: Int, value: Int) = varint(field shl 3) + varint(value)
    fun bytes(field: Int, value: ByteArray) = varint((field shl 3) or 2) + varint(value.size) + value
    fun str(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
    fun message(vararg fields: ByteArray): ByteArray = fields.fold(byteArrayOf()) { a, b -> a + b }

    data class Fields(val numbers: Map<Int, Long>, val blobs: Map<Int, ByteArray>) {
        fun int(field: Int) = (numbers[field] ?: 0L).toInt()
        fun has(field: Int) = numbers.containsKey(field) || blobs.containsKey(field)
        fun nested(field: Int) = parse(blobs[field] ?: byteArrayOf())
    }
    fun parse(payload: ByteArray): Fields {
        require(payload.size <= LIMIT)
        val input = ByteArrayInputStream(payload)
        val nums = mutableMapOf<Int, Long>()
        val blobs = mutableMapOf<Int, ByteArray>()
        while (input.available() > 0) {
            val tag = readVarint(input)
            require(tag in 1..Int.MAX_VALUE.toLong())
            val field = (tag ushr 3).toInt()
            require(field > 0)
            when ((tag and 7).toInt()) {
                0 -> nums[field] = readVarint(input)
                1 -> require(input.skip(8) == 8L)
                2 -> {
                    val count = readVarint(input)
                    require(count in 0..input.available().toLong())
                    blobs[field] = ByteArray(count.toInt()).also { DataInputStream(input).readFully(it) }
                }
                5 -> require(input.skip(4) == 4L)
                else -> error("Unsupported protobuf wire type")
            }
        }
        return Fields(nums, blobs)
    }
    fun send(output: OutputStream, payload: ByteArray) {
        require(payload.size in 1..LIMIT)
        output.write(varint(payload.size))
        output.write(payload)
        output.flush()
    }
    fun receive(input: InputStream): Fields {
        val count = readVarint(input)
        require(count in 1..LIMIT.toLong()) { "Invalid protocol frame size" }
        return parse(ByteArray(count.toInt()).also { DataInputStream(input).readFully(it) })
    }

    fun pairing(field: Int, payload: ByteArray) = message(num(1, 2), num(2, 200), bytes(field, payload))
    fun pairingRequest() = pairing(10, message(str(1, "atvremote"), str(2, "UniRemote")))
    private fun encoding() = message(num(1, 3), num(2, 6))
    fun options() = pairing(20, message(bytes(1, encoding()), num(3, 1)))
    fun configuration() = pairing(30, message(bytes(1, encoding()), num(2, 1)))
    fun secret(value: ByteArray) = pairing(40, bytes(1, value))
    fun checkPairing(response: Fields, expectedField: Int) {
        require(response.int(2) == 200 && response.has(expectedField)) { "TV rejected pairing or sent an unexpected reply" }
    }

    const val FEATURES = 99 // Ping, keys, power and volume
    fun config(features: Int) = bytes(1, message(num(1, features),
        bytes(2, message(num(3, 1), str(4, "1"), str(5, "atvremote"), str(6, "1.0.0")))))
    fun active(features: Int) = bytes(2, num(1, features))
    fun pong(value: Int) = bytes(9, num(1, value))
    fun key(code: Int) = bytes(10, message(num(1, code), num(2, 3))) // SHORT press

    fun pinSecret(clientModulus: BigInteger, clientExponent: BigInteger,
        serverModulus: BigInteger, serverExponent: BigInteger, code: String): ByteArray {
        require(code.matches(Regex("[0-9A-Fa-f]{6}"))) { "Enter the six-character hexadecimal code shown by the TV" }
        fun positive(value: BigInteger): ByteArray {
            require(value.signum() > 0)
            return value.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.drop(1).toByteArray() else it }
        }
        val pin = code.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256")
        listOf(clientModulus, clientExponent, serverModulus, serverExponent).forEach {
            digest.update(positive(it))
        }
        digest.update(pin, 1, 2)
        val result = digest.digest()
        require(result[0] == pin[0]) { "The code does not match this TV pairing session" }
        return result
    }

    fun fingerprint(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 255) }
}

enum class TvKey(val label: String, val code: Int) {
    POWER("Power",26), UP("Up",19), DOWN("Down",20), LEFT("Left",21), RIGHT("Right",22),
    OK("OK",23), BACK("Back",4), HOME("Home",3), MENU("Menu",82),
    VOLUME_UP("Vol +",24), VOLUME_DOWN("Vol −",25), MUTE("Mute",164),
    PLAY_PAUSE("Play / Pause",85), CHANNEL_UP("Ch +",166), CHANNEL_DOWN("Ch −",167)
}
