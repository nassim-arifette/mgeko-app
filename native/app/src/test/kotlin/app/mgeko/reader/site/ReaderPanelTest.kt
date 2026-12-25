package app.mgeko.reader.site

import org.junit.Assert.*
import org.junit.Test

class ReaderPanelTest {
    @Test fun panelBookmarksAreOneCompleteShelf() {
        val html = """<script id="shelf-data" type="application/json">
            {"books":[{"id":12,"url":"/manga/book/","title":"Book","read":3,"unread":7,"latest":"10",
            "next":"/reader/en/book-chapter-4-eng-li/","chapter":"/reader/en/book-chapter-10-eng-li/",
            "latestUnread":true,"status":"Reading","time":1234.5}],
            "updates":{"12":"On hold"},"folders":[{"name":"Weekend","ids":[12]}]}</script>"""
        val (books, pages) = parseBookmarksPage(html)
        assertEquals(1, pages)
        val card = books.single()
        assertEquals("Chapter 10", card.latest)
        assertEquals(false, card.latestViewed)
        assertEquals(ShelfProgress("On hold", 3, 7, 0, "book-chapter-4-eng-li", "", 1234500, listOf("Weekend")), card.progress)
        assertThrows(AccountPageUnavailable::class.java) { parseBookmarksPage(html.replace("/manga/book/", "/")) }
    }

    @Test fun statsAndSettingsUseDifferentTabs() {
        val p = parseProfile("""<div id="accountBox"><img id="acctAvatar" src="/media/me.png">
            <input name="commentor_name" value="Reader"><form data-kind="account"><input name="email" value="a@example.org"></form></div>""")
        assertEquals("Reader", p.commentName)
        assertEquals("a@example.org", p.email)
        val stats = parseReaderStats("""<div id="page"><div class="issue"><div><strong>22</strong><span>Chapters</span></div></div>
            <div class="topFive"><a href="/manga/test/"><strong>Test</strong>12 ch.</a></div></div>""")
        assertEquals("22", stats.totals["Chapters"])
        assertEquals("12 ch.", stats.top.single().latest)
        assertEquals(mapOf("First post" to false), parseMedals("""<div id="page"><div class="earnedMedal"><i class="fa-lock"></i>First post</div></div>"""))
    }
}
