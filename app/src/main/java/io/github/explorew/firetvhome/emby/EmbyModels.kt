package io.github.explorew.firetvhome.emby

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AuthResult(
    @SerialName("AccessToken") val accessToken: String,
    @SerialName("User") val user: EmbyUser,
    @SerialName("ServerId") val serverId: String? = null,
)

@Serializable
data class EmbyUser(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("ServerId") val serverId: String? = null,
)

@Serializable
data class ItemsResult(
    @SerialName("Items") val items: List<EmbyItem> = emptyList(),
)

@Serializable
data class UserData(
    @SerialName("Played") val played: Boolean = false,
    @SerialName("PlayedPercentage") val playedPercentage: Double? = null,
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
    @SerialName("PlaybackPositionTicks") val playbackPositionTicks: Long = 0,
)

@Immutable
@Serializable
data class EmbyItem(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "",
    @SerialName("SeriesName") val seriesName: String? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeriesPrimaryImageTag") val seriesPrimaryImageTag: String? = null,
    @SerialName("ParentIndexNumber") val seasonNumber: Int? = null,
    @SerialName("IndexNumber") val episodeNumber: Int? = null,
    @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("CommunityRating") val rating: Double? = null,
    @SerialName("OfficialRating") val officialRating: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("ParentBackdropItemId") val parentBackdropItemId: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdropImageTags: List<String> = emptyList(),
    @SerialName("ParentLogoItemId") val parentLogoItemId: String? = null,
    @SerialName("ParentLogoImageTag") val parentLogoImageTag: String? = null,
    @SerialName("UserData") val userData: UserData? = null,
    /** Ids at metadata sites, e.g. {"Tmdb": "603", "Imdb": "tt0133093"}; used to find TMDb art. */
    @SerialName("ProviderIds") val providerIds: Map<String, String> = emptyMap(),
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("LocationType") val locationType: String? = null,
    @SerialName("IsMissing") val missing: Boolean = false,
    @SerialName("IsVirtualItem") val virtual: Boolean = false,
    @SerialName("IsPlaceHolder") val placeholder: Boolean = false,
    @SerialName("MediaSourceCount") val sourceCount: Int? = null,
) {
    val unavailable: Boolean get() = missing || virtual || placeholder || sourceCount == 0 ||
        locationType == "Virtual" || locationType == "Offline" ||
        (sourceCount == null && locationType !in listOf("FileSystem", "Remote"))

    val isEpisode: Boolean get() = type == "Episode"

    val isFavorite: Boolean get() = userData?.isFavorite == true

    /** A pushed 待看 card for something that isn't an Emby item (see push/PushRepository). */
    val isPlaceholder: Boolean get() = type == "Queued" || type == "QueuedLink"

    /** A pushed YouTube / Bilibili link (opens in that app). */
    val isPushedLink: Boolean get() = type == "QueuedLink"

    fun withUserData(change: (UserData) -> UserData): EmbyItem = copy(userData = change(userData ?: UserData()))

    /** Show name for episodes, the item's own name otherwise. */
    val displayTitle: String get() = if (isEpisode) seriesName ?: name else name

    val episodeLabel: String?
        get() {
            if (!isEpisode) return null
            val code = buildString {
                if (seasonNumber != null) append("S").append(seasonNumber)
                if (episodeNumber != null) append("E").append(episodeNumber)
            }
            return listOf(code, name).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }
        }

    /** Short line under a poster: episode code for episodes, year otherwise. */
    val caption: String?
        get() = if (isEpisode) episodeLabel else year?.toString()

    val progress: Float?
        get() = userData?.playedPercentage?.takeIf { it in 1.0..99.0 }?.let { (it / 100.0).toFloat() }

    /** Minutes left for something already started, e.g. 23. */
    val remainingMinutes: Int?
        get() {
            val total = runtimeMinutes ?: return null
            val done = userData?.playedPercentage ?: return null
            return (total * (1 - done / 100.0)).toInt().takeIf { it > 0 }
        }

    val runtimeMinutes: Int?
        get() = runTimeTicks?.let { (it / 600_000_000L).toInt() }?.takeIf { it > 0 }
}

/** Recommendations plus the titles they were based on ("because you watched …"). */
@Serializable
data class Recommendations(
    val items: List<EmbyItem> = emptyList(),
    val basedOn: List<String> = emptyList(),
)
