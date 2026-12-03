package app.mgeko.reader

import app.mgeko.reader.data.BackupFile
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupFormatTest {
    /** A file written by the Capacitor app, including settings this app does not have. */
    @Test
    fun readsCapacitorBackup() {
        val text = """{"version":1,"library":{"a":{"slug":"a","title":"A","cover":"c","addedAt":5,"chapterCount":3,"latestChapter":"Chapter 3","latestId":"a-3","remote":true}},
            "history":{"a":{"slug":"a","title":"A","cover":"c","chapterId":"a-2","chapterName":"Chapter 2","page":4,"pageCount":9,"updatedAt":7}},
            "read":{"a":["a-1","a-2"]},"settings":{"safeMode":false,"readerMode":"paged-rtl","readerZoom":1.5,"downloadDir":"documents","theme":"light"},
            "pendingViewed":{"a":{"a-2":true}}}"""
        val b = Json { ignoreUnknownKeys = true; coerceInputValues = true }.decodeFromString(BackupFile.serializer(), text)
        assertEquals("a-3", b.library["a"]?.latestId)
        assertEquals(4, b.history["a"]?.page)
        assertEquals(listOf("a-1", "a-2"), b.read["a"])
        assertEquals("paged-rtl", b.settings?.readerMode)
        assertEquals(false, b.settings?.safeMode)
        assertEquals(true, b.pendingViewed["a"]?.get("a-2"))
    }
}
