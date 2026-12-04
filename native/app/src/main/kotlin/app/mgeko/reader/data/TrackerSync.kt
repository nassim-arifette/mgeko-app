package app.mgeko.reader.data

import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom

@Serializable
data class TrackerAccount(val token: String, val refresh: String? = null, val expires: Long? = null, val user: String = "", val userId: String = "")

/** `links`: series → service → id of the series there ("" = no certain match). `pushed`: last progress known to be on the service. */
@Serializable
data class SyncState(
    val accounts: Map<String, TrackerAccount> = emptyMap(),
    val clientIds: Map<String, String> = emptyMap(),
    val links: Map<String, Map<String, String>> = emptyMap(),
    val pushed: Map<String, Map<String, Int>> = emptyMap(),
    val verifier: String = "",
    val authState: String = "",
)

/** The account's list entry for a series; `entryId` is null when the series is not on the list yet. */
data class TrackerEntry(val entryId: String?, val progress: Int, val status: String?)

data class SyncResult(val updated: Int, val unmatched: Int, val errors: List<String>)

private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
private operator fun JsonElement?.get(i: Int): JsonElement? = (this as? JsonArray)?.getOrNull(i)
private val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
private val JsonElement?.int: Int? get() = (this as? JsonPrimitive)?.intOrNull
private val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray).orEmpty()

object TrackerParse {
    fun kitsuMatches(body: JsonElement?): List<TrackerMatch> = body["data"].list.mapNotNull { m ->
        val a = m["attributes"]
        val id = m["id"].str?.toLongOrNull() ?: return@mapNotNull null
        val title = a["canonicalTitle"].str ?: id.toString()
        val alt = ((a["titles"] as? JsonObject)?.values?.mapNotNull { it.str }.orEmpty() + a["abbreviatedTitles"].list.mapNotNull { it.str }).filter { it != title }.distinct()
        TrackerMatch(id, null, title, alt)
    }

