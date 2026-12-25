package app.mgeko.reader.ui

import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.data.LibraryEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySelectionTest {
    @Test fun filtersDoNotTreatUnknownChaptersAsReadOrUnread() {
        val entries = listOf(
            LibraryEntry("a", "Alpha", "", latestId = "a1", remote = true),
            LibraryEntry("b", "Beta", "", latestId = "b1"),
            LibraryEntry("c", "Charlie", ""),
        )
        val history = mapOf("b" to HistoryEntry("b", "Beta", "", "b1", "Chapter 1", updatedAt = 2))
        fun select(filter: String, query: String = "") =
            librarySelection(entries, query, setOf("a1"), "recent", filter, history, setOf("c")).map { it.slug }
        assertEquals(listOf("b", "a", "c"), select("All"))
        assertEquals(listOf("a"), select("Latest read"))
        assertEquals(listOf("b"), select("New"))
        assertEquals(listOf("c"), select("Offline"))
        assertEquals(listOf("a"), select("Bookmarks"))
        assertEquals(listOf("b"), select("Continue", " BEt "))
        assertEquals(emptyList<String>(), select("Bookmarks", "Beta"))
    }
}
