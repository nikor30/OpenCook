package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SeasonTest {
    private fun on(day: String) = occasion(LocalDate.parse(day))

    @Test
    fun easterSunday() {
        assertEquals(LocalDate.of(2026, 4, 5), easter(2026))
        assertEquals(LocalDate.of(2027, 3, 28), easter(2027))
        assertEquals(LocalDate.of(2038, 4, 25), easter(2038)) // the latest it can be
    }

    @Test
    fun adventIsTheChristmasBakery() {
        assertSame(AUTUMN, on("2026-11-28").look)
        assertEquals("Schönen 1. Advent", on("2026-11-29").greeting)
        assertSame(BAKERY, on("2026-12-02").look)
        assertEquals("In der Weihnachtsbäckerei", on("2026-12-02").greeting)
        assertEquals("Frohen Nikolaus", on("2026-12-06").greeting) // a Sunday in 2026: Nikolaus wins
        assertEquals("Schönen 4. Advent", on("2026-12-20").greeting)
        assertSame(BAKERY, on("2026-12-23").look)
        // Christmas Day on a Sunday: the fourth Advent is the week before.
        assertEquals("Schönen 4. Advent", on("2022-12-18").greeting)
        assertEquals("Schönen 1. Advent", on("2022-11-27").greeting)
    }

    @Test
    fun christmasAndTheNewYear() {
        assertEquals("Frohe Weihnachten", on("2026-12-24").greeting)
        assertSame(CHRISTMAS, on("2026-12-28").look)
        assertSame(NEW_YEAR, on("2026-12-31").look)
        assertEquals("Frohes neues Jahr", on("2027-01-01").greeting)
        assertSame(CHRISTMAS, on("2027-01-06").look)
        assertSame(WINTER, on("2027-01-07").look)
    }

    @Test
    fun feastsThatMoveWithEaster() {
        assertSame(WINTER, on("2027-02-03").look)
        assertSame(CARNIVAL, on("2027-02-04").look) // Weiberfastnacht
        assertSame(CARNIVAL, on("2027-02-09").look)
        assertSame(WINTER, on("2027-02-10").look) // Ash Wednesday
        assertSame(EASTER, on("2027-03-21").look) // Palm Sunday
        assertSame(SPRING, on("2027-03-26").look) // Good Friday stays quiet
        assertNull(on("2027-03-27").greeting)
        assertEquals("Frohe Ostern", on("2027-03-28").greeting)
        assertEquals("Frohe Ostern", on("2027-03-29").greeting)
        assertSame(SPRING, on("2027-03-30").look)
        assertEquals("Frohe Pfingsten", on("2027-05-16").greeting)
    }

    @Test
    fun halloweenAndTheSeasons() {
        assertSame(AUTUMN, on("2026-10-23").look)
        assertSame(HALLOWEEN, on("2026-10-24").look)
        assertEquals("Happy Halloween", on("2026-10-31").greeting)
        assertSame(AUTUMN, on("2026-11-01").look) // All Saints
        assertEquals("Laterne, Laterne", on("2026-11-11").greeting)
        assertSame(SUMMER, on("2026-07-15").look)
    }

    @Test
    fun theWeatherOutsideDecidesWhatFalls() {
        assertSame(SNOW, falling("snow", SUMMER))
        assertSame(RAIN, falling("storm", BAKERY))
        assertNull(falling("sun", SUMMER))
        assertSame(BAKERY.falls, falling("sun", BAKERY)) // cookies, in dry weather
        assertSame(AUTUMN.falls, falling(null, AUTUMN))
    }

    @Test
    fun everyPictureOfALookExists() {
        val looks = listOf(BAKERY, CHRISTMAS, NEW_YEAR, CARNIVAL, EASTER, HALLOWEEN, SPRING, SUMMER, AUTUMN, WINTER)
        for (look in looks) {
            assertEquals(4, look.motifs.size)
            for (name in look.motifs + look.falls?.pictures.orEmpty()) assertTrue(name, PICTURES[name].orEmpty().isNotEmpty())
        }
        for (name in SNOW.pictures + RAIN.pictures + "flake-day") assertTrue(name, PICTURES[name].orEmpty().isNotEmpty())
    }
}
