package app.mgeko.reader.site

import org.junit.Assert.*
import org.junit.Test

class HomeTest {
    private val page = """
        <script id="homeData" type="application/json">
        {"spot":[{"slug":"a","title":"A","kind":"Manga","score":4.7,"ch":"74","reader":"a-chapter-74-eng-li"},
                 {"slug":"b","title":"B","reader":"https://other.invalid/b-chapter-2"}],
         "latest":[{"slug":"a","title":"A","ch":"74","reader":"a-chapter-74-eng-li","likes":9,"when":"1m"}],
         "ranks":{}}
        </script>
    """

    @Test fun spotlightRespectsCatalogueAndRejectsExternalLinks() {
        val safe = parseHome(page, setOf("a"))
        val book = safe.getValue("spot").single()
        assertEquals("Chapter 74", book.latest)
        assertEquals("a-chapter-74-eng-li", book.latestId)
        assertEquals("Manga", book.badge)
        assertNull(parseHome(page, null).getValue("spot").last().latestId)
        assertTrue(parseHome(page, emptySet()).values.all { it.isEmpty() })
        assertTrue(parseHome("<html></html>", null).isEmpty())
    }

    @Test fun updatesKeepCatalogueOrderAndFallback() {
        val first = MangaCard("x", "X", "")
        val second = MangaCard("a", "A", "cover")
        val cards = enrichUpdates(listOf(first, second), parseHome(page, null).getValue("updates"))
        assertEquals(first, cards.first())
        assertEquals(second.copy(latest = "Chapter 74", latestId = "a-chapter-74-eng-li",
            views = "9", updated = "1m"), cards.last())
    }
}
