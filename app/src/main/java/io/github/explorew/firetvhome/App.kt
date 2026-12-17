package io.github.explorew.firetvhome

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Http
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.ui.TmdbArt

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.installCrashHandler(this)
        // Off the main thread; makes kept TMDb art ready before the first rows are drawn.
        TmdbArt.preload(this)
    }

    /**
     * Images are tuned for low-memory TV sticks: 16-bit bitmaps where possible, a
     * modest memory cache, and a disk cache so posters survive restarts. Requests
     * to the Emby server carry the access token as a header, never in the URL.
     */
    override fun newImageLoader(): ImageLoader {
        val prefs = Prefs(this)
        val client = Http.client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                val server = prefs.embyServer
                val token = prefs.embyToken
                val authed = if (server != null && token != null && request.url.toString().startsWith(server)) {
                    request.newBuilder().header("X-Emby-Token", token).build()
                } else {
                    request
                }
                chain.proceed(authed)
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("images"))
                    .maxSizeBytes(120L * 1024 * 1024)
                    .build()
            }
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .build()
    }
}
