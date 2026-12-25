package app.mgeko.reader.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The fixtures are the pages recorded for the TypeScript parser tests, so both parsers are held to the same expectations. */
private fun fixture(name: String): String =
    generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "tests/fixtures/$name") }.first { it.exists() }.readText()

private const val SLUG = "the-shepherd-wizard"
private val COVER = Regex("^https://imgsrv5\\.com/avatar/288x412/media/")

class ParsersTest {
    @Test
    fun ratingOnly() {
        val html = fixture("series.html")
        assertEquals(parseManga(SLUG, html).rating, parseRating(html))
        assertEquals(parseManga(SLUG, html).rating, parseRating(okio.Buffer().writeUtf8(html)))
        val wolf = fixture("series-wolf.html")
        assertEquals(parseManga("7ln9-the-wolf-s-forest", wolf).rating, parseRating(wolf))
        assertEquals(parseManga("7ln9-the-wolf-s-forest", wolf).rating, parseRating(okio.Buffer().writeUtf8(wolf)))
        assertEquals(4.7, parseRating("""<meta itemprop="ratingValue" content="4.7">"""))
        assertEquals(3.8, parseRating("""<meta content='3.8' itemprop='ratingValue'>"""))
        assertNull(parseRating("<html><body>no rating</body></html>"))
    }

    @Test
    fun labels() {
        assertEquals("Chapter 67.5", chapterLabel("67.5"))
        assertEquals("Chapter 45", chapterLabel("45-eng-li"))
        assertEquals("Chapter 44.5", chapterLabel("44-5-eng-li"))
        assertEquals("Chapter 45", chapterLabel("the-shepherd-wizard-chapter-45-eng-li"))
        assertEquals("the-shepherd-wizard", mangaSlugFromHref("/manga/the-shepherd-wizard/all-chapters/"))
        assertEquals("x-chapter-1-eng-li", chapterIdFromHref("https://www.mgeko.cc/reader/en/x-chapter-1-eng-li/"))
        assertEquals("https://images.mgeko.cc/sv2/a.jpg", withFallbackHost("https://imgsrv5.com/sv2/a.jpg"))
    }

    @Test
    fun mostViewed() {
        val items = parseMostViewed(fixture("most-viewed.json"))
        assertEquals(
            MangaCard(
                slug = "return-of-the-first-patriarch",
                title = "Return of the First Patriarch: The Strongest Reincarnates into His Descendant 1000 Years Later",
                cover = "https://imgsrv5.com/avatar/288x412/media/manga_covers/cover_x2-1-193x278.jpeg",
                latest = "Chapter 68",
                rating = 4.078947368421052,
                updated = "Dec 03, 2026",
            ),
            items[0],
        )
        for (m in items) {
            assertTrue(COVER.containsMatchIn(m.cover))
            assertTrue(Regex("^Chapter \\d+(\\.\\d+)?$").matches(m.latest!!))
        }
    }

    @Test
    fun browse() {
        val page = parseBrowse(fixture("browse-latest.json"))
        assertEquals(listOf(1, 299, 7172, 24), listOf(page.page, page.numPages, page.total, page.items.size))
        assertEquals(
            MangaCard(
                slug = "ill-resign-and-have-a-fresh-start-in-this-world",
                title = "I’ll Resign And Have A Fresh Start In This World",
                cover = "https://imgsrv5.com/avatar/288x412/media/manga_covers/ill-resign-and-have-a-fresh-start-in-this-world.png",
                description = "The main character, Lee Soo, lived an ordinary but happy life. Five years ago, he suddenly loses his parents, and becomes a deva…",
                badge = "Trending",
                rating = 4.3,
                views = "1,531,441",
            ),
            page.items[0],
        )
        assertEquals(page.items.size, page.items.map { it.slug }.toSet().size)
        assertEquals("page=1&sort=latest&safe_mode=1", browseQuery(BrowseFilters(), 1))
        assertEquals(
            "page=3&sort=rating&q=a+b&type=manhwa&status=ongoing&include_genres=Action%2CSci+fi&exclude_genres=Harem&safe_mode=0",
            browseQuery(BrowseFilters("a b", "rating", "manhwa", "ongoing", listOf("Action", "Sci fi"), listOf("Harem"), false), 3),
        )
    }

