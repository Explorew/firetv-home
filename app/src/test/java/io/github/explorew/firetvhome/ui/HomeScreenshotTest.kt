package io.github.explorew.firetvhome.ui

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
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import org.junit.Rule
import org.junit.Test

/**
 * Renders the home screen at Fire TV's 1080p/xhdpi configuration with sample data.
 * CI records these and publishes them to the `screenshots` branch for review.
 */
class HomeScreenshotTest {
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
            keyboard = Keyboard.NOKEYS,
            touchScreen = TouchScreen.NOTOUCH,
            navigation = Navigation.DPAD,
            softButtons = false,
        ),
        theme = "android:Theme.Material.NoActionBar",
    )

    @Test
    fun homeWithLibrary() = snapshot(
        HomeState(
            loggedIn = true,
            userName = "小王",
            serverLabel = "emby.example.com",
            rows = sampleRows,
            apps = sampleApps,
            appsLoaded = true,
        ),
    )

    @Test
    fun homeFirstRun() = snapshot(HomeState(loggedIn = false, apps = sampleApps, appsLoaded = true))

    @Test
    fun homeServerUnreachable() = snapshot(
        HomeState(
            loggedIn = true,
            userName = "小王",
            serverLabel = "emby.example.com",
            rowsError = "连不上服务器：timeout",
            apps = sampleApps,
            appsLoaded = true,
        ),
    )

    @Test
    fun homeWithUpdate() = snapshot(
        HomeState(
            loggedIn = true,
            userName = "小王",
            rows = sampleRows.take(1),
            apps = sampleApps,
            appsLoaded = true,
            update = io.github.explorew.firetvhome.update.UpdateInfo(9, "v0.1.9", "https://example.com/a.apk", 1),
        ),
    )

    private fun snapshot(state: HomeState) {
        paparazzi.snapshot {
            FireTvHomeTheme {
                HomeScreen(
                    state = state,
                    actions = FakeActions,
                    onOpenSettings = {},
                    onPhoneLogin = {},
                    onManualLogin = {},
                )
            }
        }
    }

    private object FakeActions : HomeActions {
        override fun posterUrl(item: EmbyItem, heightPx: Int): String? = null
        override fun thumbUrl(item: EmbyItem, widthPx: Int): String? = null
        override fun backdropUrl(item: EmbyItem, widthPx: Int): String? = null
        override fun openItem(item: EmbyItem) = true
        override fun openApp(app: AppEntry) = true
        override fun openSystemSettings() = true
        override fun isPinned(packageName: String) = packageName == "com.example.emby"
        override fun togglePin(packageName: String) = Unit
        override fun retry() = Unit
        override fun installUpdate() = Unit
    }

    private companion object {
        fun movie(id: String, name: String, year: Int, rating: Double, genres: List<String>, overview: String) = EmbyItem(
            id = id,
            name = name,
            type = "Movie",
            year = year,
            rating = rating,
            genres = genres,
            overview = overview,
            runTimeTicks = 112L * 600_000_000L,
            officialRating = "PG-13",
        )

        fun episode(id: String, series: String, season: Int, episode: Int, name: String, progress: Double? = null) = EmbyItem(
            id = id,
            name = name,
            type = "Episode",
            seriesName = series,
            seasonNumber = season,
            episodeNumber = episode,
            overview = "第 $season 季第 $episode 集。一段用来测试排版的示例简介，长度大约两行，看看在电视上读起来是否舒服。",
            userData = progress?.let { UserData(playedPercentage = it) },
        )

        val sampleRows = listOf(
            MediaRow(
                RowKind.RESUME,
                "继续观看",
                listOf(
                    episode("e1", "山海之间", 2, 5, "雾中的渡口", progress = 42.0),
                    movie("m1", "午夜列车", 2021, 7.8, listOf("悬疑", "剧情"), "一列深夜开出的火车上，七个陌生人发现彼此的过去紧紧相连。"),
                    episode("e2", "星际旅人", 1, 3, "回声", progress = 76.0),
                ),
            ),
            MediaRow(
                RowKind.NEXT_UP,
                "接着看下一集",
                listOf(episode("e3", "城市夜行", 3, 1, "新的开始"), episode("e4", "厨房里的人", 1, 8, "最后一道菜")),
            ),
            MediaRow(
                RowKind.RECOMMENDED,
                "为你推荐",
                (1..9).map { i ->
                    movie("r$i", listOf("远方来信", "风起时", "白夜", "海底两万里", "无声的证人", "第十一个房间", "归途", "灯塔", "沙丘之上")[i - 1],
                        2010 + i, 6.5 + i * 0.2, listOf("冒险", "科幻"), "示例简介 $i")
                },
            ),
        )

        val sampleApps = listOf(
            AppEntry("com.example.emby", "Emby", null, null),
            AppEntry("com.example.bili", "哔哩哔哩", null, null),
            AppEntry("com.example.yt", "YouTube", null, null),
            AppEntry("com.example.files", "LocalSend", null, null),
            AppEntry("com.example.kodi", "Kodi", null, null),
            AppEntry("com.example.dl", "Downloader", null, null),
        )
    }
}
