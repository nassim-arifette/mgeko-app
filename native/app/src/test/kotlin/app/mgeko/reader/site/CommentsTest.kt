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
}
