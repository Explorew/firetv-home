package io.github.explorew.firetvhome

import io.github.explorew.firetvhome.emby.EmbyItem

/**
 * Pure edits applied to the home rows the moment the user acts, before the server
 * confirms, so the screen responds instantly. Kept free of Android code for unit tests.
 */
object RowEdits {
    const val FAVORITES_TITLE = "我的收藏"

    fun setFavorite(rows: List<MediaRow>, item: EmbyItem, favorite: Boolean): List<MediaRow> {
        val updated = rows.map { row ->
            row.copy(items = row.items.map { if (it.id == item.id) it.withUserData { u -> u.copy(isFavorite = favorite) } else it })
        }
        val marked = item.withUserData { it.copy(isFavorite = favorite) }
        val index = updated.indexOfFirst { it.kind == RowKind.FAVORITES }
        return when {
            favorite && index >= 0 -> updated.mapIndexed { i, row ->
                if (i == index) row.copy(items = listOf(marked) + row.items.filterNot { it.id == item.id }) else row
            }
            favorite -> {
                val at = updated.indexOfLast { it.kind == RowKind.RESUME || it.kind == RowKind.NEXT_UP } + 1
                updated.toMutableList().apply { add(at, MediaRow(RowKind.FAVORITES, FAVORITES_TITLE, listOf(marked))) }
            }
            index >= 0 -> dropEmpty(
                updated.mapIndexed { i, row -> if (i == index) row.copy(items = row.items.filterNot { it.id == item.id }) else row },
            )
            else -> updated
        }
    }

    /** Watched items leave "continue", "next up" and "recommended"; unwatched ones just update. */
    fun setPlayed(rows: List<MediaRow>, item: EmbyItem, played: Boolean): List<MediaRow> {
        val leaving = setOf(RowKind.RESUME, RowKind.NEXT_UP, RowKind.RECOMMENDED, RowKind.PREMIERES)
        return dropEmpty(
            rows.map { row ->
                if (played && row.kind in leaving) {
                    row.copy(items = row.items.filterNot { it.id == item.id })
                } else {
                    row.copy(
                        items = row.items.map {
                            if (it.id == item.id) it.withUserData { u -> u.copy(played = played, playedPercentage = null) } else it
                        },
                    )
                }
            },
        )
    }

    /** "Not interested": gone from discovery rows, including other episodes of the same show. */
    fun dismiss(rows: List<MediaRow>, item: EmbyItem): List<MediaRow> {
        val discovery = setOf(RowKind.RECOMMENDED, RowKind.PREMIERES)
        val show = item.seriesId ?: item.id.takeIf { item.type == "Series" }
        return dropEmpty(
            rows.map { row ->
                if (row.kind in discovery) {
                    row.copy(items = row.items.filterNot { it.id == item.id || (show != null && (it.seriesId == show || it.id == show)) })
                } else {
                    row
                }
            },
        )
    }

    private fun dropEmpty(rows: List<MediaRow>) = rows.filter { it.items.isNotEmpty() }
}
