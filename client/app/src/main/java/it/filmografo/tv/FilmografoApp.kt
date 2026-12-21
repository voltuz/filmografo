package it.filmografo.tv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import it.filmografo.tv.data.Api
import it.filmografo.tv.data.Prefs

object BuildConfigCompat {
    const val VERSION = "1.10.4"
}

/** App-wide singletons. */
object Graph {
    lateinit var prefs: Prefs
    lateinit var api: Api
}

class FilmografoApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Graph.prefs = Prefs(this)
        Graph.api = Api(Graph.prefs)
        it.filmografo.tv.ui.ThemeState.load()
        it.filmografo.tv.ui.Lang.load()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Graph.api.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(256L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
}
