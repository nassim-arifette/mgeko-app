package app.mgeko.reader.data

import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.await
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

object AniListText {
    private val SUFFIX = Regex("\\s*\\((official|reuploaded|original translation)\\)\\s*$", RegexOption.IGNORE_CASE)
    private val LATIN = Regex("^[\\p{IsLatin}\\p{N}\\p{P}\\p{Zs}]+$")

    /** A title of the site without its own "(Official)" kind of suffix. */
    fun plainTitle(title: String) = title.replace(SUFFIX, "")

    /** Names a series of the site may have on AniList: its title and each of its alternative titles. */
    fun seedNames(title: String, alt: String): List<String> =
        (listOf(plainTitle(title)) + alt.split(Regex("\\s*[;,/|]\\s+|\\s+[;/|]\\s*")))
            .map { it.trim() }.filter { it.isNotEmpty() }
            // "Journey to the West (Zheng Jian He)" is also known without what is in brackets.
            .flatMap { n -> listOf(n, n.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")) }
            .filter { it.isNotEmpty() }.distinct()

    /** How many of the names of a series are searched before giving up. */
    const val MAX_QUERIES = 4

    private fun names(m: JsonObject): List<String> {
        val t = m["title"] as? JsonObject
        val all = listOf("english", "romaji").mapNotNull { t?.get(it)?.jsonPrimitive?.contentOrNull } +
            ((m["synonyms"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList())
        return all.filter { LATIN.matches(it) }.distinct().take(6)
    }

    /**
     * From a search answer: the names of the series its readers recommend, most voted first. The series itself is the
     * result with exactly one of `wanted` as a name, the most read one when there are several; no such result, no list.
     */
    fun parseRecommendations(body: String, wanted: List<String>): List<List<String>> {
        val media = Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("Page")?.jsonObject?.get("media")?.jsonArray ?: return emptyList()
        val keys = wanted.map(TrackerText::fold).filter { it.isNotEmpty() }.toSet()
        val hit = media.map { it.jsonObject }
            .filter { m -> names(m).any { TrackerText.fold(it) in keys } }
            .maxByOrNull { it["popularity"]?.jsonPrimitive?.intOrNull ?: 0 } ?: return emptyList()
        val nodes = hit["recommendations"]?.jsonObject?.get("nodes")?.jsonArray ?: return emptyList()
        return nodes.mapNotNull { n ->
            val o = n as? JsonObject ?: return@mapNotNull null
            if ((o["rating"]?.jsonPrimitive?.intOrNull ?: 0) <= 0) return@mapNotNull null
            (o["mediaRecommendation"] as? JsonObject)?.let(::names)?.ifEmpty { null }
        }
    }
}

/** What AniList readers recommend after a series, found on the site. Public search, no account; any failure gives an empty list. */
class AniListRecs(private val client: OkHttpClient, private val site: SiteApi) {
    private val cache = HashMap<String, List<MangaCard>>()

    suspend fun of(slug: String, title: String, alt: String, max: Int = 8): List<MangaCard> {
        cache[slug]?.let { return it }
        val found = withTimeoutOrNull(12_000) { runCatching { fetch(title, alt, max) }.getOrNull() } ?: return emptyList()
        cache[slug] = found
        return found
    }

    private suspend fun fetch(title: String, alt: String, max: Int): List<MangaCard> = coroutineScope {
        val wanted = AniListText.seedNames(title, alt)
        // The title first, then the alternative titles, until AniList knows the series under one of them.
        var recs = emptyList<List<String>>()
        for (name in wanted.take(AniListText.MAX_QUERIES)) {
            val body = buildJsonObject {
                put(
                    "query",
                    "query(\$s:String){Page(perPage:5){media(search:\$s,type:MANGA){id title{romaji english} synonyms popularity " +
                        "recommendations(sort:RATING_DESC,perPage:15){nodes{rating mediaRecommendation{id title{romaji english} synonyms}}}}}}",
                )
                putJsonObject("variables") { put("s", name) }
            }.toString()
            val req = Request.Builder().url("https://graphql.anilist.co").header("Accept", "application/json")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            recs = client.newCall(req).await().use { r ->
                if (!r.isSuccessful) throw java.io.IOException("AniList: HTTP ${r.code}")
                AniListText.parseRecommendations(r.body.string(), wanted)
            }
            if (recs.isNotEmpty()) break
        }
        recs.take(12).map { names -> async { resolve(names) } }.awaitAll().filterNotNull().distinctBy { it.slug }.take(max)
    }

    /** The series of the site with exactly one of these names. */
    private suspend fun resolve(names: List<String>): MangaCard? {
        val keys = names.map(TrackerText::fold).toSet()
        for (name in names.take(2)) {
            val hit = runCatching { site.suggest(name) }.getOrNull()?.firstOrNull { TrackerText.fold(AniListText.plainTitle(it.title)) in keys }
            if (hit != null) return hit
        }
        return null
    }
}
