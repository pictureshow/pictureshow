/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One message between a computer and a Cast device: who to whom, about what, and JSON or, for the genuineness check, bytes. */
internal class CastMessage(val source: String, val destination: String, val namespace: String, val text: String? = null, val bytes: ByteArray? = null) {
    // Its text can hold a media address with a token.
    override fun toString() = "CastMessage($namespace)"
}

internal const val CAST_MESSAGE_LIMIT = 65_536

/** The few parts of Protocol Buffers this needs: whole numbers and byte fields. Field numbers are those of Google's cast_channel.proto. */
internal class CastFields {
    private val out = ByteArrayOutputStream()

    fun number(field: Int, value: Int) = apply { varint(field shl 3); varint(value) }

    fun bytes(field: Int, value: ByteArray) = apply { varint(field shl 3 or 2); varint(value.size); out.write(value) }

    fun text(field: Int, value: String) = bytes(field, value.encodeToByteArray())

    fun done(): ByteArray = out.toByteArray()

    private fun varint(value: Int) {
        var left = value
        while (left and 0x7f.inv() != 0) { out.write(left and 0x7f or 0x80); left = left ushr 7 }
        out.write(left)
    }

    class Read(val numbers: Map<Int, Long>, private val parts: Map<Int, List<ByteArray>>) {
        fun all(field: Int) = parts[field].orEmpty()
        fun bytes(field: Int) = parts[field]?.last()
        fun text(field: Int) = bytes(field)?.decodeToString()
    }

    companion object {
        fun read(data: ByteArray): Read {
            val numbers = mutableMapOf<Int, Long>()
            val parts = mutableMapOf<Int, MutableList<ByteArray>>()
            var at = 0
            fun varint(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    // Not shown: internal wire parser error.
                    if (at >= data.size || shift > 63) throw IOException("Cut off")
                    val next = data[at++].toInt()
                    value = value or ((next and 0x7f).toLong() shl shift)
                    if (next and 0x80 == 0) return value
                    shift += 7
                }
            }
            fun take(size: Long): ByteArray {
                // Not shown: internal wire parser error.
                if (size < 0 || size > data.size - at) throw IOException("Cut off")
                return data.copyOfRange(at, at + size.toInt()).also { at += size.toInt() }
            }
            while (at < data.size) {
                val key = varint()
                val field = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    0 -> numbers[field] = varint()
                    1 -> take(8)
                    2 -> parts.getOrPut(field) { mutableListOf() } += take(varint())
                    5 -> take(4)
                    // Not shown: internal wire parser error.
                    else -> throw IOException("Unknown field kind")
                }
            }
            return Read(numbers, parts)
        }
    }
}

internal fun OutputStream.writeCast(message: CastMessage) {
    val body = CastFields().number(1, 0).text(2, message.source).text(3, message.destination).text(4, message.namespace).apply {
        if (message.bytes != null) number(5, 1).bytes(7, message.bytes) else number(5, 0).text(6, message.text.orEmpty())
    }.done()
    if (body.size > CAST_MESSAGE_LIMIT) throw CastTooLarge()
    val size = body.size
    write(byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) + body)
    flush()
}

// Not shown: internal wire size limit.
internal class CastTooLarge : IOException("Larger than a Cast device takes")

internal fun InputStream.readCast(): CastMessage {
    val input = DataInputStream(this)
    val size = input.readInt()
    // Not shown: internal wire parser error.
    if (size !in 0..CAST_MESSAGE_LIMIT) throw IOException("Not a Cast device")
    val fields = CastFields.read(ByteArray(size).also(input::readFully))
    return CastMessage(
        fields.text(2).orEmpty(), fields.text(3).orEmpty(), fields.text(4).orEmpty(), fields.text(6), fields.bytes(7)
    )
}
