package app.mgeko.reader.site

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.Selector
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone

const val SITE = "https://www.mgeko.cc"
const val IMG_HOST = "https://imgsrv5.com"
const val IMG_FALLBACK_HOST = "https://images.mgeko.cc"
private const val COVER_BASE = "$IMG_HOST/avatar/288x412"

val SiteJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }

private val WS = Regex("\\s+")
private val MANGA_HREF = Regex("/manga/([^/?#]+)")
private val READER_HREF = Regex("/reader/[a-z]+/([^/?#]+)")
private val NOT_NUM = Regex("[^\\d.]")

internal fun txt(el: Element?): String = el?.text()?.replace(WS, " ")?.trim().orEmpty()

fun mangaSlugFromHref(href: String?): String? = href?.let { MANGA_HREF.find(it)?.groupValues?.get(1) }

fun chapterIdFromHref(href: String?): String? = href?.let { READER_HREF.find(it)?.groupValues?.get(1) }

private val CHAPTER_PREFIX = Regex("^.*-chapter-")
private val CHAPTER_SUFFIX = Regex("(-eng)?(-li)?$", RegexOption.IGNORE_CASE)
private val LANGUAGE_SUFFIX = Regex("-eng-?.*$", RegexOption.IGNORE_CASE)
private val NUMBER_LABEL = Regex("^\\d+([.-]\\d+)?$")
private val CHAPTER_NUMBER = Regex("-chapter-(\\d+)(?:-(\\d+))?(?=-|$)")
private val VIEW_ID = Regex("(\\d+)\\s*\\)")

/** "45-eng-li" -> "Chapter 45", "44-5-eng-li" -> "Chapter 44.5". */
fun chapterLabel(raw: String): String {
    var s = raw.trim()
        .replace(CHAPTER_PREFIX, "")
        .replace(CHAPTER_SUFFIX, "")
        .replace(LANGUAGE_SUFFIX, "")
    if (NUMBER_LABEL.matches(s)) return "Chapter " + s.replaceFirst("-", ".")
    s = s.replace("-", " ").trim()
    return if (s.isEmpty()) raw else s.replaceFirstChar { it.uppercaseChar() }
}

fun absCover(src: String?): String = when {
    src.isNullOrEmpty() -> ""
    src.startsWith("http") -> src
    src.startsWith("/media/") -> COVER_BASE + src
    else -> SITE + src
}

internal fun imgSrc(img: Element?): String {
    if (img == null) return ""
    val ds = img.attr("data-src")
    return absCover(if (ds.isNotEmpty() && !ds.contains("placeholder")) ds else img.attr("src"))
}

private fun ratingOf(s: String): Double? = s.replace(NOT_NUM, "").toDoubleOrNull()

fun withFallbackHost(url: String): String = if (url.startsWith(IMG_HOST)) IMG_FALLBACK_HOST + url.substring(IMG_HOST.length) else url

// ---- Catalogue -------------------------------------------------------------------------------------------------------------

@Serializable
private data class MostViewedResponse(val manga: List<Item> = emptyList()) {
    @Serializable
    data class Item(
        val name: String = "",
        val slug: String = "",
        @SerialName("cover_url") val coverUrl: String = "",
        @SerialName("latest_chapter") val latestChapter: String = "",
        @SerialName("last_updated") val lastUpdated: String = "",
        val rating: Double? = null,
    )
}

