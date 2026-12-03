package app.mgeko.reader

import app.mgeko.reader.data.ErrorLog
import app.mgeko.reader.data.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorLogTest {
    @Test
    fun repeatsAreCountedOnTheLastEntry() {
        val once = ErrorLog.added(emptyList(), "sync", "HTTP 500", 1)
        val twice = ErrorLog.added(once, "sync", "HTTP 500", 2)
        assertEquals(listOf(LogEntry(2, "sync", "HTTP 500", 2)), twice)
        assertEquals(2, ErrorLog.added(twice, "downloads", "HTTP 500", 3).size)
    }

    @Test
    fun keepsTheMostRecentEntries() {
        var list = emptyList<LogEntry>()
        for (i in 1..ErrorLog.MAX_ENTRIES + 5) list = ErrorLog.added(list, "c", "m$i", i.toLong())
        assertEquals(ErrorLog.MAX_ENTRIES, list.size)
        assertEquals("m6", list.first().message)
    }
}

class ChapterOrderTest {
    private fun ch(n: String, order: Long) = app.mgeko.reader.site.Chapter("series-chapter-$n-eng-li", n, "", "", order, null)

    @Test
    fun chaptersUploadedLateAreListedByNumber() {
        // Uploaded as 5, 7, 6, 7.5, 8.
        val listed = app.mgeko.reader.site.inReadingOrder(listOf(ch("8", 50), ch("7-5", 40), ch("6", 30), ch("7", 20), ch("5", 10)))
        assertEquals(listOf("8", "7-5", "7", "6", "5"), listed.map { it.name })
        assertEquals("series-chapter-6-eng-li" to "series-chapter-7-5-eng-li", app.mgeko.reader.site.neighbours(listed, "series-chapter-7-eng-li"))
    }

    @Test
    fun chaptersWithoutNumberStayAfterTheOneUploadedBefore() {
        val special = app.mgeko.reader.site.Chapter("series-side-story", "Side story", "", "", 25, null)
        val listed = app.mgeko.reader.site.inReadingOrder(listOf(ch("7", 30), special, ch("6", 20)))
        assertEquals(listOf("7", "Side story", "6"), listed.map { it.name })
    }
}
