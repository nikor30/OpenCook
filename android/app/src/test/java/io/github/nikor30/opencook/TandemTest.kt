package io.github.nikor30.opencook

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TandemTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun read(vararg chunks: ByteArray): List<Triple<Int, Int, String>> {
        val got = mutableListOf<Triple<Int, Int, String>>()
        val reader = Tandem.Reader { type, seq, payload -> got += Triple(type, seq, payload.joinToString(" ") { "%02x".format(it) }) }
        chunks.forEach { reader.feed(it) }
        return got
    }

    @Test
    fun framesAsTheHifiSendsAndExpectsThem() {
        // the two ACKs the Sony accepted, and its own "link complete" (recorded 2026-12-19)
        assertArrayEquals(hex("3e 01 00 00 00 00 00 01 3c"), Tandem.frame(Tandem.ACK, 0))
        assertArrayEquals(hex("3e 01 01 00 00 00 00 02 3c"), Tandem.frame(Tandem.ACK, 1))
        assertArrayEquals(hex("3e 00 00 00 00 00 01 03 04 3c"), Tandem.frame(Tandem.DATA, 0, hex("03")))
    }

    @Test
    fun readsFramesAcrossChunksAndDropsBrokenOnes() {
        val connect = hex("3e 00 00 00 00 00 0a 00 30 00 20 05 04 02 07 10 05 81 3c")
        assertEquals(listOf(Triple(0, 0, "00 30 00 20 05 04 02 07 10 05")), read(connect))
        assertEquals(
            listOf(Triple(0, 0, "00 30 00 20 05 04 02 07 10 05"), Triple(0, 0, "03")),
            read(hex("ff ff") + connect.copyOfRange(0, 7), connect.copyOfRange(7, connect.size) + hex("3e 00 00 00 00 00 01 03 04 3c")),
        )
        val wrongSum = connect.clone().also { it[it.size - 2] = 0x7f }
        assertEquals(emptyList<Triple<Int, Int, String>>(), read(wrongSum, hex("3e 00 00 00 00 00 02 03 05 3c")))
    }

    @Test
    fun markerBytesInsideAreEscaped() {
        val payload = hex("3c 3d 3e 80")
        val frame = Tandem.frame(Tandem.DATA, 1, payload)
        assertArrayEquals(hex("3e 00 01 00 00 00 04 3d 2c 3d 2d 3d 2e 80 3d 2c 3c"), frame) // the sum is 0x3c here: escaped too
        assertEquals(listOf(Triple(0, 1, "3c 3d 3e 80")), read(frame))
    }
}