fun parseMostViewed(json: String): List<MangaCard> = SiteJson.decodeFromString<MostViewedResponse>(json).manga.map {
    MangaCard(it.slug, it.name, absCover(it.coverUrl), latest = chapterLabel(it.latestChapter), rating = it.rating, updated = it.lastUpdated)
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

fun browseQuery(f: BrowseFilters, page: Int): String = buildList {
    add("page=$page")
    add("sort=" + enc(f.sort.ifEmpty { "latest" }))
    if (f.q.isNotEmpty()) add("q=" + enc(f.q))
    if (f.type.isNotEmpty()) add("type=" + enc(f.type))
    if (f.status.isNotEmpty()) add("status=" + enc(f.status))
    if (f.includeGenres.isNotEmpty()) add("include_genres=" + enc(f.includeGenres.joinToString(",")))
    if (f.excludeGenres.isNotEmpty()) add("exclude_genres=" + enc(f.excludeGenres.joinToString(",")))
    if (f.minChapters > 0) add("min_chapters=${f.minChapters}")
    if (f.tags.isNotEmpty()) add("tags=" + enc(f.tags.joinToString(",")))
    add("safe_mode=" + if (f.safeMode) "1" else "0")
}.joinToString("&")

@Serializable
private data class BrowseResponse(
    @SerialName("results_html") val resultsHtml: String = "",
    val page: Int = 1,
    @SerialName("num_pages") val numPages: Int = 1,
    @SerialName("total_results") val totalResults: Int = 0,
)

/** Cards of the `results_html` fragment returned by `/browse-comics/data/`. */
fun parseBrowseCards(html: String): List<MangaCard> = Jsoup.parse(html).select("article.comic-card").mapNotNull { card ->
    val a = card.selectFirst(".comic-card__title a") ?: card.selectFirst("a[href*=/manga/]")
    val slug = mangaSlugFromHref(a?.attr("href")) ?: return@mapNotNull null
    MangaCard(
        slug = slug,
        title = txt(a),
        cover = imgSrc(card.selectFirst(".comic-card__cover img")),
        description = txt(card.selectFirst(".comic-card__description")),
        badge = txt(card.selectFirst(".comic-card__badge")).ifEmpty { null },
        rating = ratingOf(txt(card.selectFirst(".comic-card__stat--rating"))),
        views = txt(card.selectFirst(".stat-weekly")).ifEmpty { null },
        latest = txt(card.selectFirst(".comic-card__meta")).ifEmpty { null },
    )
}

fun parseBrowse(json: String): BrowsePage {
    val d = SiteJson.decodeFromString<BrowseResponse>(json)
    return BrowsePage(parseBrowseCards(d.resultsHtml), d.page, d.numPages, d.totalResults)
}

/** Results of the `/autocomplete` HTML fragment. */
fun parseSuggest(html: String): List<MangaCard> = Jsoup.parse(html).select("li.novel-item a[href*=/manga/]").mapNotNull { a ->
    val slug = mangaSlugFromHref(a.attr("href")) ?: return@mapNotNull null
    MangaCard(
        slug = slug,
        title = a.attr("title").ifEmpty { txt(a.selectFirst(".novel-title")) },
        cover = imgSrc(a.selectFirst("img")),
        rating = ratingOf(txt(a.selectFirst(".novel-stats span[style]"))),
        latest = txt(a.selectFirst(".novel-stats strong")).ifEmpty { null },
    )
}

@Serializable
private data class TagItem(@SerialName("tag_name") val name: String = "")

/** Tag names answered by `/get/tags/`. */
fun parseTags(json: String): List<String> = SiteJson.decodeFromString<List<TagItem>>(json).map { it.name }.filter { it.isNotBlank() }

/** The form of a tag name the browse filter expects: "OP MC" becomes "op-mc". */
fun tagValue(name: String): String = name.trim().lowercase().replace(Regex("\\s+"), "-")

/** Latest chapter releases listed on `/jumbo/manga/` (one card per updated series, newest first). */
fun parseLatestReleases(html: String): List<MangaCard> {
    val seen = HashSet<String>()
    // The current feed uses separate links for the cover, title and chapter.
    return Jsoup.parse(html).select("ul.novel-list.chapters li.novel-item").mapNotNull { item ->
        val link = item.selectFirst("a[href*=/manga/]") ?: return@mapNotNull null
        val slug = mangaSlugFromHref(link.attr("href")) ?: return@mapNotNull null
        if (!seen.add(slug)) return@mapNotNull null
        val chapter = item.selectFirst(".chapter-title")
        val latest = txt(chapter).replace(Regex("^(chapter|ch\\.?)\\s+", RegexOption.IGNORE_CASE), "")
        val age = txt(item.selectFirst(".age")).ifEmpty {
            txt(item.selectFirst(".novel-stats span:not(.type, .rating, .heart)"))
                .replace(Regex("^.*?added\\s+", RegexOption.IGNORE_CASE), "")
        }
        MangaCard(
            slug = slug,
            title = txt(item.selectFirst(".novel-title")).ifEmpty { link.attr("title").ifEmpty { link.attr("aria-label").ifEmpty { slug } } },
            cover = imgSrc(item.selectFirst("img")),
            latest = latest.takeUnless { it.isEmpty() || it.equals("View series", ignoreCase = true) }?.let(::chapterLabel),
            latestId = chapterIdFromHref(chapter?.attr("href")),
            rating = ratingOf(txt(item.selectFirst(".rating, .score"))),
            badge = txt(item.selectFirst(".status")).ifEmpty { null },
            views = txt(item.selectFirst(".heart, .heartsUpdates")).ifEmpty { null },
            updated = age.ifEmpty { null },
        )
    }
}

@Serializable
private data class RecommendationResponse(val data: List<Item>? = null) {
    @Serializable
    data class Item(
        @SerialName("manga_name") val name: String = "",
        @SerialName("manga_cover") val cover: String = "",
        @SerialName("manga_slug") val slug: String = "",
    )
}

fun parseRecommendations(json: String): List<MangaCard> =
    SiteJson.decodeFromString<RecommendationResponse>(json).data.orEmpty().filter { it.slug.isNotEmpty() }.map { MangaCard(it.slug, it.name, absCover(it.cover)) }

// ---- Series ----------------------------------------------------------------------------------------------------------------

/** Parses a series page; `chaptersHtml` is the `/all-chapters/` page (falls back to the list embedded in the series page). */
private val CONTENT_ATTR = Regex("""\bcontent=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

/** Extracts the rating out of 5 from a series page without building a DOM or scanning the whole page with a regex. */
fun parseRating(html: String): Double? {
    var from = 0
    while (true) {
        val idx = html.indexOf("ratingValue", from, ignoreCase = true)
        if (idx < 0) return null
        val start = html.lastIndexOf('<', idx)
        val end = html.indexOf('>', idx)
        if (start >= 0 && end > idx) {
            val tag = html.substring(start, end + 1)
            if (tag.startsWith("<meta", ignoreCase = true)) {
                CONTENT_ATTR.find(tag)?.groupValues?.get(1)?.trim()?.toDoubleOrNull()?.let { return it }
            }
        }
        from = idx + 11
    }
}

/** Streaming version: stops reading as soon as `ratingValue` or the summary section is reached (~25% of the page). */
fun parseRating(source: okio.BufferedSource): Double? {
    while (true) {
        val line = source.readUtf8Line() ?: return null
        if (line.contains("ratingValue", ignoreCase = true)) {
            parseRating(line)?.let { return it }
        } else if (line.contains("class=\"summary\"")) {
            return null
        }
    }
}

fun parseManga(slug: String, html: String, chaptersHtml: String? = null): MangaDetail {
    val doc = Jsoup.parse(html)
    doc.select(".header-stats i, .header-stats .material-icons").remove()
    val stats = doc.select(".header-stats span").map { txt(it.selectFirst("small")).lowercase() to txt(it.selectFirst("strong")) }
    fun stat(l: String) = stats.firstOrNull { it.first.startsWith(l) }?.second.orEmpty()

    var summary = doc.selectFirst("p.description")?.let { p ->
        p.select("br").forEach { it.replaceWith(TextNode("\n")) }
        p.wholeText()
    }.orEmpty()
    val idx = summary.indexOf("The Summary is")
    if (idx >= 0) summary = summary.substring(idx + "The Summary is".length)
    summary = summary.lines().joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }.replace(Regex("\\n{2,}"), "\n\n").trim()

    val author = txt(doc.selectFirst("[itemprop=author]"))
    val readCount = Regex("readedCount\\s*:\\s*(\\d+)").find(html)?.groupValues?.get(1)?.toIntOrNull()
    val chapters = if (chaptersHtml != null) parseChapters(chaptersHtml) else {
        // The list embedded in the series page shows an "eye" on every chapter even when signed out: not an account marker then.
        parseChapters(doc).let { l -> if (readCount == null) l.map { it.copy(viewed = null) } else l }
    }
    return MangaDetail(
        slug = slug,
        commentSlug = (Regex("CallComments\\(\\s*1\\s*,\\s*'([^']+)'").find(html) ?: Regex("submitComment\\('([^']+)'").find(html))?.groupValues?.get(1),
        id = Regex("manga_id['\"]?\\s*:\\s*(\\d+)").find(html)?.groupValues?.get(1)?.toLongOrNull(),
        title = txt(doc.selectFirst("h1.novel-title")).ifEmpty { slug },
        altTitle = txt(doc.selectFirst("h2.alternative-title")),
        author = if (author.equals("updating", ignoreCase = true)) "" else author,
        cover = imgSrc(doc.selectFirst("figure.cover img")),
        rating = doc.selectFirst("meta[itemprop=ratingValue]")?.attr("content")?.toDoubleOrNull(),
        ratingCount = doc.selectFirst("meta[itemprop=ratingCount]")?.attr("content")?.toDoubleOrNull()?.toInt(),
        status = stat("status"),
        views = stat("views"),
        bookmarks = stat("bookmarked"),
        genres = doc.select(".categories a").map { txt(it) }.filter { it.isNotEmpty() },
        summary = summary,
        lastUpdate = txt(doc.selectFirst(".updinfo strong")),
        readCount = readCount,
        chapters = chapters,
    )
}

/** Chapter list of a series or `/all-chapters/` page, newest first. */
fun parseChapters(html: String): List<Chapter> = parseChapters(Jsoup.parse(html))

private fun parseChapters(doc: Document): List<Chapter> {
    val seen = HashSet<String>()
    val out = ArrayList<Chapter>()
    val link = Selector.evaluatorOf("a")
    val date = Selector.evaluatorOf("time")
    val number = Selector.evaluatorOf(".chapter-number")
    val toggle = Selector.evaluatorOf("[onclick*=changeViewStatus]")
    val marker = Selector.evaluatorOf(".vieweye")
    val title = Selector.evaluatorOf(".chapter-title")
    val stats = Selector.evaluatorOf(".chapter-stats")
    for (li in doc.select("ul.chapter-list li")) {
        val id = chapterIdFromHref(li.selectFirst(link)?.attr("href")) ?: continue
        if (!seen.add(id)) continue
        // Signed-out and signed-in pages use different markup; the order number is the site's global chapter id.
        val time = li.selectFirst(date)
        val label = txt(li.selectFirst(title)).ifEmpty {
            (li.selectFirst(number)?.childNodes()?.firstOrNull() as? TextNode)?.text()?.trim().orEmpty()
        }
        val order = li.attr("data-orderno").toLongOrNull()?.takeIf { it != 0L }
            ?: li.selectFirst(toggle)?.attr("onclick")?.let { VIEW_ID.find(it)?.groupValues?.get(1)?.toLongOrNull() }
        val eye = li.selectFirst(marker)
        out += Chapter(
            id = id,
            name = chapterLabel(label.ifEmpty { id }),
            date = time?.attr("datetime").orEmpty(),
            ago = txt(time).ifEmpty { txt(li.selectFirst(stats)) },
            order = order ?: 0L,
            viewed = eye?.let { !it.hasClass("fa-eye-slash") },
        )
    }
    return inReadingOrder(out)
}

/** Number of a chapter from its id (`…-chapter-45-eng-li`, `…-chapter-45-5-eng-li` for 45.5), or null. */
fun chapterNumberOf(chapterId: String): Double? {
    val m = CHAPTER_NUMBER.findAll(chapterId).lastOrNull() ?: return null
    val part = m.groupValues[2]
    return (if (part.isNotEmpty() && part.length <= 2) "${m.groupValues[1]}.$part" else m.groupValues[1]).toDoubleOrNull()
}

/**
 * Newest first by chapter number. The site lists chapters by upload, so one uploaded late (6 after 7) shows out of place;
 * a chapter without a number stays next to the one uploaded just before it.
 */
fun inReadingOrder(chapters: List<Chapter>): List<Chapter> {
    val byUpload = chapters.sortedBy { it.order }
    var last = -1.0
    val numbered = byUpload.map { c -> (chapterNumberOf(c.id) ?: last).also { last = it } to c }
    return numbered.sortedBy { it.first }.map { it.second }.asReversed()
}

/** The chapters before and after `id` in reading order, or null when `id` is not listed. */
fun neighbours(chapters: List<Chapter>, id: String): Pair<String?, String?>? {
    val i = chapters.indexOfFirst { it.id == id }
    return if (i < 0) null else chapters.getOrNull(i + 1)?.id to chapters.getOrNull(i - 1)?.id
}

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private val UNIT_MS = mapOf("minute" to 60_000L, "hour" to 3_600_000L, "day" to 86_400_000L, "week" to 604_800_000L, "month" to 2_592_000_000L, "year" to 31_536_000_000L)

private val CHAPTER_DATE = Regex("^([A-Za-z]+)\\.?\\s+(\\d{1,2}),\\s+(\\d{4})(?:,\\s+(.+))?$")
private val CHAPTER_TIME = Regex("^(\\d{1,2})(?::(\\d{2}))?\\s*([ap])\\.?m\\.?$")
private val RELATIVE_TIME = Regex("(\\d+)\\s*(minute|hour|day|week|month|year)s?", RegexOption.IGNORE_CASE)

/** Parses the site's chapter dates ("Nov. 28, 2026, 10:16 p.m.", "May 3, 2026, noon") to epoch ms (0 if unknown). */
fun chapterTime(date: String, ago: String, now: Long = System.currentTimeMillis()): Long {
    if (date.isEmpty()) return relativeTime(ago, now)
    val m = CHAPTER_DATE.find(date) ?: return relativeTime(ago, now)
    val mon = MONTHS.indexOf(m.groupValues[1].take(3).lowercase())
    if (mon < 0) return 0
    var h = 0
    var min = 0
    val t = m.groupValues[4].lowercase()
    if (t == "noon") h = 12 else CHAPTER_TIME.find(t)?.let {
        h = it.groupValues[1].toInt() % 12 + if (it.groupValues[3] == "p") 12 else 0
        min = it.groupValues[2].toIntOrNull() ?: 0
    }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(m.groupValues[3].toInt(), mon, m.groupValues[2].toInt(), h, min)
    }.timeInMillis
}

/** "1 week, 2 days" -> approximate epoch ms (0 if unknown). */
private fun relativeTime(s: String, now: Long): Long {
    val ms = RELATIVE_TIME.findAll(s)
        .sumOf { it.groupValues[1].toLong() * UNIT_MS.getValue(it.groupValues[2].lowercase()) }
    return if (ms > 0) now - ms else 0
}

// ---- Reader ----------------------------------------------------------------------------------------------------------------

/** Parses a `/reader/en/{id}/` page. */
fun parseChapter(id: String, html: String): ChapterData {
    val doc = Jsoup.parse(html)
    val pages = doc.select("#chapter-reader img")
        .map { it.attr("data-src").ifEmpty { it.attr("src") } }
        .filter { it.startsWith("http") && !it.contains("/static/") }
        .distinct()
    val titleLink = doc.selectFirst("h1 a[href*=/manga/]") ?: doc.selectFirst("a.navChapter")
    return ChapterData(
        id = id,
        numericId = Regex("chapter_id\\s*:\\s*(\\d+)").find(html)?.groupValues?.get(1)?.toLongOrNull(),
        mangaSlug = mangaSlugFromHref(titleLink?.attr("href")).orEmpty(),
        mangaTitle = titleLink?.attr("title").orEmpty().ifEmpty { txt(titleLink) },
        name = chapterLabel(id),
        pages = pages,
        prev = chapterIdFromHref(doc.selectFirst("a.chnav.prev")?.attr("href")),
        next = chapterIdFromHref(doc.selectFirst("a.chnav.next")?.attr("href")),
    )
}

/** `commentName` is null until the account has posted a first comment; the picture can only be set after that too. */
data class Profile(val email: String, val commentName: String?, val avatar: String = "", val stats: Map<String, String> = emptyMap())

const val IMG_BASE = "https://imgsrv5.com"

fun avatarUrl(src: String) = if (src.isEmpty() || src.startsWith("http")) src else IMG_BASE + src

/** Parses `/portal/settings/`. */
fun parseProfile(html: String): Profile {
    val doc = Jsoup.parse(html)
    val account = doc.getElementById("accountBox")
    val profile = Profile(
        account?.selectFirst("form[data-kind=account] input[name=email]")?.attr("value") ?: Regex("email:\\s*'([^']*)'").find(html)?.groupValues?.get(1) ?: "",
        account?.selectFirst("input[name=commentor_name]")?.attr("value") ?: doc.selectFirst("#commentorNameInput")?.attr("value"),
        avatarUrl(doc.selectFirst("#acctAvatar, #preview")?.attr("src").orEmpty()),
        accountStats(doc),
    )
    if (profile.email.isBlank() && profile.commentName == null && profile.avatar.isBlank()) throw AccountPageUnavailable()
    return profile
}