    fun malMatches(body: JsonElement?): List<TrackerMatch> = body["data"].list.mapNotNull { x ->
        val n = x["node"]
        val id = (n["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val t = n["alternative_titles"]
        TrackerMatch(id, id, n["title"].str ?: id.toString(), listOfNotNull(t["en"].str, t["ja"].str).filter { it.isNotEmpty() } + t["synonyms"].list.mapNotNull { it.str })
    }

    /** Parameters of the address a service redirected to: `mgeko://mal?code=…&state=…` or `mgeko://anilist#access_token=…`. */
    fun authParams(url: String): Pair<String, Map<String, String>>? {
        val m = Regex("^mgeko://(anilist|mal)\\b/?(.*)$").find(url) ?: return null
        val params = m.groupValues[2].trimStart('?', '#').replace('#', '&').split('&').filter { '=' in it }
            .associate { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return m.groupValues[1] to params
    }
}

/**
 * Sends the reading progress of the bookmarked series to the user's AniList, MyAnimeList and Kitsu accounts.
 * A service's progress is only ever raised, and a completed entry stays completed.
 */
class TrackerSync(private val db: Db, private val site: SiteApi, private val client: OkHttpClient, private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(runCatching { json.decodeFromString<SyncState>(file.readText()) }.getOrDefault(SyncState()))
    val state: StateFlow<SyncState> = _state
    private val lock = Mutex()

    private fun update(f: (SyncState) -> SyncState) {
        synchronized(this) {
            _state.value = f(_state.value)
            runCatching { file.writeText(json.encodeToString(_state.value)) }
        }
    }

    private suspend fun call(name: String, req: Request): JsonElement? = client.newCall(req).await().use { r ->
        val text = withContext(Dispatchers.IO) { r.body.string() }
        val body = runCatching { Json.parseToJsonElement(text) }.getOrNull()
        // "Not Found" is how AniList says a series is not on the list.
        if (r.code == 404 && body["data"] != null) return body
        if (r.code == 401) throw IOException("$name: sign in again")
        if (r.code == 429) throw IOException("$name: too many requests, try again in a minute")
        if (!r.isSuccessful) throw IOException(body["errors"][0]["message"].str?.let { "$name: $it" } ?: body["errors"][0]["detail"].str?.let { "$name: $it" } ?: body["message"].str?.let { "$name: $it" } ?: "$name: HTTP ${r.code}")
        body
    }

    private fun form(params: Map<String, String>): RequestBody = FormBody.Builder().apply { params.forEach { (k, v) -> add(k, v) } }.build()
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun account(id: String) = _state.value.accounts[id] ?: throw IOException("${NAMES[id]}: not connected")
    fun clientId(id: String) = _state.value.clientIds[id].orEmpty()
    fun setClientId(id: String, value: String) = update { it.copy(clientIds = it.clientIds + (id to value.trim())) }

    /** Forgets the account; the links to series are kept for a later reconnection. */
    fun disconnect(id: String) = update { s -> s.copy(accounts = s.accounts - id, pushed = s.pushed.mapValues { it.value - id }) }

    // AniList

    private suspend fun gql(query: String, variables: JsonObject, token: String?): JsonElement? {
        val body = buildJsonObject { put("query", query); put("variables", variables) }.toString().toRequestBody(JSON)
        val req = Request.Builder().url("https://graphql.anilist.co").header("Accept", "application/json").apply { if (token != null) header("Authorization", "Bearer $token") }.post(body).build()
        val r = call("AniList", req)
        r["errors"][0]["message"].str?.let { if (it != "Not Found.") throw IOException("AniList: $it") }
        return r["data"]
    }

    /** Connects AniList with an access token (from the redirect, or pasted by hand). AniList tokens last one year and cannot be renewed. */
    suspend fun connectAniList(token: String) {
        val t = token.trim()
        if (t.isEmpty()) throw IOException("AniList: no access token received")
        val v = gql("{Viewer{id name}}", buildJsonObject { }, t)["Viewer"]
        val who = TrackerAccount(t, null, System.currentTimeMillis() + 365 * 86_400_000L, v["name"].str.orEmpty(), v["id"].str.orEmpty())
        update { it.copy(accounts = it.accounts + (ANILIST to who)) }
    }

    // MyAnimeList

    private suspend fun malToken(params: Map<String, String>): TrackerAccount {
        val r = call("MyAnimeList", Request.Builder().url("https://myanimelist.net/v1/oauth2/token").post(form(params)).build())
        return TrackerAccount(r["access_token"].str ?: throw IOException("MyAnimeList: sign-in was not completed"), r["refresh_token"].str, System.currentTimeMillis() + (r["expires_in"].int ?: 0) * 1000L)
    }

    private suspend fun malAuth(): String {
        var a = account(MAL)
        val cid = clientId(MAL)
        if (a.refresh != null && cid.isNotEmpty() && a.expires != null && a.expires - System.currentTimeMillis() < DAY) {
            val t = malToken(mapOf("client_id" to cid, "grant_type" to "refresh_token", "refresh_token" to a.refresh))
            a = a.copy(token = t.token, refresh = t.refresh, expires = t.expires)
            update { it.copy(accounts = it.accounts + (MAL to a)) }
        }
        return "Bearer ${a.token}"
    }

    // Kitsu

    private suspend fun kitsuToken(params: Map<String, String>): TrackerAccount {
        val req = Request.Builder().url("$KITSU/oauth/token").post(form(params + mapOf("client_id" to KITSU_ID, "client_secret" to KITSU_SECRET))).build()
        val r = client.newCall(req).await().use { r ->
            if (r.code == 400 || r.code == 401) throw IOException("Kitsu: wrong email or password")
            if (!r.isSuccessful) throw IOException("Kitsu: HTTP ${r.code}")
            Json.parseToJsonElement(withContext(Dispatchers.IO) { r.body.string() })
        }
        return TrackerAccount(r["access_token"].str ?: throw IOException("Kitsu: sign-in failed"), r["refresh_token"].str, System.currentTimeMillis() + (r["expires_in"].int ?: 0) * 1000L)
    }

    /** Signs in with the Kitsu email (or profile name) and password; the password is not kept. */
    suspend fun connectKitsu(username: String, password: String) {
        val t = kitsuToken(mapOf("grant_type" to "password", "username" to username, "password" to password))
        val u = call("Kitsu", Request.Builder().url("$KITSU/edge/users?filter[self]=true&fields[users]=name").header("Accept", JSON_API).header("Authorization", "Bearer ${t.token}").build())["data"][0]
            ?: throw IOException("Kitsu: account not found")
        update { it.copy(accounts = it.accounts + (KITSU_KEY to t.copy(user = u["attributes"]["name"].str.orEmpty(), userId = u["id"].str.orEmpty()))) }
    }

    private suspend fun kitsu(url: String): Request.Builder {
        var a = account(KITSU_KEY)
        if (a.refresh != null && a.expires != null && a.expires - System.currentTimeMillis() < DAY) {
            val t = kitsuToken(mapOf("grant_type" to "refresh_token", "refresh_token" to a.refresh))
            a = a.copy(token = t.token, refresh = t.refresh, expires = t.expires)
            update { it.copy(accounts = it.accounts + (KITSU_KEY to a)) }
        }
        return Request.Builder().url(url).header("Accept", JSON_API).header("Authorization", "Bearer ${a.token}")
    }

    // Sign-in through the browser

    private fun random(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val r = SecureRandom()
        return (1..n).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    /** Address of the service's sign-in page; the answer comes back on `mgeko://anilist` or `mgeko://mal`. */
    fun signInUrl(id: String): String {
        val cid = clientId(id)
        if (cid.isEmpty()) throw IOException("Enter the client ID first")
        if (id == ANILIST) return "https://anilist.co/api/v2/oauth/authorize?client_id=${enc(cid)}&response_type=token"
        val verifier = random(64)
        val st = random(16)
        update { it.copy(verifier = verifier, authState = st) }
        // MyAnimeList only supports the "plain" PKCE method: the challenge is the verifier itself.
        return "https://myanimelist.net/v1/oauth2/authorize?response_type=code&client_id=${enc(cid)}&code_challenge=$verifier&code_challenge_method=plain&state=$st&redirect_uri=${enc(MAL_REDIRECT)}"
    }

    /** Finishes a sign-in from the address the service redirected to. Returns the name of the service, or null when the address is not a sign-in answer. */
    suspend fun handleAuthUrl(url: String): String? {
        val (id, params) = TrackerParse.authParams(url) ?: return null
        if (id == ANILIST) {
            connectAniList(params["access_token"].orEmpty())
            return NAMES[id]
        }
        val s = _state.value
        val code = params["code"]
        if (code.isNullOrEmpty() || s.verifier.isEmpty() || params["state"] != s.authState) throw IOException("MyAnimeList: sign-in was not completed")
        val t = malToken(mapOf("client_id" to clientId(MAL), "grant_type" to "authorization_code", "code" to code, "code_verifier" to s.verifier, "redirect_uri" to MAL_REDIRECT))
        val me = call("MyAnimeList", Request.Builder().url("$MAL_API/users/@me").header("Authorization", "Bearer ${t.token}").build())
        update { it.copy(accounts = it.accounts + (MAL to t.copy(user = me["name"].str.orEmpty(), userId = me["id"].str.orEmpty())), verifier = "", authState = "") }
        return NAMES[id]
    }

    // The three services behind the same three operations

    /** Sets by hand the series a bookmarked one is on a service; "" forgets it, [SKIP] leaves it untracked. */
    fun setLink(slug: String, id: String, series: String) = update { s ->
        s.copy(links = s.links + (slug to (s.links[slug].orEmpty() + (id to series))), pushed = s.pushed + (slug to (s.pushed[slug].orEmpty() - id)))
    }

    /** Bookmarked series that were looked for on a connected service and not found: slug, title, service. */
    suspend fun unmatched(): List<Triple<String, String, String>> {
        val s = _state.value
        return db.library().all().flatMap { e -> ORDER.filter { it in s.accounts && s.links[e.slug]?.get(it) == "" }.map { Triple(e.slug, e.title, it) } }
    }

    suspend fun search(id: String, q: String): List<TrackerMatch> = when (id) {
        ANILIST -> TrackerText.parseSearch(
            buildJsonObject {
                put("data", gql("query(\$s:String){Page(perPage:10){media(search:\$s,type:MANGA){id idMal title{romaji english native} synonyms}}}", buildJsonObject { put("s", q) }, null) ?: JsonNull)
            }.toString(),
        )
        MAL -> {
            // The API rejects queries shorter than 3 or longer than 64 characters.
            val query = q.trim().take(64)
            if (query.length < 3) emptyList() else TrackerParse.malMatches(
                call("MyAnimeList", Request.Builder().url("$MAL_API/manga?q=${enc(query)}&limit=10&nsfw=true&fields=alternative_titles").header("Authorization", malAuth()).build()),
            )
        }
        else -> TrackerParse.kitsuMatches(
            call("Kitsu", Request.Builder().url("$KITSU/edge/manga?filter[text]=${enc(q)}&page[limit]=10&fields[manga]=canonicalTitle,titles,abbreviatedTitles").header("Accept", JSON_API).build()),
        )
    }

    private suspend fun entry(id: String, series: String): TrackerEntry = when (id) {
        ANILIST -> {
            val a = account(ANILIST)
            val e = gql("query(\$m:Int,\$u:Int){MediaList(mediaId:\$m,userId:\$u){id progress status}}", buildJsonObject { put("m", series.toInt()); put("u", a.userId.toInt()) }, a.token)["MediaList"]
            TrackerEntry(e["id"].str, e["progress"].int ?: 0, e["status"].str)
        }
        MAL -> {
            val s = call("MyAnimeList", Request.Builder().url("$MAL_API/manga/$series?fields=my_list_status").header("Authorization", malAuth()).build())["my_list_status"]
            TrackerEntry(if (s != null) series else null, s["num_chapters_read"].int ?: 0, s["status"].str)
        }
        else -> {
            val e = call("Kitsu", kitsu("$KITSU/edge/library-entries?filter[userId]=${account(KITSU_KEY).userId}&filter[mangaId]=$series&fields[libraryEntries]=progress,status").build())["data"][0]
            TrackerEntry(e["id"].str, e["attributes"]["progress"].int ?: 0, e["attributes"]["status"].str)
        }
    }

    private suspend fun save(id: String, series: String, progress: Int, current: TrackerEntry) {
        when (id) {
            ANILIST -> {
                val keep = current.status in setOf("COMPLETED", "REPEATING", "CURRENT")
                gql(
                    "mutation(\$m:Int,\$p:Int,\$s:MediaListStatus){SaveMediaListEntry(mediaId:\$m,progress:\$p,status:\$s){id}}",
                    buildJsonObject { put("m", series.toInt()); put("p", progress); if (!keep) put("s", "CURRENT") },
                    account(ANILIST).token,
                )
            }
            MAL -> {
                val keep = current.status == "completed" || current.status == "reading"
                val body = form(mapOf("num_chapters_read" to progress.toString()) + if (keep) emptyMap() else mapOf("status" to "reading"))
                call("MyAnimeList", Request.Builder().url("$MAL_API/manga/$series/my_list_status").header("Authorization", malAuth()).put(body).build())
            }
            else -> {
                val keep = current.status == "completed" || current.status == "current"
                val data = buildJsonObject {
                    putJsonObject("data") {
                        put("type", "libraryEntries")
                        if (current.entryId != null) put("id", current.entryId)
                        putJsonObject("attributes") { put("progress", progress); if (!keep) put("status", "current") }
                        if (current.entryId == null) putJsonObject("relationships") {
                            putJsonObject("user") { putJsonObject("data") { put("type", "users"); put("id", account(KITSU_KEY).userId) } }
                            putJsonObject("manga") { putJsonObject("data") { put("type", "manga"); put("id", series) } }
                        }
                    }
                }.toString().toRequestBody(JSON_API.toMediaType())
                val req = if (current.entryId != null) kitsu("$KITSU/edge/library-entries/${current.entryId}").patch(data) else kitsu("$KITSU/edge/library-entries").post(data)
                call("Kitsu", req.build())
            }
        }
    }

    /**
     * Sends the progress of the bookmarked series (or of `slugs` only) to every connected service. Series not linked yet
     * are looked up once by title; only an exact, single match is used.
     */
    suspend fun sync(slugs: List<String>? = null, onProgress: (String) -> Unit = {}): SyncResult = lock.withLock {
        var updated = 0
        var unmatched = 0
        val errors = mutableListOf<String>()
        val entries = db.library().all().filter { slugs == null || it.slug in slugs }
        for (id in ORDER.filter { it in _state.value.accounts }) {
            try {
                entries.forEachIndexed { i, e ->
                    val progress = TrackerText.progress(db.read().of(e.slug))
                    if (progress <= 0) return@forEachIndexed
                    onProgress("${NAMES[id]} ${i + 1} / ${entries.size}")
                    var link = _state.value.links[e.slug]?.get(id)
                    // The button of the settings looks again for the series that were not found; the sync after a chapter does not.
                    if (link == null || (link.isEmpty() && slugs == null)) {
                        val alt = runCatching { site.manga(e.slug).altTitle }.getOrDefault("")
                        val names = AniListText.seedNames(e.title, alt)
                        // The title first, then the alternative titles, until one search gives the series.
                        var found = ""
                        for (name in names.take(AniListText.MAX_QUERIES)) {
                            found = TrackerText.exactMatch(names, search(id, name))?.id?.toString().orEmpty()
                            delay(GAP.getValue(id))
                            if (found.isNotEmpty()) break
                        }
                        link = found
                        update { s -> s.copy(links = s.links + (e.slug to (s.links[e.slug].orEmpty() + (id to found)))) }
                    }
                    if (link == SKIP) return@forEachIndexed
                    if (link.isEmpty()) {
                        unmatched++
                        return@forEachIndexed
                    }
                    if ((_state.value.pushed[e.slug]?.get(id) ?: -1) >= progress) return@forEachIndexed
                    val current = entry(id, link)
                    if (current.progress < progress) {
                        save(id, link, progress, current)
                        updated++
                    }
                    val known = maxOf(progress, current.progress)
                    update { s -> s.copy(pushed = s.pushed + (e.slug to (s.pushed[e.slug].orEmpty() + (id to known)))) }
                    delay(GAP.getValue(id))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errors += e.message ?: "${NAMES[id]}: failed"
            }
        }
        SyncResult(updated, unmatched, errors)
    }

    companion object {
        const val SKIP = "skip"
        const val ANILIST = "anilist"
        const val MAL = "mal"
        const val KITSU_KEY = "kitsu"
        val ORDER = listOf(ANILIST, MAL, KITSU_KEY)
        val NAMES = mapOf(ANILIST to "AniList", MAL to "MyAnimeList", KITSU_KEY to "Kitsu")
        const val MAL_REDIRECT = "mgeko://mal"
        private const val MAL_API = "https://api.myanimelist.net/v2"
        private const val KITSU = "https://kitsu.io/api"

        // Kitsu's public client for third-party apps, from its API documentation.
        private const val KITSU_ID = "dd031b32d2f56c990b1425efe6c42ad847e7fe3ab46bf1299f05ecd856bdb7dd"
        private const val KITSU_SECRET = "54d7307928f63414defd96399fc31ba847961ceaecef3a5fd93144e960c0e151"
        private const val JSON_API = "application/vnd.api+json"
        private val JSON = "application/json".toMediaType()
        private const val DAY = 86_400_000L

        // AniList allows 30 requests a minute; the others are more generous.
        private val GAP = mapOf(ANILIST to 2100L, MAL to 600L, KITSU_KEY to 400L)
    }
}
