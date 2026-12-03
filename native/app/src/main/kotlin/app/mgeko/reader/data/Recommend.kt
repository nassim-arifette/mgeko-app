package app.mgeko.reader.data

import app.mgeko.reader.site.BrowseFilters
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.MangaDetail
import app.mgeko.reader.site.SiteApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** Pure scoring of recommendations: no network, no storage. Same formulas as the web app's `recommend/score.ts`. */
object Scoring {
    const val PRIOR_RATING = 3.8
    const val PRIOR_VOTES = 12.0
    private const val CATALOGUE_SIZE = 7200.0
    private const val UNKNOWN_TOTAL = 250
    private const val VIEWS_PER_VOTE = 40_000.0
    private const val PROFILE_DEPTH = 6
    private val FORMATS = setOf("manga", "manhua", "manhwa", "webtoons", "webtoon")
    private val NOISE = setOf("full color", "long strip", "adaptation", "web novel", "one shot", "updating")
    private val ADULT = setOf("adult", "smut", "ecchi", "hentai", "yaoi", "yuri", "mature")

    fun key(name: String) = name.trim().replace(Regex("\\s+"), " ").lowercase()
    fun features(genres: List<String>) = genres.map(::key).distinct().filter { it.isNotEmpty() && it !in NOISE }
    fun isAdult(features: Collection<String>) = features.any { it in ADULT }
    fun isFormat(f: String) = f in FORMATS

    /** "48 M", "877,089", "1.2K" -> number of views. */
    fun views(text: String?): Double? {
        val m = Regex("([\\d.,]+)\\s*([KMB])?", RegexOption.IGNORE_CASE).find(text ?: return null) ?: return null
        val unit = m.groupValues[2].uppercase()
        val n = (if (unit.isEmpty()) m.groupValues[1].replace(",", "") else m.groupValues[1].replace(",", ".")).toDoubleOrNull() ?: return null
        return n * when (unit) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
    }

    fun estimateVotes(views: Double?) = if (views == null || views <= 0) 1.0 else (views / VIEWS_PER_VOTE).coerceIn(1.0, 300.0)

    /** Mean of the votes pulled toward the catalogue mean when there are few: 5.0 from 3 votes ends near 4.0, 4.7 from 1000 stays 4.7. */
    fun weightedRating(rating: Double?, votes: Double?, views: Double?): Double {
        if (rating == null || rating <= 0) return PRIOR_RATING
        val n = votes ?: estimateVotes(views)
        return (PRIOR_RATING * PRIOR_VOTES + rating * n) / (PRIOR_VOTES + n)
    }

    /** 0 (3 stars or less) to 1 (4.8 and more), convex. */
    fun quality(stars: Double) = ((stars - 3) / 1.8).coerceIn(0.0, 1.0).pow(1.5)

    fun rarity(total: Int?) = maxOf(0.3, ln(CATALOGUE_SIZE / maxOf(1, total ?: UNKNOWN_TOTAL)))
    private fun importance(f: String, totals: Map<String, Int>) = rarity(totals[f]) * if (isFormat(f)) 0.3 else 1.0

    /** How much a series says about the user: bookmark 3, reading 1 to 3 with the chapters read. */
    fun seriesWeight(bookmarked: Boolean, read: Int) = (if (bookmarked) 3.0 else 0.0) + (if (read > 0) 1 + minOf(2.0, read / 20.0) else 0.0)

    /** Genre and tag weights of a user, from (features, weight) of each of their series. */
    fun taste(series: List<Pair<List<String>, Double>>): Map<String, Double> {
        val out = HashMap<String, Double>()
        for ((f, w) in series) {
            if (w == 0.0 || f.isEmpty()) continue
            val norm = sqrt(f.size.toDouble())
            for (x in f) out[x] = (out[x] ?: 0.0) + w / norm
        }
        return out
    }

    /** Features worth asking the site about, most telling first. */
    fun queries(profile: Map<String, Double>, totals: Map<String, Int>, max: Int): List<String> =
        profile.filter { (f, w) -> w > 0 && totals[f] != 0 }.map { (f, w) -> f to w * importance(f, totals) }
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first }).take(max).map { it.first }

    /** Share of the profile a candidate covers, 0 to 1. */
    fun match(features: Collection<String>, profile: Map<String, Double>, totals: Map<String, Int>): Double {
        val strongest = profile.filter { it.value > 0 }.map { (f, w) -> w * importance(f, totals) }.sortedDescending().take(PROFILE_DEPTH).sum()
        if (strongest == 0.0) return 0.0
        return (features.toSet().sumOf { (profile[it] ?: 0.0) * importance(it, totals) } / strongest).coerceIn(0.0, 1.0)
    }

    private fun popularity(views: Double?) = if (views != null && views > 0) ((log10(views) - 4) / 3.3).coerceIn(0.0, 1.0) else 0.0

    /** Closeness to the profile multiplied by the rating: at equal closeness a 4.7 scores about 60% more than a 3.9. */
    fun score(relevance: Double, stars: Double, views: Double?) = relevance * (0.3 + 0.7 * quality(stars)) * (1 + 0.08 * popularity(views))
}

/** "For you": series close to what the user bookmarked and read, ranked by other readers' ratings. */
class Recommender(private val db: Db, private val site: SiteApi, private val prefs: Prefs, private val aniList: AniListRecs? = null) {
    private var cached: Triple<String, Long, List<MangaCard>>? = null

    /** The genres that weigh most in the last "For you" list, shown next to its title. */
    @Volatile var why: List<String> = emptyList()
        private set

