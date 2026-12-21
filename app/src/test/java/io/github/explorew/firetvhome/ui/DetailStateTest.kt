package io.github.explorew.firetvhome.ui

import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.emby.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class DetailStateTest {
    // State-only tests run without a Compose host. Do not schedule frame work on a
    // Paparazzi window from a previous test when we exercise the observable state.
    @get:org.junit.Rule
    val isolatedState = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val snapshot = androidx.compose.runtime.snapshots.Snapshot.takeMutableSnapshot()
                try { snapshot.enter { base.evaluate() } } finally { snapshot.dispose() }
            }
        }
    }

    private val film = EmbyItem("film", "电影", "Movie")
    private fun source(key: String, index: Int = 2, title: String = "简体", audio: String = "yue") =
        Version(Json.parseToJsonElement("""
            {"Id":"$key","Container":"mkv","Size":87610000000,"Bitrate":80360000,
            "RunTimeTicks":1000000000,"MediaStreams":[
            {"Type":"Video","Width":3840,"Height":1608,"ExtendedVideoType":"DolbyVision","Codec":"hevc"},
            {"Type":"Audio","Language":"$audio","Channels":6,"Codec":"dts"},
            {"Type":"Subtitle","Index":$index,"IsExternal":true,"Language":"chi","Title":"$title","Codec":"srt"},
            {"Type":"Subtitle","Index":6,"IsExternal":true,"Language":"eng","Codec":"srt"},
            {"Type":"Subtitle","Index":8,"Language":"chi","Codec":"ass"}]}
        """).jsonObject)
    private val first = source("large")
    private val second = source("small", 4, "繁體")
    private fun loaded() = DetailState(film).apply {
        selectPlayer(VideoPlayer.VIMU)
        loaded(Playable("owner", "server", film.id, listOf(first, second), 60000))
    }

    @Test fun localizedLabelsDoNotReportTheFirstOfManyTracksAsSelected() {
        assertEquals("4K 杜比视界", first.quality)
        assertEquals("87.61 GB", first.sizeText)
        assertEquals("3840×1608 · HEVC · 80.36 Mbps", first.technical)
        assertEquals("粤语 5.1", first.audioText)
        assertEquals("简中字幕", first.subtitleText(2))
        assertEquals("繁中字幕", second.subtitleText(4))
        assertEquals("内封字幕", first.subtitleText(null))
        val multiple = Version(Json.parseToJsonElement("""
            {"MediaStreams":[{"Type":"Audio","Language":"jpn"},{"Type":"Audio","Language":"eng"}]}
        """).jsonObject)
        assertEquals("2 条音轨", multiple.audioText)
        assertEquals("", multiple.sizeText)
        assertEquals("1:40:52", playTime(6052806))
        assertEquals("39:22", playTime(2362000))
    }

    @Test fun choicesApplyOnlyOnConfirmationAndAreKeptPerFile() {
        val state = loaded()
        state.open(Panel.OPTIONS)
        state.open(Panel.VERSION)
        val choices = state.choices(Panel.VERSION, {}, {})
        assertSame(first, state.version)
        state.back { fail() }
        assertEquals(Panel.OPTIONS, state.panel)
        state.selectSubtitle(6)
        choices[1].confirm()
        assertNull(state.panel)
        assertEquals(4, state.subtitle)
        state.selectSubtitle(null)
        state.selectVersion(first)
        assertEquals(6, state.subtitle)
        state.selectVersion(second)
        assertNull(state.subtitle)
        assertThrows(IllegalArgumentException::class.java) { state.selectSubtitle(8) }
    }

    @Test fun rejectChangedOrUnrelatedSrtBeforeOpeningTheStream() {
        validateSubtitle(first, first, 2)
        assertThrows(CheckFailure::class.java) { validateSubtitle(first, source("large", 2, "繁体"), 2) }
        assertThrows(CheckFailure::class.java) { validateSubtitle(first, source("large", 3), 2) }
        assertThrows(CheckFailure::class.java) { validateSubtitle(first, first, 8) }
        assertThrows(IllegalArgumentException::class.java) { PlayRequest(VideoPlayer.VIMU, 0, -1) }
    }

    @Test fun ambiguousExternalSubtitleIdentifiersAreNeverSelectable() {
        val version = Version(Json.parseToJsonElement("""
            {"MediaStreams":[
              {"Type":"Subtitle","Index":2,"IsExternal":true,"Language":"chi","Codec":"srt"},
              {"Type":"Subtitle","Index":2,"IsExternal":true,"Language":"eng","Codec":"srt"}]}
        """).jsonObject)
        assertTrue(version.textSubs.isEmpty())
        assertNull(version.chineseIndex)
    }

    @Test fun seasonSelectionLeavesTheActiveEpisodeAloneUntilConfirmation() {
        val episode = EmbyItem("a", type = "Episode", seriesId = "series", seasonNumber = 1)
        val current = EmbyItem("season1", type = "Season", episodeNumber = 1)
        val other = current.copy(id = "season2", episodeNumber = 2)
        val state = DetailState(episode)
        state.seasons = listOf(current, other)
        state.loaded(Playable("owner", "server", episode.id, listOf(first), 60000))
        state.open(Panel.EPISODES)
        state.open(Panel.SEASONS)
        state.showSeason(other)
        assertEquals(Panel.EPISODES, state.panel)
        assertSame(first, state.version)
        state.back { fail() }
        state.open(Panel.EPISODES)
        assertSame(current, state.season)
        assertEquals(episode.id, state.item.id)
    }

    @Test fun launchIsSingleAndCancellableAndKodiNeverGetsAResumeOrSrt() {
        val state = loaded()
        state.start()
        val request = state.pending!!
        state.start(restart = true)
        assertSame(request, state.pending)
        assertEquals(VideoPlayer.VIMU, request.player)
        assertEquals(60000, request.startMs)
        assertEquals(2, request.subtitleIndex)
        state.back { fail() }
        assertNull(state.pending)
        state.selectPlayer(VideoPlayer.KODI)
        state.start()
        assertEquals(0, state.pending!!.startMs)
        assertNull(state.pending!!.subtitleIndex)
        state.back { fail() }
        state.selectPlayer(VideoPlayer.JUST)
        state.start(restart = true)
        assertEquals(0, state.pending!!.startMs)
        assertEquals(2, state.pending!!.subtitleIndex)
    }

    @Test fun onlyValidViMuResultsChangeTheActiveFilesLocalBookmark() {
        val state = loaded()
        state.returned(first, 4, 0)
        state.returned(first, 0, 0)
        state.returned(first, 0, 100000)
        state.returned(second, 0, 90000)
        assertEquals(60000, state.resume)
        state.returned(first, 0, 80000)
        assertEquals(80000, state.resume)
        state.selectVersion(second)
        assertEquals(60000, state.resume)
        state.selectVersion(first)
        assertEquals(80000, state.resume)
        state.returned(first, 1, -1)
        assertEquals(0, state.resume)
        assertEquals(60000, state.data!!.resumeMs)
    }

    @Test fun selectingANewEpisodeDropsThePreviousVersionAndRejectsOldResponses() {
        val state = loaded()
        val episode = EmbyItem("e2", type = "Episode", seriesId = "s", seasonNumber = 1)
        val previous = state.data!!
        state.selectEpisode(episode)
        assertNull(state.version)
        assertNull(state.subtitle)
        assertEquals(0, state.resume)
        assertThrows(IllegalArgumentException::class.java) { state.loaded(previous) }
        state.start()
        assertNull(state.pending)
    }

    @Test fun specialsAreExplicitAndUnplayableOrUnrelatedEpisodesAreFiltered() {
        val a = EmbyItem("s0", type = "Season", episodeNumber = 0)
        val b = a.copy(id = "s1", episodeNumber = 1)
        assertEquals(b, listOf(a,b).initialSeason(null))
        assertEquals(a, listOf(a,b).initialSeason(0))
        val e = EmbyItem("e", type = "Episode", seriesId = "s", seasonNumber = 1)
        assertTrue(e.isAvailableEpisode("s", 1))
        assertFalse(e.isAvailableEpisode("x"))
        assertFalse(e.isAvailableEpisode("s", 2))
        assertFalse(e.copy(missing = true).isAvailableEpisode("s"))
        assertFalse(e.copy(virtual = true).isAvailableEpisode("s"))
        val seen = e.copy(userData = UserData(played = true))
        val interrupted = e.copy(userData = UserData(playbackPositionTicks = 1234567))
        assertEquals(interrupted, listOf(seen, e, interrupted).initialEpisode())
        assertEquals(e, listOf(seen, e).initialEpisode())
    }

    @Test fun failedHandoffKeepsTheTitleAndPositionAndWaitsForConfirmation() {
        val calls = mutableListOf<String>()
        val unavailable = object : HomeActions by WalkthroughTest.FakeActions {
            override fun openItem(item: EmbyItem, position: BrowsePosition?): Boolean {
                calls.add(item.id)
                return false
            }
        }
        for (type in listOf("Movie", "Series", "Episode")) {
            val nav = DetailNavigation()
            val item = film.copy(type = type, id = type)
            val origin = BrowsePosition(item.id, 21, 19)
            assertTrue(nav.openPreferred(item, origin, unavailable))
            val state = checkNotNull(nav.current)
            assertSame(item, state.item)
            assertEquals(origin, state.position)
            assertEquals(VideoPlayer.KODI, state.player)
            assertNull(state.pending)
        }
        assertEquals(listOf("Movie", "Series", "Episode"), calls)
    }

    @Test fun successfulHandoffsAndQueueLinksNeverCreateAPlayerRequest() {
        val nav = DetailNavigation()
        for (type in listOf("Movie", "Episode", "Series", "QueuedLink", "Queued")) {
            assertTrue(nav.openPreferred(film.copy(type = type), null, WalkthroughTest.FakeActions))
            assertNull(nav.current)
        }
    }

    @Test fun localDetailsRequireExplicitPlaybackAndViMuIsOptIn() {
        val state = DetailState(film)
        state.loaded(Playable("owner", "server", film.id, listOf(first, second), 60000))
        state.selectVersion(second)
        assertNull(state.pending)
        state.start()
        val request = checkNotNull(state.pending)
        assertEquals(VideoPlayer.KODI, request.player)
        assertEquals(0, request.startMs)
        assertNull(request.subtitleIndex)
        state.back { fail() }
        state.selectPlayer(VideoPlayer.VIMU)
        assertNull(state.pending)
        state.start()
        assertEquals(VideoPlayer.VIMU, state.pending?.player)
        assertEquals(60000, state.pending?.startMs)
    }

    @Test fun externalLinksAndPlaceholderCardsKeepTheirOriginalBehavior() {
        val nav = DetailNavigation()
        assertFalse(nav.show(film.copy(type = "QueuedLink"), null))
        assertFalse(nav.show(film.copy(type = "Queued"), null))
        assertFalse(nav.visible)
        assertTrue(nav.show(film, null))
        assertTrue(nav.visible)
    }
}
