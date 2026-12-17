package io.github.explorew.firetvhome.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.TextUnit
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/**
 * Black ground, white type, greys made from white at lower opacity. Colour comes from the
 * artwork, never from the interface.
 */
object Palette {
    val Background = Color(0xFF000000)
    /** Behind artwork that has not arrived yet. */
    val Surface = Color(0xFF161618)
    val SurfaceRaised = Color(0xFF232326)
    /** Side panels (long-press menu). */
    val Panel = Color(0xFF121212)
    val Outline = Color(0xFF2E2E32)
    val Text = Color(0xFFFFFFFF)
    val TextMuted = Color(0xFFA0A0A0)
    val TextFaint = Color(0xFF6E6E6E)
    val Accent = Color(0xFF7CC4FF)
    val AccentDark = Color(0xFF08111C)
    val Warning = Color(0xFFFFC46B)
    val Error = Color(0xFFFF8A8A)
    val Success = Color(0xFF8EE6A8)
    val FocusBorder = Color(0xFFFFFFFF)
    val Favorite = Color(0xFFFF6B8A)

    /** Quiet fills on black: buttons, keys, the avatar. */
    val Fill = Color(0x24FFFFFF)
    val FillStrong = Color(0x2EFFFFFF)
    val FillFaint = Color(0x14FFFFFF)

    /** Secondary text: on black, and on a focused (white) row. */
    val Subtle = Color(0x99FFFFFF)
    val SubtleOnLight = Color(0x99000000)
    val Faint = Color(0x66FFFFFF)
}

/**
 * The redesign's type scale, in dp/sp at Fire TV's 960x540 dp screen (half the 1920 px
 * design boards).
 */
internal object TvType {
    val HeroTitle = TextStyle(fontSize = 60.sp, lineHeight = 66.sp, fontWeight = FontWeight.Bold)
    val HeroEpisode = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val Facts = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val Overview = TextStyle(fontSize = 15.sp, lineHeight = 25.sp)
    val RowTitle = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val RowSubtitle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val CardTitle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val CardLabel = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val CardNote = TextStyle(fontSize = 12.sp, lineHeight = 17.sp)
    val Avatar = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    val Pill = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    val ClockTime = TextStyle(fontSize = 25.sp, lineHeight = 27.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum")
    val ClockDate = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val PanelTitle = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
    val PanelFacts = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val MenuItem = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)

    // Pages (search, settings, sign-in)
    val PageTitle = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
    val PageTitleLarge = TextStyle(fontSize = 48.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold)
    val SectionLabel = TextStyle(fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val SettingTitle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    val SettingNote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val SettingValue = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val FieldLabel = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val FieldText = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val Body = TextStyle(fontSize = 15.sp, lineHeight = 23.sp)
    val Note = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val Hint = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val KeyLabel = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val TabLabel = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val QueryText = TextStyle(fontSize = 36.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
    val QuerySmall = TextStyle(fontSize = 24.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
    val QueryHint = TextStyle(fontSize = 20.sp, lineHeight = 46.sp)
    val ResultTitle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val ResultYear = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val Notice = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)

    // Cards with no artwork at all
    val TileTitle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
    val TileTitleLarge = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
}

/** Han, kana, hangul and full-width forms. */
internal fun String.hasCjk(): Boolean = any { c ->
    val code = c.code
    code in 0x2E80..0x9FFF || code in 0xAC00..0xD7AF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF
}

/** Display titles: Chinese gets air between characters, Latin stays tight. */
internal fun titleTracking(text: String): TextUnit = if (text.hasCjk()) 0.06.em else 0.01.em

private val TvTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp),
    labelSmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
)

@Composable
fun FireTvHomeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Palette.AccentDark,
            background = Palette.Background,
            onBackground = Palette.Text,
            surface = Palette.Surface,
            onSurface = Palette.Text,
            surfaceVariant = Palette.SurfaceRaised,
            onSurfaceVariant = Palette.TextMuted,
            border = Palette.FocusBorder,
            error = Palette.Error,
        ),
        typography = TvTypography,
        content = content,
    )
}
