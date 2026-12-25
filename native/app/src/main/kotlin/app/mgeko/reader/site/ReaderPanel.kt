package app.mgeko.reader.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup

data class ShelfProgress(
    val status: String, val read: Int, val unread: Int, val recent: Long, val next: String?,
    val start: String, val updatedAt: Long, val folders: List<String>,
)

@Serializable
private data class Shelf(
    val books: List<Book>,
    val updates: Map<String, String> = emptyMap(),
    val folders: List<Folder> = emptyList(),
) {
    @Serializable
    data class Folder(val name: String, val ids: List<Long> = emptyList())

    @Serializable
    data class Book(
        val id: Long, val title: String, val url: String, val img: String = "",
        val latest: String = "", val chapter: String = "", val latestUnread: Boolean? = null,
        val ago: String = "", val time: Double = 0.0, val read: Int = 0, val unread: Int = 0,
        val recent: Double = 0.0, val status: String = "", val next: String = "", val start: String = "",
    )
}

// A partial import must never be treated as an authoritative list of removals.
internal fun parseShelf(json: String): List<MangaCard> {
    val shelf = SiteJson.decodeFromString<Shelf>(json)
    val ids = HashSet<String>()
    val folders = mutableMapOf<Long, MutableList<String>>()
    for (folder in shelf.folders) for (id in folder.ids) folders.getOrPut(id) { mutableListOf() }.add(folder.name)
    return shelf.books.map { b ->
        val slug = mangaSlugFromHref(b.url) ?: throw AccountPageUnavailable()
        if (!ids.add(slug) || b.title.isBlank()) throw AccountPageUnavailable()
        val status = shelf.updates[b.id.toString()] ?: b.status
        val latestId = chapterIdFromHref(b.chapter)
        MangaCard(
            slug, b.title, absCover(b.img),
            latest = b.latest.ifBlank { latestId.orEmpty() }.takeIf { it.isNotBlank() }?.let(::chapterLabel),
            latestId = latestId, latestViewed = b.latestUnread?.not(), updated = b.ago,
            progress = ShelfProgress(status, b.read, if (status == "Completed") 0 else b.unread,
                b.recent.toLong(), chapterIdFromHref(b.next), b.start, (b.time * 1000).toLong(), folders[b.id].orEmpty()),
        )
    }
}

data class ReaderStats(val totals: Map<String, String>, val top: List<MangaCard>, val medals: Map<String, Boolean> = emptyMap())

internal fun parseReaderStats(html: String): ReaderStats {
    val page = Jsoup.parse(html).getElementById("page") ?: throw AccountPageUnavailable()
    val totals = page.select(".issue > div").mapNotNull { item ->
        val name = txt(item.selectFirst("span"))
        val count = txt(item.selectFirst("strong"))
        if (name.isBlank() || count.isBlank()) null else name to count
    }.toMap()
    if (totals.isEmpty()) throw AccountPageUnavailable()
    val top = page.select(".topFive a[href*=/manga/]").mapNotNull { a ->
        val slug = mangaSlugFromHref(a.attr("href")) ?: return@mapNotNull null
        MangaCard(slug, txt(a.selectFirst("strong")).ifBlank { a.attr("aria-label") },
            imgSrc(a.selectFirst("img")), latest = a.ownText().trim())
    }
    return ReaderStats(totals, top)
}

internal fun parseMedals(html: String) = Jsoup.parse(html).select("#page .earnedMedal")
    .associate { txt(it) to (it.selectFirst(".fa-lock") == null) }
