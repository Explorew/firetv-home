package io.github.explorew.firetvhome.emby

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs

data class EmbyClientApp(val packageName: String, val label: String)

/** Opens an item's detail page in the user's Emby app (official or modified builds). */
object EmbyLauncher {
    private const val PROBE_ITEM = "0"
    private const val OFFICIAL_TV = "tv.emby.embyatv"

    /** Every installed app that answers Emby's Android TV or Android deep links. */
    fun detectClients(context: Context): List<EmbyClientApp> {
        val pm = context.packageManager
        val probes = listOf(
            Uri.parse("embyatv://tv.emby.embyatv/play/$PROBE_ITEM"),
            Uri.parse("emby://items/server/$PROBE_ITEM"),
        )
        val found = LinkedHashMap<String, EmbyClientApp>()
        for (uri in probes) {
            val matches = runCatching {
                pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, uri), PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrDefault(emptyList())
            for (info in matches) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || pkg in found) continue
                found[pkg] = EmbyClientApp(pkg, runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg))
            }
        }
        return found.values.sortedBy { it.packageName != OFFICIAL_TV }
    }

    fun open(context: Context, item: EmbyItem, prefs: Prefs): Boolean {
        // Respect an explicit client. Auto should go to the official TV app even if
        // several packages claim the same link.
        val preferred = prefs.embyClientPackage?.takeIf { AppsRepository.isInstalled(context, it) }
            ?: OFFICIAL_TV.takeIf { AppsRepository.isInstalled(context, it) }
        val serverId = prefs.embyServerId
        val links = buildList {
            add(Uri.parse("embyatv://tv.emby.embyatv/play/${item.id}"))
            if (!serverId.isNullOrBlank()) add(Uri.parse("emby://items/$serverId/${item.id}"))
        }
        val pm = context.packageManager
        for (uri in links) {
            val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (preferred != null) intent.setPackage(preferred)
            if (runCatching { intent.resolveActivity(pm) }.getOrNull() == null) continue
            if (AppsRepository.startSafely(context, intent)) {
                Diagnostics.log("已请求打开 Emby 详情")
                return true
            }
        }
        // Opening the client's front page would lose the selected title. Let the caller
        // display local details instead. A successful start does not imply playback.
        return false
    }
}
