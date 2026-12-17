package io.github.explorew.firetvhome.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One title in the on-device search index. Short field names keep the index file small. */
@Serializable
data class IndexedTitle(
    @SerialName("i") val id: String,
    @SerialName("n") val name: String,
    @SerialName("t") val type: String,
    @SerialName("y") val year: Int? = null,
    @SerialName("p") val primaryTag: String? = null,
    @SerialName("k") val initials: List<String> = emptyList(),
    @SerialName("c") val compact: String = "",
)

object SearchMatcher {
    /** Keeps letters, digits and Han characters; lower-cases Latin. */
    fun normalize(query: String): String = Initials.compact(query)

    fun hasHan(query: String): Boolean = query.any(Initials::isHan)

    /**
     * Ranks index entries for a query typed with the initials keyboard (letters/digits)
     * or on a phone (may contain Chinese). Exact-prefix hits come first, then substring
     * hits; ties go to newer titles.
     */
    fun match(entries: List<IndexedTitle>, rawQuery: String, limit: Int = 60): List<IndexedTitle> {
        val q = normalize(rawQuery)
        if (q.isEmpty()) return emptyList()
        val han = hasHan(q)
        val scored = ArrayList<Pair<IndexedTitle, Int>>()
        for (entry in entries) {
            val score = if (han) {
                when {
                    entry.compact.startsWith(q) -> 100
                    entry.compact.contains(q) -> 80
                    else -> 0
                }
            } else {
                when {
                    entry.initials.any { it == q } -> 120
                    entry.initials.any { it.startsWith(q) } -> 100
                    entry.compact.startsWith(q) -> 95
                    q.length >= 2 && entry.initials.any { it.contains(q) } -> 70
                    q.length >= 2 && entry.compact.contains(q) -> 60
                    else -> 0
                }
            }
            if (score > 0) scored += entry to score
        }
        return scored
            .sortedWith(
                compareByDescending<Pair<IndexedTitle, Int>> { it.second }
                    .thenBy { it.first.initials.minOfOrNull { k -> k.length } ?: Int.MAX_VALUE }
                    .thenByDescending { it.first.year ?: 0 }
                    .thenBy { it.first.name },
            )
            .take(limit)
            .map { it.first }
    }

    fun index(id: String, name: String, type: String, year: Int?, primaryTag: String?): IndexedTitle =
        IndexedTitle(id, name, type, year, primaryTag, Initials.of(name), Initials.compact(name))
}
