package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.push.HubConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushQueueTest {
    private fun body(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun add(id: String, json: String, from: String = "claude") =
        PushQueue.Incoming(id, "tv.queue.add", from, "2026-12-16T05:00:00.000Z", body(json))

    private fun remove(id: String, target: String) =
        PushQueue.Incoming(id, "tv.queue.remove", "phone", "2026-12-16T05:01:00.000Z", body("""{"id":"$target"}"""))

    @Test
    fun addsNewestFirstAndIgnoresRepeats() {
        val first = PushQueue.apply(emptyList(), listOf(add("A", """{"title":"白夜","year":2019,"ids":{"imdb":"tt1234567"}}""")))
        assertEquals(1, first.added.size)
        assertEquals("tt1234567", first.entries[0].imdb)
        assertEquals(2019, first.entries[0].year)

        val second = PushQueue.apply(first.entries, listOf(add("A", """{"title":"白夜"}"""), add("B", """{"title":"归途"}""")))
        assertEquals(listOf("B", "A"), second.entries.map { it.id })
        assertEquals(listOf("B"), second.added.map { it.id })
    }

    @Test
    fun removeDropsEntriesAndCancelsSameBatchAdds() {
        val start = PushQueue.apply(emptyList(), listOf(add("A", """{"title":"白夜"}"""))).entries
        val result = PushQueue.apply(start, listOf(add("B", """{"title":"归途"}"""), remove("C", "B"), remove("D", "A")))
        assertTrue(result.entries.isEmpty())
        assertTrue(result.added.isEmpty())
    }

    @Test
    fun ignoresUnknownTypesAndBadFields() {
        val result = PushQueue.apply(
            emptyList(),
            listOf(
                PushQueue.Incoming("X", "tv.app.install", "claude", "t", body("""{"pkg":"evil"}""")),
                add("Y", """{"title":"   "}"""),
                add("Z", """{"title":"好片","year":1200,"ids":{"imdb":"nope"},"url":"https://evil.example/x"}"""),
            ),
        )
        assertEquals(listOf("Z"), result.entries.map { it.id })
        val z = result.entries[0]
        assertNull(z.year)
        assertNull(z.imdb)
        assertNull(z.url)
    }

    @Test
    fun capsTheQueue() {
        val many = (1..PushQueue.MAX_ENTRIES + 5).map { add("id$it", """{"title":"片$it"}""") }
        val result = PushQueue.apply(emptyList(), many)
        assertEquals(PushQueue.MAX_ENTRIES, result.entries.size)
        assertEquals("id${PushQueue.MAX_ENTRIES + 5}", result.entries[0].id)
    }

    @Test
    fun onlyVideoLinksAreAllowed() {
        assertTrue(PushQueue.isAllowedLink("https://www.youtube.com/watch?v=abc"))
        assertTrue(PushQueue.isAllowedLink("https://youtu.be/abc"))
        assertTrue(PushQueue.isAllowedLink("https://b23.tv/xyz"))
        assertTrue(PushQueue.isAllowedLink("https://www.bilibili.com/video/BV1xx"))
        assertFalse(PushQueue.isAllowedLink("http://www.youtube.com/watch?v=abc"))
        assertFalse(PushQueue.isAllowedLink("https://youtube.com.evil.example/x"))
        assertFalse(PushQueue.isAllowedLink("https://user@youtube.com/x"))
        assertFalse(PushQueue.isAllowedLink("https://youtube.com:8443/x"))
        assertFalse(PushQueue.isAllowedLink("intent://youtube.com#Intent;end"))
        assertTrue(PushQueue.isBilibili("https://b23.tv/xyz"))
        assertFalse(PushQueue.isBilibili("https://youtu.be/abc"))
    }

    @Test
    fun labels() {
        val entries = PushQueue.apply(
            emptyList(),
            listOf(add("A", """{"title":"白夜"}"""), add("B", """{"title":"归途"}""", from = "phone")),
        )
        assertEquals("来自 iPhone、Claude", PushQueue.subtitle(entries.entries))
        assertEquals("Claude 推来了《白夜》", PushQueue.toast(entries.added.take(1)))
        assertEquals("收到 2 条推送，已加入“待看”", PushQueue.toast(entries.added))
        assertNull(PushQueue.toast(emptyList()))
    }

    @Test
    fun unmatchedEntriesExpire() {
        val now = 100L * 24 * 60 * 60 * 1000
        val added = PushQueue.apply(emptyList(), listOf(add("A", """{"title":"白夜"}"""), add("B", """{"title":"归途"}""")), now).entries
        val matched = added.map { if (it.id == "A") it.copy(libraryId = "lib1") else it }
        assertEquals(2, PushQueue.expire(matched, now + PushQueue.UNMATCHED_TTL_MS - 1).size)
        assertEquals(listOf("A"), PushQueue.expire(matched, now + PushQueue.UNMATCHED_TTL_MS).map { it.id })
    }

    @Test
    fun samePushTwiceIsOneCard() {
        val first = PushQueue.apply(emptyList(), listOf(add("A", """{"title":"白夜行","year":2011}"""), add("B", """{"title":"归途"}""")))
        val again = PushQueue.apply(
            first.entries,
            listOf(add("C", """{"title":"白夜行","ids":{"imdb":"tt1234567"},"note":"再推一次"}""", from = "muse")),
        )
        assertEquals(listOf("A", "B"), again.entries.map { it.id })
        assertTrue(again.added.isEmpty())
        val merged = again.entries[0]
        assertEquals(2011, merged.year)
        assertEquals("tt1234567", merged.imdb)
        assertEquals("再推一次", merged.note)
        assertEquals("muse", merged.from)
    }

    @Test
    fun differentIdsOrYearsStaySeparate() {
        val result = PushQueue.apply(
            emptyList(),
            listOf(
                add("A", """{"title":"Dune","ids":{"imdb":"tt0087182"}}"""),
                add("B", """{"title":"Dune","ids":{"imdb":"tt1160419"}}"""),
                add("C", """{"title":"白夜","year":2019}"""),
                add("D", """{"title":"白夜","year":2005}"""),
                add("E", """{"title":"视频","url":"https://youtu.be/a"}"""),
                add("F", """{"title":"视频","url":"https://youtu.be/b"}"""),
                add("G", """{"title":"另一个名字","url":"https://youtu.be/a"}"""),
            ),
        )
        assertEquals(listOf("F", "E", "D", "C", "B", "A"), result.entries.map { it.id })
    }

    @Test
    fun parsesConnectionCodes() {
        val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_"
        val parsed = HubConfig.parse("  https://hub.example.workers.dev/#$token \n")!!
        assertEquals("https://hub.example.workers.dev", parsed.baseUrl)
        assertEquals(token, parsed.token)
        assertEquals("https://hub.example.workers.dev", HubConfig.parse("https://hub.example.workers.dev $token")!!.baseUrl)
        assertNull(HubConfig.parse("http://hub.example.workers.dev#$token"))
        assertNull(HubConfig.parse("https://hub.example.workers.dev/v1#$token"))
        assertNull(HubConfig.parse("https://hub.example.workers.dev#short"))
        assertNull(HubConfig.parse("https://hub.example.workers.dev"))
        assertNull(HubConfig.parse(""))
    }
}
