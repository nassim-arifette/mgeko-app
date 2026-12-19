package app.mgeko.reader.site

import org.junit.Assert.assertEquals
import org.junit.Test

class LargeLibraryTest {
    private val pages = (1..638).chunked(48).map { ids ->
        buildString {
            append("""<ul id="_libnovels">""")
            for (i in ids) append(
                """<li><a href="/manga/book-$i/" title="Book $i"><img src="/cover-$i.jpg"></a>
                <div class="latest-chapter"><a href="/reader/en/book-$i-chapter-$i-eng-li/">Chapter $i</a></div>
                <div class="novel-stats"><span>2 days</span></div><div class="score"><i class="fa-eye"></i></div></li>""",
            )
            append("""</ul><div class="pagination"><a href="?page=14">Last</a></div>""")
        }
    }
    private val chapters = buildString {
        append("""<ul class="chapter-list">""")
        for (i in 1..1000) append(
            """<li><span onclick="changeViewStatus(event, $i)"><i class="vieweye fa-eye-slash"></i></span>
            <a href="/reader/en/book-chapter-$i-eng-li/"><div class="chapter-number">$i-eng-li
            <span class="chapter-stats">2 days</span></div></a></li>""",
        )
        append("</ul>")
    }

    @Test fun completeLibraryAndLongChapterList() {
        val cards = pages.flatMap {
            val (page, total) = parseBookmarksPage(it)
            assertEquals(pages.size, total)
            page
        }
        assertEquals(638, cards.size)
        cards.forEachIndexed { index, card ->
            val i = index + 1
            assertEquals("book-$i-chapter-$i-eng-li", card.latestId)
            assertEquals("Chapter $i", card.latest)
            assertEquals(true, card.latestViewed)
            assertEquals(172800000L, chapterTime("", card.updated!!, 345600000L))
        }
        val parsed = parseChapters(chapters)
        assertEquals(1000, parsed.size)
        parsed.forEachIndexed { index, chapter ->
            val n = 1000 - index
            assertEquals(Chapter("book-chapter-$n-eng-li", "Chapter $n", "", "2 days", n.toLong(), false), chapter)
        }
    }
}
