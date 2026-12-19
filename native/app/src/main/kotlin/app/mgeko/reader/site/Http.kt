package app.mgeko.reader.site

import app.mgeko.reader.data.HttpCacheDao
import app.mgeko.reader.data.HttpCacheEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class SiteRestriction(val syncMessage: String) {
    BROWSER_CHECK("Sync paused. mgeko's security check is blocking the app."),
    FORBIDDEN("Sync paused. mgeko denied access (403)."),
    ACCOUNT_PAGE("Sync paused. mgeko did not return your bookmarks. Try again later."),
}

class HttpError(val status: Int, url: String, val challenge: Boolean = false) : IOException(
    when {
        challenge -> "mgeko's security check is blocking this request. Try again later."
        status == 403 -> "mgeko denied access to this page (403)."
        status == 429 -> "Too many requests. Try again later (429)."
        status == 401 -> "Your session expired: sign in again in Settings."
        status == 404 -> "This page no longer exists on mgeko."
        status >= 500 -> "mgeko is having trouble ($status). Try again later."
        else -> "HTTP $status — $url"
    },
) {
    val restriction: SiteRestriction? get() = when {
        challenge -> SiteRestriction.BROWSER_CHECK
        status == 403 -> SiteRestriction.FORBIDDEN
        else -> null
    }
}

internal fun Response.checkForSiteChallenge(path: String) {
    if (header("cf-mitigated").equals("challenge", ignoreCase = true)) throw HttpError(code, path, challenge = true)
}

/** Cookies kept in memory and mirrored to one small JSON file. */
class PersistentCookieJar(private val file: File) : CookieJar {
    @Serializable
    private data class Saved(val name: String, val value: String, val domain: String, val path: String, val expiresAt: Long, val secure: Boolean, val httpOnly: Boolean, val hostOnly: Boolean)

    private val cookies = ConcurrentHashMap<String, Cookie>()

    init {
        runCatching {
            if (file.exists()) for (s in Json.decodeFromString<List<Saved>>(file.readText())) {
                val b = Cookie.Builder().name(s.name).value(s.value).path(s.path).expiresAt(s.expiresAt)
                if (s.hostOnly) b.hostOnlyDomain(s.domain) else b.domain(s.domain)
                if (s.secure) b.secure()
                if (s.httpOnly) b.httpOnly()
                if (s.name != "cf_clearance") put(b.build())
            }
        }
    }

    private fun put(c: Cookie): Boolean {
        val key = "${c.domain}|${c.path}|${c.name}"
        if (c.expiresAt < System.currentTimeMillis()) return cookies.remove(key) != null
        val prev = cookies.put(key, c)
        // Skip disk writes when the server re-sends the same cookie (e.g. csrftoken on every bookmark page).
        return prev == null || prev.value != c.value || prev.secure != c.secure || prev.httpOnly != c.httpOnly || kotlin.math.abs(prev.expiresAt - c.expiresAt) > 86_400_000L
    }

    @Synchronized
    private fun persist() {
        val list = cookies.values.filter { it.persistent }.map { Saved(it.name, it.value, it.domain, it.path, it.expiresAt, it.secure, it.httpOnly, it.hostOnly) }
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(Json.encodeToString(list))
            tmp.renameTo(file)
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        var dirty = false
        for (c in cookies) if (put(c)) dirty = true
        if (dirty) persist()
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return cookies.values.filter { it.expiresAt >= now && it.matches(url) }
    }

    fun value(url: HttpUrl, name: String): String? = loadForRequest(url).firstOrNull { it.name == name }?.value

    /** Adopts cookies given as a `Cookie` header value, as the sign-in page hands them over. */
    fun importHeader(url: HttpUrl, header: String) {
        val far = System.currentTimeMillis() + 365L * 86_400_000
        for (part in header.split(';')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            val name = part.substring(0, i).trim()
            if (name != "sessionid" && name != "csrftoken") continue
            put(Cookie.Builder().name(name).value(part.substring(i + 1).trim()).hostOnlyDomain(url.host).path("/").expiresAt(far).secure().build())
        }
        persist()
    }

    /** Adopts the Cloudflare cookies the in-app check earned. Kept in memory only: a clearance that
     * outlives its server-side binding is worthless, so nothing stale comes back on restart. */
    fun importCheck(url: HttpUrl, header: String) {
        for (part in header.split(';')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            val name = part.substring(0, i).trim()
            if (!name.startsWith("cf_")) continue
            put(Cookie.Builder().name(name).value(part.substring(i + 1).trim()).hostOnlyDomain(url.host).path("/").secure().build())
        }
    }

