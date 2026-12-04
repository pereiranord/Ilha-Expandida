package com.pereiranord.ilhadinamica

import com.pereiranord.ilhadinamica.lyrics.Lyrics
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsTest {
    @Test fun parsesLrc() {
        val doc = Lyrics.parse("[ar:x]\n[00:01.50]um\n[00:03.123][00:10.00]dois\n[00:05]\n")
        assertEquals(listOf(1500L, 3123L, 5000L, 10000L), doc.lines.map { it.timeMs })
        assertEquals("dois", doc.lines[3].text)
        assertEquals(-1, doc.indexAt(1000))
        assertEquals(1, doc.indexAt(4000))
        assertEquals(3, doc.indexAt(99_000))
    }

    @Test fun cleansTitles() {
        assertEquals("Song", Lyrics.cleanTitle("Song (feat. Someone)"))
        assertEquals("Song", Lyrics.cleanTitle("Song - 2011 Remaster"))
        assertEquals("Song", Lyrics.cleanTitle("Song (Official Video)"))
        assertEquals("Artist", Lyrics.cleanArtist("Artist - Topic"))
        assertEquals("A", Lyrics.cleanArtist("A, B & C"))
    }
}