    @Test
    fun bookmarksPage() {
        fun item(slug: String, eye: String, chapter: String) = """<li class="novel-item"><a title="T $slug" href="/manga/$slug/"><figure class="novel-cover"><img src="https://x/$slug.webp" alt="T"/>
            <span class="score"><span><i class="$eye"></i> x</span></span></figure><h4>T</h4></a>
            <div class="novel-stats"><span><i class="far fa-clock"></i>&nbsp; 6 hours, 9 minutes</span>
            <div class="latest-chapter"><span>Latest Chapter</span><a href="/reader/en/$slug-chapter-$chapter-eng-li/">Chapter $chapter-eng-li</a></div></div></li>"""
        val html = "<ul id=\"_libnovels\">" + item("a", "fas fa-eye-slash", "45") + item("b", "far fa-eye", "196-9") + item("a", "far fa-eye", "1") +
            "</ul><ul class=\"pagination\"><li><a href=\"/portal/bookmark/?page=2\">2</a></li><li><a href=\"/portal/bookmark/?page=7\">7</a></li></ul>"
        val (items, last) = parseBookmarksPage(html)
        assertEquals(7, last)
        assertEquals(listOf("a", "b"), items.map { it.slug })
        assertEquals("a-chapter-45-eng-li", items[0].latestId)
        assertEquals(false, items[0].latestViewed)
        assertEquals("6 hours, 9 minutes", items[0].updated)
        assertEquals(true, items[1].latestViewed)
        assertEquals("Chapter 196.9", chapterLabel(items[1].latestId!!))
    }

    @Test
    fun tags() {
        assertEquals(listOf("OP MC", "Regression"), parseTags("""[{"tag_name":"OP MC"},{"tag_name":"Regression"},{"tag_name":""}]"""))
        assertEquals("op-mc", tagValue(" OP  MC "))
        assertEquals("page=1&sort=latest&tags=regression%2Cop-mc&safe_mode=1", browseQuery(BrowseFilters(tags = listOf("regression", "op-mc")), 1))
    }

    @Test
    fun suggest() {
        val items = parseSuggest(fixture("autocomplete.html"))
        assertEquals(25, items.size)
        assertEquals(
            MangaCard(
                slug = "the-dark-magician-transmigrates-after-66666-years",
                title = "The Dark Magician Transmigrates After 66666 Years",
                cover = "https://imgsrv5.com/avatar/288x412/media/manga_covers/transmigrates-after-66666-years.png",
                rating = 4.0,
                latest = "Ch.205",
            ),
            items[0],
        )
        assertEquals(emptyList<MangaCard>(), parseSuggest(""))
    }

    @Test
    fun splitFeedLinksKeepChapterAndLikesTogether() {
        val html = """
            <article class="novel-item"><a href="/manga/trending/">Trending</a></article>
            <ul id="feed" class="novel-list chapters">
              <li class="entry novel-item">
                <a class="poster" href="/manga/test/"><img src="/media/test.jpg"></a>
                <a class="bookname novel-title" href="/manga/test/">Test Series</a>
                <div class="novel-stats"><span class="type">Manhwa</span>
                  <span class="rating">4.6</span><span class="heart">69</span></div>
                <a class="read chapter-title" href="/reader/en/test-chapter-67-5-eng-li/">Chapter 67.5</a>
                <span class="age">18h ago</span>
              </li>
              <li class="novel-item"><a href="/manga/test/">Duplicate</a></li>
              <li class="novel-item"><a href="/manga/other/" aria-label="Other"></a>
                <span class="novel-stats"><span class="type">Manga</span></span>
                <a class="chapter-title" href="/manga/other/">View series</a></li>
            </ul>
        """
        assertEquals(
            listOf(
                MangaCard("test", "Test Series", absCover("/media/test.jpg"), latest = "Chapter 67.5",
                    latestId = "test-chapter-67-5-eng-li", rating = 4.6, views = "69", updated = "18h ago"),
                MangaCard("other", "Other", ""),
            ),
            parseLatestReleases(html),
        )
    }

