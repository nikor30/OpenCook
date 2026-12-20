package io.github.nikor30.opencook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The scale here does what the real one does: zero moves its zero, and it wakes up at zero. */
class WeighingTest {
    private val kept = HashMap<String, String>()
    private var plate = 0
    private var zero = 0
    private var now = 1000L
    private var chimes = 0
    private var w: Weighing = make()

    private fun make(): Weighing = Weighing(kept::get, { k, v -> kept[k] = v }, { zero = plate; w.zeroed() }) { chimes++ }

    private fun put(tenths: Int, after: Long = 1000) {
        now += after
        plate = tenths
        w.reading(plate - zero, true, now)
    }
    private fun settle() = put(plate) // the reading after a zero

    @Test
    fun addsOnTopOfEachOther() {
        put(3000); w.zero(now); settle() // the bowl
        put(5500); w.add(1, now); settle()
        put(6500); w.add(1, now); settle()
        put(6200); w.add(1, now); settle() // a spoonful taken out again
        assertEquals(listOf(2500, 1000, -300), w.items)
        assertEquals(3200, w.sum)
        assertEquals(0, w.shown)
        w = make()
        assertEquals(3200, w.sum) // survives a restart
    }

    @Test
    fun addsOneAfterTheOtherOnAnEmptyPlate() {
        put(1000); w.add(1, now); settle()
        put(5); settle() // taken off: an empty plate reads zero again
        assertEquals(0, w.shown)
        put(2005); w.add(-1, now)
        assertEquals(listOf(1000, -2000), w.items)
        w.remove(0)
        assertEquals(-2000, w.sum)
        w.clear()
        assertEquals(0, w.sum)
        w.clear()
        assertEquals(-2000, w.sum)
    }

    @Test
    fun goesOnAfterTheScaleSlept() {
        put(5234)
        w.lost(now)
        assertNull(w.shown)
        assertEquals(5234, w.last)
        w = make()
        zero = plate // switched on with the bowl on it
        put(5234)
        assertEquals(5234, w.resumable(now))
        w.resume()
        assertEquals(5234, w.shown)
        put(6234)
        assertEquals(6234, w.shown)
        assertNull(w.resumable(now))
        w.zero(now); settle()
        assertEquals(0, w.shown)
    }

    @Test
    fun offersNothingOldOrWhenSomethingElseLiesThere() {
        put(5234); w.lost(now)
        plate = 0
        zero = 0
        put(0)
        assertEquals(5234, w.resumable(now))
        assertNull(w.resumable(now + Weighing.RESUME_MS))
        put(700)
        assertNull(w.resumable(now))
    }

    @Test
    fun keepsItsZeroWhenOnlyTheRadioWasGone() {
        put(3000); w.lost(now); zero = 3000; put(3000); w.resume()
        put(4000)
        assertEquals(4000, w.shown)
        w.lost(now); put(4000)
        assertEquals(4000, w.shown)
    }

    @Test
    fun chimesOnceAtTheTarget() {
        repeat(20) { w.targetStep(1) }
        assertEquals(100, w.target)
        w.targetStep(1)
        assertEquals(125, w.target)
        w.targetStep(-1); w.targetStep(-1)
        assertEquals(95, w.target)
        put(900); put(951); put(960)
        assertEquals(1, chimes)
        assertEquals(listOf(-1, 0, 1), listOf(900, 955, 970).map { w.fits(it, 950) })
    }

    @Test
    fun brewsCoffee() {
        w.mode = Weighing.Mode.COFFEE
        put(200); w.takeDose(now); settle()
        assertEquals(3200, w.water)
        put(5000); w.zero(now); settle() // the pot starts the clock, zero puts it back
        assertNull(w.brewStart)
        put(5100)
        val start = w.brewStart!!
        repeat(4) { put(plate + 50, 500) }
        assertEquals(10f, w.flow, 0.1f)
        put(8300, 20_000)
        assertEquals(1, chimes)
        put(0)
        assertEquals(now, w.brewEnd)
        assertEquals(23_000L, w.brewEnd!! - start)
    }

    @Test
    fun countsPiecesAndWritesUnits() {
        put(500); w.learn(10); put(1210)
        assertEquals(24, w.pieces)
        assertEquals("1.234,5" to "g", Weighing.text(12345, 0))
        assertEquals("−74,7" to "ml", Weighing.text(-747, 1))
        assertEquals("3,53" to "oz", Weighing.text(1000, 2))
        assertEquals("1:01,6" to "lb:oz", Weighing.text(5000, 3))
        assertEquals("1:00,0" to "lb:oz", Weighing.text(4535, 3)) // never 0:16,0
    }

    @Test
    fun letsTheScaleSleepWhenNobodyWeighs() {
        put(100)
        assertEquals(true, w.active(now))
        repeat(700) { put(103) } // drifting is not weighing
        assertEquals(false, w.active(now))
    }
}
