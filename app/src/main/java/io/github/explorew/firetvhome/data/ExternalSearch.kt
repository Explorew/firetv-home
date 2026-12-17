package io.github.explorew.firetvhome.data

import android.content.Context
import android.content.Intent
import android.net.Uri

/** "Search this on B站 / YouTube": shown only for apps on this TV that can take the query. */
class ExternalSearch(val label: String, val intent: Intent)

object ExternalSearches {
    fun available(context: Context, query: String): List<ExternalSearch> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        val encoded = Uri.encode(term)
        val candidates = listOf(
            "去 B站 搜" to Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://search?keyword=$encoded")),
            "去 YouTube 搜" to Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")),
        )
        val pm = context.packageManager
        return candidates.mapNotNull { (label, intent) ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolvable = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
            if (resolvable) ExternalSearch(label, intent) else null
        }
    }
}
