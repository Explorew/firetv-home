package io.github.explorew.firetvhome.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormCodecTest {
    @Test
    fun parsesUrlEncodedUtf8() {
        val form = FormCodec.parse("t=abc&server=https%3A%2F%2Femby.example.com&user=%E5%BC%A0%E4%B8%89&pw=a+b%26c")
        assertEquals("abc", form["t"])
        assertEquals("https://emby.example.com", form["server"])
        assertEquals("张三", form["user"])
        assertEquals("a b&c", form["pw"])
    }

    @Test
    fun firstValueWinsAndBrokenEscapesSurvive() {
        val form = FormCodec.parse("t=1&t=2&x=%zz&flag")
        assertEquals("1", form["t"])
        assertEquals("%zz", form["x"])
        assertEquals("", form["flag"])
        assertTrue(FormCodec.parse("").isEmpty())
    }

    @Test
    fun escapesHtml() {
        assertEquals("&lt;a href=&quot;x&quot;&gt;&amp;&#39;", FormCodec.escapeHtml("<a href=\"x\">&'"))
    }
}

class HomeWindowMatcherTest {
    private val launcher = HomeWindowMatcher.AMAZON_LAUNCHER

    @Test
    fun recognisesHomeActivities() {
        assertTrue(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.ui.HomeActivity_vNext"))
        assertTrue(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.ui.HomeActivity"))
    }

    @Test
    fun leavesOtherWindowsAlone() {
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.ui.SearchActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.ui.InputsActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.ui.SourcePickerActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.settings.SettingsActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "com.amazon.tv.launcher.quicksettings.QuickSettingsActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "android.widget.FrameLayout"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, "android.app.Dialog"))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, ""))
        assertFalse(HomeWindowMatcher.isAmazonHome(launcher, null))
        assertFalse(HomeWindowMatcher.isAmazonHome("com.netflix.ninja", "com.netflix.ninja.MainActivity"))
        assertFalse(HomeWindowMatcher.isAmazonHome(null, "HomeActivity"))
    }
}

class ReleaseVersionTest {
    @Test
    fun parsesTags() {
        assertEquals(42, ReleaseVersion.codeFromTag("v42"))
        assertEquals(7, ReleaseVersion.codeFromTag(" V7 "))
        assertNull(ReleaseVersion.codeFromTag("v0.1.3"))
        assertNull(ReleaseVersion.codeFromTag("v0"))
        assertNull(ReleaseVersion.codeFromTag(null))
        assertNull(ReleaseVersion.codeFromTag("latest"))
    }
}

class RecommenderTest {
    private data class Item(val id: String, val played: Boolean = false)

    @Test
    fun interleavesRoundRobinWithoutDuplicates() {
        val a = listOf(Item("a1"), Item("x"), Item("a3"))
        val b = listOf(Item("b1"), Item("x"), Item("b3"))
        val out = Recommender.interleave(listOf(a, b), limit = 10, exclude = emptySet(), id = { it.id })
        assertEquals(listOf("a1", "b1", "x", "a3", "b3"), out.map { it.id })
    }

    @Test
    fun respectsLimitExcludesAndRejects() {
        val a = listOf(Item("seed"), Item("a2", played = true), Item("a3"), Item("a4"))
        val out = Recommender.interleave(
            lists = listOf(a),
            limit = 2,
            exclude = setOf("seed"),
            id = { it.id },
            reject = { it.played },
        )
        assertEquals(listOf("a3", "a4"), out.map { it.id })
        assertTrue(Recommender.interleave(emptyList<List<Item>>(), 5, emptySet(), { it.id }).isEmpty())
        assertTrue(Recommender.interleave(listOf(a), 0, emptySet(), { it.id }).isEmpty())
    }
}
