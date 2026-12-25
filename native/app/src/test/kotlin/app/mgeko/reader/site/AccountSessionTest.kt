package app.mgeko.reader.site

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.mgeko.reader.data.HttpCacheDao
import app.mgeko.reader.data.HttpCacheEntry
import app.mgeko.reader.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AccountSessionTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { File(temp.root, "settings.preferences_pb") }
    }
    private var cleared = 0
    private val prefs by lazy { Prefs(store, scope) { cleared++ } }
    private val form = """<form><input name="user"><input name="pass" type="password"></form>"""
    private val list = """<ul id="_libnovels"><li><a href="/manga/one/" title="One"></a></li></ul>"""
    private val cache = object : HttpCacheDao {
        override suspend fun get(path: String): HttpCacheEntry? = null
        override suspend fun put(e: HttpCacheEntry) = Unit
        override suspend fun removePrefix(prefix: String) = Unit
        override suspend fun trim(keep: Int) = Unit
    }

    @After fun close() = scope.cancel()

    private fun site(reply: (String) -> Pair<Int, String>) = SiteApi(http(reply))

    private fun http(reply: (String) -> Pair<Int, String>): Http {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = reply(chain.request().url.encodedPath)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(body.toResponseBody()).build()
        }.build()
        return Http(client, PersistentCookieJar(temp.newFile()), cache)
    }

    @Test fun shelfRejectsStaleEditsAndDoesNotRetryConflicts() = runBlocking {
        var revision = 2
        var posts = 0
        val api = site { path ->
            when (path) {
                "/portal/bookmark/" -> 200 to """<main id="shelf" data-save="/portal/panel/shelf/save/"></main>
                    <script id="shelf-data" type="application/json">
                    {"revision":$revision,"owner":1,"folders":[],"updates":{},"prefs":{},"books":[]}</script>"""
                SHELF_SAVE -> { posts++; 409 to "{}" }
                else -> error("Unexpected endpoint")
            }
        }
        val original = api.openShelf(null)
        val change = original.rename(null, "New")
        revision = 3
        assertTrue(runCatching { api.saveShelf(original, change, null) }.exceptionOrNull() is ShelfConflict)
        assertEquals(0, posts)
        revision = 2
        assertTrue(runCatching { api.saveShelf(original, change, null) }.exceptionOrNull() is ShelfConflict)
        assertEquals(1, posts)
    }

    @Test fun firstCommentVoteAndProfileWithSimulatedServer() = runBlocking {
        var eligible = false
        val client = http { path ->
            if (!eligible) 403 to """{"code":"account_too_new"}"""
            else 200 to when (path) {
                "/cmt/new/comment/" -> """{"id":7,"data":"Hello","can_delete":true}"""
                "/cmt/add/comment/like/" -> """{"status":"added","likes":1,"dislikes":0}"""
                "/cmt/upload/commentor/avatar/" -> """{"uploaded":1,"url":"https://example.org/avatar.png"}"""
                "/cmt/delete/comment/" -> """{"status":"success"}"""
                else -> error("Unexpected endpoint")
            }
        }
        val comments = Comments(client)
        val denied = runCatching { comments.add("one", "Hello", false) }.exceptionOrNull()
        assertTrue(denied?.message.orEmpty().contains("7 days"))
        eligible = true
        val comment = requireNotNull(comments.add("one", "Hello", false))
        assertEquals("Hello", comment.text)
        assertTrue(comment.canDelete)
        assertEquals(Triple(1, 0, true), comments.vote(comment.id, true))
        assertEquals("https://example.org/avatar.png", SiteApi(client).uploadAvatar(byteArrayOf(1), "image/png"))
        comments.delete(comment.id)
    }

    @Test fun passwordFieldInHeaderDoesNotInvalidateAccountPages() = runBlocking {
        val api = site { path ->
            when (path) {
                "/portal/bookmark/" -> 200 to form + list
                "/portal/settings/" -> 200 to form + """<input id="commentorNameInput" value="Reader">"""
                else -> error("No session check needed")
            }
        }
        assertEquals("one", api.remoteBookmarks().single().slug)
        assertEquals("Reader", api.profile().commentName)
    }

    @Test fun expiredSessionStopsImportsUntilSignInEvenAcrossRestart() = runBlocking {
        prefs.setUser("reader")
        var requests = 0
        var pages = 0
        val api = site { path ->
            requests++
            if (path == "/usercheck/") 200 to """{"logged_in":false}"""
            else 200 to form + """<a href="/manga/unrelated/">Recommended</a>"""
        }
        repeat(2) {
            assertThrows(SessionExpired::class.java) {
                runBlocking { prefs.withSession { api.remoteBookmarks(onPage = { pages++ }) } }
            }
        }
        assertEquals(2, requests)
        assertEquals(0, pages)
        assertEquals(1, cleared)
        val restarted = Prefs(store, scope) {}
        assertNull(restarted.user.value)
        assertTrue(restarted.sessionExpired.value)
        restarted.setUser("reader")
        withTimeout(3000) { restarted.sessionExpired.first { !it } }
        val restored = site { 200 to list }
        assertEquals("one", restarted.withSession { restored.remoteBookmarks() }.single().slug)
    }

    @Test fun activeOrUnconfirmedSessionIsNeverDiscarded() = runBlocking {
        prefs.setUser("reader")
        for (reply in listOf(200 to """{"logged_in":true}""", 200 to "{}", 200 to "oops", 503 to "", 403 to "")) {
            val api = site { if (it == "/usercheck/") reply else 200 to form }
            val error = runCatching { prefs.withSession { api.remoteBookmarks() } }.exceptionOrNull()
            assertTrue(error is AccountPageUnavailable || error is HttpError)
        }
        assertEquals(0, cleared)
        assertEquals("reader", Prefs(store, scope) {}.user.value)
    }

    @Test fun offlineProfileCheckKeepsAccountUntilConfirmedDenial() = runBlocking {
        prefs.setUser("reader")
        val offline = site { throw java.net.UnknownHostException() }
        assertThrows(java.net.UnknownHostException::class.java) {
            runBlocking { prefs.withSession { offline.profile() } }
        }
        assertEquals("reader", Prefs(store, scope) {}.user.value)
        val denied = site { 401 to "" }
        assertThrows(SessionExpired::class.java) {
            runBlocking { prefs.withSession { denied.profile() } }
        }
        assertTrue(Prefs(store, scope) {}.sessionExpired.value)
        assertEquals(1, cleared)
    }

    @Test fun lateProfileDenialCannotSignOutNewSessionForSameName() = runBlocking {
        prefs.setUser("reader")
        val api = site { 401 to "" }
        assertThrows(SessionExpired::class.java) {
            runBlocking {
                prefs.withSession {
                    prefs.setUser("reader")
                    api.profile()
                }
            }
        }
        assertEquals(0, cleared)
        val current = Prefs(store, scope) {}
        assertEquals("reader", current.user.value)
        assertFalse(current.sessionExpired.value)
    }
}
