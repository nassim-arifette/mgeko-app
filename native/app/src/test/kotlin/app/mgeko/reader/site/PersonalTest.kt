package app.mgeko.reader.site

import org.junit.Assert.*
import org.junit.Test

class PersonalTest {
    @Test fun onlyExplicitAccountNumbersAreShown() {
        val html = """
            <input id="commentorNameInput" value="Reader">
            <section class="profile-stats">
              <div><strong>1,250</strong><small>XP</small></div>
              <div><span>Level</span><b>7</b></div>
              <div><span>Email</span><b>1234</b></div>
              <div><span>Comments</span><b>private text</b></div>
            </section>
            <dl><dt>Chapters read</dt><dd>234</dd></dl>
        """
        assertEquals(mapOf("XP" to "1,250", "Level" to "7", "Chapters read" to "234"), parseProfile(html).stats)
        assertTrue(parseProfile("""<input id="commentorNameInput" value="Reader">""").stats.isEmpty())
        assertThrows(AccountPageUnavailable::class.java) { parseProfile("<dl><dt>Level</dt><dd>12</dd></dl>") }
    }

    @Test fun separateBookmarkLinks() {
        val html = """
            <section id="_libnovels"><article>
            <a href="/manga/test/"><img src="/media/test.jpg"></a>
            <a class="novel-title" href="/manga/test/">A title</a>
            <a class="chapter-title" href="/reader/en/test-chapter-12-5-eng-li/">Ch. 12.5</a>
            <span class="age">2 hours</span></article></section>
            <article><a href="/manga/other/">Other</a></article>
        """
        val card = parseBookmarksPage(html).first.single()
        assertEquals("A title", card.title)
        assertEquals("Chapter 12.5", card.latest)
        assertEquals("test-chapter-12-5-eng-li", card.latestId)
        assertEquals("2 hours", card.updated)
        assertNull(card.latestViewed)
    }
}
