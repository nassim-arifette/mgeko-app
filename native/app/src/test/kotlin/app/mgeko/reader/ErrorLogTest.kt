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
