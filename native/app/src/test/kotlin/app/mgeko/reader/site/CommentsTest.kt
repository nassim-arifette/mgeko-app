package app.mgeko.reader.site

import org.junit.Assert.assertEquals
import org.junit.Test

class CommentsTest {
    @Test
    fun bodyKeepsLineBreaksAndHttpsImages() {
        val (text, images) = commentBody("<p>First <b>bold</b></p><p>Second<br>line</p><script>x()</script><img src=\"/media/a.png\"><img src=\"http://x/b.png\">")
        assertEquals("First bold\nSecond\nline", text)
        assertEquals(listOf("$IMG_HOST/media/a.png"), images)
    }

    @Test
    fun reactionSwitch() {
        val r = Reactions(mapOf("like" to 3, "funny" to 1), "like").after("funny")
        assertEquals(mapOf("like" to 2, "funny" to 2), r.counts)
        assertEquals("funny", r.selected)
        assertEquals(mapOf("like" to 2, "funny" to 1), Reactions(mapOf("like" to 3, "funny" to 1), "like").after(null).counts)
    }

    @Test
    fun notificationSentencesAreSplitForDisplay() {
        val reply = notifParts("sigrif kallion replied to your comment on Chapter: Barbarian's Adventure in a Fan... - Chapter 28-eng-li")
        assertEquals("sigrif kallion", reply.actor)
        assertEquals("replied to your comment", reply.action)
        assertEquals("Barbarian's Adventure in a Fan...", reply.title)
        assertEquals("Chapter 28", reply.chapter)
        val series = notifParts("mr_straight replied to your comment on Manga: Surviving as a PD Idol")
        assertEquals("Surviving as a PD Idol", series.title)
        assertEquals(null, series.chapter)
        val like = notifParts("austincdx liked your comment")
        assertEquals(true, like.liked)
        assertEquals(null, like.title)
        assertEquals("Something else happened", notifParts("Something else happened").action)
        assertEquals("1 month ago", shortAge("1 month, 4 weeks ago"))
        assertEquals("3 days ago", shortAge("3 days ago"))
    }
}
