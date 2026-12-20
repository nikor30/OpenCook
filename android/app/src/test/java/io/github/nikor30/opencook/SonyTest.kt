package io.github.nikor30.opencook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hi-fi's side of these talks was recorded from the CMT-X5CDB on 2026-12-19. */
class SonyTest {
    private val sent = mutableListOf<String>()
    private val sony = Sony(wire = { sent += it.joinToString(" ") { b -> "%02x".format(b) } })

    private fun hifi(vararg frames: String) = frames.forEach { f -> sony.take(f.split(" ").map { it.toInt(16).toByte() }.toByteArray()) }

    private fun link(volume: String = "1f") {
        hifi("00 30 00 20 05 04 02 07 10 05", "06 01 00 20", "03", "92 01 $volume")
        sent.clear()
    }

    @Test
    fun greetsAndLearnsWhatTheHifiCanDo() {
        hifi("00 30 00 20 05 04 02 07 10 05")
        assertEquals(listOf(Sony.CD, Sony.USB, Sony.DAB, Sony.FM, Sony.AUX), sony.sources)
        assertEquals("10 02 01", sent[0])
        assertTrue(sent[1].startsWith("01 "))
        assertEquals("05 00 00 03", sent[2])
        assertFalse(sony.linked)
        hifi("94 10 01 10 ff 00") // it repeats this a dozen times before it is done: not answered yet
        assertEquals(3, sent.size)
        hifi("06 01 00 20", "03")
        assertTrue(sony.linked)
        assertEquals(listOf("91 01", "91 10 1f ff 00", "91 10 2f ff 00", "91 11 ff ff 00", "91 20 01 ff ff 00", "f2 13 0f ff"), sent.drop(3))
        hifi("92 01 1f", "92 10 10 ff 00 00 00 00 00", "92 11 ff ff 00 00 01 01 01 01", "92 20 01 0f ff 00 00 00 00 00", "f3 13 09 ff 00 00 00 00")
        assertEquals(31, sony.volume)
        assertEquals(31, sony.volumeMax)
        assertEquals(0, sony.eq)
        assertEquals(true, sony.clearAudio)
        assertEquals(false, sony.wide)
        assertEquals(0, sony.sleep)
        assertTrue(sony.onBluetooth)
    }

    @Test
    fun walksTheVolumeOneStepAtATime() {
        link()
        var there = false
        sony.volumeTo(29) { there = true }
        assertEquals(listOf("93 01 00 01"), sent)
        hifi("94 01 1e")
        assertFalse(there)
        hifi("94 01 1d")
        assertEquals(listOf("93 01 00 01", "93 01 00 01"), sent)
        assertTrue(there)
        hifi("94 01 1c") // someone turns the knob at the hi-fi: nothing pulls it back
        assertEquals(2, sent.size)
        sony.volumeStep(1)
        sony.volumeStep(1) // two quick taps add up
        hifi("94 01 1d", "94 01 1e")
        assertEquals(listOf("93 01 01 01", "93 01 01 01"), sent.drop(2))
        assertEquals(30, sony.volume)
    }

    @Test
    fun comesDownBeforeItsOwnSourceComesOn() {
        link("1f") // left at full volume while the cooker did the quieting
        sony.source(Sony.DAB)
        assertEquals("93 01 00 01", sent.single())
        for (v in 30 downTo Sony.QUIET) hifi("94 01 %02x".format(v))
        assertEquals("30 02 01 07 00", sent.last())
        assertEquals(31 - Sony.QUIET + 1, sent.size)
        hifi("31 07")
        sent.clear()
        hifi("94 01 14") // turned up at the hi-fi
        sony.source(Sony.FM) // between its own sources the volume stays
        assertEquals(listOf("30 03 01 10 00"), sent)
    }

