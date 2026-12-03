package app.mgeko.reader

import app.mgeko.reader.data.Scoring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoringTest {
    @Test
    fun fewVotesArePulledToTheMean() {
        assertEquals(4.04, Scoring.weightedRating(5.0, 3.0, null), 0.01)
        assertEquals(4.69, Scoring.weightedRating(4.7, 1000.0, null), 0.01)
        assertEquals(Scoring.PRIOR_RATING, Scoring.weightedRating(null, null, null), 0.0)
    }

    @Test
    fun betterRatedWinsAtEqualRelevance() {
        val high = Scoring.score(1.0, 4.7, 1e6)
        val low = Scoring.score(1.0, 3.9, 1e6)
        assertTrue(high / low in 1.4..1.9)
    }

    @Test
    fun views() {
        assertEquals(48e6, Scoring.views("48 M")!!, 1.0)
        assertEquals(877089.0, Scoring.views("877,089")!!, 0.0)
        assertEquals(1200.0, Scoring.views("1.2K")!!, 0.001)
    }

    @Test
    fun tasteAndMatch() {
        val profile = Scoring.taste(listOf(listOf("action", "murim") to 3.0, listOf("action", "romance") to 1.0))
        assertEquals(listOf("action", "murim", "romance"), Scoring.queries(profile, emptyMap(), 3))
        val totals = mapOf("action" to 2500, "murim" to 60)
        assertEquals("murim", Scoring.queries(profile, totals, 1).single())
        assertTrue(Scoring.match(listOf("murim"), profile, totals) > Scoring.match(listOf("romance"), profile, totals))
        assertEquals(0.0, Scoring.match(listOf("horror"), profile, totals), 0.0)
    }
}
