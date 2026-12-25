package app.mgeko.reader.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup

@Serializable
private data class HomeData(val spot: List<Book> = emptyList(), val latest: List<Book> = emptyList()) {
    @Serializable
    data class Book(
        val slug: String = "",
        val title: String = "",
        val cover: String = "",
        val kind: String = "",
        val score: Double? = null,
        val ch: String = "",
        val reader: String = "",
        val likes: Int = 0,
        val `when`: String = "",
    )
}

private val readerId = Regex("[^/?#\\s]+-chapter-[^/?#\\s]+")

// The homepage is public and does not apply the user's mature-content filter.
internal fun parseHome(html: String, allowed: Set<String>?): Map<String, List<MangaCard>> {
    val json = Jsoup.parse(html).selectFirst("script#homeData")?.data() ?: return emptyMap()
    val data = SiteJson.decodeFromString<HomeData>(json)
    fun cards(books: List<HomeData.Book>) = books.filter {
        it.slug.isNotBlank() && it.title.isNotBlank() && (allowed == null || it.slug in allowed)
    }.distinctBy { it.slug }.map { book ->
        MangaCard(
            slug = book.slug, title = book.title, cover = absCover(book.cover),
            latest = book.ch.takeIf { it.isNotBlank() }?.let(::chapterLabel),
            latestId = book.reader.takeIf { it.startsWith(book.slug + "-chapter-") && readerId.matches(it) },
            badge = book.kind.ifBlank { null }, rating = book.score,
            views = book.likes.takeIf { it > 0 }?.toString(), updated = book.`when`.ifBlank { null },
        )
    }
    return mapOf("spot" to cards(data.spot), "updates" to cards(data.latest))
}

internal fun enrichUpdates(catalogue: List<MangaCard>, updates: List<MangaCard>): List<MangaCard> {
    val bySlug = updates.associateBy { it.slug }
    return catalogue.map { card ->
        val update = bySlug[card.slug] ?: return@map card
        card.copy(latest = update.latest ?: card.latest, latestId = update.latestId, updated = update.updated, views = update.views)
    }
}