    @Test
    fun showsTheStationAndItsText() {
        link("0e")
        hifi(
            "31 07", "43 04 01 02 05 06", "40 30 20 00 00 00 00 00 01 2d 2d 2d", "44 10 02 01 20", "44 11 02 01 20", "44 13 02 01 20",
            "40 00 20 00 00 00 00 00 01 00 00 00", "44 11 02 11 42 41 59 45 52 4e 20 33 20 20 20 20 20 20 20 20 20",
            "44 10 02 09 4e 6f 20 4c 61 62 65 6c 00", "44 13 02 0f 4e 6f 20 49 6e 66 6f 72 6d 61 74 69 6f 6e 00",
            "44 10 02 11 42 61 79 65 72 6e 20 20 20 20 20 20 20 20 20 20 20", "40 00 20 00 00 00 00 00 01 31 31 44",
        )
        assertEquals(Sony.DAB, sony.source)
        assertEquals("BAYERN 3", sony.title)
        assertEquals("Bayern", sony.subtitle)
        assertNull(sony.text)
        assertEquals(1, sony.preset)
        hifi("44 13 02 22 4a 6f 68 6e 20 4c 65 6e 6e 6f 6e 20 26 20 59 6f 6b 6f 20 4f 6e 6f 3a 20 48 61 70 70 79 20 58 6d 61 73")
        assertEquals("John Lennon & Yoko Ono: Happy Xmas", sony.text)
        assertEquals("dab", sony.json().getString("source"))
    }

    @Test
    fun guessesTheSourceFromWhatItReportsAfterDiallingIn() {
        link("0e")
        hifi("44 13 02 03 61 62 63")
        assertEquals(Sony.DAB, sony.source)
    }

    @Test
    fun readsTheStoredStationsAndPlaysOne() {
        link("0e")
        hifi("31 07")
        assertTrue(sent.isEmpty()) // still tuning in: asked now, it would close the list at once
        hifi("40 30 20 00 00 00 00 00 01 2d 2d 2d", "40 00 20 00 00 00 00 00 01 00 00 00", "40 00 20 00 00 00 00 00 01 31 31 44") // on air: the list is read without being asked
        hifi("e0 07 01 00", "e0 07 02 00", "e4 00 03")
        hifi("e6 00 00 00 01 21 02 10 42 41 59 45 52 4e 20 33 20 20 20 20 20 20 20 20", "e6 00 01 00 02 21 02 09 4e 6f 20 50 72 65 73 65 74")
        assertTrue(sony.presets.isEmpty()) // not before the last one is in
        hifi("e6 00 02 00 03 21 02 10 42 52 32 34 20 20 20 20 20 20 20 20 20 20 20 20")
        assertEquals(listOf("BAYERN 3", null, "BR24"), sony.presets)
        assertEquals(listOf("e2 07 01 00 01", "e3", "e5 00 00 00 14", "e2 07 00 00 00"), sent)
        sent.clear()
        sony.preset(3)
        hifi("e0 07 02 00")
        assertEquals(listOf("e2 07 01 00 01", "e2 07 10 00 02", "e2 07 00 00 00"), sent)
    }

    @Test
    fun keysFollowTheSource() {
        link("0e")
        sony.key(Sony.Key.NEXT) // over Bluetooth the hi-fi has no keys
        hifi("31 07")
        sony.key(Sony.Key.NEXT)
        sony.key(Sony.Key.PLAY)
        hifi("31 04", "a0 09")
        assertEquals(false, sony.playing)
        sony.key(Sony.Key.PLAY)
        sony.key(Sony.Key.NEXT)
        hifi("31 02")
        sony.key(Sony.Key.STOP)
        assertEquals(listOf("42 05", "a2 07", "a2 02", "52 06"), sent.filterNot { it.startsWith("e2") })
    }

    @Test
    fun setsSoundAndSleep() {
        link("0e")
        sony.eq(1)
        sony.clearAudio(false)
        sony.wide(true)
        sony.sleep(30)
        sony.sleep(0)
        sony.off()
        assertEquals(listOf("93 10 11 ff 00 00", "93 11 ff ff 01 01 00", "93 20 01 1f ff 00 00", "f4 13 06 ff 00 00", "f4 13 09 ff 00 00", "30 00 00 0f 00"), sent)
        sent.clear()
        hifi("94 10 01 11 ff 00", "f5 13 01 06 ff 00") // it reports the change, the value is read back
        assertEquals(listOf("91 10 1f ff 00", "91 10 2f ff 00", "f2 13 0f ff"), sent)
        hifi("92 10 11 ff 00 00 00 00 00", "f3 13 06 ff 00 00 00 00")
        assertEquals(1, sony.eq)
        assertEquals(30, sony.sleep)
    }

