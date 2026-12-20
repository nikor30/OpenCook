package io.github.nikor30.opencook

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.UUID

/** The secrets are invented; what the scale answers was computed with Python's cryptography package. */
class HotoTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun text(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private val token = hex("000102030405060708090a0b")
    private val mine = hex("101112131415161718191a1b1c1d1e1f")
    private val proof = "74a48c35bf26219f44d61e9d9326fc2a36f533071c82d3e404fc101500eed8d4"
    private val wrote = mutableListOf<String>()

    private fun login(proof: String = this.proof, last: String = "21000000"): HotoSession {
        val says = ArrayDeque(
            listOf(
                "00000101", "00000100", // ready for my number, got it
                "0000000d0100", "0100303132333435363738393a3b3c3d3e3f",
                "0000000c0200", "0100" + proof.take(36), "0200" + proof.drop(36),
                "00000101", "00000100", last,
            ).map(::hex),
        )
        return hotoLogin(token, mine, { id: UUID, data -> wrote += (if (id == Hoto.CONTROL) "control " else "") + text(data) }) { says.removeFirst() }
    }

    @Test
    fun logsInAndReadsTheWeight() {
        val session = login()
        assertEquals(
            listOf(
                "control 24000000", "0000000b0100", "0100" + text(mine),
                "00000101", "00000100", "00000101", "00000100",
                "0000000a0200", "010055bfde733f8d3af1e4f48ca01bdb16760 35e".replace(" ", ""), "02005ac06f18800dc466b78dcdefcc88",
            ),
            wrote,
        )
        val weight = hotoWeight(session.open(hex("0200005049b5221d1e716de3c11e6ed0"))!!)!!
        assertEquals(2234, weight.tenths)
        assertEquals(true, weight.stable)
        assertNull(hotoWeight(session.open(hex("ff0125098087b3e2bd7d5953d1"))!!)) // a message without a weight, high counter
        val long = session.open(hex("01000c0e433a24c75dd2925e8831c9ae7e90641a42958a7fff43a3a863642949d0b71a172eee8ca5c4ff3df4511c"))
        assertArrayEquals(ByteArray(40) { it.toByte() }, long)
        assertNull(session.open(hex("0300005049b5221d1e716de3c11e6ed0"))) // forged counter
        assertEquals("00009cb1766532dc9384d4790965", text(session.seal(0, HOTO_ZERO)))
    }

    @Test
    fun stopsWhenTheTokenIsWrong() {
        assertThrows(HotoRefused::class.java) { login(proof = "00" + proof.drop(2)) }
        assertThrows(HotoRefused::class.java) { login(last = "23000000") }
    }

    @Test
    fun readsMovingNegativeAndBrokenWeights() {
        assertEquals(false, hotoWeight(hex("55aa010703ba0800ccfe"))!!.stable)
        assertEquals(-747, hotoWeight(hex("55aa010803eb021008fe"))!!.tenths)
        assertNull(hotoWeight(hex("55aa010803ba0800ccfe")))
        assertNull(hotoWeight(hex("55aa")))
    }
}
