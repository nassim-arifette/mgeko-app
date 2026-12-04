package app.mgeko.reader

import app.mgeko.reader.data.LibraryEntry
import app.mgeko.reader.data.chapterNumber
import app.mgeko.reader.data.newChapters
import app.mgeko.reader.data.unannounced
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.data.isNewer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun versions() {
        assertTrue(isNewer("2.10.1", "2.9.3"))
        assertTrue(isNewer("3.0.0", "2.2.0"))
        assertFalse(isNewer("3.0.0", "3.0.0"))
        assertFalse(isNewer("2.1.3", "3.0.0"))
    }

    @Test
    fun chapterNumbers() {
        assertEquals(44.5, chapterNumber("Chapter 44.5")!!, 0.0)
        assertEquals(942.0, chapterNumber("Chapter 942")!!, 0.0)
        assertEquals(null, chapterNumber("Prologue"))
    }

    @Test
    fun aChapterIsAnnouncedOnceAndOnlyWhenItIsNewer() {
        val e = LibraryEntry("s", "S", "", latestChapter = "Chapter 44")
        assertEquals("Chapter 45", unannounced(e, "Chapter 45", null))
        assertEquals(null, unannounced(e, "Chapter 44", null))
        assertEquals(null, unannounced(e, "Chapter 45", 45f))
        assertEquals("Chapter 45.5", unannounced(e, "Chapter 45.5", 45f))
        // The library already shows a later chapter than the last one notified.
        assertEquals(null, unannounced(e.copy(latestChapter = "Chapter 46"), "Chapter 46", 45f))
        assertEquals(null, unannounced(e, null, null))
    }

    @Test
    fun bookmarksAreCheckedFirstAndTheFeedOnlyCoversTheRest() {
        fun e(slug: String, ch: Int) = LibraryEntry(slug, slug.uppercase(), "", latestChapter = "Chapter $ch")
        fun c(slug: String, ch: Int, viewed: Boolean? = null) = MangaCard(slug, slug, "", latest = "Chapter $ch", latestViewed = viewed)
        val lib = listOf(e("a", 10), e("b", 10), e("c", 10), e("d", 10), e("local", 3)).associateBy { it.slug }
        val bookmarks = listOf(c("a", 11, false), c("b", 11, true), c("c", 10, false), c("d", 12, false), c("other", 5))
        val feed = listOf(c("a", 99), c("local", 4), c("local", 5), c("unknown", 1))
        val found = newChapters(lib, bookmarks, feed, mapOf("d" to 12f))
        assertEquals(listOf("a" to "Chapter 11", "b" to "Chapter 11", "local" to "Chapter 4"), found.map { it.entry.slug to it.label })
        assertEquals(listOf(true, false, true), found.map { it.notify })
        assertTrue(newChapters(lib, emptyList(), emptyList(), emptyMap()).isEmpty())
    }

    @Test
    fun historyIsGroupedByCalendarDay() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val day = 86_400_000L
        val now = 100 * day + 3_600_000L // 01:00
        fun b(at: Long) = app.mgeko.reader.ui.historyBucket(at, now, utc)
        assertEquals("Today", b(now - 1_800_000L))
        assertEquals("Yesterday", b(now - 2 * 3_600_000L))
        assertEquals("This week", b(now - 3 * day))
        assertEquals("This month", b(now - 10 * day))
        assertEquals("Earlier", b(now - 60 * day))
    }
}