    private fun item(index: Int, name: String) =
        "e6 00 %02x 00 %02x 21 02 %02x ".format(index, index + 1, name.length) + name.toByteArray().joinToString(" ") { "%02x".format(it) }

    /** DAB with BAYERN 3, BR24 and a free third place; BAYERN 3 plays. */
    private fun tuned(vararg names: String = arrayOf("BAYERN 3", "BR24", "No Preset")) {
        link("0e")
        hifi("31 07", "40 00 20 00 00 00 00 00 01 31 31 44", "e0 07 02 00", "e4 00 %02x".format(names.size))
        names.forEachIndexed { i, name -> hifi(item(i, name)) }
        sent.clear()
    }

    private fun listed(vararg names: String) {
        hifi("e0 07 02 00", "e4 00 %02x".format(names.size))
        names.forEachIndexed { i, name -> hifi(item(i, name)) }
    }

    @Test
    fun storesWhatPlaysOnAPlace() {
        tuned()
        assertTrue(sony.store(3))
        assertTrue(sony.arranging)
        sony.preset(2) // nothing else while it stores
        listed("BAYERN 3", "BR24", "BAYERN 3")
        assertEquals(listOf("e2 07 01 00 01", "e2 07 11 00 02", "e3", "e5 00 00 00 14", "e2 07 00 00 00"), sent)
        assertFalse(sony.arranging)
        assertEquals(listOf("BAYERN 3", "BR24", null), sony.presets) // a copy counts as a free place
        assertFalse(sony.store(21))
    }

    @Test
    fun swapsTwoStationsOverAFreePlace() {
        tuned()
        assertTrue(sony.swap(1, 2))
        // BAYERN 3 plays already: parked on the free place 3 at once
        listed("BAYERN 3", "BR24", "BAYERN 3")
        hifi("e0 07 02 00", "40 30 20 00 00 00 00 00 02 2d 2d 2d") // BR24 is asked for; not on air yet
        assertEquals("e2 07 10 00 01", sent[sent.size - 2])
        hifi("40 00 20 00 00 00 00 00 02 31 31 44")
        listed("BR24", "BR24", "BAYERN 3") // BR24 stored on place 1
        hifi("e0 07 02 00", "40 00 20 00 00 00 00 00 03 31 31 44") // the parked BAYERN 3 plays
        listed("BR24", "BAYERN 3", "BAYERN 3") // and is stored on place 2
        assertTrue(sony.arranging) // what played before comes back: BAYERN 3, now on place 2
        hifi("e0 07 02 00", "40 00 20 00 00 00 00 00 02 31 31 44")
        assertFalse(sony.arranging)
        assertEquals(listOf("BR24", "BAYERN 3", null), sony.presets)
        assertEquals(
            listOf("e2 07 11 00 02", "e2 07 10 00 01", "e2 07 11 00 00", "e2 07 10 00 02", "e2 07 11 00 01", "e2 07 10 00 01"),
            sent.filter { it.startsWith("e2 07 1") },
        )
    }

    @Test
    fun swapsNothingWithoutAFreePlaceOrWhenItRefuses() {
        tuned("BAYERN 3", "BR24")
        assertFalse(sony.swap(1, 2)) // nowhere to park
        tuned()
        assertFalse(sony.swap(1, 3)) // place 3 is empty
        assertTrue(sony.swap(1, 2))
        hifi("e1 f3 00 00")
        assertFalse(sony.arranging)
    }

    @Test
    fun readsAndSetsTheOwnCurve() {
        link("0e")
        hifi("92 10 20 ff 00 00 00 10 0a 01 34 02 33 03 0e 04 0b 05 2b") // as it reported what was set as 0a 09 0e 0b 01
        assertEquals(listOf(-1, -2, 3, 0, -10), sony.curve)
        sony.curve(0, 3)
        sony.curve(4, -99)
        assertEquals(listOf(3, -2, 3, 0, -10), sony.curve)
        assertEquals("93 10 20 ff 10 0a 01 0e 02 09 03 0e 04 0b 05 01", sent.last())
        assertEquals(2, sent.size)
    }
}
