package io.github.explorew.firetvhome.ui

import io.github.explorew.firetvhome.core.DiscoveryBoard
import io.github.explorew.firetvhome.core.Selection
import io.github.explorew.firetvhome.core.MovieSource
import io.github.explorew.firetvhome.core.DiscoveryEntry
import io.github.explorew.firetvhome.data.Shelf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.android.resources.Keyboard
import com.android.resources.Navigation
import com.android.resources.ScreenOrientation
import com.android.resources.ScreenRatio
import com.android.resources.ScreenSize
import com.android.resources.TouchScreen
import com.android.resources.UiMode
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.IndexStatus
import io.github.explorew.firetvhome.InputMode
import io.github.explorew.firetvhome.SearchState
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.art.ArtEntry
import io.github.explorew.firetvhome.art.TmdbImage
import io.github.explorew.firetvhome.art.TmdbRef
import io.github.explorew.firetvhome.art.tmdbImageUrl
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.emby.EmbyClientApp
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.VideoPlayer
import io.github.explorew.firetvhome.emby.UserData
import io.github.explorew.firetvhome.emby.Playable
import io.github.explorew.firetvhome.emby.Version
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import io.github.explorew.firetvhome.setup.PhoneSearchServer
import io.github.explorew.firetvhome.setup.PhoneSetupServer
import io.github.explorew.firetvhome.setup.PushSetupServer
import io.github.explorew.firetvhome.setup.TmdbSetupServer
import io.github.explorew.firetvhome.core.QueueEntry
import io.github.explorew.firetvhome.push.PushRepository
import io.github.explorew.firetvhome.update.UpdateInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Renders every screen and state at Fire TV's 1080p/xhdpi configuration with original
 * sample artwork. CI publishes the images to the `screenshots` branch for design review.
 */
class WalkthroughTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenHeight = 1080,
            screenWidth = 1920,
            xdpi = 320,
            ydpi = 320,
            orientation = ScreenOrientation.LANDSCAPE,
            uiMode = UiMode.TELEVISION,
            density = Density.XHIGH,
            ratio = ScreenRatio.LONG,
            size = ScreenSize.XLARGE,
            keyboard = Keyboard.NOKEY,
            touchScreen = TouchScreen.NOTOUCH,
            navigation = Navigation.DPAD,
            softButtons = false,
        ),
        theme = "android:Theme.Material.NoActionBar",
        maxPercentDifference = 1.0,
    )

    // ---- home ---------------------------------------------------------------------------

    @Test
    fun home01ContinueWatching() = home("01_home_continue_watching", library, focus = "item:e1")

    @Test
    fun home02Movie() = home("02_home_movie_selected", library, focus = "item:m1")

    @Test
    fun home55YearAndGenres() {
        val show = resume.first().copy(year = 2026, genres = listOf("悬疑", "剧情"))
        val state = library.copy(rows = library.rows.map { row ->
            if (row.kind == RowKind.RESUME) row.copy(items = listOf(show) + row.items.drop(1)) else row
        })
        home("55_year_and_genres", state, focus = "item:e1")
    }

    @Test
    fun home03Recommended() = home("03_home_recommended", library, focus = "item:r3", scroll = 2)

    @Test
    fun home56Premieres() = home("56_premieres", library, focus = "item:premiere", scroll = 3)

    /** A short queue above the wide row must stay clipped when the second row aligns. */
    @Test
    fun home54ContinueAfterQueue() =
        home("54_continue_after_queue", queued, focus = "item:e1", scroll = 1)

    @Test
    fun home48NoBackdrop() = home("48_episode_still", library, focus = "item:e3")

    @Test
    fun home49PosterOnly() = home("49_poster_only", library, focus = "item:r1", scroll = 2)

    @Test
    fun home50BackdropsOff() = home("50_backdrops_off", library.copy(showBackdrops = false), focus = "item:e1")

    @Test
    fun home51DifferentContinueArt() {
        // Reuse the sample skyline for the cover. Keep its episode off screen.
        val state = library.copy(rows = library.rows.map {
            if (it.kind == RowKind.NEXT_UP) it.copy(items = it.items.drop(1)) else it
        })
        withAlternateArt(resume[1]) {
            home("51_distinct_continue_art", state, focus = "item:m1")
        }
    }

    @Test
    fun home52OnlyOneStill() {
        val movie = recommended[2].withUserData { it.copy(playedPercentage = 50.0) }
        val state = library.copy(rows = library.rows.map {
            if (it.kind == RowKind.RESUME) it.copy(items = listOf(resume.first(), movie, resume.last())) else it
        })
        home("52_single_still", state, focus = "item:r3")
    }

    @Test
    fun home53LongConcertTitle() {
        val concert = latest[5].copy(
            name = "BLUE HOUR 10周年巡回演唱会",
            genres = listOf("音乐", "现场"),
            overview = "从第一场小型演出到这次巡演的最后一站，熟悉的旋律再次响起。",
            userData = UserData(playedPercentage = 37.0),
        )
        val state = library.copy(rows = library.rows.map {
            if (it.kind == RowKind.RESUME) it.copy(items = listOf(concert, resume[1], resume[0])) else it
        })
        withAlternateArt(resume[1]) {
            home("53_concert_cover", state, focus = "item:l6")
        }
    }

    @Test
    fun continueCardsUseShowCoversAndNeverFallBackToEpisodeStills() {
        val movie = resume[1]
        assertNull(TmdbArt.cardUrl(movie, 448))
        assertEquals("art://poster/m1", continuePosterUrl(movie, 252, FakeActions))
        withAlternateArt(movie) {
            assertEquals(tmdbImageUrl("/skyline.jpg", 448), TmdbArt.cardUrl(movie, 448))
            assertEquals(tmdbImageUrl("/tracks.jpg", 1920, 1920), backdropSources(movie, BackdropSize.FULL_HD, FakeActions).first().url)
            val episode = resume.first().copy(seriesId = movie.id, imageTags = mapOf("Primary" to "still"))
            assertEquals(TmdbArt.cardUrl(movie, 448), TmdbArt.cardUrl(episode, 448))
            assertEquals("art://poster/e1", continuePosterUrl(episode, 252, FakeActions))
            assertNull(continuePosterUrl(episode.copy(seriesPrimaryImageTag = null), 252, FakeActions))
            assertNull(continuePosterUrl(episode.copy(seriesId = null), 252, FakeActions))
        }
    }

    private fun withAlternateArt(movie: EmbyItem, test: () -> Unit) {
        val key = artKey(movie)
        val entry = ArtEntry.fromImages(
            1, TmdbRef(TmdbRef.Kind.MOVIE, 1),
            listOf(
                TmdbImage(path = "/tracks.jpg", width = 1920, height = 1080),
                TmdbImage(path = "/skyline.jpg", width = 1280, height = 720, language = "zh"),
            ),
        )!!
        val prior = TmdbArt.found.put(key, entry)
        try {
            test()
        } finally {
            if (prior == null) TmdbArt.found.remove(key) else TmdbArt.found[key] = prior
        }
    }

    @Test
    fun backdropOrderAndFallbacks() {
        val full = BackdropSize.FULL_HD
        val hd = BackdropSize.HD
        val movie = recommended[2]
        val candidates = backdropSources(movie, full, FakeActions) { _, width -> "tmdb/$width" }
        // The fake Thumb delegates to Backdrop for this item. Only try it once.
        assertEquals(
            listOf(
                BackdropSource("tmdb/1920", full),
                BackdropSource("tmdb/1280", full),
                BackdropSource("art://backdrop/r3", full),
                BackdropSource("art://poster/r3", hd, colorField = true),
            ),
            candidates,
        )
        assertEquals(1, backdropSources(movie, full, FakeActions) { _, _ -> "tmdb/1280" }.count { it.url.startsWith("tmdb/") })
        assertEquals("art://thumb/e3", backdropSources(nextUp.first(), hd, FakeActions).first().url)
        assertEquals(emptyList<BackdropSource>(), backdropSources(movie.copy(id = "none"), full, FakeActions))
    }

    @Test
    fun home04Apps() = home("04_home_apps_row", library, focus = "app:media", scroll = 4)

    @Test
    fun home45UnpinnedApp() = home("45_unpinned_app", library, focus = "app:music", scroll = 4)

    @Test
    fun home05FirstRun() = home("05_first_run", HomeState(loggedIn = false, apps = apps, appsLoaded = true), focus = "action:phone")

    @Test
    fun home06Loading() = home(
        "06_loading",
        HomeState(loggedIn = true, userName = "小王", serverLabel = "emby.example.com", loadingRows = true, apps = apps, appsLoaded = true),
    )

    @Test
    fun home07Error() = home(
        "07_server_unreachable",
        HomeState(
            loggedIn = true,
            userName = "小王",
            serverLabel = "emby.example.com",
            rowsError = "服务器响应超时",
            apps = apps,
            appsLoaded = true,
        ),
        focus = "action:retry",
    )

    @Test
    fun home14Favorites() = home("14_favorites_row", library, focus = "item:fav-r6", scroll = 1)

    /** Returning to a refreshed row after its previously focused movie was removed. */
    @Test
    fun home18AfterRefresh() = home(
        "18_home_after_refresh",
        library.copy(rows = library.rows.map { row ->
            if (row.kind == RowKind.RECOMMENDED) row.copy(items = row.items.filterNot { it.id == "r3" }) else row
        }),
        focus = "item:r4",
        scroll = 2,
    )

    @Test
    fun home15MediaMenu() = home("15_long_press_menu", library, focus = "menu:open", scroll = 2, menu = "item:r3")

    @Test
    fun home16EpisodeMenu() = home("16_long_press_episode", library, focus = "menu:open", menu = "item:e1")

    @Test
    fun playerVersions() = snap("71_player_versions", focus = "menu:version0", menu = "player") {
        HomeScreen(state = library, actions = FakeActions, onOpenSettings = {}, onOpenSearch = {},
            onPhoneLogin = {}, onManualLogin = {})
        fun sample(w: Int, h: Int, kind: String, size: Long, rate: Int) =
            io.github.explorew.firetvhome.emby.Version(kotlinx.serialization.json.Json.parseToJsonElement("""
                {"Container":"mkv","Size":$size,"Bitrate":$rate,"MediaStreams":[
                {"Type":"Video","Width":$w,"Height":$h,"ExtendedVideoType":"$kind","Codec":"hevc"}]}
            """) as kotlinx.serialization.json.JsonObject)
        VersionMenu("极昼", listOf(
            sample(3840, 1608, "DolbyVision", 26_820_000_000, 22_500_000),
            sample(3840, 1608, "Hdr10", 15_700_000_000, 14_550_000),
            sample(1920, 804, "None", 7_550_000_000, 6_620_000),
        ), {}) {}
    }

    @Test
    fun playerTargets() = snap("72_player_targets", focus = "menu:VIMU-resume", menu = "player") {
        HomeScreen(state = library, actions = FakeActions, onOpenSettings = {}, onOpenSearch = {},
            onPhoneLogin = {}, onManualLogin = {})
        val selected = io.github.explorew.firetvhome.emby.Version(kotlinx.serialization.json.Json.parseToJsonElement("""
            {"Container":"mkv","Size":26820000000,"Bitrate":22500000,"MediaStreams":[
            {"Type":"Video","Width":3840,"Height":1608,"ExtendedVideoType":"DolbyVision","Codec":"hevc"},
            {"Type":"Audio","Codec":"truehd","Channels":8},
            {"Type":"Subtitle","Index":3,"IsExternal":true,"Language":"chi","Codec":"srt"}]}
        """) as kotlinx.serialization.json.JsonObject)
        PlayerMenu("极昼", selected, 418000, true, {}, {}, {}, {}) {}
    }

    private fun detailShot(
        name: String, item: EmbyItem, focus: String = "detail:play",
        panel: Panel? = null, ms: Int = 2_362_000, showArt: Boolean = true, player: VideoPlayer = VideoPlayer.VIMU,
    ) = snap(name, focus) {
        val state = androidx.compose.runtime.remember {
            fun source(key: String, w: Int, h: Int, format: String, size: Long, rate: Int) =
                Version(Json.parseToJsonElement("""
                    {"Id":"$key","Container":"mkv","Size":$size,"Bitrate":$rate,"MediaStreams":[
                    {"Type":"Video","Width":$w,"Height":$h,"ExtendedVideoType":"$format","Codec":"hevc"},
                    {"Type":"Audio","Language":"yue","Channels":6,"Codec":"dts"},
                    {"Type":"Subtitle","Index":1,"IsExternal":true,"Language":"chi","Title":"简体","Codec":"srt"},
                    {"Type":"Subtitle","Index":2,"IsExternal":true,"Language":"eng","Codec":"srt"},
                    {"Type":"Subtitle","Index":3,"Language":"chi","Codec":"ass"}]}
                """).jsonObject)
            val versions = listOf(
                source("a", 3840, 1608, "DolbyVision", 87_610_000_000, 80_360_000),
                source("b", 3840, 1608, "Hdr10", 37_370_000_000, 34_280_000),
                source("c", 1920, 804, "None", 11_130_000_000, 10_210_000),
            )
            DetailState(item).apply {
                selectPlayer(player)
                loaded(Playable("", "", item.id, versions, ms))
                if (panel != null) open(panel)
                if (panel == Panel.EPISODES) {
                    season = EmbyItem("season", type = "Season", episodeNumber = 2)
                    seasons = listOf(season!!)
                    episodes = listOf(Companion.resume[2], nextUp[1], item, nextUp[0]).mapIndexed { i, e ->
                        e.copy(episodeNumber = i + 3, seasonNumber = 2, seriesName = item.displayTitle)
                    }
                }
            }
        }
        DetailScreen(state, FakeActions, showArt, {}) {}
    }

    @Test fun fallbackMovie() = detailShot("85_fallback_movie", resume[1], player = VideoPlayer.KODI)
    @Test fun fallbackSeries() = detailShot("86_fallback_series", resume[0], player = VideoPlayer.KODI)
    @Test fun fallbackMenu() = home("87_fallback_menu", queued, focus = "menu:details", menu = "item:q-r4")
    @Test fun detailMovie() = detailShot("73_detail_movie", resume[1])
    @Test fun detailSeries() = detailShot("74_detail_series", resume[0], ms = 1_210_000)
    @Test fun detailVersions() = detailShot("75_versions", resume[1], "detail:row0", Panel.VERSION)
    @Test fun detailEpisodes() = detailShot("76_episodes", resume[0], "detail:row3", Panel.EPISODES)
    @Test fun detailSubtitles() = detailShot("77_subtitles", resume[1], "detail:row1", Panel.SUBTITLE)
    @Test fun detailFresh() = detailShot("78_detail_fresh", resume[2], ms = 0)
    @Test fun detailOptions() = detailShot("79_options", resume[0], "detail:row0", Panel.OPTIONS)
    @Test fun detailLong() = detailShot("80_detail_long", resume[1].copy(
        id = "test", name = "极昼之下的雪山与海洋：一场穿越极地的漫长旅行"),
        ms = 6_052_806, showArt = false)
    @Test fun detailVersionFocus() = detailShot("81_detail_focus", resume[1], "detail:VERSION")

    @Test fun detailKodiShortcut() = home("83_detail_kodi", library, focus = "menu:kodi", menu = "item:m1")
    @Test fun detailCrowdedMenu() = home("84_detail_pushed_menu", queued, focus = "menu:kodi", menu = "item:q-r4")
    @Test fun detailNewMovie() = detailShot("82_detail_start", resume[1], ms = 0)

    @Test
    fun home17AppMenu() = home("17_long_press_app", library, focus = "menu:open", scroll = 4, menu = "app:video")

    /** 接着看 with titles that have only a poster, and one with no artwork at all. */
    @Test
    fun home40PosterFallback() = home("40_home_poster_fallback", posterFallback, focus = "item:l3")

    @Test
    fun home41PosterFallbackMenu() = home("41_poster_fallback_menu", posterFallback, focus = "menu:open", menu = "item:l3")

    private val posterFallback
        get() = library.copy(
            rows = listOf(
                MediaRow(
                    RowKind.RESUME,
                    "继续观看",
                    listOf(
                        latest[2].withUserData { it.copy(playedPercentage = 35.0) },
                        movie("n1", "长夜将尽", 2025, 7.1, listOf("剧情"), "这部片子在 Emby 里一张图都没有。")
                            .withUserData { it.copy(playedPercentage = 12.0) },
                    ) + resume,
                ),
            ) + library.rows.drop(2),
        )

    @Test
    fun home08Update() = home("08_update_available", library.copy(update = UpdateInfo(9, "v0.1.9", "", 1)), focus = "item:r3")

    // ---- other screens --------------------------------------------------------------------

    @Test
    fun settings09Top() = snap("09_settings", focus = "setting:账号") {
        SettingsScreen(library, settingsUi, NoSettings, {}, {}, {})
    }

    @Test
    fun settings10HomeButton() = snap("10_settings_home_button", focus = "setting:takeover", scroll = 8) {
        val restricted = settingsUi.copy(
            serviceEnabled = false,
            serviceRunning = false,
            restricted = true,
            restrictedCommand = "adb shell appops set io.github.explorew.firetvhome ACCESS_RESTRICTED_SETTINGS allow",
        )
        SettingsScreen(library, restricted, NoSettings, {}, {}, {})
    }

    @Test
    fun settings43DirectHome() = snap("43_direct_home", focus = "setting:directHome", scroll = 9) {
        SettingsScreen(library, settingsUi, NoSettings, {}, {}, {})
    }

    @Test
    fun settings44DirectHomeOn() = snap("44_direct_home_on", focus = "setting:directHome", scroll = 9) {
        val direct = settingsUi.copy(directOn = true, directActive = true)
        SettingsScreen(library, direct, NoSettings, {}, {}, {})
    }

    @Test
    fun login11Phone() = snap("11_phone_login") {
        PhoneLoginScreen(0, { _, _, _ -> null }, {}, {}, previewUrl = "http://192.168.1.23:8765/?t=k7m2qx9p4hw3")
    }

    @Test
    fun login12Manual() = snap("12_manual_login", focus = "field:服务器地址") {
        ManualLoginScreen({ _, _, _ -> null }, {}, {})
    }

    // ---- push (待看) ----------------------------------------------------------------------

    @Test
    fun push23QueueRow() = home("23_home_queue_row", queued, focus = "item:queue:q1")

    @Test
    fun push24QueueMenu() = home("24_queue_link_menu", queued, focus = "menu:open", menu = "item:queue:q2")

    @Test
    fun push25QueuedLibraryMenu() = home("25_queue_library_menu", queued, focus = "menu:unqueue", menu = "item:q-l6")

    @Test
    fun push26Settings() = snap("26_settings_push", focus = "setting:push", scroll = 6) {
        val paired = settingsUi.copy(push = PushStatus(paired = true, host = "home-hub.example.workers.dev", lastSyncAt = INDEX_TIME))
        SettingsScreen(library, paired, NoSettings, {}, {}, {})
    }

    @Test
    fun push27Pair() = snap("27_push_pairing") {
        PushSetupScreen(PushStatus(paired = false), 0, { null }, {}, {}, previewUrl = "http://192.168.1.23:8767/?t=k7m2qx9p4hw3")
    }

    @Test
    fun push28Status() = snap("28_push_status") {
        PushSetupScreen(
            PushStatus(paired = true, host = "home-hub.example.workers.dev", lastSyncAt = INDEX_TIME - 120_000, queued = 4),
            0, { null }, {}, {},
            now = INDEX_TIME,
        )
    }

    @Test
    fun push29StatusError() = snap("29_push_status_error") {
        PushSetupScreen(
            PushStatus(paired = true, host = "home-hub.example.workers.dev", lastSyncAt = INDEX_TIME - 7_200_000, lastError = "密钥不对，或者已经被作废"),
            0, { null }, {}, {},
            now = INDEX_TIME,
        )
    }

    // ---- TMDb art -------------------------------------------------------------------------

    @Test
    fun settings46RowFocus() = snap("46_row_focus", focus = "setting:rowFocus", scroll = 12) {
        SettingsScreen(library, settingsUi, NoSettings, {}, {}, {})
    }

    @Test
    fun settings47RememberRow() = snap("47_remember_row", focus = "setting:rowFocus", scroll = 12) {
        SettingsScreen(library.copy(rememberRowFocus = true), settingsUi, NoSettings, {}, {}, {})
    }

    @Test
    fun tmdb42Settings() = snap("42_settings_tmdb", focus = "setting:tmdb", scroll = 13) {
        SettingsScreen(library, settingsUi.copy(tmdb = TmdbUi(hasKey = true, enabled = true, kept = 37)), NoSettings, {}, {}, {})
    }

    @Test
    fun tmdb43Key() = snap("43_tmdb_key") {
        TmdbScreen(TmdbUi(), 0, { null }, {}, {}, {}, previewUrl = "http://192.168.1.23:8768/?t=k7m2qx9p4hw3")
    }

    @Test
    fun tmdb44Status() = snap("44_tmdb_status", focus = "tmdb:toggle") {
        TmdbScreen(TmdbUi(hasKey = true, enabled = true, kept = 37), 0, { null }, {}, {}, {})
    }

    @Test
    fun tmdbDisabled() = snap("tmdb_disabled", focus = "tmdb:toggle") {
        TmdbScreen(TmdbUi(hasKey = true), 0, { null }, {}, {}, {})
    }

    @Test
    fun tmdb45Rejected() = snap("45_tmdb_rejected", focus = "tmdb:new") {
        TmdbScreen(TmdbUi(hasKey = true, enabled = true, rejected = true, kept = 37), 0, { null }, {}, {}, {})
    }

    // ---- search ---------------------------------------------------------------------------

    @Test
    fun search18Start() = snap("18_search_start", focus = "key:S") {
        SearchScreen(
            SearchState(recent = listOf("shzj", "午夜", "tdk"), index = IndexStatus.Ready(12_345, INDEX_TIME)),
            NoSearch, FakeActions, null, {},
        )
    }

    @Test
    fun search19Initials() = snap("19_search_initials", focus = "item:l4") {
        SearchScreen(
            SearchState(query = "s", results = listOf(latest[3], recommended[8]), index = IndexStatus.Ready(12_345, INDEX_TIME)),
            NoSearch, FakeActions, null, {},
        )
    }

    @Test
    fun search20Phone() = snap("20_search_phone", focus = "item:l5") {
        SearchScreen(
            SearchState(
                query = "夜",
                mode = InputMode.PHONE,
                results = listOf(latest[4], latest[1], recommended[2]),
                people = listOf(
                    EmbyItem(id = "p1", name = "叶知秋", type = "Person"),
                    EmbyItem(id = "p2", name = "林夜白", type = "Person"),
                ),
                index = IndexStatus.Ready(12_345, INDEX_TIME),
            ),
            NoSearch, FakeActions, "http://192.168.1.23:8766/?t=k7m2qx9p4hw3", {},
        )
    }

    @Test
    fun search21Person() = snap("21_search_person", focus = "item:r7") {
        SearchScreen(
            SearchState(
                query = "林",
                mode = InputMode.PHONE,
                person = EmbyItem(id = "p2", name = "林夜白", type = "Person"),
                personTitles = listOf(recommended[6], recommended[0], latest[3], recommended[8], latest[6]),
                index = IndexStatus.Ready(12_345, INDEX_TIME),
            ),
            NoSearch, FakeActions, "http://192.168.1.23:8766/?t=k7m2qx9p4hw3", {},
        )
    }

    @Test
    fun search22NoResults() = snap("22_search_no_results", focus = "key:Q") {
        SearchScreen(
            SearchState(query = "zqx", index = IndexStatus.Ready(12_345, INDEX_TIME)),
            NoSearch, FakeActions, null, {},
        )
    }

    /** Not a screenshot: writes the phone-side login page so CI can render it in a browser. */
    @Test
    fun phoneWebPage() {
        val server = PhoneSetupServer { _, _, _ -> null }
        val dir = File("build/phone-preview").apply { mkdirs() }
        File(dir, "phone_form.html").writeText(server.formPage())
        File(dir, "phone_error.html").writeText(server.formPage("用户名或密码不对", "https://emby.example.com", "xiaowang"))
        File(dir, "phone_done.html").writeText(server.donePage())
        File(dir, "phone_search.html").writeText(PhoneSearchServer { }.inputPage())
        val push = PushSetupServer { null }
        File(dir, "push_form.html").writeText(push.formPage())
        File(dir, "push_error.html").writeText(push.formPage("密钥不对，或者已经被作废"))
        File(dir, "push_done.html").writeText(push.donePage())
        val tmdb = TmdbSetupServer { null }
        File(dir, "tmdb_form.html").writeText(tmdb.formPage())
        File(dir, "tmdb_error.html").writeText(tmdb.formPage("TMDb 不接受这个密钥。复制的时候是不是少了一段？"))
        File(dir, "tmdb_done.html").writeText(tmdb.donePage())
    }

    // ---- helpers --------------------------------------------------------------------------

    @Test
    fun discoveryEntry() = home("57_discovery_entry", library, focus = "top:discovery")

    @Test
    fun discoveryGrid() = snap("58_discovery", focus = "item:r3") {
        DiscoverySample(recommended + latest)
    }

    @Test
    fun discoveryPicker() = snap("59_discovery_picker", focus = "board:source", menu = "boards") {
        DiscoverySample(recommended + latest)
    }

    @Test
    fun discoveryHomeButton() = snap("64_discovery_home", focus = "board:home") {
        DiscoverySample(recommended)
    }

    @Test
    fun discoveryBoardButton() = snap("65_discovery_board", focus = "board") {
        DiscoverySample(recommended)
    }

    @Test
    fun discoveryMarks() = snap("66_discovery_marks", focus = "item:r3") {
        DiscoverySample(recommended.map { item ->
            if (item.id in setOf("r2", "r6")) item.withUserData { it.copy(played = true) } else item
        })
    }

    @Test
    fun discoveryFocusedMarks() = snap("67_discovery_focused_marks", focus = "item:r6") {
        DiscoverySample(recommended.map { item ->
            if (item.id in setOf("r1", "r4", "r6")) item.withUserData { it.copy(played = true) } else item
        })
    }

    @Test
    fun discoveryFavoriteFocus() = snap("68_discovery_favorite_focus", focus = "item:r4") {
        // Show all four combinations in each row, including a focused, heart-only cover.
        DiscoverySample(recommended.mapIndexed { index, item ->
            item.withUserData { data ->
                data.copy(played = index % 4 in 1..2, isFavorite = index % 4 >= 2)
            }
        })
    }

    @Test
    fun discoveryEnd() = snap("60_discovery_end", focus = "item:r9") {
        DiscoverySample(recommended.dropLast(1) + recommended.last().copy(
            name = "一个很长的电影标题与它的特别放映版本",
            overview = "出发前的最后一夜，她决定回到小时候住过的房子。推开门才发现，那个十年前消失的房间还在原来的地方。".repeat(2),
        ))
    }

    @Test
    fun discoveryEmpty() = snap("61_discovery_empty") { DiscoverySample(emptyList()) }

    @Test
    fun discoveryShortSynopsis() = snap("62_discovery_short", focus = "item:r3") {
        DiscoverySample(recommended.map {
            if (it.id == "r3") it.copy(overview = "极昼下的小镇，一封迟来的信。") else it
        })
    }

    @Test
    fun discoveryOffline() = snap("63_discovery_douban", focus = "board:ANIMATION", menu = "boards") {
        val entries = recommended.mapIndexed { i, item -> DiscoveryEntry(item, i + 1) }
        DiscoveryScreen(Selection(MovieSource.DOUBAN, DiscoveryBoard.ROMANCE), Shelf(entries),
            true, FakeActions, {}, {}, {}, dates = mapOf(MovieSource.DOUBAN to "2026-03-21"))
    }

    @Test
    fun discoveryImdb() = snap("69_discovery_imdb", focus = "board:source", menu = "boards") {
        val entries = recommended.mapIndexed { i, item -> DiscoveryEntry(item, i + 1) }
        DiscoveryScreen(Selection(MovieSource.IMDB), Shelf(entries),
            true, FakeActions, {}, {}, {}, dates = mapOf(MovieSource.IMDB to "2025-08-20"))
    }

    @Test
    fun discoveryAllFocus() = snap("70_discovery_all", focus = "board:MOVIES", menu = "boards") {
        // Same committed shelf as discoveryOffline, with focus moved from Animation to All.
        val entries = recommended.mapIndexed { i, item -> DiscoveryEntry(item, i + 1) }
        DiscoveryScreen(Selection(MovieSource.DOUBAN, DiscoveryBoard.ROMANCE), Shelf(entries),
            true, FakeActions, {}, {}, {}, dates = mapOf(MovieSource.DOUBAN to "2026-03-21"))
    }

    @Composable
    private fun DiscoverySample(items: List<EmbyItem>) {
        val entries = items.mapIndexed { i, item -> DiscoveryEntry(item, i + 1, 9.0 - i * .08) }
        DiscoveryScreen(Selection(), Shelf(entries), true, FakeActions, {}, {}, {})
    }

    private fun home(name: String, state: HomeState, focus: String? = null, scroll: Int = 0, menu: String? = null) =
        snap(name, focus, scroll, menu) {
        HomeScreen(state = state, actions = FakeActions, onOpenSettings = {}, onOpenSearch = {}, onPhoneLogin = {}, onManualLogin = {})
    }

    private fun snap(name: String, focus: String? = null, scroll: Int = 0, menu: String? = null, content: @Composable () -> Unit) {
        paparazzi.snapshot(name) {
            CompositionLocalProvider(
                LocalPreviewImages provides images,
                LocalPreviewFocus provides focus,
                LocalPreviewScroll provides scroll,
                LocalPreviewMenu provides menu,
            ) {
                FireTvHomeTheme { content() }
            }
        }
    }

    internal object FakeActions : HomeActions {
        private fun art(kind: String, id: String) = "art://$kind/${id.removePrefix("fav-").removePrefix("q-")}".takeIf { it in images }
        override fun posterUrl(item: EmbyItem, heightPx: Int) = art("poster", item.id)
        override fun thumbUrl(item: EmbyItem, widthPx: Int) = art("thumb", item.id) ?: art("backdrop", item.id)
        override fun backdropUrl(item: EmbyItem, widthPx: Int) = art("backdrop", item.id)
        override fun logoUrl(item: EmbyItem, heightPx: Int) = art("logo", item.id)
        override fun openItem(item: EmbyItem, position: io.github.explorew.firetvhome.core.BrowsePosition?) = true
        override fun openApp(app: AppEntry) = true
        override fun openSystemSettings() = true
        override fun isPinned(packageName: String) = packageName == "media" || packageName == "video"
        override fun togglePin(packageName: String) = Unit
        override fun retry() = Unit
        override fun installUpdate() = Unit
        override fun setFavorite(item: EmbyItem, favorite: Boolean) = Unit
        override fun setPlayed(item: EmbyItem, played: Boolean) = Unit
        override fun dismiss(item: EmbyItem) = Unit
        override fun removeFromQueue(item: EmbyItem) = Unit
        override suspend fun libraryItems(ids: List<String>) = emptyList<EmbyItem>()
        override fun openSeries(item: EmbyItem) = true
        override fun openAppInfo(app: AppEntry) = true
        override fun uninstall(app: AppEntry) = true
        override val messages: Flow<String> = emptyFlow()
    }

    private object NoSearch : SearchActions {
        override fun type(char: Char) = Unit
        override fun backspace() = Unit
        override fun clear() = Unit
        override fun setQuery(text: String) = Unit
        override fun setMode(mode: InputMode) = Unit
        override fun openPerson(person: EmbyItem) = Unit
        override fun closePerson() = Unit
        override fun resultOpened() = Unit
        override fun retryIndex() = Unit
    }

    private object NoSettings : SettingsActions {
        override fun logout() = Unit
        override fun refreshRecommendations() = Unit
        override fun cycleClient() = Unit
        override fun enableRedirect() = Unit
        override fun toggleRedirect() = Unit
        override fun toggleDirectHome() = Unit
        override fun openAmazonHome() = Unit
        override fun setBackdrops(on: Boolean) = Unit
        override fun setRememberRowFocus(on: Boolean) = Unit
        override fun checkUpdate() = Unit
        override fun installUpdate() = Unit
        override fun clearCrash() = Unit
    }

    private companion object {
        const val INDEX_TIME = 1_765_900_800_000L

        fun load(name: String): ImageBitmap? =
            WalkthroughTest::class.java.classLoader!!.getResourceAsStream("art/$name.png")?.use {
                BitmapFactory.decodeStream(it)?.asImageBitmap()
            }

        val images: Map<String, ImageBitmap> by lazy {
            val out = HashMap<String, ImageBitmap>()
            val posters = (1..9).map { "r$it" } + (1..8).map { "l$it" }
            posters.forEach { id -> load("poster_$id")?.let { out["art://poster/$id"] = it } }
            listOf("e1", "m1", "e2", "r3", "r6").forEach { id -> load("backdrop_$id")?.let { out["art://backdrop/$id"] = it } }
            listOf("e1", "m1", "e2", "e3", "e4").forEach { id -> load("thumb_$id")?.let { out["art://thumb/$id"] = it } }
            out[tmdbImageUrl("/tracks.jpg", 1920, 1920)] = out.getValue("art://backdrop/m1")
            listOf("e1", "m1", "r3", "r6").forEach { id -> load("logo_$id")?.let { out["art://logo/$id"] = it } }
            listOf("e4", "e3", "e2", "e1", "m1").forEachIndexed { i, id ->
                out["art://poster/$id"] = out.getValue("art://poster/l${i + 1}")
            }
            out["art://poster/premiere"] = out.getValue("art://poster/l4")
            out["art://backdrop/premiere"] = out.getValue("art://backdrop/e1")
            val cover = out.getValue("art://thumb/e3").asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
            val logo = out.getValue("art://logo/m1").asAndroidBitmap()
            Canvas(cover).drawBitmap(logo, Rect(0, 0, 440, 180), Rect(96, 74, 360, 182), Paint(Paint.FILTER_BITMAP_FLAG))
            out[tmdbImageUrl("/skyline.jpg", 448)] = cover.asImageBitmap()
            out
        }

        fun banner(name: String) = load("banner_$name")

        // Lazy: bitmaps can only be decoded once Paparazzi has loaded its native renderer.
        val apps by lazy {
            listOf(
                AppEntry("media", "影音中心", banner("media"), null),
                AppEntry("video", "视频站", banner("video"), null),
                AppEntry("music", "音乐", banner("music"), null),
                AppEntry("send", "文件快传", banner("send"), null),
                AppEntry("down", "下载器", banner("down"), null),
                AppEntry("web", "浏览器", banner("web"), null),
            )
        }

        fun movie(id: String, name: String, year: Int, rating: Double, genres: List<String>, overview: String, minutes: Int = 112) =
            EmbyItem(
                id = id,
                name = name,
                type = "Movie",
                year = year,
                rating = rating,
                genres = genres,
                overview = overview,
                runTimeTicks = minutes * 600_000_000L,
                officialRating = "PG-13",
            )

        fun episode(
            id: String,
            series: String,
            season: Int,
            episode: Int,
            name: String,
            overview: String,
            progress: Double? = null,
        ) = EmbyItem(
            id = id,
            name = name,
            type = "Episode",
            seriesId = "show-$id",
            seriesPrimaryImageTag = "poster",
            seriesName = series,
            seasonNumber = season,
            episodeNumber = episode,
            overview = overview,
            rating = 8.6,
            genres = listOf("剧情", "冒险"),
            runTimeTicks = 48 * 600_000_000L,
            userData = progress?.let { UserData(playedPercentage = it) },
        )

        val resume = listOf(
            episode(
                "e1", "山海之间", 2, 5, "雾中的渡口",
                "雾封住了渡口，阿远不得不在老船夫家借宿一晚。那一夜，他第一次听说了关于山那边的故事。",
                progress = 42.0,
            ),
            movie(
                "m1", "午夜列车", 2021, 7.8, listOf("悬疑", "剧情"),
                "一列深夜开出的火车上，七个素不相识的乘客发现彼此的过去紧紧相连，而列车不会在天亮前停下。",
            ).copy(userData = UserData(playedPercentage = 63.0)),
            episode("e2", "星际旅人", 1, 3, "回声", "信号在第七天传了回来，只是声音来自三年前的自己。", progress = 76.0),
        )

        val nextUp = listOf(
            episode("e3", "城市夜行", 3, 1, "新的开始", "新的一季从一场暴雨开始。"),
            episode("e4", "厨房里的人", 1, 8, "最后一道菜", "比赛进入最后一轮，每个人只剩一次机会。"),
        )

        private val recTitles = listOf("远方来信", "风起时", "白夜", "海边的夏天", "无声的证人", "第十一个房间", "归途", "灯塔", "沙丘之上")
        private val recGenres = listOf(
            listOf("剧情"), listOf("爱情", "剧情"), listOf("悬疑", "惊悚"), listOf("家庭"), listOf("犯罪", "悬疑"),
            listOf("科幻", "惊悚"), listOf("公路", "剧情"), listOf("奇幻"), listOf("冒险"),
        )
        val recommended get() = recTitlesItems.map { if (it.id in setOf("r1", "r6", "r8")) it.withUserData { u -> u.copy(isFavorite = true) } else it }

        private val recTitlesItems = recTitles.mapIndexed { i, title ->
            movie(
                "r${i + 1}", title, 2014 + i, 7.1 + (i % 4) * 0.4, recGenres[i],
                if (i == 2) {
                    "极昼的小镇上，太阳整整一个月没有落下。一位刚来报到的警察发现，镇上每个人都在隐瞒同一件事。"
                } else {
                    "一段示例简介，用来展示两行以内的排版效果。"
                },
                minutes = 96 + i * 7,
            )
        }

        val favorites get() = listOf(recommended[5], latest[1], recommended[7], latest[5], recommended[0], latest[3])
            .map { it.copy(id = "fav-" + it.id).withUserData { u -> u.copy(isFavorite = true) } }

        private val latestTitles = listOf("厨房里的人", "城市夜行", "星际旅人", "山海之间", "午夜列车", "蓝色时刻", "林中小屋", "潮汐")
        val latest = latestTitles.mapIndexed { i, title ->
            movie("l${i + 1}", title, 2024, 7.5, listOf("剧情"), "最近加入片库。")
        }

        val library by lazy { libraryState() }

        /** A 待看 row: two pushes not in the library (one a video link) and two that matched. */
        val queued by lazy {
            fun entry(id: String, title: String, from: String, year: Int? = null, url: String? = null, note: String? = null) =
                QueueEntry(id = id, title = title, year = year, url = url, note = note, from = from, receivedAt = "2026-12-16T05:00:00.000Z")
            val items = listOf(
                PushRepository.placeholder(entry("q1", "冬天的信", "claude", year = 2019, note = "节奏慢但很美，适合周末晚上")),
                latest[5].copy(id = "q-l6"),
                PushRepository.placeholder(entry("q2", "十分钟看懂黑洞", "phone", url = "https://www.youtube.com/watch?v=example")),
                recommended[3].copy(id = "q-r4"),
            )
            library.copy(rows = listOf(MediaRow(RowKind.QUEUE, "待看", items, subtitle = "来自 Claude、iPhone")) + library.rows)
        }

        private fun libraryState() = HomeState(
            loggedIn = true,
            userName = "小王",
            serverLabel = "emby.example.com",
            rows = listOf(
                MediaRow(RowKind.RESUME, "继续观看", resume),
                MediaRow(RowKind.NEXT_UP, "接着看下一集", nextUp),
                MediaRow(RowKind.FAVORITES, "我的收藏", favorites),
                MediaRow(RowKind.RECOMMENDED, "为你推荐", recommended, subtitle = "因为你看过 《午夜列车》、《山海之间》"),
                MediaRow(RowKind.PREMIERES, "近期高分剧集", latest.mapIndexed { index, film ->
                    if (film.id == "l4") {
                        episode("premiere", film.name, 3, 1, "穿过峡谷", "冬天的第一场雪落在山口，阿远沿旧路重返渡口。").copy(year = 2026)
                    } else {
                        episode(film.id, film.name, if (index % 2 == 0) 1 else 2, 1, "新的开始", "一段示例简介。").copy(year = 2026)
                    }
                }),
            ),
            apps = apps,
            appsLoaded = true,
        )

        val settingsUi = SettingsUi(
            serviceEnabled = true,
            serviceRunning = true,
            canSelfEnable = true,
            redirectOn = true,
            directSupported = true,
            directOn = false,
            directActive = false,
            clients = listOf(EmbyClientApp("tv.emby.embyatv", "Emby")),
            chosenClient = null,
            crash = null,
            events = emptyList(),
            adbCommand = "adb shell \"pm grant io.github.explorew.firetvhome android.permission.WRITE_SECURE_SETTINGS; appops set io.github.explorew.firetvhome ACCESS_RESTRICTED_SETTINGS allow\"",
            systemLabel = "Fire TV · Fire OS 14 · Android 14 (API 34)",
        )
    }
}