    fun clear() {
        cookies.clear()
        persist()
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, r, _ -> r.close() }
        }
    })
}

/**
 * Text requests to the site, with the same caching rules as the previous app: an answer younger than five minutes is reused, and
 * when the site cannot be reached the last known answer is served whatever its age.
 */
class Http(val client: OkHttpClient, val cookies: PersistentCookieJar, private val cache: HttpCacheDao) {
    private val siteUrl = SITE.toHttpUrl()
    private val anonClient = client.newBuilder().cookieJar(object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
        // Anonymous scans still ride the clearance the user earned in the app, never the account cookies.
        override fun loadForRequest(url: HttpUrl) = this@Http.cookies.loadForRequest(url).filter { it.name.startsWith("cf_") }
    }).build()
    private val stale = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var expiredBefore = 0L

    private suspend fun request(path: String, c: OkHttpClient = client): String {
        val req = Request.Builder().url(SITE + path).header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8").build()
        c.newCall(req).await().use { r ->
            r.checkForSiteChallenge(path)
            if (r.code >= 400) throw HttpError(r.code, path)
            return withContext(Dispatchers.IO) { r.body.string() }
        }
    }

    /** Uncached, cookieless GET for public pages: streams the body into `scan` and closes early once done. */
    suspend fun <T> scanAnon(path: String, scan: (okio.BufferedSource) -> T): T {
        val req = Request.Builder().url(SITE + path).header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8").build()
        anonClient.newCall(req).await().use { r ->
            r.checkForSiteChallenge(path)
            if (r.code >= 400) throw HttpError(r.code, path)
            return withContext(Dispatchers.IO) { scan(r.body.source()) }
        }
    }

    suspend fun getText(path: String, fresh: Boolean = false, cacheable: Boolean = true): String {
        val hit = if (fresh) null else cache.get(path)
        if (hit != null && hit.at > expiredBefore && System.currentTimeMillis() - hit.at < TTL) {
            stale.remove(path)
            return hit.body
        }
        val body = try {
            request(path)
        } catch (e: IOException) {
            val unreachable = e !is HttpError || e.challenge || e.status >= 500 || e.status == 403 || e.status == 429
            if (hit == null || !unreachable) throw e
            stale.add(path)
            return hit.body
        }
        stale.remove(path)
        if (cacheable && body.length <= MAX_BODY && (!fresh || cache.get(path) != null)) {
            cache.put(HttpCacheEntry(path, System.currentTimeMillis(), body))
            cache.trim(MAX_ENTRIES)
        }
        return body
    }

    /** True when the last answer for a path starting with `prefix` was an expired copy served because the site was unreachable. */
    fun servedStale(prefix: String): Boolean = stale.any { it.startsWith(prefix) }

    /** True when mgeko answers a real request right now; this is what proves a verification actually unlocked the app. */
    suspend fun reachable(): Boolean = try {
        getText("/", fresh = true, cacheable = false)
        true
    } catch (e: IOException) {
        false
    }

    /** Makes every cached answer due for a new request while keeping it as the offline fallback. */
    fun expire() {
        expiredBefore = System.currentTimeMillis()
    }

    suspend fun invalidate(prefix: String = "") {
        stale.removeAll { it.startsWith(prefix) }
        cache.removePrefix(prefix)
    }

    fun csrfToken(): String? = cookies.value(siteUrl, "csrftoken")

    private suspend fun send(path: String, body: RequestBody, referer: String = SITE + path): Pair<Int, String> {
        val b = Request.Builder().url(SITE + path).post(body).header("Referer", referer).header("Origin", SITE).header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
        csrfToken()?.let { b.header("X-CSRFToken", it) }
        client.newCall(b.build()).await().use { r ->
            r.checkForSiteChallenge(path)
            return r.code to withContext(Dispatchers.IO) { r.body.string() }
        }
    }

    suspend fun postForm(path: String, form: Map<String, String>): Pair<Int, String> =
        send(path, FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build())

    suspend fun postJson(path: String, json: String): Pair<Int, String> = send(path, json.toRequestBody(JSON))

    suspend fun postBody(path: String, body: RequestBody, referer: String): Pair<Int, String> = send(path, body, referer)

    companion object {
        private const val TTL = 5 * 60_000L
        private const val MAX_ENTRIES = 150
        private const val MAX_BODY = 2_000_000
        private val JSON = "application/json".toMediaType()
    }
}
