package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ScaleTest {
    @Test
    fun tooMuchIsNotOk() {
        assertEquals(-1, fits(700, 800))
        assertEquals(0, fits(780, 800)) // 5 % below
        assertEquals(0, fits(840, 800))
        assertEquals(1, fits(900, 800)) // the old check said "passt trotzdem"
        assertEquals(0, fits(8, 6)) // small amounts: 2 g either way
        assertEquals(1, fits(9, 6))
    }
}
