package io.github.explorew.firetvhome.core

import kotlinx.serialization.Serializable

/** One card, saved only when leaving for a detail page. A null row denotes the discovery grid. */
@Serializable
data class BrowsePosition(
    val itemId: String,
    val index: Int,
    val first: Int,
    val row: String? = null,
    val offset: Int = 0,
) {
    fun resolve(ids: List<String>): Int {
        if (ids.isEmpty()) return -1
        return ids.indexOf(itemId).takeIf { it >= 0 } ?: index.coerceIn(ids.indices)
    }

    fun gridTop(target: Int, count: Int): Int =
        Discovery.firstRow(first, target, count)
}

@Serializable
internal data class DetailReturn(
    val position: BrowsePosition,
    val owner: String,
    val boot: Int,
    val selection: String?,
) {
    fun restore(account: String, currentBoot: Int, currentSelection: String?): BrowsePosition? {
        if (owner != account || boot < 0 || boot != currentBoot) return null
        if (position.row == null && selection != currentSelection) return null
        if (position.itemId.isBlank() || position.index < 0 || position.first !in 0..position.index ||
            position.offset < 0) return null
        return position
    }
}
