package app.mgeko.reader

import app.mgeko.reader.data.ListRow
import app.mgeko.reader.data.TrackerMatch
import app.mgeko.reader.data.TrackerText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackersTest {
    @Test
    fun progressIsHighestChapterRoundedDown() {
        assertEquals(45.5, TrackerText.chapterNumber("solo-leveling-chapter-45-5-eng-li")!!, 0.0)
        assertEquals(46, TrackerText.progress(listOf("x-chapter-45-5-eng-li", "x-chapter-46-eng-li", "x-chapter-3-eng-li")))
        assertEquals(0, TrackerText.progress(listOf("x-prologue")))
    }

    @Test
    fun matchNeedsOneExactName() {
        val a = TrackerMatch(1, 10, "Solo Leveling", listOf("Na Honjaman Level Up"))
        val b = TrackerMatch(2, null, "Solo Leveling: Ragnarok", emptyList())
        assertEquals(a, TrackerText.exactMatch(listOf("solo leveling!"), listOf(a, b)))
        assertNull(TrackerText.exactMatch(listOf("Solo"), listOf(a, b)))
        assertNull(TrackerText.exactMatch(listOf("Solo Leveling"), listOf(a, a.copy(id = 3))))
        assertEquals(a, TrackerText.exactMatch(listOf("Solo Leveling", "Only I Level up"), listOf(a, TrackerMatch(4, null, "Only I Level Up", listOf("Solo Leveling")))))
    }

    @Test
    fun xmlAndSearchParsing() {
        val xml = TrackerText.malXml(listOf(ListRow(121496, "A ]]> B", 45)))
        assertTrue("<manga_mangadb_id>121496</manga_mangadb_id>" in xml)
        assertTrue("<my_read_chapters>45</my_read_chapters>" in xml)
        assertTrue("<![CDATA[A ]]]]><![CDATA[> B]]>" in xml)
        val found = TrackerText.parseSearch("""{"data":{"Page":{"media":[{"id":5,"idMal":null,"title":{"romaji":"R","english":null,"native":"N"},"synonyms":["S"]}]}}}""")
        assertEquals(listOf(TrackerMatch(5, null, "R", listOf("N", "S"))), found)
    }
}
