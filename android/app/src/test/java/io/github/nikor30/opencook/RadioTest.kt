package io.github.nikor30.opencook

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class RadioTest {
    private fun meta(text: String): ByteArray {
        val raw = text.toByteArray(Charsets.ISO_8859_1)
        val blocks = (raw.size + 15) / 16
        return byteArrayOf(blocks.toByte()) + raw + ByteArray(blocks * 16 - raw.size)
    }

    @Test
    fun icyStreamPassesOnlyTheAudioAndHandsOverTitles() {
        val audio = ByteArray(12) { it.toByte() }
        val stream = ByteArrayOutputStream().apply {
            write(audio, 0, 4)
            write(meta("StreamTitle='Basia Bulat - You Are a Gift';"))
            write(audio, 4, 4)
            write(byteArrayOf(0)) // nothing new
            write(audio, 8, 4)
            write(meta("StreamTitle='Café del Mar';")) // Latin-1, as some stations still send
        }.toByteArray()
        val titles = mutableListOf<String>()
        val out = IcyStream(ByteArrayInputStream(stream), 4, titles::add).readBytes()
        assertArrayEquals(audio, out)
        assertEquals(listOf("Basia Bulat - You Are a Gift", "Café del Mar"), titles)
    }

    @Test
    fun coverOnlyForTheSongTheStationNamed() {
        assertTrue(sameSong("David Bowie - China girl", "David Bowie", "China Girl (Single Version) [2014 Remastered Version]"))
        assertTrue(sameSong("\"You Wish \" von Nightmares On Wax feat. Mozez", "Nightmares On Wax & Mozez", "You Wish (Abbey Road Fuzz Gospel Version)"))
        assertTrue(sameSong("David Guetta & Cedric Gervais & Chris Willis - Would I Lie To You", "David Guetta, Cedric Gervais & Chris Willis", "Would I Lie to You (Extended)"))
        assertFalse(sameSong("hr3 – Zuhause in Hessen", "Hessen Band", "Zuhause"))
        assertFalse(sameSong("Nachrichten", "", "Nachrichten"))
        assertEquals("You Wish Nightmares On Wax Mozez", searchTerm("\"You Wish \" von Nightmares On Wax feat. Mozez"))
    }
}
