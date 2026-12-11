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

    @Test fun savedPasswordLoginOnlyAdoptsAccountCookies() {
        val file = temp.newFile()
        val url = SITE.toHttpUrl()
        PersistentCookieJar(file).importHeader(url, "sessionid=test; cf_clearance=test; csrftoken=test")
        val jar = PersistentCookieJar(file)
        assertEquals("test", jar.value(url, "sessionid"))
        assertEquals("test", jar.value(url, "csrftoken"))
        assertNull(jar.value(url, "cf_clearance"))
    }
}