    @Test
    fun latestReleases() {
        val items = parseLatestReleases(fixture("latest-feed.html"))
        assertEquals(50, items.size)
        assertEquals(
            MangaCard(
                slug = "my-girlfriend-s-friend",
                title = "Kanojo no Tomodachi",
                cover = "https://imgsrv5.com/avatar/288x412/media/manga_covers/ez3ooQ-m.jpg",
                latest = "Chapter 118",
                rating = 2.3,
                badge = "Hot",
                updated = "4 minutes",
            ),
            items[0],
        )
        assertEquals(listOf("5cdv-a-barbarian-from-the-medieval-era", "Chapter 38", null, "26 minutes"), items[1].let { listOf(it.slug, it.latest, it.badge, it.updated) })
        assertTrue(items.any { it.latest == "Chapter 60.1" })
        for (m in items) {
            assertTrue(COVER.containsMatchIn(m.cover))
            assertTrue(Regex("^\\d+ (minute|hour|day)s?.*").matches(m.updated!!))
        }
    }

    @Test
    fun seriesSignedOut() {
        val series = fixture("series.html")
        val d = parseManga(SLUG, series, fixture("all-chapters.html"))
        assertEquals(
            MangaDetail(
                slug = SLUG,
                commentSlug = SLUG,
                id = 8115,
                title = "The Shepherd Wizard",
                altTitle = "",
                author = "",
                cover = "https://imgsrv5.com/avatar/288x412/media/manga_covers/01KJ5AER3RGKM5T6954QGC8TMB-optimized.webp",
                rating = 4.9,
                ratingCount = 587,
                status = "Ongoing",
                views = "5.2 M",
                bookmarks = "12 K",
                genres = listOf("Action", "Manhwa"),
                summary = "There stood a seemingly ordinary shepherd named Turan from Hisaril Hill.\n\nHaving lived while hiding his talent as a great archwizard, he finally steps out into the world.",
                lastUpdate = "21 hours, 11 minutes",
                readCount = null,
                chapters = emptyList(),
            ),
            d.copy(chapters = emptyList()),
        )
        assertEquals(47, d.chapters.size)
        assertEquals(
            listOf(
                Chapter("the-shepherd-wizard-chapter-45-eng-li", "Chapter 45", "Dec. 2, 2026, 2:29 p.m.", "21 hours, 11 minutes", 630029, null),
                Chapter("the-shepherd-wizard-chapter-44-5-eng-li", "Chapter 44.5", "Nov. 24, 2026, 10:37 a.m.", "1 week, 2 days", 626364, null),
            ),
            d.chapters.take(2),
        )
        assertEquals(d.chapters.map { it.order }.sortedDescending(), d.chapters.map { it.order })
        for (c in d.chapters) assertTrue(chapterTime(c.date, c.ago) > 1767225600000L)
        assertEquals(1796221740000L, chapterTime("Dec. 2, 2026, 2:29 p.m.", ""))
        assertEquals(1777809600000L, chapterTime("May 3, 2026, noon", ""))
        assertEquals(1000L * 86_400_000 - 9 * 86_400_000L, chapterTime("", "1 week, 2 days", 1000L * 86_400_000))

        val fallback = parseManga(SLUG, series)
        assertEquals(d.chapters.map { Triple(it.id, it.name, it.order) }, fallback.chapters.map { Triple(it.id, it.name, it.order) })
        assertEquals(Chapter("the-shepherd-wizard-chapter-45-eng-li", "Chapter 45", "", "21 hours, 11 minutes", 630029, null), fallback.chapters[0])

        val signedIn = parseManga(SLUG, series.replace("readedCount: null", "readedCount: 12"))
        assertEquals(12, signedIn.readCount)
        assertTrue(signedIn.chapters.size == 47 && signedIn.chapters.all { it.viewed == false })
    }

