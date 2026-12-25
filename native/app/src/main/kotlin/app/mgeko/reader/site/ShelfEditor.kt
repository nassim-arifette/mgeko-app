package app.mgeko.reader.site

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jsoup.Jsoup

val readingStatuses = listOf("Reading", "Plan to read", "On hold", "Completed", "Dropped")

@Serializable
data class CollectionEntry(val name: String, val ids: List<Long>)

@Serializable
private data class EditSource(
    val owner: Long, val revision: Long, val prefs: JsonObject, val updates: Map<String, String>,
    val folders: List<CollectionEntry>, val books: List<Book>,
) {
    @Serializable
    data class Book(val id: Long, val url: String, val status: String)
}

class ShelfConflict : Exception("Your lists changed on Mgeko. Reload and review your changes.")

data class ShelfEdit(
    val owner: Long, val revision: Long, val prefs: JsonObject, val updates: Map<String, String>,
    val folders: List<CollectionEntry>, val bookId: Long?, val status: String?,
) {
    fun withStatus(value: String): ShelfEdit {
        require(value in readingStatuses && bookId != null)
        return copy(status = value, updates = updates + (bookId.toString() to value))
    }

    fun rename(index: Int?, input: String): ShelfEdit {
        val name = input.trim()
        require(name.length in 1..30 && folders.indices.none { it != index && folders[it].name.equals(name, true) }) {
            "Use a unique collection name of 1–30 characters."
        }
        val changed = folders.toMutableList()
        if (index == null) changed.add(CollectionEntry(name, listOfNotNull(bookId)))
        else changed[index] = changed[index].copy(name = name)
        return copy(folders = changed)
    }

    fun toggle(index: Int): ShelfEdit {
        val id = requireNotNull(bookId)
        val changed = folders.toMutableList()
        val f = changed[index]
        changed[index] = f.copy(ids = if (id in f.ids) f.ids - id else f.ids + id)
        return copy(folders = changed)
    }

    fun remove(index: Int) = copy(folders = folders.toMutableList().apply { removeAt(index) })

    fun payload() = buildJsonObject {
        put("revision", revision)
        put("prefs", prefs)
        put("folders", SiteJson.encodeToJsonElement(folders))
        put("updates", SiteJson.encodeToJsonElement(updates))
    }.toString()
}

internal const val SHELF_SAVE = "/portal/panel/shelf/save/"

internal fun parseShelfEdit(html: String, slug: String?): ShelfEdit {
    val doc = Jsoup.parse(html)
    if (doc.getElementById("shelf")?.attr("data-save") != SHELF_SAVE) throw AccountPageUnavailable()
    val json = doc.getElementById("shelf-data")?.data() ?: throw AccountPageUnavailable()
    val source = SiteJson.decodeFromString<EditSource>(json)
    val book = if (slug == null) null else source.books.singleOrNull { mangaSlugFromHref(it.url) == slug }
        ?: throw IllegalStateException("Bookmark missing on Mgeko. Refresh your library.")
    return ShelfEdit(source.owner, source.revision, source.prefs, source.updates, source.folders, book?.id,
        book?.let { source.updates[it.id.toString()] ?: it.status })
}
