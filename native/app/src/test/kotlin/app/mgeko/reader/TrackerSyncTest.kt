package app.mgeko.reader

import app.mgeko.reader.data.TrackerParse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackerSyncTest {
    @Test
    fun authAddresses() {
        assertEquals("anilist" to mapOf("access_token" to "abc", "token_type" to "Bearer"), TrackerParse.authParams("mgeko://anilist#access_token=abc&token_type=Bearer"))
        assertEquals("mal" to mapOf("code" to "x y", "state" to "s"), TrackerParse.authParams("mgeko://mal?code=x%20y&state=s"))
        assertNull(TrackerParse.authParams("mgeko://manga/solo-leveling"))
    }

    @Test
    fun kitsuAndMalSearchResults() {
        val k = Json.parseToJsonElement("""{"data":[{"id":"38860","attributes":{"canonicalTitle":"Solo Leveling","titles":{"en":"Solo Leveling","ko_kr":"나 혼자만 레벨업"},"abbreviatedTitles":["I Level Up Alone"]}}]}""")
        val m = TrackerParse.kitsuMatches(k).single()
        assertEquals(38860L, m.id)
        assertEquals(listOf("나 혼자만 레벨업", "I Level Up Alone"), m.alt)
        val mal = Json.parseToJsonElement("""{"data":[{"node":{"id":121496,"title":"Na Honjaman Level Up","alternative_titles":{"synonyms":["I Level Up Alone"],"en":"Solo Leveling","ja":""}}}]}""")
        val n = TrackerParse.malMatches(mal).single()
        assertEquals(121496L, n.id)
        assertEquals(listOf("Solo Leveling", "I Level Up Alone"), n.alt)
    }
}
