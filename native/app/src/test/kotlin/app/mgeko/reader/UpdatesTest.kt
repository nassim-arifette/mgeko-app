package app.mgeko.reader

import app.mgeko.reader.data.chapterNumber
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
}
