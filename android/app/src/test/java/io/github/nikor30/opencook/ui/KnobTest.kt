package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnobTest {
    private val cook = listOf(
        Stop("time", Kind.VALUE), Stop("temp", Kind.VALUE), Stop("speed", Kind.VALUE), Stop("start", Kind.ACTION),
        Stop("manual", Kind.OTHER), Stop("close", Kind.CLOSE),
    )
    private val knob = Knob("cook")

    private fun move(turn: Int, stops: List<Stop> = cook) = knob.move(stops, turn, "time", wrap = true)

    @Test fun turningSetsAtOnceAndAPressMovesOn() {
        assertEquals(Knob.Does.TURN, move(1))
        for (id in listOf("temp", "speed", "start")) {
            assertEquals(Knob.Does.NOTHING, move(0))
            assertEquals(id, knob.focus)
        }
        assertEquals(Knob.Does.CLICK, move(0))
    }

    @Test fun fromStartEveryValueIsWithinReachBackwards() {
        knob.ring = true
        knob.stand("start")
        move(-1); move(-1)
        assertEquals("temp", knob.focus)
        assertTrue(knob.passing)
        assertEquals(Knob.Does.NOTHING, move(0)) // takes hold
        assertFalse(knob.passing)
        assertEquals(Knob.Does.TURN, move(-1))
        assertEquals("temp", knob.focus)
    }

    @Test fun aWholeRoundTurnsNoValue() {
        knob.ring = true
        knob.stand("start")
        repeat(cook.size * 2) { assertEquals(Knob.Does.NOTHING, move(1)) }
        assertEquals("start", knob.focus)
    }

    @Test fun afterAFingerTheKnobTurnsWhatWasTouched() {
        move(1)
        knob.ring = false
        knob.stand("speed")
        assertEquals(Knob.Does.TURN, move(1))
        assertEquals("speed", knob.focus)
    }

    @Test fun aPressNobodyAimedStartsNothing() {
        knob.stand("start")
        assertEquals(Knob.Does.NOTHING, move(0))
        assertEquals(Knob.Does.CLICK, move(0))
        // The button is gone: the press only shows the new place.
        assertEquals(Knob.Does.NOTHING, move(0, listOf(Stop("pause", Kind.ACTION), Stop("stop", Kind.ACTION))))
        assertEquals("pause", knob.focus)
    }

    @Test fun anAlarmIsSilencedByTheFirstPress() =
        assertEquals(Knob.Does.CLICK, knob.move(listOf(Stop("alarm-ok", Kind.OTHER)), 0, "alarm-ok", wrap = false, eager = true))
}
