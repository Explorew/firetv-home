package io.github.explorew.firetvhome.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InitialsTest {
    @Test
    fun chineseTitles() {
        assertTrue("shzj" in Initials.of("山海之间"))
        assertTrue("wylc" in Initials.of("午夜列车"))
        assertTrue("fczlm4" in Initials.of("复仇者联盟4：终局之战").map { it.take(6) })
    }

    @Test
    fun polyphonicCharactersYieldEveryReading() {
        val keys = Initials.of("重庆森林")
        assertTrue(keys.toString(), "cqsl" in keys)
        assertTrue(keys.toString(), "zqsl" in keys)
    }

    @Test
    fun latinWordsUseFirstLetters() {
        assertEquals(listOf("tdk"), Initials.of("The Dark Knight"))
        assertEquals(listOf("2046"), Initials.of("2046"))
        assertTrue("xjcyi" in Initials.of("星际穿越 Interstellar"))
    }

    @Test
    fun fullwidthAndPunctuationAreNormalised() {
        assertEquals(listOf("ab12"), Initials.of("Ａ·Ｂ １２"))
        assertEquals("thedarkknight", Initials.compact("The Dark-Knight!"))
        assertEquals("山海之间2", Initials.compact("山海之间 ２"))
    }
}

class SearchMatcherTest {
    private val index = listOf(
        SearchMatcher.index("1", "山海之间", "Series", 2023, null),
        SearchMatcher.index("2", "山河故人", "Movie", 2015, null),
        SearchMatcher.index("3", "午夜列车", "Movie", 2021, null),
        SearchMatcher.index("4", "The Dark Knight", "Movie", 2008, null),
        SearchMatcher.index("5", "重庆森林", "Movie", 1994, null),
        SearchMatcher.index("6", "少年派的奇幻漂流", "Movie", 2012, null),
    )

    private fun ids(q: String) = SearchMatcher.match(index, q).map { it.id }

    @Test
    fun initialsPrefixFindsTitles() {
        assertEquals(listOf("1"), ids("shzj"))
        // Same score: newer first.
        assertEquals(listOf("1", "2"), ids("sh"))
    }

    @Test
    fun latinAndPolyphonic() {
        assertEquals(listOf("4"), ids("tdk"))
        assertEquals(listOf("4"), ids("dark"))
        assertEquals(listOf("5"), ids("cqsl"))
        assertEquals(listOf("5"), ids("zqsl"))
    }

    @Test
    fun chineseQueriesMatchText() {
        assertEquals(listOf("3"), ids("夜列"))
        assertEquals(listOf("1", "2"), ids("山"))
    }

    @Test
    fun singleLetterOnlyMatchesPrefixes() {
        // "j" alone must not match every title containing a j somewhere.
        assertEquals(emptyList<String>(), ids("j"))
        assertTrue(ids("").isEmpty())
    }
}
