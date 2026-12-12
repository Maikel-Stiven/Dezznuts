package com.example.creproductor.data

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.io.IOException

@OptIn(UnstableApi::class)
object YtAudioCache {
    @Volatile
    private var cache: SimpleCache? = null
    @Volatile
    private var db: StandaloneDatabaseProvider? = null

    internal fun database(context: Context): StandaloneDatabaseProvider = db ?: synchronized(this) {
        db ?: StandaloneDatabaseProvider(context.applicationContext).also { db = it }
    }

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: run {
            val dir = File(context.applicationContext.cacheDir, "yt_audio")
            val max = (dir.parentFile?.usableSpace ?: 0L).div(10).coerceIn(64L shl 20, 384L shl 20)
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(max), database(context))
                .also { cache = it }
        }
    }

    fun dataSourceFactory(context: Context): DataSource.Factory {
        val app = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(YtMusic.USER_AGENT)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)

        val resolver = ResolvingDataSource.Resolver { spec ->
            val page = spec.uri.toString()
            if (!isYtPage(page)) return@Resolver spec
            val metered = YtMusic.saveData(app)
            val cachedLen = ContentMetadata.getContentLength(get(app).getContentMetadata(page))
            val r = try {
                YtMusic.resolve(page, metered, preferLength = cachedLen.takeIf { it > 0 })
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
            spec.withUri(Uri.parse(r.audioUrl))
        }

        // Directos HLS: sin caché en disco para que cada recarga del.m3u8 vaya siempre a red.
        val liveUpstream = ResolvingDataSource.Factory(http, resolver)

        // Canciones VOD: primero descargas offline (solo lectura), luego caché LRU.
        val lru = CacheDataSource.Factory()
            .setCache(get(app))
            .setUpstreamDataSourceFactory(liveUpstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val vodUpstream = CacheDataSource.Factory()
            .setCache(YtOffline.cache(app))
            .setUpstreamDataSourceFactory(lru)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val routedHttp = DataSource.Factory {
            object : DataSource {
                private val listeners = mutableListOf<TransferListener>()
                private var vodDs: DataSource? = null
                private var liveDs: DataSource? = null
                private var active: DataSource? = null

                private fun obtainLive(): DataSource =
                    liveDs ?: liveUpstream.createDataSource().also { ds ->
                        listeners.forEach { ds.addTransferListener(it) }
                        liveDs = ds
                    }

                private fun obtainVod(): DataSource =
                    vodDs ?: vodUpstream.createDataSource().also { ds ->
                        listeners.forEach { ds.addTransferListener(it) }
                        vodDs = ds
                    }

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners.add(transferListener)
                    vodDs?.addTransferListener(transferListener)
                    liveDs?.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val uriStr = dataSpec.uri.toString()
                    val useLive = when {
                        YtMusic.isLiveUrl(uriStr) -> true
                        isYtPage(uriStr) && !YtOffline.isDownloaded(app, uriStr) -> {
                            val metered = YtMusic.saveData(app)
                            val cachedLen =
                                ContentMetadata.getContentLength(get(app).getContentMetadata(uriStr))
                            val r = try {
                                YtMusic.resolve(
                                    uriStr,
                                    metered,
                                    preferLength = cachedLen.takeIf { it > 0 })
                            } catch (e: IOException) {
                                throw e
                            } catch (e: Exception) {
                                throw IOException(e)
                            }
                            r.isLive
                        }

                        else -> false
                    }
                    val ds = if (useLive) obtainLive() else obtainVod()
                    active = ds
                    return ds.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = active?.uri

                override fun getResponseHeaders(): Map<String, List<String>> =
                    active?.responseHeaders ?: emptyMap()

                override fun close() {
                    try {
                        active?.close()
                    } finally {
                        active = null
                    }
                }
            }
        }

        return DefaultDataSource.Factory(app, routedHttp)
    }

    internal fun lruFactory(context: Context): CacheDataSource.Factory {
        val app = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(YtMusic.USER_AGENT)
        val resolving = ResolvingDataSource.Factory(http) { spec ->
            val page = spec.uri.toString()
            if (!isYtPage(page)) return@Factory spec
            val metered = YtMusic.saveData(app)
            val cachedLen = ContentMetadata.getContentLength(get(app).getContentMetadata(page))
            val r = try {
                YtMusic.resolve(page, metered, preferLength = cachedLen.takeIf { it > 0 })
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
            spec.withUri(Uri.parse(r.audioUrl))
        }
        return CacheDataSource.Factory()
            .setCache(get(app))
            .setUpstreamDataSourceFactory(resolving)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
    fun isYtPage(url: String) =
        url.startsWith("https://music.youtube.com/watch") || url.startsWith("https://www.youtube.com/watch")

    internal const val VIDEO_MARKER = "__yt_video=1"

    fun withVideoMarker(url: String): String =
        if (url.contains(VIDEO_MARKER)) url
        else if (url.contains("?")) "$url&$VIDEO_MARKER" else "$url?$VIDEO_MARKER"

    fun stripVideoMarker(url: String): String =
        url.replace("&$VIDEO_MARKER", "").replace("?$VIDEO_MARKER", "")

    fun videoDataSourceFactory(context: Context): DataSource.Factory{
        val app = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(YtMusic.USER_AGENT)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(
                mapOf(
                    "Origin" to "https://youtube.com",
                    "Referer" to "https://youtube.com"
                )
            )

        val resolver = ResolvingDataSource.Resolver { spec ->
            val raw = spec.uri.toString()
            val cleanPage = stripVideoMarker(raw)
            if (!isYtPage(cleanPage)) return@Resolver spec
            val metered = YtMusic.saveData(app)
            val maxH = YtMusic.getVideoQuality(app).effectiveHeight(metered)
            val r = try {
                YtMusic.resolve(cleanPage, metered, maxVideoHeight = maxH)
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
            val videoUrl = r.videoUrl ?: throw IOException("Sin video disponible")
            spec.withUri(Uri.parse(videoUrl))
        }

        return DefaultDataSource.Factory(app, ResolvingDataSource.Factory(http, resolver))
    }
}