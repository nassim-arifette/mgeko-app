package app.mgeko.reader.site

@kotlinx.serialization.Serializable
data class MangaCard(
    val slug: String,
    val title: String,
    val cover: String,
    val latest: String? = null,
    val rating: Double? = null,
    val description: String? = null,
    val badge: String? = null,
    val views: String? = null,
    val updated: String? = null,
    /** Reader id of the latest chapter, when the page links to it. */
    val latestId: String? = null,
    /** Whether the account viewed that latest chapter; null when the page does not say. */
    val latestViewed: Boolean? = null,
    @kotlinx.serialization.Transient val progress: ShelfProgress? = null,
)

data class BrowseFilters(
    val q: String = "",
    val sort: String = "latest",
    val type: String = "",
    val status: String = "",
    val includeGenres: List<String> = emptyList(),
    val excludeGenres: List<String> = emptyList(),
    val safeMode: Boolean = true,
    /** Only series with at least this many chapters (0: any). */
    val minChapters: Int = 0,
    /** Site tags, all required, in the site form ("op-mc"). */
    val tags: List<String> = emptyList(),
)

data class BrowsePage(val items: List<MangaCard>, val page: Int, val numPages: Int, val total: Int)

data class Chapter(
    val id: String,
    val name: String,
    val date: String,
    val ago: String,
    /** Site-wide numeric chapter id; also orders chapters by upload. */
    val order: Long,
    /** Account "viewed" marker; null when signed out. */
    val viewed: Boolean?,
)

data class MangaDetail(
    val slug: String,
    val id: Long?,
    val title: String,
    val altTitle: String,
    val author: String,
    val cover: String,
    val rating: Double?,
    val ratingCount: Int?,
    val status: String,
    val views: String,
    val bookmarks: String,
    val genres: List<String>,
    val summary: String,
    val lastUpdate: String,
    /** Chapters the account has viewed; null when signed out. */
    val readCount: Int?,
    /** Key of the series comment thread, often different from the URL slug. */
    val commentSlug: String?,
    val chapters: List<Chapter>,
)

@kotlinx.serialization.Serializable
data class ChapterData(
    val id: String,
    val numericId: Long?,
    val mangaSlug: String,
    val mangaTitle: String,
    val name: String,
    val pages: List<String>,
    val prev: String?,
    val next: String?,
)

object Catalogue {
    val SORTS = listOf(
        "latest" to "Latest updates",
        "popular_daily" to "Popular (today)",
        "popular_weekly" to "Popular (week)",
        "popular_monthly" to "Popular (month)",
        "popular_all_time" to "Popular (all time)",
        "rating" to "Top rated",
        "recently_added" to "Recently added",
        "az" to "Title A–Z",
        "za" to "Title Z–A",
    )
    val TYPES = listOf("" to "All types", "manga" to "Manga", "manhwa" to "Manhwa", "manhua" to "Manhua", "webtoon" to "Webtoon")
    val STATUSES = listOf("" to "All statuses", "ongoing" to "Ongoing", "completed" to "Completed", "hiatus" to "Hiatus")
    val GENRES = listOf(
        "Action", "Adventure", "Comedy", "Cooking", "Drama", "Fantasy", "Gender bender", "Harem", "Historical", "Horror",
        "Isekai", "Josei", "Martial arts", "Mature", "Mecha", "Medical", "Mystery", "One shot", "Psychological", "Romance",
        "School life", "Sci fi", "Seinen", "Shoujo", "Shounen", "Slice of life", "Sports", "Supernatural", "Tragedy",
        "Webtoons", "Manga", "Manhua", "Manhwa",
    )
}
