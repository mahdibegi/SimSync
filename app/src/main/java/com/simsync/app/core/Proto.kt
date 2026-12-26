package com.simsync.app.core

import java.io.ByteArrayOutputStream

/** Message framing for the BLE link: "type\u001Fjson" then chunked into BLE-sized pieces. */
object Proto {
    const val SEP: Byte = 0x1F
    private const val FLAG_FIRST = 1
    private const val FLAG_LAST = 2

    fun encode(type: String, json: String): ByteArray =
        type.toByteArray(Charsets.UTF_8) + byteArrayOf(SEP) + json.toByteArray(Charsets.UTF_8)

    fun decode(plain: ByteArray): Pair<String, String>? {
        val i = plain.indexOf(SEP)
        if (i <= 0) return null
        val type = String(plain, 0, i, Charsets.UTF_8)
        val json = String(plain, i + 1, plain.size - i - 1, Charsets.UTF_8)
        return type to json
    }

    fun chunk(data: ByteArray, chunkSize: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        val size = chunkSize.coerceAtLeast(8)
        var off = 0
        do {
            val n = minOf(size, data.size - off)
            val buf = ByteArray(n + 2)
            var flags = 0
            if (off == 0) flags = flags or FLAG_FIRST
            if (off + n >= data.size) flags = flags or FLAG_LAST
            buf[0] = flags.toByte()
            buf[1] = 0
            System.arraycopy(data, off, buf, 2, n)
            out.add(buf)
            off += n
        } while (off < data.size)
        return out
    }

    class Assembler {
        private val buf = ByteArrayOutputStream()
        private var active = false

        fun add(chunk: ByteArray): ByteArray? {
            if (chunk.size < 2) return null
            val flags = chunk[0].toInt() and 0xFF
            val first = flags and FLAG_FIRST != 0
            val last = flags and FLAG_LAST != 0
            if (first) {
                buf.reset()
                active = true
            }
            if (!active) return null
            buf.write(chunk, 2, chunk.size - 2)
            if (buf.size() > 512 * 1024) {
                active = false
                buf.reset()
                return null
            }
            return if (last) {
                active = false
                buf.toByteArray()
            } else null
        }
    }
}
