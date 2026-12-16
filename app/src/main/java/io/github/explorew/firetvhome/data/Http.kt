package io.github.explorew.firetvhome.data

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** One shared client so every request reuses the same connection pool and threads. */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Separate timeouts for large downloads (app updates). */
    val downloads: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
