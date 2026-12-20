package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ColdTest {
    @Test
    fun `degrees and days read as people write them`() {
        assertEquals(listOf("5°", "−18°", "–"), listOf(5, -18, null).map(::frost))
        assertEquals("20.6.2027", dayText("2027-06-20"))
        assertEquals("1.10.2027", dayText("2027-10-01"))
    }
}