    suspend fun forYou(limit: Int = 18): List<MangaCard> = coroutineScope {
        val library = db.library().all()
        val history = db.history().all()
        val safe = prefs.settings.value.safeMode
        val known = library.mapTo(HashSet()) { it.slug }.apply { addAll(history.map { it.slug }) }
        if (known.isEmpty()) return@coroutineScope emptyList()
        val stamp = known.sorted().joinToString(",") + safe
        cached?.let { (k, at, list) -> if (k == stamp && System.currentTimeMillis() - at < TTL) return@coroutineScope list }

        // Taste: genres and tags of the most recent series, read from their (cached) pages.
        val bookmarked = library.associateBy { it.slug }
        val recent = (history.sortedByDescending { it.updatedAt }.map { it.slug } + library.sortedByDescending { it.addedAt }.map { it.slug }).distinct().take(MAX_PROFILE)
        val details = recent.map { slug ->
            async {
                val d = runCatching { site.manga(slug) }.getOrNull() ?: return@async null
                d to (Scoring.features(d.genres) to Scoring.seriesWeight(slug in bookmarked, db.read().of(slug).size))
            }
        }.awaitAll().filterNotNull()
        val profile = Scoring.taste(details.map { it.second })
        why = profile.entries.filter { !Scoring.isFormat(it.key) }.sortedByDescending { it.value }.take(3).map { it.key.replaceFirstChar(Char::uppercase) }
        // What AniList readers recommend after the series that count most for the user.
        val readers = async {
            details.sortedByDescending { it.second.second }.take(MAX_SEEDS).map { (d, _) -> async { aniList?.of(d.slug, d.title, d.altTitle).orEmpty() } }
                .awaitAll().flatten().filter { it.slug !in known }.distinctBy { it.slug }
        }
        val totals = HashMap<String, Int>()
        val queries = Scoring.queries(profile, totals, MAX_QUERIES)

        // Candidates: popular and top-rated series of each of those genres; a series found in several lists matches more.
        class Cand(val card: MangaCard, val features: HashSet<String> = HashSet())
        val pool = LinkedHashMap<String, Cand>()
        queries.flatMap { f -> listOf("popular_monthly", "rating").map { sort -> async { f to runCatching { site.browse(BrowseFilters(sort = sort, includeGenres = listOf(f), safeMode = safe)) }.getOrNull() } } }
            .awaitAll().forEach { (f, page) ->
                page ?: return@forEach
                totals[f] = page.total
                for (m in page.items) if (m.slug !in known) pool.getOrPut(m.slug) { Cand(m) }.features += f
            }
        val scored = pool.values.map { c ->
            val views = Scoring.views(c.card.views)
            c.card to Scoring.score(Scoring.match(c.features, profile, totals), Scoring.weightedRating(c.card.rating, null, views), views)
        }.filter { it.second > 0 }
        // A reader recommendation counts as much as the best genre match, then its own rating decides.
        val top = pool.values.maxOfOrNull { Scoring.match(it.features, profile, totals) } ?: 1.0
        val extra = readers.await().filter { it.slug !in pool }.map { it to Scoring.score(top, Scoring.weightedRating(it.rating, VOUCHED, null), null) }
        val boosted = readers.await().mapTo(HashSet()) { it.slug }
        val list = (scored.map { (c, s) -> c to if (c.slug in boosted) s + Scoring.score(top, Scoring.weightedRating(c.rating, VOUCHED, null), null) else s } + extra)
            .sortedWith(compareByDescending<Pair<MangaCard, Double>> { it.second }.thenBy { it.first.slug }).take(limit).map { it.first }
        cached = Triple(stamp, System.currentTimeMillis(), list)
        list
    }

    private val similarCache = HashMap<String, Pair<Long, List<MangaCard>>>()

    /** "Similar": what AniList readers recommend, the site's own picks, then series sharing the most genres and tags, ranked by readers' ratings. */
    suspend fun similar(d: MangaDetail, limit: Int = 14): List<MangaCard> = coroutineScope {
        val safe = prefs.settings.value.safeMode
        val key = d.slug + safe
        similarCache[key]?.let { (at, list) -> if (System.currentTimeMillis() - at < TTL) return@coroutineScope list }
        val picks = async { d.id?.let { id -> runCatching { site.siteRecommendations(id) }.getOrNull() }.orEmpty() }
        val profile = Scoring.features(d.genres).associateWith { 1.0 }
        val totals = HashMap<String, Int>()
        val pool = LinkedHashMap<String, Pair<MangaCard, HashSet<String>>>()
        Scoring.queries(profile, totals, MAX_QUERIES)
            .flatMap { f -> listOf("popular_monthly", "rating").map { sort -> async { f to runCatching { site.browse(BrowseFilters(sort = sort, includeGenres = listOf(f), safeMode = safe)) }.getOrNull() } } }
            .awaitAll().forEach { (f, page) ->
                page ?: return@forEach
                totals[f] = page.total
                for (m in page.items) pool.getOrPut(m.slug) { m to HashSet() }.second += f
            }
        val ranked = pool.values.map { (card, features) ->
            val views = Scoring.views(card.views)
            card to Scoring.score(Scoring.match(features, profile, totals), Scoring.weightedRating(card.rating, null, views), views)
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<MangaCard, Double>> { it.second }.thenBy { it.first.slug }).map { it.first }
        val readers = aniList?.of(d.slug, d.title, d.altTitle).orEmpty()
        val list = (readers + picks.await() + ranked).filter { it.slug != d.slug }.distinctBy { it.slug }.take(limit)
        if (list.isNotEmpty()) similarCache[key] = System.currentTimeMillis() to list
        list
    }

    private companion object {
        const val TTL = 6 * 3600_000L
        const val MAX_PROFILE = 12
        const val MAX_QUERIES = 5
        const val MAX_SEEDS = 4
        /** Votes a series recommended by AniList readers is counted with: its rating is not pulled toward the average. */
        const val VOUCHED = 300.0
    }
}
