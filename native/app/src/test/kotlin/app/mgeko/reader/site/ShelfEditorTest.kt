package app.mgeko.reader.site

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShelfEditorTest {
    private val page = """<div id="shelf" data-save="/portal/panel/shelf/save/"></div>
        <script id="shelf-data" type="application/json">
        {"owner":42,"revision":7,"books":[{"id":11,"url":"/manga/book/","status":"Reading"}],
         "prefs":{"desktop":"dense","showTags":false},"updates":{"25":"On hold"},
         "folders":[{"name":"Sci-fi","ids":[25]}]}
        </script>"""

    @Test fun preservesOtherBooksAndPreferences() {
        val original = parseShelfEdit(page, "book")
        val edited = original.withStatus("Completed").toggle(0).rename(null, "New")
        val json = SiteJson.parseToJsonElement(edited.payload()).jsonObject
        assertEquals(7, json["revision"]!!.jsonPrimitive.int)
        assertFalse(json.containsKey("owner"))
        assertEquals(original.prefs, json["prefs"])
        assertEquals(mapOf("25" to "On hold", "11" to "Completed"), edited.updates)
        assertEquals(listOf(25L, 11L), edited.folders.first().ids)
        assertEquals(listOf(11L), edited.folders.last().ids)
        assertEquals(original.folders, edited.toggle(0).remove(1).folders)
        assertEquals("Reading", original.status)
    }

    @Test fun collectionManagerAndValidation() {
        val initial = parseShelfEdit(page, null)
        assertTrue(initial.rename(null, "Other").folders.last().ids.isEmpty())
        assertEquals(listOf(25L), initial.rename(0, "Renamed").folders.single().ids)
        assertThrows(IllegalArgumentException::class.java) { initial.rename(null, " sci-FI ") }
        assertThrows(IllegalArgumentException::class.java) { initial.withStatus("Reading") }
        assertThrows(IllegalStateException::class.java) { parseShelfEdit(page, "unknown") }
        assertThrows(AccountPageUnavailable::class.java) { parseShelfEdit(page.replace(SHELF_SAVE, "/other"), null) }
    }
}
