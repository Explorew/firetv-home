package io.github.explorew.firetvhome.emby

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What `GET /Items/{id}/RemoteImages` returns: the images the server's metadata providers
 * (TMDb, fanart.tv…) offer for an item. Listing them changes nothing on the server.
 */
@Serializable
data class RemoteImagesResult(
    @SerialName("Images") val images: List<RemoteImage> = emptyList(),
    @SerialName("TotalRecordCount") val total: Int = 0,
    @SerialName("Providers") val providers: List<String> = emptyList(),
)

@Serializable
data class RemoteImage(
    @SerialName("ProviderName") val provider: String? = null,
    @SerialName("Url") val url: String? = null,
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    @SerialName("Language") val language: String? = null,
    @SerialName("CommunityRating") val rating: Double? = null,
    @SerialName("Type") val type: String? = null,
)
