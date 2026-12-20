package io.github.nikor30.opencook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GridTest {
    @Test
    fun tilesOfDifferentSizesTakeTheFirstFreePlaceInReadingOrder() {
        // The photo across two rows, the radio two wide with the timer beside it, then small ones.
        assertEquals(listOf(0 to 0, 0 to 2, 2 to 2, 0 to 3, 1 to 3), pack(listOf(3 to 2, 2 to 1, 1 to 1, 1 to 1, 1 to 1)))
        // A wide tile that does not fit beside two small ones goes to the next row; the gap is filled by the next small one.
        assertEquals(listOf(0 to 0, 1 to 0, 0 to 1, 2 to 0), pack(listOf(1 to 1, 1 to 1, 2 to 1, 1 to 1)))
        // Nothing lands under a tall tile.
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 0, 1 to 1), pack(listOf(1 to 2, 1 to 1, 1 to 1, 2 to 1)))
    }
}
