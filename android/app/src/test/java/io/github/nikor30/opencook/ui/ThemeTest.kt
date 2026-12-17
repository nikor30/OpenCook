package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ThemeTest {
    @Test
    fun sunTimesInTheMiddleOfGermany() {
        val (winterRise, winterSet) = sun(349, 1f) // 15 December, CET
        assertEquals(8.3f, winterRise, 0.25f)
        assertEquals(16.25f, winterSet, 0.25f)
        val (summerRise, summerSet) = sun(172, 2f) // 21 June, CEST
        assertEquals(5.05f, summerRise, 0.25f)
        assertEquals(21.65f, summerSet, 0.25f)
    }

    @Test
    fun theScreenFollowsTheLightOfTheDay() {
        val at = { hour: Float -> themeAt(hour, 8.3f, 16.25f) } // a day in December
        assertSame(NIGHT, at(3f))
        assertSame(DUSK, at(7f)) // dark outside, the lamps are on
        assertSame(LOW_SUN, at(9f))
        assertSame(DAY, at(12f))
        assertSame(LOW_SUN, at(15.5f))
        assertSame(DUSK, at(19f))
        assertSame(NIGHT, at(23.5f))
        // In June the sun is up before anyone: no lamp-lit morning.
        assertSame(NIGHT, themeAt(4f, 5.05f, 21.65f))
        assertSame(DAY, themeAt(8f, 5.05f, 21.65f))
        assertSame(DUSK, themeAt(22.5f, 5.05f, 21.65f))
    }

    @Test
    fun textNeverFadesThroughGrey() {
        val half = NIGHT.mix(LOW_SUN, 0.4f)
        assertEquals(NIGHT.text, half.text) // text switches sides, it does not blend
        assertEquals(LOW_SUN.text, NIGHT.mix(LOW_SUN, 0.6f).text)
    }

    @Test
    fun lightFollowsTheRoomWithoutFlickering() {
        assertEquals(0f, lightFor(10f, 0f))
        assertEquals(0.75f, lightFor(200f, 0f))
        assertEquals(0.75f, lightFor(120f, 0.75f)) // a little less light: stays
        assertEquals(0.6f, lightFor(90f, 0.75f)) // 30 % less than the step: goes down
        assertEquals(1f, lightFor(5000f, 0.6f))
    }
}
