package io.github.explorew.firetvhome.art

import kotlin.math.abs

// Pure rules for TMDb art: which TMDb title a library item is, which backdrop to use, how to
// address it, and how long to keep the answer. No Android, no network: see ArtRulesTest.

// ---- matching -----------------------------------------------------------------------------------

/** Emby item type → TMDb kind. Episodes go through their show; other types aren't on TMDb. */
fun kindOf(embyType: String): TmdbRef.Kind? = when (embyType) {
    "Movie" -> TmdbRef.Kind.MOVIE
    "Series" -> TmdbRef.Kind.TV
    else -> null
}

/** Emby's provider ids are "Tmdb", "Imdb", "Tvdb" but the case varies between servers. */
fun providerId(ids: Map<String, String>, name: String): String? =
    ids.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.trim()?.takeIf { it.isNotEmpty() }

/** The TMDb title a movie or show is, when Emby already knows its TMDb id. */
fun tmdbRefOf(embyType: String, providerIds: Map<String, String>): TmdbRef? {
    val kind = kindOf(embyType) ?: return null
    val id = providerId(providerIds, "Tmdb")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    return TmdbRef(kind, id)
}

private val IMDB_ID = Regex("^tt\\d{5,10}$")
private val TVDB_ID = Regex("^\\d{1,10}$")

/** Other ids TMDb can look up (`/find`), best first: IMDb, then TVDB for shows. */
fun externalIdsOf(kind: TmdbRef.Kind, providerIds: Map<String, String>): List<Pair<String, String>> = buildList {
    providerId(providerIds, "Imdb")?.takeIf { IMDB_ID.matches(it) }?.let { add(it to "imdb_id") }
    if (kind == TmdbRef.Kind.TV) providerId(providerIds, "Tvdb")?.takeIf { TVDB_ID.matches(it) }?.let { add(it to "tvdb_id") }
}

fun refFromFind(kind: TmdbRef.Kind, result: TmdbFindResult): TmdbRef? = when (kind) {
    TmdbRef.Kind.MOVIE -> result.movies.firstOrNull { it.id > 0 }?.let { TmdbRef(kind, it.id) }
    TmdbRef.Kind.TV -> result.shows.firstOrNull { it.id > 0 }?.let { TmdbRef(kind, it.id) }
        ?: result.episodes.firstNotNullOfOrNull { it.showId?.takeIf { id -> id > 0 } }?.let { TmdbRef(kind, it) }
}

