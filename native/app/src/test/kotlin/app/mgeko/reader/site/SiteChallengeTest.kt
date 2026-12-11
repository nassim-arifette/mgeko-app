package app.mgeko.reader.site

import app.mgeko.reader.data.HttpCacheDao
import app.mgeko.reader.data.HttpCacheEntry
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SiteChallengeTest {
    @get:Rule val temp = TemporaryFolder()

    private val cache = object : HttpCacheDao {
        override suspend fun get(path: String): HttpCacheEntry? = null
        override suspend fun put(e: HttpCacheEntry) = Unit
        override suspend fun removePrefix(prefix: String) = Unit
        override suspend fun trim(keep: Int) = Unit
    }

    private fun site(code: Int, challenge: Boolean): SiteApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
                .message("test response").body("<html></html>".toResponseBody())
                .apply { if (challenge) header("cf-mitigated", "challenge") }.build()
        }.build()
        return SiteApi(Http(client, PersistentCookieJar(temp.newFile()), cache))
    }

    @Test fun challengeNeverBecomesAnEmptyBookmarkPage() {
        for (code in listOf(200, 403, 503)) {
            var wrotePage = false
            val error = assertThrows(HttpError::class.java) {
                runBlocking { site(code, true).remoteBookmarks(onPage = { wrotePage = true }) }
            }
            assertEquals(SiteRestriction.BROWSER_CHECK, error.restriction)
            assertFalse(wrotePage)
        }
    }

    @Test fun ordinaryDenialsAndServerErrorsKeepTheirOwnMeaning() {
        for (code in listOf(403, 429, 503)) {
            val error = assertThrows(HttpError::class.java) { runBlocking { site(code, false).remoteBookmarks() } }
            assertEquals(code, error.status)
            assertFalse(error.challenge)
            assertEquals(if (code == 403) SiteRestriction.FORBIDDEN else null, error.restriction)
        }
    }

    @Test fun retryLoadsTheSameChapterNativelyWhenTheSiteAcceptsIt() {
        val id = "series-chapter-1"
        val page = "https://example.org/page.jpg"
        var attempts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/reader/en/$id/", chain.request().url.encodedPath)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("test")
                .apply {
                    if (++attempts == 1) {
                        code(403).header("cf-mitigated", "challenge").body("security check".toResponseBody())
                    } else {
                        code(200).body("""<div id="chapter-reader"><img src="$page"></div>""".toResponseBody())
                    }
                }.build()
        }.build()
        val api = SiteApi(Http(client, PersistentCookieJar(temp.newFile()), cache))
        val error = assertThrows(HttpError::class.java) { runBlocking { api.chapter(id) } }
        assertEquals(SiteRestriction.BROWSER_CHECK, error.restriction)
        assertEquals(listOf(page), runBlocking { api.chapter(id) }.pages)
        assertEquals(2, attempts)
    }

    @Test fun savedPasswordLoginOnlyAdoptsAccountCookies() {
        val file = temp.newFile()
        val url = SITE.toHttpUrl()
        PersistentCookieJar(file).importHeader(url, "sessionid=test; cf_clearance=test; csrftoken=test")
        val jar = PersistentCookieJar(file)
        assertEquals("test", jar.value(url, "sessionid"))
        assertEquals("test", jar.value(url, "csrftoken"))
        assertNull(jar.value(url, "cf_clearance"))
    }

    @Test fun inAppCheckAdoptsClearanceButNothingElse() {
        val file = temp.newFile()
        val url = SITE.toHttpUrl()
        val jar = PersistentCookieJar(file)
        jar.importCheck(url, "cf_clearance=abc; sessionid=secret; cf_chl_rc=x; _ga=g")
        assertEquals("abc", jar.value(url, "cf_clearance"))
        assertEquals("x", jar.value(url, "cf_chl_rc"))
        assertNull(jar.value(url, "sessionid"))
        // In memory only: a restarted jar does not bring back a dead clearance.
        assertNull(PersistentCookieJar(file).value(url, "cf_clearance"))
    }

    @Test fun reachableFollowsTheRealAnswer() {
        var challenge = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("test").body("<html></html>".toResponseBody())
                .apply { if (challenge) code(403).header("cf-mitigated", "challenge") else code(200) }.build()
        }.build()
        val http = Http(client, PersistentCookieJar(temp.newFile()), cache)
        assertFalse(runBlocking { http.reachable() })
        challenge = false
        assert(runBlocking { http.reachable() })
    }
}
