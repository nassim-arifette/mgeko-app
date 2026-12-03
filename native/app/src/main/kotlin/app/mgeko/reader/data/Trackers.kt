package app.mgeko.reader.data

import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** A series as AniList knows it. */
data class TrackerMatch(val id: Long, val malId: Long?, val title: String, val alt: List<String>)

/** The AniList series a library entry was matched to; `malId` is null when there is no certain match or no MyAnimeList page. */
@Serializable
data class TrackerLink(val title: String = "", val malId: Long? = null)

data class ListRow(val malId: Long, val title: String, val progress: Int)

/** `missing`: slug and title of the series without a certain match. */
data class ListExport(val xml: String, val exported: Int, val missing: List<Pair<String, String>>)

object TrackerText {
    /** Lower case, without accents, apostrophes or punctuation. */
    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase()
        .replace(Regex("['’`]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The match whose title or other name is exactly one of `names`, if there is exactly one such series; when several are, the only one whose main title is the first of `names`. */
    fun exactMatch(names: List<String>, matches: List<TrackerMatch>): TrackerMatch? {
        val wanted = names.map(::fold).filter { it.isNotEmpty() }.toSet()
        val hits = matches.filter { m -> (m.alt + m.title).any { fold(it) in wanted } }
        val main = names.firstOrNull()?.let(::fold)
        return hits.singleOrNull() ?: hits.filter { fold(it.title) == main }.singleOrNull()
    }

    /** Number of a chapter from its id (`…-chapter-45-eng-li`, `…-chapter-45-5-eng-li` for 45.5), or null. */
    fun chapterNumber(chapterId: String): Double? {
        val m = Regex("-chapter-(\\d+)(?:-(\\d+))?(?=-|$)").findAll(chapterId).lastOrNull() ?: return null
        val part = m.groupValues[2]
        return (if (part.isNotEmpty() && part.length <= 2) "${m.groupValues[1]}.$part" else m.groupValues[1]).toDoubleOrNull()
    }

    /** What trackers call progress: the highest chapter read, rounded down. */
    fun progress(readIds: Iterable<String>): Int = readIds.maxOfOrNull { (chapterNumber(it) ?: 0.0).toInt() } ?: 0

    private fun cdata(s: String) = "<![CDATA[" + s.replace("]]>", "]]]]><![CDATA[>") + "]]>"

    /** The manga list format of MyAnimeList's own export; `update_on_import` lets the import raise entries already on the list. */
    fun malXml(rows: List<ListRow>): String {
        val items = rows.joinToString("\n") { r ->
            """  <manga>
    <manga_mangadb_id>${r.malId}</manga_mangadb_id>
    <manga_title>${cdata(r.title)}</manga_title>
    <manga_volumes>0</manga_volumes>
    <manga_chapters>0</manga_chapters>
    <my_id>0</my_id>
    <my_read_volumes>0</my_read_volumes>
    <my_read_chapters>${r.progress}</my_read_chapters>
    <my_start_date>0000-00-00</my_start_date>
    <my_finish_date>0000-00-00</my_finish_date>
    <my_scanalation_group><![CDATA[]]></my_scanalation_group>
    <my_score>0</my_score>
    <my_storage></my_storage>
    <my_retail_volumes>0</my_retail_volumes>
    <my_status>Reading</my_status>
    <my_comments><![CDATA[]]></my_comments>
    <my_times_read>0</my_times_read>
    <my_tags><![CDATA[]]></my_tags>
    <my_priority>Low</my_priority>
    <my_reread_value></my_reread_value>
    <my_rereading>NO</my_rereading>
    <my_discuss>YES</my_discuss>
    <my_sns>default</my_sns>
    <update_on_import>1</update_on_import>
  </manga>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" ?>
<myanimelist>
  <myinfo>
    <user_id></user_id>
    <user_name></user_name>
    <user_export_type>2</user_export_type>
    <user_total_manga>${rows.size}</user_total_manga>
    <user_total_reading>${rows.size}</user_total_reading>
    <user_total_completed>0</user_total_completed>
    <user_total_onhold>0</user_total_onhold>
    <user_total_dropped>0</user_total_dropped>
    <user_total_plantoread>0</user_total_plantoread>
  </myinfo>
$items
</myanimelist>
"""
    }

    fun parseSearch(body: String): List<TrackerMatch> {
        val media = Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("Page")?.jsonObject?.get("media")?.jsonArray ?: return emptyList()
        return media.map { it.jsonObject }.map { m ->
            val t = m["title"] as? JsonObject
            val names = listOf("english", "romaji", "native").mapNotNull { t?.get(it)?.jsonPrimitive?.contentOrNull } +
                (m["synonyms"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList())
            val id = m["id"]!!.jsonPrimitive.content.toLong()
            TrackerMatch(id, m["idMal"]?.jsonPrimitive?.intOrNull?.toLong(), names.firstOrNull() ?: id.toString(), names.drop(1))
        }
    }
}

/** Builds list files for MyAnimeList, AniList and Kitsu from the library; series are found through AniList's public search, without an account. */
class Trackers(private val db: Db, private val site: SiteApi, private val client: OkHttpClient, private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val links: MutableMap<String, TrackerLink> by lazy {
        runCatching { json.decodeFromString<Map<String, TrackerLink>>(file.readText()) }.getOrDefault(emptyMap()).toMutableMap()
    }

    /** The file built by the last export, kept until it is written where the user chose. */
    var lastXml = ""
        private set

    private suspend fun search(query: String): List<TrackerMatch> {
        val body = buildJsonObject {
            put("query", "query(\$s:String){Page(perPage:10){media(search:\$s,type:MANGA){id idMal title{romaji english native} synonyms}}}")
            putJsonObject("variables") { put("s", query) }
        }.toString()
        val req = Request.Builder().url("https://graphql.anilist.co").header("Accept", "application/json")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).await().use { r ->
            if (r.code == 429) throw IOException("AniList: too many requests, try again in a minute")
            if (!r.isSuccessful) throw IOException("AniList: HTTP ${r.code}")
            return TrackerText.parseSearch(r.body.string())
        }
    }

    /** Sets by hand the series a bookmarked one is in the list file. */
    suspend fun setLink(slug: String, match: TrackerMatch) {
        links[slug] = TrackerLink(match.title, match.malId)
        withContext(Dispatchers.IO) { file.writeText(json.encodeToString(links.toMap())) }
    }

    /** The MyAnimeList list file (AniList and Kitsu import it too) with the highest chapter read of each bookmarked series. */
    suspend fun exportList(onProgress: (Int, Int) -> Unit = { _, _ -> }): ListExport {
        val read = db.library().all().mapNotNull { e -> TrackerText.progress(db.read().of(e.slug)).takeIf { it > 0 }?.let { e to it } }
        val rows = mutableListOf<ListRow>()
        val missing = mutableListOf<Pair<String, String>>()
        read.forEachIndexed { i, (entry, progress) ->
            onProgress(i, read.size)
            val link = links[entry.slug] ?: run {
                val alt = runCatching { site.manga(entry.slug).altTitle }.getOrDefault("")
                val names = (listOf(entry.title) + alt.split(',', ';')).map { it.trim() }.filter { it.isNotEmpty() }
                val found = TrackerText.exactMatch(names, search(names.first()))
                delay(700)
                TrackerLink(found?.title ?: "", found?.malId).also { links[entry.slug] = it }
            }
            if (link.malId != null) rows += ListRow(link.malId, link.title.ifEmpty { entry.title }, progress) else missing += entry.slug to entry.title
        }
        withContext(Dispatchers.IO) { file.writeText(json.encodeToString(links.toMap())) }
        lastXml = TrackerText.malXml(rows)
        return ListExport(lastXml, rows.size, missing)
    }
}
