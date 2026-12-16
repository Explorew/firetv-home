package io.github.explorew.firetvhome.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.EmbyLauncher

/** Everything the home screen can ask for; keeps the UI independent of Android services. */
interface HomeActions {
    fun posterUrl(item: EmbyItem, heightPx: Int): String?
    fun thumbUrl(item: EmbyItem, widthPx: Int): String?
    fun backdropUrl(item: EmbyItem, widthPx: Int): String?
    fun logoUrl(item: EmbyItem, heightPx: Int): String?
    fun openItem(item: EmbyItem): Boolean
    fun openApp(app: AppEntry): Boolean
    fun openSystemSettings(): Boolean
    fun isPinned(packageName: String): Boolean
    fun togglePin(packageName: String)
    fun retry()
    fun installUpdate()
}

class ViewModelHomeActions(private val vm: HomeViewModel, private val context: Context) : HomeActions {
    private val prefs = Prefs(context)

    override fun posterUrl(item: EmbyItem, heightPx: Int) = vm.emby.posterUrl(item, heightPx)
    override fun thumbUrl(item: EmbyItem, widthPx: Int) = vm.emby.thumbUrl(item, widthPx)
    override fun backdropUrl(item: EmbyItem, widthPx: Int) = vm.emby.backdropUrl(item, widthPx)
    override fun logoUrl(item: EmbyItem, heightPx: Int) = vm.emby.logoUrl(item, heightPx)
    override fun openItem(item: EmbyItem) = EmbyLauncher.open(context, item, prefs)
    override fun openApp(app: AppEntry) = AppsRepository.launch(context, app.packageName)
    override fun openSystemSettings() = AppsRepository.openSystemSettings(context)
    override fun isPinned(packageName: String) = vm.isFavorite(packageName)
    override fun togglePin(packageName: String) = vm.toggleFavorite(packageName)
    override fun retry() = vm.refreshRows()
    override fun installUpdate() = vm.installUpdate()
}

/** BackHandler that is a no-op where no dispatcher exists (previews, screenshot tests). */
@Composable
fun SafeBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = enabled, onBack = onBack)
    }
}
