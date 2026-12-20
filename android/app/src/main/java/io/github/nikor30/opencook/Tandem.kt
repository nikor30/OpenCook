package io.github.nikor30.opencook

import java.io.ByteArrayOutputStream

/**
 * The frames of Sony's control link, as the hi-fi speaks it over Bluetooth
 * (docs/protocol/sony-tandem.md): `0x3E | type, seq, length (u32 BE), payload, sum | 0x3C`.
 */
object Tandem {
    /** Wants an ACK back. */
    const val DATA = 0
    const val ACK = 1
    private const val START = 0x3E
    private const val END = 0x3C
    private const val ESCAPE = 0x3D

    fun frame(type: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val size = payload.size
        val body = byteArrayOf(type.toByte(), seq.toByte(), (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) + payload
        val out = ByteArrayOutputStream(body.size + 4)
        out.write(START)
        for (b in body + body.sum().toByte()) {
            val v = b.toInt() and 0xFF
            // The three marker bytes never appear inside: they travel as ESCAPE and the byte without bit 4.
            if (v in END..START) { out.write(ESCAPE); out.write(v and 0xEF) } else out.write(v)
        }
        out.write(END)
        return out.toByteArray()
    }

    /** Cuts the byte stream into frames; one with a wrong sum or length is dropped, as the hi-fi sends it again. */
    class Reader(private val onFrame: (type: Int, seq: Int, payload: ByteArray) -> Unit) {
        private val frame = ByteArrayOutputStream()
        private var inside = false
        private var escaped = false

        fun feed(bytes: ByteArray, count: Int = bytes.size) {
            for (i in 0 until count) {
                val v = bytes[i].toInt() and 0xFF
                when {
                    v == START -> { frame.reset(); inside = true; escaped = false }
                    !inside -> Unit
                    v == END -> { inside = false; done(frame.toByteArray()) }
                    v == ESCAPE -> escaped = true
                    else -> { frame.write(if (escaped) v or 0x10 else v); escaped = false }
                }
            }
        }

        private fun done(f: ByteArray) {
            if (f.size < 7 || f.dropLast(1).sum().toByte() != f.last()) return
            val size = ((f[2].toInt() and 0xFF) shl 24) or ((f[3].toInt() and 0xFF) shl 16) or ((f[4].toInt() and 0xFF) shl 8) or (f[5].toInt() and 0xFF)
            if (size != f.size - 7) return
            onFrame(f[0].toInt() and 0xFF, f[1].toInt() and 0xFF, f.copyOfRange(6, 6 + size))
        }
    }
}
