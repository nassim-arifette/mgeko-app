package app.mgeko.reader

import app.mgeko.reader.data.AniListText
import org.junit.Assert.assertEquals
import org.junit.Test

class AniListTest {
    @Test
    fun seedNamesDropTheSiteSuffixAndSplitAlternatives() {
        assertEquals(listOf("Solo Leveling", "Na Honjaman Level Up", "I Level Up Alone"), AniListText.seedNames("Solo Leveling (Official)", "Na Honjaman Level Up; I Level Up Alone"))
    }

    @Test
    fun seedNamesAlsoGiveANameWithoutItsBrackets() {
        assertEquals(
            listOf("Journey to the West", "Batıya Yolculuk", "Journey to the West (Zheng Jian He)", "The Westward"),
            AniListText.seedNames("Journey to the West", "Batıya Yolculuk, Journey to the West (Zheng Jian He), The Westward"),
        )
    }

    @Test
    fun recommendationsComeFromTheExactMatchOnly() {
        val rec = { id: Int, name: String, rating: Int -> """{"rating":$rating,"mediaRecommendation":{"id":$id,"title":{"romaji":"$name","english":null},"synonyms":[]}}""" }
        val body = """{"data":{"Page":{"media":[
            {"id":1,"title":{"romaji":"Solo Leveling Ragnarok","english":null},"synonyms":[],"popularity":900,"recommendations":{"nodes":[${rec(9, "Wrong", 5)}]}},
            {"id":2,"title":{"romaji":"Na Honjaman Level Up","english":"Solo Leveling"},"synonyms":["나 혼자만 레벨업"],"popularity":500,
             "recommendations":{"nodes":[${rec(3, "Omniscient Reader", 80)},${rec(4, "Downvoted", -2)},null,${rec(5, "Tower of God", 40)}]}}]}}}"""
        assertEquals(listOf(listOf("Omniscient Reader"), listOf("Tower of God")), AniListText.parseRecommendations(body, listOf("solo leveling")))
        assertEquals(emptyList<List<String>>(), AniListText.parseRecommendations(body, listOf("Other")))
    }
}
