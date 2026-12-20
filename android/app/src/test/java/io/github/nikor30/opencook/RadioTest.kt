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

    @Test
    fun splitsATitleIntoSongAndArtist() {
        assertEquals("China Girl" to "David Bowie", nowPlaying("David Bowie - China Girl", "hr3"))
        assertEquals("You Wish" to "Nightmares On Wax feat. Mozez", nowPlaying("\"You Wish \" von Nightmares On Wax feat. Mozez"))
        assertEquals("Wir lieben Bayern" to null, nowPlaying("ANTENNE BAYERN - Wir lieben Bayern", "Antenne Bayern")) // the station about itself
        assertEquals("Nachrichten" to null, nowPlaying("Nachrichten", "hr3"))
        assertEquals(null to null, nowPlaying(null))
    }

    @Test
    fun asksTheDirectoryForAHifiStationInWiderAndWiderWords() {
        assertEquals(listOf("ROCK ANTENNE BAY", "ROCKANTENNEBAY", "ROCK ANTENNE"), logoQueries("ROCK ANTENNE BAY")) // "ROCK" alone says too little
        assertEquals(listOf("ARABELLA"), logoQueries("ARABELLA M_NCHEN"))
        assertEquals(listOf("RADIO 2DAY", "RADIO2DAY"), logoQueries("RADIO 2DAY")) // never just "RADIO"
        assertEquals(listOf("BR24"), logoQueries("BR24"))
    }

    @Test
    fun picksTheLikeliestLogo() {
        val found = listOf(
            "HYPERTECHNO High Energy Club" to "https://i.example/hyper.png",
            "Sunshine Live Hardstyle" to "https://images.sunshine-live.de/hardstyle.jpg",
            "Sunshine Live" to "https://upload.wikimedia.org/Sunshine_live_Logo.svg.png",
            "Sunshine Live Classics" to "https://images.sunshine-live.de/logo.svg",
            "Moonshine" to "https://moon.example/icon.png",
        )
        assertEquals(
            listOf("https://upload.wikimedia.org/Sunshine_live_Logo.svg.png", "https://images.sunshine-live.de/hardstyle.jpg"),
            rankLogos("SUNSHINE LIVE", found),
        )
        val gong = listOf(
            "Radio Gong 96.3 - Chill" to "https://www.radiogong.de/streams/CHILL.webp",
            "Radio Gong 96.3 München - Akustic Covers" to "https://www.radiogong.de/favicons/apple-touch-icon-144x144.png",
        )
        assertEquals("https://www.radiogong.de/favicons/apple-touch-icon-144x144.png", rankLogos("Gong 96.3", gong).first())
    }
}
