package app.mgeko.reader

import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.site.Chapter
import app.mgeko.reader.site.MangaDetail
import app.mgeko.reader.ui.resumeTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeTest {
    // Newest first, as the series page lists them.
    private val detail = MangaDetail(
        "s", 1, "S", "", "", "", null, null, "", "", "", emptyList(), "", "", null, null,
        (5 downTo 1).map { Chapter("c$it", "Chapter $it", "", "", it.toLong(), null) },
    )
    private fun history(n: Int, page: Int = 3, pages: Int = 10) = HistoryEntry("s", "S", "", "c$n", "Chapter $n", page, pages)

    @Test
    fun followsTheAppWhenItIsTheMostAdvanced() {
        assertEquals("Start · Chapter 1", resumeTarget(detail, null, emptySet())?.third)
        assertEquals(Triple(detail.chapters[3], 3, "Resume · Chapter 2"), resumeTarget(detail, history(2), setOf("c1", "c2")))
        assertEquals("Continue · Chapter 3", resumeTarget(detail, history(2, 9), setOf("c1", "c2"))?.third)
    }

    @Test
    fun followsWhatWasReadOnTheSite() {
        // The app stopped at chapter 2, the account viewed up to chapter 4.
        assertEquals(Triple(detail.chapters[0], 0, "Continue · Chapter 5"), resumeTarget(detail, history(2), setOf("c1", "c2", "c3", "c4")))
        // Never opened in the app.
        assertEquals("Continue · Chapter 4", resumeTarget(detail, null, setOf("c3"))?.third)
        assertEquals("Read again · Chapter 5", resumeTarget(detail, null, setOf("c5"))?.third)
    }
}