    @Test
    fun commentSlug() {
        val d = parseManga("7ln9-the-wolf-s-forest", fixture("series-wolf.html"))
        assertEquals("the-wolf-s-forest", d.commentSlug)
        assertEquals(listOf(8775L, "The Wolf's Forest", "늑대의 숲으로", "Hongji", null, null, "N/A"), listOf(d.id, d.title, d.altTitle, d.author, d.rating, d.ratingCount, d.summary))
        assertEquals((9 downTo 1).map { "Chapter $it" }, d.chapters.map { it.name })
        fun html(script: String) = "<html><body><h1 class=\"novel-title\">X</h1><script>$script</script></body></html>"
        assertEquals("x-thread", parseManga("abcd-x", html("CallComments( 1 , 'x-thread');")).commentSlug)
        assertEquals("x-thread", parseManga("abcd-x", html("function CallComments(page, slug) {} submitComment('x-thread')")).commentSlug)
        assertNull(parseManga("abcd-x", html("")).commentSlug)
    }

    @Test
    fun chaptersSignedIn() {
        assertEquals(
            listOf(
                Chapter("the-shepherd-wizard-chapter-45-eng-li", "Chapter 45", "", "21 hours, 1 minute", 630029, false),
                Chapter("the-shepherd-wizard-chapter-44-5-eng-li", "Chapter 44.5", "", "1 week, 2 days", 626364, true),
                Chapter("the-shepherd-wizard-chapter-44-eng-li", "Chapter 44", "", "2 weeks, 2 days", 622731, true),
                Chapter("the-shepherd-wizard-chapter-1-eng-li", "Chapter 1", "", "9 months, 1 week", 571204, false),
            ),
            parseChapters(fixture("all-chapters-logged-in.html")),
        )
    }

    @Test
    fun reader() {
        val id = "the-shepherd-wizard-chapter-45-eng-li"
        val c = parseChapter(id, fixture("reader.html"))
        assertEquals(
            ChapterData(id, 630029, "the-shepherd-wizard", "The Shepherd Wizard", "Chapter 45", emptyList(), "the-shepherd-wizard-chapter-44-5-eng-li", null),
            c.copy(pages = emptyList()),
        )
        assertEquals(List(151) { "https://imgsrv5.com/sv2/comic/the-shepherd-wizard/chapter-45/$it.jpg" } + "https://imgsrv5.com/credits-mgeko.png", c.pages)

        val page = """<h1><a href="/manga/abcd-some-title/" title="Some Title">ignored</a></h1>
            <a class="chnav prev" href="/reader/en/abcd-some-title-chapter-1-eng-li/">Prev</a>
            <a class="chnav next" href="/reader/en/abcd-some-title-chapter-3-eng-li/">Next</a>
            <div id="chapter-reader">
              <img src="/static/img/loading.svg" data-src="https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg">
              <img src="https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg">
              <img src="https://www.mgeko.cc/static/ln/loading.svg">
              <img src="/media/relative.jpg">
            </div>"""
        assertEquals(
            ChapterData(
                "abcd-some-title-chapter-2-eng-li", null, "abcd-some-title", "Some Title", "Chapter 2",
                listOf("https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg"),
                "abcd-some-title-chapter-1-eng-li", "abcd-some-title-chapter-3-eng-li",
            ),
            parseChapter("abcd-some-title-chapter-2-eng-li", page),
        )
    }
}
