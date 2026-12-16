package io.github.explorew.firetvhome.core

object Recommender {
    /**
     * Interleaves several "similar to X" lists round-robin so one seed cannot
     * dominate, skipping duplicates, the seeds themselves and anything rejected.
     */
    fun <T> interleave(
        lists: List<List<T>>,
        limit: Int,
        exclude: Set<String>,
        id: (T) -> String,
        reject: (T) -> Boolean = { false },
    ): List<T> {
        if (limit <= 0) return emptyList()
        val seen = HashSet<String>(exclude)
        val out = ArrayList<T>(limit)
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) {
            for (list in lists) {
                val item = list.getOrNull(i) ?: continue
                if (reject(item)) continue
                if (seen.add(id(item))) {
                    out += item
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }
}
