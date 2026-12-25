package app.mgeko.reader.site

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import org.jsoup.select.Selector
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit

data class Session(val loggedIn: Boolean, val user: String?)

class SessionExpired : IllegalStateException("Your mgeko session expired. Sign in again in Settings.")
class AccountPageUnavailable : IllegalStateException("mgeko did not return the requested account page. Try again later.")

private val PAGE_NUMBER = Regex("page=(\\d+)")
private val CHAPTER_LABEL_PREFIX = Regex("^(chapter|ch\\.?)\\s+", RegexOption.IGNORE_CASE)

/** One page of `/portal/bookmark/`: its series and the highest page number it links to. */
fun parseBookmarksPage(html: String): Pair<List<MangaCard>, Int> {
    if ("shelf-data" in html) {
        Jsoup.parse(html).getElementById("shelf-data")?.let { return parseShelf(it.data()) to 1 }
    }
    // Parse only the bookmark list and pagination when present, skipping the site chrome.
    val cut = html.indexOf("id=\"_libnovels\"").let { if (it > 0) html.lastIndexOf('<', it) else -1 }
    val doc = Jsoup.parse(if (cut > 0) html.substring(cut) else html)
    // Login forms can appear in the header. Never sync recommendations from an unrelated page.
    val list = doc.getElementById("_libnovels") ?: throw AccountPageUnavailable()
    val lastPage = doc.select(".pagination a[href*=page=]").mapNotNull { PAGE_NUMBER.find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 1
    val out = LinkedHashMap<String, MangaCard>()
    val item = Selector.evaluatorOf("li, article, .bookmark-card")
    val image = Selector.evaluatorOf("img")
    val chapter = Selector.evaluatorOf(".latest-chapter a[href*=/reader/], a.chapter-title[href*=/reader/]")
    val age = Selector.evaluatorOf(".age, .novel-stats > span:not(.type, .rating, .heart)")
    val viewed = Selector.evaluatorOf(".score i[class*=fa-eye]")
    for (a in list.select("a[href*=/manga/]")) {
        val slug = mangaSlugFromHref(a.attr("href")) ?: continue
        if (slug in out) continue
        val li = a.closest(item)
        val img = a.selectFirst(image) ?: li?.selectFirst(image)
        val title = a.attr("title").ifEmpty { txt(li?.selectFirst(".novel-title, .comic-card__title")) }
            .ifEmpty { a.attr("aria-label") }.ifEmpty { img?.attr("alt").orEmpty() }.ifEmpty { txt(a) }
        if (title.isEmpty()) continue
        // The card also names the latest chapter and its age, which saves loading the series page to look for new chapters.
        val last = li?.selectFirst(chapter)?.takeIf {
            chapterIdFromHref(it.attr("href"))?.startsWith("$slug-chapter-") == true || it.parent()?.hasClass("latest-chapter") == true
        }
        out[slug] = MangaCard(
            slug, title, imgSrc(img),
            latest = last?.let { chapterLabel(txt(it).replace(CHAPTER_LABEL_PREFIX, "")) }?.ifEmpty { null },
            updated = li?.selectFirst(age)?.let(::txt)?.ifEmpty { null },
            latestId = chapterIdFromHref(last?.attr("href")),
            latestViewed = li?.selectFirst(viewed)?.let { !it.hasClass("fa-eye-slash") },
        )
    }
    return out.values.toList() to maxOf(lastPage, 1)
}

class SiteApi(private val http: Http) {
    @Serializable private data class UserCheck(val logged_in: Boolean, val user: String? = null)

    private fun obj(text: String): JsonObject? = runCatching { SiteJson.decodeFromString<JsonObject>(text) }.getOrNull()
    private fun JsonObject.str(k: String): String? = this[k]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    // ---- Catalogue ----

    suspend fun home(safe: Boolean, latest: List<MangaCard>): Map<String, List<MangaCard>> = withContext(Dispatchers.Default) {
        val html = async { http.getText("/") }
        val allowed = if (safe) {
            val daily = browse(BrowseFilters(sort = "popular_daily", safeMode = true)).items
            (daily + latest).mapTo(HashSet()) { it.slug }
        } else null
        parseHome(html.await(), allowed)
    }

    suspend fun mostViewed(period: String): List<MangaCard> = parseMostViewed(http.getText("/api/most-viewed/?period=$period"))

    suspend fun suggest(term: String): List<MangaCard> = parseSuggest(http.getText("/autocomplete?term=" + URLEncoder.encode(term, "UTF-8").replace("+", "%20")))

    suspend fun browse(f: BrowseFilters, page: Int = 1): BrowsePage {
        val res = parseBrowse(http.getText("/browse-comics/data/?" + browseQuery(f, page)))
        if (page != 1 || f.q.isEmpty() || f.includeGenres.isNotEmpty() || f.excludeGenres.isNotEmpty() || f.type.isNotEmpty() || f.status.isNotEmpty() || f.minChapters > 0 || f.tags.isNotEmpty()) return res
        // The site search misses some titles that its autocomplete finds: put those first.
        val have = res.items.mapTo(HashSet()) { it.slug }
        val add = runCatching { suggest(f.q) }.getOrDefault(emptyList()).filter { it.slug !in have }
        return res.copy(items = add + res.items, total = res.total + add.size)
    }

    /** One page (about 50 series) of the latest-releases feed, always fetched fresh. */
    suspend fun latestReleases(page: Int = 1): List<MangaCard> = parseLatestReleases(http.getText("/jumbo/manga/?results=$page&filter=All", fresh = true))

    /** The chapters of the last days with the most likes, as the "Hot Chaps" tab of the site. */
    suspend fun hotChapters(): List<MangaCard> = parseLatestReleases(http.getText("/jumbo/manga/?results=1&filter=All&hot=true"))

    /** Tags whose name contains `term` (at least two letters). */
    suspend fun tags(term: String): List<String> = parseTags(http.getText("/get/tags/?tag=" + URLEncoder.encode(term, "UTF-8").replace("+", "%20")))

    // ---- Series ----

    suspend fun manga(slug: String, fresh: Boolean = false): MangaDetail = withContext(Dispatchers.Default) {
        val page = async { http.getText("/manga/$slug/", fresh) }
        val chapters = async { runCatching { http.getText("/manga/$slug/all-chapters/", fresh) }.getOrNull() }
        parseManga(slug, page.await(), chapters.await())
    }

    /** Fetches only the public series page (cookieless, streaming early-exit, no HTTP cache) to read its rating. */
    suspend fun rating(slug: String): Double? = http.scanAnon("/manga/$slug/", ::parseRating)

    suspend fun siteRecommendations(mangaId: Long): List<MangaCard> = parseRecommendations(http.getText("/get/recommendation/?manga_id=$mangaId"))

    suspend fun chapter(id: String): ChapterData = parseChapter(id, http.getText("/reader/en/$id/"))

    /** Fresh account "viewed" state by chapter id (empty when signed out). */
    suspend fun viewedState(slug: String): Map<String, Pair<Long, Boolean>> =
        parseChapters(http.getText("/manga/$slug/all-chapters/", fresh = true)).filter { it.viewed != null && it.order != 0L }.associate { it.id to (it.order to it.viewed!!) }

    /** Toggles the account "viewed" marker of a chapter; returns the new state. */
    suspend fun toggleViewed(num: Long): Boolean {
        val d = obj(http.postJson("/chapter/changeview/", buildJsonObject { put("chapterId", num) }.toString()).second)
        if (d?.str("status") != "success") throw IllegalStateException(if (d?.str("message") == "login") "Sign in to track chapters." else "Could not update the chapter marker.")
        return d.str("action") == "added"
    }

    suspend fun rateManga(mangaId: Long, rating: Int) {
        val (status, text) = http.postJson("/put/manga/ratings/", buildJsonObject { put("manga_id", mangaId); put("rating", rating) }.toString())
        val d = obj(text) ?: throw IllegalStateException("Server error ($status)")
        if (d.str("login") == "false") throw IllegalStateException("Sign in to rate.")
        if (d.str("success") != "true") throw IllegalStateException(d.str("message") ?: "Rating refused by mgeko.")
    }

    // ---- Account ----

    suspend fun session(): Session {
        val body = try {
            http.getText("/usercheck/", fresh = true, cacheable = false)
        } catch (e: HttpError) {
            if (e.status == 401 && !e.challenge) return Session(false, null)
            throw e
        }
        val d = try {
            SiteJson.decodeFromString<UserCheck>(body)
        } catch (_: kotlinx.serialization.SerializationException) {
            throw AccountPageUnavailable()
        }
        return Session(d.logged_in, if (d.logged_in) d.user else null)
    }

    private suspend fun <T> accountPage(load: suspend () -> T): T = try {
        load()
    } catch (e: AccountPageUnavailable) {
        if (!session().loggedIn) throw SessionExpired()
        throw e
    } catch (e: HttpError) {
        if (e.status == 401 && !e.challenge) throw SessionExpired()
        throw e
    }

    private suspend fun formToken(path: String): String =
        Jsoup.parse(http.getText(path, fresh = true)).selectFirst("input[name=csrfmiddlewaretoken]")?.attr("value").orEmpty()

    suspend fun login(user: String, pass: String): Session {
        http.postForm("/portal/api/login/", mapOf("csrfmiddlewaretoken" to formToken("/portal/api/login/"), "user" to user, "pass" to pass))
        http.invalidate()
        return session()
    }

    /** Returns the session and the site's error message, if any. */
    suspend fun signup(user: String, email: String, pass: String): Pair<Session, String> {
        val (_, text) = http.postForm("/portal/api/signup/", mapOf("csrfmiddlewaretoken" to formToken("/portal/api/signup/"), "user" to user, "email" to email, "pass" to pass, "passc" to pass))
        http.invalidate()
        return session() to txt(Jsoup.parse(text).selectFirst(".an-error, .error, .errorlist, .alert, .messages"))
    }

    suspend fun profile(): Profile = accountPage {
        val html = http.getText("/portal/bookmark/?tab=settings", fresh = true, cacheable = false)
        val page = if ("accountBox" in html || "commentorNameInput" in html) html
            else http.getText("/portal/settings/", fresh = true, cacheable = false)
        parseProfile(page)
    }

    suspend fun readerStats(): ReaderStats = accountPage {
        withContext(Dispatchers.Default) {
            val stats = parseReaderStats(http.getText("/portal/bookmark/?tab=stats", fresh = true, cacheable = false))
            try {
                stats.copy(medals = parseMedals(http.getText("/portal/bookmark/?tab=achievements", fresh = true, cacheable = false)))
            } catch (_: java.io.IOException) {
                stats
            }
        }
    }

    /** Changes the account email and/or password (empty password = unchanged). Returns the saved email. */
    suspend fun updateAccount(email: String, password: String): String {
        val (status, text) = http.postJson("/portal/api/update/user_info/", buildJsonObject { put("email", email); put("password", password) }.toString())
        val d = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw java.io.IOException("Server error ($status)")
        if (d["status"]?.jsonPrimitive?.content != "success") throw java.io.IOException(d["message"]?.jsonPrimitive?.content ?: "Update refused by mgeko.")
        return d["email"]?.jsonPrimitive?.content ?: email
    }

    suspend fun changeCommentName(name: String) {
        val (status, text) = http.postForm("/cmt/change/commentor/name/", mapOf("commentor_name" to name))
        val d = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw java.io.IOException("Server error ($status)")
        d["error"]?.jsonPrimitive?.content?.let { throw java.io.IOException(it) }
    }

    /** Uploads a new picture for comments; returns its address. */
    suspend fun uploadAvatar(bytes: ByteArray, mime: String): String {
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("avatar", "avatar." + mime.substringAfter('/', "jpg"), okhttp3.RequestBody.create(mime.toMediaTypeOrNull(), bytes)).build()
        val (status, text) = http.postBody("/cmt/upload/commentor/avatar/", body, "$SITE/portal/settings/")
        val d = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw java.io.IOException("Server error ($status)")
        val url = d["url"]?.jsonPrimitive?.content
        if (d["uploaded"]?.jsonPrimitive?.content != "1" || url.isNullOrEmpty()) {
            throw java.io.IOException(d["error"]?.jsonPrimitive?.content ?: d["message"]?.jsonPrimitive?.content ?: "The picture was refused.")
        }
        return avatarUrl(url)
    }

    suspend fun logout() {
        val token = runCatching { formToken("/jumbo/manga/") }.getOrDefault("")
        runCatching { http.postForm("/portal/api/logout/", mapOf("csrfmiddlewaretoken" to token)) }
        http.cookies.clear()
        http.invalidate()
    }

    suspend fun setRemoteBookmark(mangaId: Long, on: Boolean): Boolean {
        val (_, text) = http.postJson(if (on) "/api/v1/addbookmark/" else "/api/v1/bookmarkremovel/", buildJsonObject { put("manga_id", mangaId) }.toString())
        return obj(text)?.str("action") == "success"
    }

    suspend fun openShelf(slug: String?): ShelfEdit = accountPage {
        val html = http.getText("/portal/bookmark/", fresh = true, cacheable = false)
        withContext(Dispatchers.Default) { parseShelfEdit(html, slug) }
    }

    suspend fun saveShelf(original: ShelfEdit, draft: ShelfEdit, slug: String?) = accountPage {
        // Never send a full replacement based on another account or an outdated revision.
        if (openShelf(slug) != original) throw ShelfConflict()
        val (status, response) = http.postJson(SHELF_SAVE, draft.payload())
        if (status == 409) throw ShelfConflict()
        if (status == 401) throw SessionExpired()
        if (status !in 200..299) throw HttpError(status, SHELF_SAVE)
        if (obj(response)?.str("revision")?.toLongOrNull() == null) throw AccountPageUnavailable()
    }

    /** Series bookmarked on the site account (all pages). */
    suspend fun remoteBookmarks(
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onPage: (List<MangaCard>) -> Unit = {},
        parallel: Int = 12,
    ): List<MangaCard> = accountPage {
        suspend fun page(n: Int): Pair<List<MangaCard>, Int> {
            val html = http.getText("/portal/bookmark/?page=$n", fresh = true, cacheable = false)
            return withContext(Dispatchers.Default) { parseBookmarksPage(html) }
        }
        val (first, rawLast) = page(1)
        val total = minOf(rawLast, 200)
        onPage(first)
        onProgress(1, total)
        // The first page tells how many there are; the others run in parallel over HTTP/2.
        val gate = kotlinx.coroutines.sync.Semaphore(parallel)
        val done = java.util.concurrent.atomic.AtomicInteger(1)
        val rest = coroutineScope {
            (2..total).map { n ->
                async {
                    gate.withPermit { page(n).first }.also {
                        onPage(it)
                        onProgress(done.incrementAndGet(), total)
                    }
                }
            }.awaitAll()
        }
        val out = LinkedHashMap<String, MangaCard>(first.size + rest.sumOf { it.size })
        for (m in first) out.putIfAbsent(m.slug, m)
        for (p in rest) for (m in p) out.putIfAbsent(m.slug, m)
        out.values.toList()
    }
}
