package io.github.explorew.firetvhome.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.EmbyLauncher
import io.github.explorew.firetvhome.emby.RemoteImagesResult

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

    fun setFavorite(item: EmbyItem, favorite: Boolean)
    fun setPlayed(item: EmbyItem, played: Boolean)
    fun dismiss(item: EmbyItem)
    /** Removes a card from the 待看 (push) row. */
    fun removeFromQueue(item: EmbyItem)

    /** Landscape images the server's metadata providers offer for [itemId] (see RemoteArt). */
    suspend fun remoteBackdrops(itemId: String): RemoteImagesResult

    /** The server's image providers for [itemId], as raw text (diagnostics only). */
    suspend fun remoteArtProviders(itemId: String): String
    fun openSeries(item: EmbyItem): Boolean
    fun openAppInfo(app: AppEntry): Boolean
    fun uninstall(app: AppEntry): Boolean

    /** Short confirmations and errors to show as toasts. */
    val messages: Flow<String>
}

class ViewModelHomeActions(private val vm: HomeViewModel, private val context: Context) : HomeActions {
    private val prefs = Prefs(context)

    // Pushed placeholders (not in the library) have no Emby artwork.
    override fun posterUrl(item: EmbyItem, heightPx: Int) = if (item.isPlaceholder) null else vm.emby.posterUrl(item, heightPx)
    override fun thumbUrl(item: EmbyItem, widthPx: Int) = if (item.isPlaceholder) null else vm.emby.thumbUrl(item, widthPx)
    override fun backdropUrl(item: EmbyItem, widthPx: Int) = if (item.isPlaceholder) null else vm.emby.backdropUrl(item, widthPx)
    override fun logoUrl(item: EmbyItem, heightPx: Int) = if (item.isPlaceholder) null else vm.emby.logoUrl(item, heightPx)
    override fun openItem(item: EmbyItem): Boolean {
        if (item.isPlaceholder) {
            vm.openPlaceholder(item)
            return true
        }
        return EmbyLauncher.open(context, item, prefs)
    }
    override fun openApp(app: AppEntry) = AppsRepository.launch(context, app.packageName)
    override fun openSystemSettings() = AppsRepository.openSystemSettings(context)
    override fun isPinned(packageName: String) = vm.isPinned(packageName)
    override fun togglePin(packageName: String) = vm.togglePinned(packageName)
    override fun retry() = vm.refreshRows()
    override fun installUpdate() = vm.installUpdate()
    override fun setFavorite(item: EmbyItem, favorite: Boolean) = vm.setFavorite(item, favorite)
    override fun setPlayed(item: EmbyItem, played: Boolean) = vm.setPlayed(item, played)
    override fun dismiss(item: EmbyItem) = vm.dismiss(item)
    override fun removeFromQueue(item: EmbyItem) = vm.removeFromQueue(item)
    override suspend fun remoteBackdrops(itemId: String) = vm.emby.remoteImages(itemId, "Backdrop")
    override suspend fun remoteArtProviders(itemId: String) = vm.emby.remoteImageProviders(itemId)
    override fun openSeries(item: EmbyItem): Boolean {
        val seriesId = item.seriesId ?: return false
        return EmbyLauncher.open(context, item.copy(id = seriesId, type = "Series"), prefs)
    }
    override fun openAppInfo(app: AppEntry) = AppsRepository.openAppInfo(context, app.packageName)
    override fun uninstall(app: AppEntry) = AppsRepository.uninstall(context, app.packageName)
    override val messages: Flow<String> get() = vm.messages
}

/** BackHandler that is a no-op where no dispatcher exists (previews, screenshot tests). */
@Composable
fun SafeBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = enabled, onBack = onBack)
    }
}
