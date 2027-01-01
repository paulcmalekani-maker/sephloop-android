package com.sephloop.app.data

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Shared on-device cache for feed playback.
 *
 * Media3 stores media in small pieces and removes the least recently used
 * pieces when the cache reaches its fixed size. Signed URL query strings are
 * not used as cache identity; callers provide the stable video ID as key.
 */
@OptIn(UnstableApi::class)
object VideoMediaCache {
    private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L

    @Volatile
    private var sharedCache: SimpleCache? = null

    private fun cache(context: Context): SimpleCache {
        sharedCache?.let { return it }
        return synchronized(this) {
            sharedCache ?: SimpleCache(
                File(context.applicationContext.cacheDir, "sephloop_video_cache"),
                LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                StandaloneDatabaseProvider(context.applicationContext)
            ).also { sharedCache = it }
        }
    }

    fun dataSourceFactory(context: Context): DataSource.Factory {
        val appContext = context.applicationContext
        val upstream = DefaultDataSource.Factory(
            appContext,
            DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(30_000)
                .setAllowCrossProtocolRedirects(false)
        )
        return CacheDataSource.Factory()
            .setCache(cache(appContext))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}