/** Lower case, letters and digits only: "Se7en: The Movie" and "se7en the movie" compare equal. */
fun normalizeTitle(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

/**
 * The search hit that is plainly this title, or null. With a known [year], a hit must be
 * within a year of it, and then either carry the same name (in any of TMDb's titles) or be
 * the only hit left. Without a year only the same name counts. Guessing wrong would put
 * another film's picture on the card, so anything less certain is left to Emby.
 */
fun pickSearchHit(kind: TmdbRef.Kind, hits: List<TmdbTitle>, title: String, year: Int?): TmdbRef? {
    val wanted = normalizeTitle(title)
    if (wanted.isEmpty()) return null
    val candidates = hits.filter { it.id > 0 }.take(10)
    val inYear = if (year == null) candidates else candidates.filter { hit -> hit.year?.let { abs(it - year) <= 1 } == true }
    val named = inYear.firstOrNull { hit -> hit.names.any { normalizeTitle(it) == wanted } }
    val pick = named ?: inYear.singleOrNull()?.takeIf { year != null }
    return pick?.let { TmdbRef(kind, it.id) }
}

// ---- choosing a backdrop ------------------------------------------------------------------------

private val SAFE_PATH = Regex("^/[A-Za-z0-9_-]{1,100}\\.(jpg|jpeg|png|webp)$")

/** TMDb file paths look like "/kqjL17yufvn9OVLyXYpvtyrFfak.jpg"; anything else is refused. */
fun isSafeImagePath(path: String?): Boolean = path != null && SAFE_PATH.matches(path)

private val TmdbImage.textless: Boolean
    get() = language.isNullOrBlank() || language.equals("xx", ignoreCase = true)

private fun TmdbImage.isLandscape(minWidth: Int): Boolean =
    width >= minWidth && height > 0 && width.toFloat() / height in 1.6f..1.9f

/** The hero already draws its own title. Leave language-tagged artwork for the card. */
fun pickBackdrop(images: List<TmdbImage>): TmdbImage? = images
    .filter { it.textless && isSafeImagePath(it.path) && it.isLandscape(960) }
    .minWithOrNull(
        compareBy<TmdbImage>(
            { if (it.width in 1920..MAX_ORIGINAL_WIDTH) 0 else if (it.width >= 1280) 1 else 2 },
            { -it.voteAverage },
            { -it.voteCount },
        ),
    )

// A language tag is a hint that the image carries a title. Unlabelled stills
// are too hard to identify at card size. Keep the list in request order.
private val coverLanguages = listOf("zh", "en", "ja")
internal val imageLanguages = coverLanguages.joinToString(",", prefix = "null,")

fun pickCardCover(images: List<TmdbImage>, heroPath: String?): String? = images.asSequence()
    .filter { it.path != heroPath && isSafeImagePath(it.path) && it.isLandscape(640) }
    .filter { it.language?.lowercase() in coverLanguages }
    .minWithOrNull(
        compareBy<TmdbImage>(
            { coverLanguages.indexOf(it.language?.lowercase()) },
            { abs(it.width.toFloat() / it.height - 16f / 9f) },
            { -it.voteAverage },
            { -it.voteCount },
            { it.path },
        ),
    )?.path

// TMDb jumps from w1280 to original. Only opt in for a measured large surface
// and a known, bounded landscape image. Never fetch a 4K file on focus.
private const val MAX_ORIGINAL_WIDTH = 2560

fun tmdbSize(widthPx: Int, sourceWidth: Int = 0): String = when {
    widthPx <= 300 -> "w300"
    widthPx <= 780 -> "w780"
    widthPx > 1280 && sourceWidth in 1281..MAX_ORIGINAL_WIDTH -> "original"
    else -> "w1280"
}

fun tmdbImageUrl(path: String, widthPx: Int, sourceWidth: Int = 0): String =
    "https://image.tmdb.org/t/p/${tmdbSize(widthPx, sourceWidth)}$path"

// ---- keeping answers ------------------------------------------------------------------------------

/**
 * How long an answer from TMDb is kept on the TV. TMDb allows caching for reasonable periods
 * and at most six months; image files never change under the same path, so a found image
 * stays good until TMDb's community picks a better one.
 */
object ArtCachePolicy {
    private const val DAY = 24L * 3600 * 1000

    /** A found image is shown without asking again for this long. */
    const val FRESH_MS = 30 * DAY

    /** After that it's still shown, but looked up again in the background; past this it's dropped. */
    const val MAX_AGE_MS = 180 * DAY

    /** TMDb knows the title but has no usable backdrop: new releases gain art within days. */
    const val NO_ART_MS = 3 * DAY

    /** No TMDb id and no confident search match. */
    const val UNMATCHED_MS = 7 * DAY
}

/** Field 5 is original width. Only "cover:" in field 6 marks a checked title cover.
 * Old cards can be plot stills. Keep their hero and recheck only visible wide cards. */
data class ArtEntry(
    val kind: Kind,
    val at: Long,
    val ref: TmdbRef? = null,
    val path: String? = null,
    val sourceWidth: Int = 0,
    val cardPath: String? = null,
    val cardChecked: Boolean = false,
) {
    enum class Kind(val code: String) { FOUND("F"), NO_ART("N"), UNMATCHED("U") }

    fun encode(): String = when (kind) {
        Kind.UNMATCHED -> "${kind.code}|$at"
        Kind.NO_ART -> "${kind.code}|$at|$ref" + if (cardChecked) "|cover:-" else ""
        Kind.FOUND -> listOfNotNull(
            kind.code, at.toString(), ref?.toString(), path ?: "-",
            sourceWidth.takeIf { it > 0 || cardChecked }?.toString(),
            if (cardChecked) "cover:" + (cardPath ?: "-") else null,
        ).joinToString("|")
    }

    companion object {
        /** A cover can be the only usable image. In that case Emby supplies the backdrop. */
        fun fromImages(at: Long, ref: TmdbRef, images: List<TmdbImage>, previous: ArtEntry? = null): ArtEntry? {
            val keep = previous?.path?.takeUnless { path -> images.any { it.path == path && !it.textless } }
            val hero = if (keep == null) pickBackdrop(images) else null
            val path = keep ?: hero?.path
            val cover = pickCardCover(images, path)
            if (path == null && cover == null) return null
            val width = if (keep != null) previous.sourceWidth else hero?.width ?: 0
            return ArtEntry(Kind.FOUND, previous?.at ?: at, ref, path, width, cover, cardChecked = true)
        }

        fun found(at: Long, ref: TmdbRef, path: String, sourceWidth: Int = 0) =
            ArtEntry(Kind.FOUND, at, ref, path, sourceWidth)

        fun noArt(at: Long, ref: TmdbRef) = ArtEntry(Kind.NO_ART, at, ref, cardChecked = true)

        fun unmatched(at: Long) = ArtEntry(Kind.UNMATCHED, at)

        fun decode(text: String): ArtEntry? {
            val parts = text.split('|')
            val at = parts.getOrNull(1)?.toLongOrNull() ?: return null
            return when (parts[0]) {
                "F" -> {
                    val ref = parts.getOrNull(2)?.let(TmdbRef::parse) ?: return null
                    val rawPath = parts.getOrNull(3) ?: return null
                    val path = rawPath.takeUnless { it == "-" }
                    if (path != null && !isSafeImagePath(path)) return null
                    val entry = ArtEntry(Kind.FOUND, at, ref, path, parts.getOrNull(4)?.toIntOrNull()?.takeIf { it > 0 } ?: 0)
                    val card = parts.getOrNull(5)?.takeIf { it.startsWith("cover:") }?.removePrefix("cover:")
                    when {
                        card == "-" && path != null -> entry.copy(cardChecked = true)
                        card != path && isSafeImagePath(card) -> entry.copy(cardPath = card, cardChecked = true)
                        else -> entry.takeIf { path != null }
                    }
                }
                "N" -> {
                    val ref = parts.getOrNull(2)?.let(TmdbRef::parse) ?: return null
                    ArtEntry(Kind.NO_ART, at, ref, cardChecked = parts.getOrNull(3) == "cover:-")
                }
                "U" -> unmatched(at)
                else -> null
            }
        }
    }
}

enum class CacheUse {
    /** Show the kept image; don't ask TMDb. */
    SHOW,

    /** Keep the displayed image and only look up the missing alternate card once. */
    ADD_CARD,

    /** Show the kept image, and ask again in the background. */
    SHOW_AND_REFRESH,

    /** Nothing to show and too soon to ask again: Emby's art is used. */
    SKIP,

    /** Ask TMDb. */
    LOOK_UP,
}

fun cacheUse(entry: ArtEntry?, now: Long, visibleWideCard: Boolean = false): CacheUse {
    if (entry == null) return CacheUse.LOOK_UP
    val age = now - entry.at
    // A clock that went backwards: don't trust the entry.
    if (age < 0) return CacheUse.LOOK_UP
    return when (entry.kind) {
        ArtEntry.Kind.FOUND -> when {
            age < ArtCachePolicy.FRESH_MS && visibleWideCard && !entry.cardChecked -> CacheUse.ADD_CARD
            age < ArtCachePolicy.FRESH_MS -> CacheUse.SHOW
            age < ArtCachePolicy.MAX_AGE_MS -> CacheUse.SHOW_AND_REFRESH
            else -> CacheUse.LOOK_UP
        }
        ArtEntry.Kind.NO_ART -> when {
            visibleWideCard && !entry.cardChecked -> CacheUse.LOOK_UP
            age < ArtCachePolicy.NO_ART_MS -> CacheUse.SKIP
            else -> CacheUse.LOOK_UP
        }
        ArtEntry.Kind.UNMATCHED -> if (age < ArtCachePolicy.UNMATCHED_MS) CacheUse.SKIP else CacheUse.LOOK_UP
    }
}
