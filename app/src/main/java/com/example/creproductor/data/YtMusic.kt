package com.example.creproductor.data

import android.media.MediaCodecList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.schabi.newpipe.extractor.timeago.patterns.it
import java.util.concurrent.ConcurrentHashMap


/** Una canción de YouTube Music tal como la devuelve la búsqueda. */
data class YtTrack(
    val url: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumbnail: String?,
    val album: String? = null,
    val albumBrowseId: String? = null,
    val artistBrowseId: String? = null,
    val isVideo: Boolean = false,
    val isLive: Boolean = false
)

data class YtArtistDetail(
    val name: String,
    val browseId: String?,
    val subscribers: String?,
    val thumbnail: String?,
    val topSongs: List<YtTrack>,
    val albums: List<YtItem>,
    val singlesAndEps: List<YtItem>
)

data class YtAlbumDetail(
    val title: String,
    val artist: String,
    val year: String?,
    val trackCountText: String?,
    val durationText: String?,
    val thumbnail: String?,
    val browseId: String?,
    val tracks: List<YtTrack>
)

sealed interface YtTopResult {
    data class Artist(
        val browseId: String,
        val name: String,
        val subtitle: String,
        val thumbnail: String
    ) : YtTopResult

    data class Album(
        val browseId: String,
        val title: String,
        val artist: String,
        val year: String,
        val thumbnail: String
    ) : YtTopResult

    data class Playlist(
        val browseId: String,
        val title: String,
        val subtitle: String,
        val thumbnail: String
    ) : YtTopResult
}

data class YtSearchResponse(
    val topResult: YtTopResult? = null,
    val tracks: List<YtTrack> = emptyList(),
    val albums: List<YtTopResult.Album> = emptyList(),
    val playlists: List<YtTopResult.Playlist> = emptyList(),
    val artists: List<YtTopResult.Artist> = emptyList()
)
/**
 * YouTube Music sin cuenta, con [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPLv3): él se
 * encarga de InnerTube, de descifrar las direcciones y de seguir los cambios de YouTube. Es una vía no oficial: puede
 * dejar de funcionar sin aviso y va contra los términos de YouTube, por eso es opcional y apagada por defecto.
 * Todo bloquea: llamar fuera del hilo principal.
 */

enum class VideoQuality(val label: String, val maxHeight: Int){
    AUTO("Auto", 0),
    P360("360", 360),
    P480("480", 480),
    P720("720", 720),
    P1080("1080", 1080),
    AUDIO_ONLY("Solo audio", -1);

    fun effectiveHeight(metered: Boolean): Int = when (this){
        AUTO -> if (metered) 360 else 1080
        else -> maxHeight
    }
}

object YtMusic {
    private const val KEY = "yt_music"

    @Volatile private var blockedVideos: Set<String>? = null
    @Volatile private var blockedArtists: Set<String>? = null

    private fun ensureBlockCache(context: android.content.Context){
        if (blockedVideos != null && blockedArtists != null) return
        val p = context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE)
        blockedVideos = p.getStringSet("yt_blocked_videos", emptySet()).orEmpty().toSet()
        blockedArtists = p.getStringSet("yt_blocked_artists", emptySet()).orEmpty().toSet()
    }

    fun isEnabled(context: android.content.Context): Boolean{
        ensureBlockCache(context)
        return context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).getBoolean(KEY, false)
    }
    fun setEnabled(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()

    /** Seguir con la siguiente recomendada de YouTube al terminar una canción de YT (por defecto sí). */
    fun isAutoNext(context: android.content.Context): Boolean{
        ensureBlockCache(context)
        return context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).getBoolean("yt_autonext", true)
    }
    fun setAutoNext(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("yt_autonext", on).apply()

    /** Máxima calidad también con datos móviles (gasta el doble). Por defecto no: con datos se elige ≤130 kbps. */
    fun isHqOnMobile(context: android.content.Context) =
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).getBoolean("yt_hq_mobile", false)

    fun setHqOnMobile(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("yt_hq_mobile", on).apply()

    /** ¿Ahorrar datos ahora? Red de pago (datos móviles, punto de acceso) y el usuario no pidió la máxima calidad. */
    fun saveData(context: android.content.Context): Boolean =
        !isHqOnMobile(context) &&
            (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered

    private val init by lazy { NewPipe.init(Http) }

    private val UGC_FILTER = listOf(
        "gameplay", "walkthrough", "playthrough", "reaction", "reacción", "vlog",
        "shitpost", "parody", "parodia", "unboxing", "review",
        "tiktok", "shorts", "compilation", "funny moments"
    )

    private fun normalizeArtistKey(raw: String): String =
        cleanArtist(raw).lowercase().filter { it.isLetterOrDigit() }

    fun blockTrack(context: android.content.Context, trackUrl: String){
        ensureBlockCache(context)
        val vid = extractVideoId(trackUrl) ?: return
        val updated = blockedVideos.orEmpty() + vid
        blockedVideos = updated
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putStringSet("yt_blocked_videos", updated).apply()
    }

    fun blockArtist(context: android.content.Context, rawArtist: String){
        ensureBlockCache(context)
        val key = normalizeArtistKey(rawArtist)
        if (key.isEmpty() || key == "artistadesconocido") return
        val updated = blockedArtists.orEmpty() + key
        blockedArtists = updated
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putStringSet("yt_blocked_artists", updated).apply()
    }

    fun isBlocked(trackUrl: String, artist: String, videoId: String? = extractVideoId(trackUrl)): Boolean{
        val vids = blockedVideos
        if (!vids.isNullOrEmpty() && videoId != null && videoId in vids) return true
        val artists = blockedArtists
        if (!artists.isNullOrEmpty()){
            val key = normalizeArtistKey(artist)
            if (key.isNotEmpty() && key in artists) return true
        }
        return false
    }

    /** Canciones que coinciden con [query] (hasta ~20 de la primera página). Lanza [IOException] si no hay red. */
    fun search(query: String): List<YtTrack> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return emptyList()

        val innerTubeTracks = runCatching {
            val json = postInnerTube("search", JSONObject().put("query", cleanQuery))
            parseSearchResponse(json)
        }.getOrNull().orEmpty()

        if (innerTubeTracks.isNotEmpty()) return innerTubeTracks

        init
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .filter { item ->
                val nameLower = item.name.lowercase()
                val hasDuration = item.duration >= 1L
                val isNotUgc = UGC_FILTER.none{ nameLower.contains(it)}
                val cleanArtistName = cleanArtist(item.uploaderName.orEmpty())
                hasDuration && isNotUgc && !isBlocked(item.url, cleanArtistName)
            }
            .map { item ->
                val cleanArtistName = cleanArtist(item.uploaderName.orEmpty())
                val cleanTitleName = cleanTitle(item.name, cleanArtistName)
                YtTrack(
                    url = item.url,
                    title = cleanTitleName,
                    artist = cleanArtistName.ifEmpty { "Artista desconocido" },
                    durationSec = item.duration,
                    thumbnail = item.thumbnails.maxByOrNull { t -> t.width }?.url?.let(::upgradeThumbnailUrl)
                )
            }
    }

    private fun parseSearchResponse(json: JSONObject): List<YtTrack>{
        val sections = json.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()

        val result = mutableListOf<YtTrack>()
        val seenIds = HashSet<String>()

        fun addIfValid(track: YtTrack?){
            if (track == null) return
            val vid = extractVideoId(track.url) ?: return
            if (!seenIds.add(vid)) return
            if (UGC_FILTER.any { track.title.lowercase().contains(it) }) return
            if (isBlocked(track.url, track.artist, videoId = vid)) return
            result.add(track)
        }

        for (i in 0 until sections.length()){
            val sec = sections.optJSONObject(i) ?: continue

            sec.optJSONObject("musicCardShelfRenderer")?.let { card ->
                parseCardShelfTrack(card)?.let(::addIfValid)
                val cardItems = card.optJSONArray("contents")
                if (cardItems != null){
                    for (j in 0 until cardItems.length()){
                        var r = cardItems.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                        addIfValid(parseShelfTrack(r, defaultArtist = "", fallbackThumb = null))
                    }
                }
            }

            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                val items = shelf.optJSONArray("contents") ?: return@let
                for (j in 0 until items.length()){
                    val renderer = items.optJSONObject(j)
                        ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                    addIfValid(parseShelfTrack(renderer, defaultArtist = "", fallbackThumb = null))
                }
            }
        }
        return result
    }

    private fun parseCardShelfTrack(card: JSONObject): YtTrack? {
        val titleRun = card.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)
        val rawTitle = titleRun?.optString("text")?.takeIf { it.isNotBlank() } ?: return null
        val watchEp = titleRun.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            ?: card.optJSONObject("onTap")?.optJSONObject("watchEndpoint")
        val videoId = watchEp?.optString("videoId")?.takeIf { it.isNotBlank() } ?: return null

        val artists = mutableListOf<String>()
        var firstArtistId: String? = null
        var albumTitle: String? = null
        var albumId: String? = null
        var durationSec = 0L
        var explicitVideoLabel = false
        var isLive = false

        val subRuns = card.optJSONObject("subtitle")?.optJSONArray("runs")
        if (subRuns != null) {
            for (i in 0 until subRuns.length()) {
                val run = subRuns.optJSONObject(i) ?: continue
                val txt = run.optString("text").trim()
                if (txt.equals("vídeo", ignoreCase = true) || txt.equals("video", ignoreCase = true)) {
                    explicitVideoLabel = true
                    continue
                }
                if (isLiveLabel(txt)) {
                    isLive = true
                    continue
                }
                if (txt.isBlank() || txt == "•" || txt == "," || txt == "&" || isMetadataNoise(txt)) continue
                val bId = run.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId").orEmpty()
                when {
                    bId.startsWith("UC") -> {
                        val c = cleanArtist(txt)
                        if (c.isNotBlank() && c !in artists) artists.add(c)
                        if (firstArtistId == null) firstArtistId = bId
                    }
                    bId.startsWith("MPREb") || bId.startsWith("OLAK5uy_") -> {
                        albumTitle = txt
                        albumId = bId
                    }
                    Regex("^\\d+:\\d{2}(:\\d{2})?$").matches(txt) -> durationSec = parseDurationSec(txt)
                    artists.isEmpty() -> {
                        val c = cleanArtist(txt)
                        if (c.isNotBlank()) artists.add(c)
                    }
                }
            }
        }

        val rawThumbs = card.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
        val rawThumbUrl = bestThumbnailUrl(rawThumbs)
        val thumb = rawThumbUrl?.let(::upgradeThumbnailUrl)
        val videoType = isVideoMusicType(watchEp)
        val isVideo = when {
            albumId != null -> false
            videoType != null -> videoType
            explicitVideoLabel -> true
            else -> hasPanoramicThumbnail(rawThumbs) || isVideoThumbnailUrl(rawThumbUrl)
        }

        if (isVideo) markVideoTrack( videoId)
        if (isLive) liveVideoIds.add(videoId)
        val finalArtist = artists.joinToString(", ").ifBlank { "Artista desconocido" }
        return YtTrack(
            url = "https://music.youtube.com/watch?v=$videoId",
            title = cleanTitle(rawTitle, finalArtist),
            artist = finalArtist,
            durationSec = durationSec,
            thumbnail = thumb,
            album = albumTitle,
            albumBrowseId = albumId,
            artistBrowseId = firstArtistId,
            isVideo = isVideo,
            isLive = isLive
        )

    }

    /** Lo que sale de abrir una canción: el audio y las recomendadas de YouTube ("a continuación"). */
    class Resolved(
        val audioUrl: String,
        val related: List<YtTrack>,
        val durationSec: Long = 0,
        val bitrate: Int = 0,
        val isLive: Boolean = false,
        val videoUrl: String? = null,
        val isVideoMuxed: Boolean = false,
        val at: Long = System.currentTimeMillis()
    )

    private val liveVideoIds = ConcurrentHashMap.newKeySet<String>()
    private val liveStreamTokens = ConcurrentHashMap.newKeySet<String>()

    fun isLiveUrl(url: String): Boolean {
        val vid = extractVideoId(url)
        if (vid != null && vid in liveVideoIds) return true
        if (url.contains(".m3u8") ||
            url.contains("yt_live_broadcast") ||
            url.contains("manifest.googlevideo.com")
        ) return true
        return liveStreamTokens.any { token -> url.contains(token) }
    }

    private fun registerLiveStream(trackUrl: String, resolvedUrl: String) {
        extractVideoId(trackUrl)?.let { liveVideoIds.add(it) }
        Regex("(?:[?&]id=|/id/)([^/&]+)").find(resolvedUrl)?.groupValues?.getOrNull(1)
            ?.takeIf { it.length >= 8 }
            ?.let { liveStreamTokens.add(it) }
    }
    fun markLiveVideo(urlOrId: String) {
        val vid = extractVideoId(urlOrId) ?: urlOrId.takeIf { it.length == 11 }
        if (vid != null) liveVideoIds.add(vid)
    }

    // Las direcciones de audio duran horas: volver a una canción ya abierta (o la siguiente, que se prepara antes de
    // que acabe la actual) no repite la ida y vuelta a YouTube, que es lo que más tarda.

    internal val USER_AGENT get() = Http.USER_AGENT_STRING

    private data class CachedAudio(val url: String, val averageBitrate: Int, val clen: Long?)
    private data class CachedVideo(val url: String, val height: Int, val bitrate: Int, val codec: String)

    private fun resolveStreamHeight(height: Int, resolution: String?): Int {
        if (height >= 144 ) return height
        return Regex("(\\d{3,4})p").find(resolution.orEmpty())
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
    private val supportsAv1: Boolean by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS)
                .codecInfos
                .any { info ->
                    !info.isEncoder && info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }
                }
        }.getOrDefault(false)
    }

    private fun codecPriority(codec: String): Int = when {
        codec.startsWith("avc") || codec.contains("h264") -> 0
        codec.startsWith("vp9") || codec.contains("vp09") -> 1
        codec.startsWith("av01") || codec.contains("av1") -> 2
        else -> 3
    }

    private fun isPlayableCodec(codec: String): Boolean =
        supportsAv1 || (!codec.startsWith("av01") && !codec.contains("av1"))
    private class CachedStreamEntry(
        val audioStreams: List<CachedAudio>,
        val videoOnlyStreams: List<CachedVideo>,
        val muxedStreams: List<CachedVideo>,
        val hlsUrl: String?,
        val related: List<YtTrack>,
        val durationSec: Long,
        val isLive: Boolean,
        val at: Long = System.currentTimeMillis()
    ) {
        fun toResolved(
            trackUrl: String,
            metered: Boolean,
            preferLength: Long?,
            maxVideoHeight: Int
        ): Resolved {
            val filteredRelated = related.filterNot { isBlocked(it.url, it.artist) }
            if (isLive) {
                val hls = hlsUrl ?: throw IOException("Directo sin manifiesto HLS")
                return Resolved(
                    audioUrl = hls,
                    related = filteredRelated,
                    durationSec = 0L,
                    bitrate = 128,
                    isLive = true,
                    videoUrl = hls,
                    isVideoMuxed = true,
                    at = at
                )
            }

            val best = (preferLength?.let { len -> audioStreams.firstOrNull { it.clen == len } })
                ?: (if (metered) audioStreams.filter { it.averageBitrate in 1..130 }.maxByOrNull { it.averageBitrate } else null)
                ?: audioStreams.maxByOrNull { it.averageBitrate }
                ?: throw IOException("Sin audio disponible")

            var videoUrl: String? = null
            var isVideoMuxed = false

            if (maxVideoHeight > 0) {
                val videoComparator = compareByDescending<CachedVideo> { it.height }
                    .thenBy { codecPriority(it.codec) }
                    .thenBy { it.bitrate }

                val playableOnly = videoOnlyStreams.filter { isPlayableCodec(it.codec) }
                val playableMuxed = muxedStreams.filter { isPlayableCodec(it.codec) }

                val pickedOnly = playableOnly.filter { it.height in 144..maxVideoHeight }.minWithOrNull(videoComparator)
                    ?: playableOnly.minByOrNull { it.height }

                val pickedMuxed = muxedStreams.filter { it.height in 144..maxVideoHeight }.minWithOrNull(videoComparator)
                    ?: playableMuxed.minByOrNull { it.height }

                when {
                    pickedOnly != null -> {
                        videoUrl = pickedOnly.url
                        isVideoMuxed = false
                        markVideoTrack(trackUrl)
                    }
                    pickedMuxed != null -> {
                        videoUrl = pickedMuxed.url
                        isVideoMuxed = true
                        markVideoTrack(trackUrl)
                    }
                }
            }

            return Resolved(
                audioUrl = best.url,
                related = filteredRelated,
                durationSec = durationSec,
                bitrate = best.averageBitrate,
                isLive = false,
                videoUrl = videoUrl,
                isVideoMuxed = isVideoMuxed,
                at = at
            )
        }
    }

    private val streamCache = object : LinkedHashMap<String, CachedStreamEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedStreamEntry>) = size > 40
    }
    private val locks = ConcurrentHashMap<String, Any>()
    private const val TTL_MS = 3L * 3600 * 1000



    /** Audio + video + recomendadas en una sola petición por videoId. Caduca en unas horas. */
    fun resolve(
        trackUrl: String,
        metered: Boolean = false,
        preferLength: Long? = null,
        maxVideoHeight: Int = 0
    ): Resolved {
        val cacheKey = extractVideoId(trackUrl) ?: trackUrl
        synchronized(streamCache) {
            streamCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.at < TTL_MS }?.let { cached ->
                return cached.toResolved(trackUrl, metered, preferLength, maxVideoHeight)
            }
        }

        return synchronized(locks.getOrPut(cacheKey) { Any() }) {
            synchronized(streamCache) {
                streamCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.at < TTL_MS }?.let { cached ->
                    return@synchronized cached.toResolved(trackUrl, metered, preferLength, maxVideoHeight)
                }
            }
            init
            val watchUrl = extractVideoId(trackUrl)?.let { "https://www.youtube.com/watch?v=$it"  } ?: trackUrl
            val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
            val isLiveStream = info.streamType == StreamType.LIVE_STREAM ||
                    info.streamType == StreamType.AUDIO_LIVE_STREAM ||
                    (info.audioStreams.isEmpty() && !info.hlsUrl.isNullOrBlank())

            val hls = info.hlsUrl?.takeIf { it.isNotBlank() }
            if (isLiveStream && hls != null) {
                registerLiveStream(trackUrl, hls)
            }

            val audioList = if (isLiveStream) emptyList() else info.audioStreams
                .filter { it.isUrl && !it.content.isNullOrBlank() }
                .map { CachedAudio(it.content, it.averageBitrate, clen(it.content)) }

            val videoOnlyList = if (isLiveStream) emptyList() else info.videoOnlyStreams
                .mapNotNull { stream ->
                    val h  = resolveStreamHeight(stream.height, stream.resolution)
                    if (!stream.isUrl || stream.content.isNullOrBlank() || h < 144) null
                    else CachedVideo(stream.content, h, stream.bitrate, stream.codec.orEmpty().lowercase())
                }

            val muxedList = if (isLiveStream) emptyList() else info.videoStreams
                .mapNotNull { stream ->
                    val h  = resolveStreamHeight(stream.height, stream.resolution)
                    if (!stream.isUrl || stream.content.isNullOrBlank() || h < 144) null
                    else CachedVideo(stream.content, h, stream.bitrate, stream.codec.orEmpty().lowercase())
                }

            val related = info.relatedItems.filterIsInstance<StreamInfoItem>()
                .filter { item ->
                    val nameLower = item.name.lowercase()
                    val cleanArtistName = cleanArtist(item.uploaderName.orEmpty())
                    val itemIsLive = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM
                    (item.duration >= 1L || itemIsLive) && UGC_FILTER.none { nameLower.contains(it) } && !isBlocked(item.url, cleanArtistName)
                }
                .map { item ->
                    val cleanArtistName = cleanArtist(item.uploaderName.orEmpty())
                    val cleanTitleName = cleanTitle(item.name, cleanArtistName)
                    val itemIsLive = item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM
                    if (itemIsLive) extractVideoId(item.url)?.let { liveVideoIds.add(it) }
                    YtTrack(
                        url = item.url,
                        title = cleanTitleName,
                        artist = cleanArtistName.ifEmpty { "Artista desconocido" },
                        durationSec = item.duration.coerceAtLeast(0L),
                        thumbnail = item.thumbnails.maxByOrNull { t -> t.width }?.url?.let(::upgradeThumbnailUrl),
                        isLive = itemIsLive
                    )
                }

            val entry = CachedStreamEntry(
                audioStreams = audioList,
                videoOnlyStreams = videoOnlyList,
                muxedStreams = muxedList,
                hlsUrl = hls,
                related = related,
                durationSec = info.duration.coerceAtLeast(0L),
                isLive = isLiveStream
            )
            synchronized(streamCache) { streamCache[cacheKey] = entry }
            entry.toResolved(trackUrl, metered, preferLength, maxVideoHeight)
        }
    }

    fun audioUrl(trackUrl: String): String = resolve(trackUrl).audioUrl

    internal fun clen(url: String) = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()

    /** "Artista - Canción (Official Video)" → "Canción" para buscar portadas; si el prefijo no es el artista, no se toca. */
    fun cleanTitle(raw: String, artist: String): String {
        val p = YoutubeTitleCleaner.parseFileName(raw)
        fun n(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        val a = n(artist); val pa = n(p.cleanArtist)
        val hasPrefix = p.cleanArtist != "Artista desconocido"
        return when {
            !hasPrefix -> p.cleanTitle.ifBlank { raw }
            pa.isNotEmpty() && a.isNotEmpty() && (a.contains(pa) || pa.contains(a)) -> p.cleanTitle.ifBlank { raw }
            else -> raw
        }
    }

    fun upgradeThumbnailUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return rawUrl
        return when {
            rawUrl.contains("googleusercontent.com") || rawUrl.contains("ggpht.com") -> {
                when {
                    Regex("=w\\d+-h\\d+").containsMatchIn(rawUrl) ->
                        rawUrl.replace(Regex("=w\\d+-h\\d+[^&?]*"), "=w800-h800-l90-rj")
                    Regex("=s\\d+").containsMatchIn(rawUrl) ->
                        rawUrl.replace(Regex("=s\\d+[^&?]*"), "=s800-c-k-c0x00ffffff-no-rj")
                    else -> rawUrl
                }
            }
            else -> rawUrl
        }
    }

    /** "Artista - Topic" / "ArtistaVEVO" → "Artista", para buscar la portada oficial. */
    fun cleanArtist(raw: String) = raw.replace(Regex("(?i)\\s*-\\s*topic$"), "").replace(Regex("(?i)vevo$"), "").trim()

    internal fun isVideoThumbnailUrl(url: String?): Boolean =
        !url.isNullOrBlank() && (url.contains("ytimg.com/vi/") || url.contains("youtube.com/vi/"))

    private fun isVideoMusicType(watchEndpoint: JSONObject?): Boolean? {
        val type = watchEndpoint
            ?.optJSONObject("watchEndpointMusicSupportedConfigs")
            ?.optJSONObject("watchEndpointMusicConfig")
            ?.optString("musicVideoType")
            .orEmpty()
        return when{
            type == "MUSIC_VIDEO_TYPE_ATV" -> false
            type.startsWith("MUSIC_VIDEO_TYPE") -> true
            else -> null
        }
    }

    private fun hasPanoramicThumbnail(thumbs: JSONArray?): Boolean{
        if (thumbs == null || thumbs.length() == 0) return false
        var bestW = 0
        var bestH = 0
        for (i in 0 until thumbs.length()){
            val t = thumbs.optJSONObject(i) ?: continue
            val w = t.optInt("width", 0)
            val h = t.optInt("height", 0)
            if (w >= bestW && w > 0 && h > 0){
                bestW = w
                bestH = h
            }
        }
        return bestW > 0 && bestH > 0 && bestW > bestH
    }
    private val VIDEO_ID_REGEX = Regex("(?:[?&]v=|youtu\\.be/)([a-zA-Z0-9_-]{11})")

    fun extractVideoId(url: String): String? =
        VIDEO_ID_REGEX.find(url)?.groupValues?.get(1)

    fun fetchRadioQueue(
        trackUrl: String,
        limit: Int = 49,
        fallbackQuery: String? = null
    ): List<YtTrack> {
        val videoId = extractVideoId(trackUrl) ?: return emptyList()

        fun requestMix(playlistId: String): List<YtTrack> {
            val payload = JSONObject().apply {
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20260101.01.00")
                    put("hl", "es")
                    put("gl", "CO")
                }))
                put("videoId", videoId)
                put("playlistId", playlistId)
                put("isAudioOnly", true)
            }.toString().toByteArray(Charsets.UTF_8)

            val conn = (URL("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", Http.USER_AGENT_STRING)
                setRequestProperty("Origin", "https://music.youtube.com")
                setRequestProperty("Referer", "https://music.youtube.com/")
                setRequestProperty("X-YouTube-Client-Name", "67")
                setRequestProperty("X-YouTube-Client-Version", "1.20260101.01.00")
            }

            val rawJson = try {
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                if (code == 429) throw ReCaptchaException("YouTube pide verificación", conn.url.toString())
                if (code !in 200..299) throw IOException("HTTP $code en next")
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }

            return parseRadioContents(rawJson, excludeVideoId = videoId, limit = limit)
        }

        // 1. Mix oficial de YouTube Music
        val primary = runCatching { requestMix("RDAMVM$videoId") }.getOrDefault(emptyList())
        if (primary.isNotEmpty()) return primary

        // 2. Mix estándar de YouTube (muy efectivo para directos musicales / radios 24/7)
        val generalMix = runCatching { requestMix("RD$videoId") }.getOrDefault(emptyList())
        if (generalMix.isNotEmpty()) return generalMix

        // 3. Respaldo por búsqueda de canciones si el directo no tiene Mix asociado
        val q = fallbackQuery?.trim().orEmpty()
        if (q.isNotEmpty()) {
            return runCatching {
                val body = JSONObject()
                    .put("query", q)
                    .put("params", "EgWKAQIIAWoKEAMQBBAJEAoQBQ==") // Filtro: Canciones
                parseFullSearchResponse(postInnerTube("search", body))
                    .tracks
                    .filter { !it.isLive && it.durationSec in 30L..1200L && extractVideoId(it.url) != videoId }
                    .take(limit)
            }.getOrDefault(emptyList())
        }

        return emptyList()
    }

    private fun parseRadioContents(rawJson: String, excludeVideoId: String, limit: Int): List<YtTrack> {
        val contents = JSONObject(rawJson)
            .optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("playlistPanelRenderer")
            ?.optJSONArray("contents") ?: return emptyList()

        val result = ArrayList<YtTrack>(minOf(contents.length(), limit))
        val seenIds = HashSet<String>(limit + 1).apply { add(excludeVideoId) }

        for (i in 0 until contents.length()){
            if (result.size >= limit) break
            val renderer = contents.optJSONObject(i)
                ?.optJSONObject("playlistPanelVideoRenderer") ?: continue

            val vid = renderer.optString("videoId").takeIf { it.isNotBlank() } ?: continue
            if (!seenIds.add(vid)) continue

            val rawTitle = firstRunText(renderer.optJSONObject("title")) ?: continue
            if (UGC_FILTER.any { rawTitle.lowercase().contains(it) }) continue

            val durationSec = parseDurationSec(firstRunText(renderer.optJSONObject("lengthText")))
            if (durationSec !in 30L..1200L) continue

            val rawArtist = extractArtistFromByline(renderer.optJSONObject("longBylineText"))
                ?: extractArtistFromByline(renderer.optJSONObject("shortBylineText"))
                    .orEmpty()
            val cleanedArtist = cleanArtist(rawArtist).ifEmpty { "Artista desconocido" }
            if (isBlocked("https://music.youtube.com/watch?v=$vid", cleanedArtist, videoId = vid)) continue
            val cleanedTitle = cleanTitle(rawTitle, cleanedArtist)

            val thumbs = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val rawThumb = bestThumbnailUrl(thumbs)
            val bestThumb = rawThumb?.let(::upgradeThumbnailUrl)
            val watchEp = renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
            val isVideo = isVideoMusicType(watchEp)
                ?: (hasPanoramicThumbnail(thumbs) || isVideoThumbnailUrl(rawThumb))

            if (isVideo) markVideoTrack(vid)
            result.add(
                YtTrack(
                    url = "https://music.youtube.com/watch?v=$vid",
                    title = cleanedTitle,
                    artist = cleanedArtist,
                    durationSec = durationSec,
                    thumbnail = bestThumb,
                    isVideo = isVideo
                )
            )
        }
        return result
    }

    private fun postInnerTube(endpoint: String, body: JSONObject): JSONObject{
        val payload = body.apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20260101.01.00")
                put("hl", "es")
                put("gl", "CO")
            }))
        }.toString().toByteArray(Charsets.UTF_8)

        val conn = (URL("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
            .openConnection() as HttpURLConnection).apply {

                connectTimeout = 10_000
            readTimeout= 10_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", Http.USER_AGENT_STRING)
            setRequestProperty("Origin", "https://music.youtube.com")
            setRequestProperty("Referer", "https://music.youtube.com/")
            setRequestProperty("X-YouTube-Client-Name", "67")
            setRequestProperty("X-YouTube-Client-Version", "1.20260101.01.00")
        }

        val rawJson = try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (code == 429) throw ReCaptchaException("YouTube pide verificación", conn.url.toString())
            if (code !in 200..299) throw IOException("HTTP $code en $endpoint")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }finally {
            conn.disconnect()
        }
        return JSONObject(rawJson)
    }

    private fun isCollectionBrowseId(id: String?): Boolean =
        !id.isNullOrBlank() && (
                id.startsWith("MPREb") ||
                        id.startsWith("VL") ||
                        id.startsWith("OLAK5uy_") ||
                        id.startsWith("PL") ||
                        id.startsWith("RDCLAK")
                )

    private fun normalizeCompare(raw: String): String =
        Normalizer.normalize(cleanArtist(raw), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .lowercase()
            .filter { it.isLetterOrDigit() }

    private fun matchesText(candidate: String, target: String): Boolean {
        val c = normalizeCompare(candidate)
        val t = normalizeCompare(target)
        if (c.isEmpty() || t.isEmpty()) return false
        if (c == t) return true
        if (c.length < 4 && t.length < 4) return false
        val shorter = minOf(c.length, t.length)
        val longer = maxOf(c.length, t.length)
        if (shorter.toFloat() / longer.toFloat() < 0.6f) return false
        return c.contains(t) || t.contains(c)
    }

    private fun isMetadataNoise(txt: String): Boolean {
        val lower = txt.lowercase().trim()
        if (lower in setOf(
                "canción", "cancion", "song", "vídeo", "video",
                "álbum", "album", "single", "sencillo", "ep",
                "lista de reproducción", "lista", "playlist",
                "artista", "artist", "episodio", "episode", "podcast"
            )
        ) return true
        return Regex("^\\d+([.,]\\d+)?\\s*[kmb]?\\s*(de\\s+)?(vistas|views|reproducciones|plays|suscriptores|subscribers|usuarios mensuales|oyentes mensuales|monthly listeners)$").matches(lower)
    }

    private fun isLiveLabel(txt: String): Boolean {
        val lower = txt.lowercase().trim()
        return lower == "en vivo" || lower == "live" || lower == "en directo" ||
                Regex("^\\d+([.,]\\d+)?\\s*[kmb]?\\s*(de\\s+)?(viendo|watching|espectadores|spectators|usuarios viendo|personas viendo)$").matches(lower)
    }

    /** Obtiene (artistBrowseId, albumBrowseId) exactos de una canción consultando InnerTube `next`. */
    private fun fetchTrackBrowseIds(trackUrl: String?): Pair<String?, String?> {
        val videoId = trackUrl?.let(::extractVideoId) ?: return null to null
        val json = runCatching {
            postInnerTube("next", JSONObject().put("videoId", videoId))
        }.getOrNull() ?: return null to null

        val contents = json.optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("playlistPanelRenderer")
            ?.optJSONArray("contents") ?: return null to null

        var targetRenderer: JSONObject? = null
        for (i in 0 until contents.length()) {
            val r = contents.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
            if (r.optString("videoId") == videoId) {
                targetRenderer = r
                break
            }
            if (targetRenderer == null && r.optBoolean("selected", false)) {
                targetRenderer = r
            }
        }
        if (targetRenderer == null && contents.length() > 0) {
            targetRenderer = contents.optJSONObject(0)?.optJSONObject("playlistPanelVideoRenderer")
        }

        var artistId: String? = null
        var albumId: String? = null
        val runs = targetRenderer?.optJSONObject("longBylineText")?.optJSONArray("runs")
            ?: targetRenderer?.optJSONObject("shortBylineText")?.optJSONArray("runs")
        if (runs != null) {
            for (i in 0 until runs.length()) {
                val bId = runs.optJSONObject(i)
                    ?.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId").orEmpty()
                if (artistId == null && bId.startsWith("UC")) artistId = bId
                if (albumId == null && (bId.startsWith("MPREb") || bId.startsWith("OLAK5uy_"))) albumId = bId
            }
        }
        return artistId to albumId
    }

    fun fetchArtistDetail(
        artistName: String,
        browseId: String? = null,
        fallbackThumb: String? = null,
        trackUrl: String? = null
    ): YtArtistDetail {
        val cleanName = cleanArtist(artistName).ifBlank { artistName }
        val resolvedId = (if (!browseId.isNullOrBlank() && browseId.startsWith("UC")) browseId else null)
            ?: fetchTrackBrowseIds(trackUrl).first
            ?: findArtistBrowseIdBySearch(cleanName)
            ?: return YtArtistDetail(cleanName, null, null, fallbackThumb, emptyList(), emptyList(), emptyList())

        val json = postInnerTube("browse", JSONObject().put("browseId", resolvedId))
        val header = json.optJSONObject("header")
        val immersive = header?.optJSONObject("musicImmersiveHeaderRenderer")
        val visual = header?.optJSONObject("musicVisualHeaderRenderer")
        val responsive = header?.optJSONObject("musicResponsiveHeaderRenderer")
        val activeHeader = immersive ?: visual ?: responsive

        val name = firstRunText(activeHeader?.optJSONObject("title")) ?: cleanName
        val subscribers = activeHeader?.optJSONObject("subscriptionButton")
            ?.optJSONObject("subscribeButtonRenderer")
            ?.let { btn ->
                firstRunText(btn.optJSONObject("subscriberCountText"))
                    ?: firstRunText(btn.optJSONObject("longSubscriberCountText"))
            }
        val headerThumb = bestThumbnailUrl(
            activeHeader?.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl) ?: fallbackThumb

        val topSongs = mutableListOf<YtTrack>()
        val albums = mutableListOf<YtItem>()
        val singles = mutableListOf<YtItem>()

        val sections = json.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")

        if (sections != null) {
            for (i in 0 until sections.length()) {
                val section = sections.optJSONObject(i) ?: continue
                section.optJSONObject("musicShelfRenderer")?.let { shelf ->
                    if (topSongs.isNotEmpty()) return@let
                    val items = shelf.optJSONArray("contents") ?: return@let
                    for (j in 0 until items.length()) {
                        val renderer = items.optJSONObject(j)
                            ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                        parseShelfTrack(renderer, defaultArtist = name, fallbackThumb = headerThumb)?.let(topSongs::add)
                    }
                    val bottomBrowse = shelf.optJSONObject("bottomEndpoint")?.optJSONObject("browseEndpoint")
                    val moreId = bottomBrowse?.optString("browseId")?.takeIf { it.isNotBlank() }
                    val moreParams = bottomBrowse?.optString("params")?.takeIf { it.isNotBlank() }
                    if (moreId != null) {
                        val expanded = runCatching {
                            fetchShelfTracksByBrowse(
                                browseId = moreId,
                                params = moreParams,
                                defaultArtist = name,
                                fallbackThumb = headerThumb,
                                limit = 30
                            )
                        }.getOrNull().orEmpty()
                        if (expanded.size > topSongs.size) {
                            topSongs.clear()
                            topSongs.addAll(expanded)
                        }
                    }
                }

                section.optJSONObject("musicCarouselShelfRenderer")?.let { carousel ->
                    val basicHeader = carousel.optJSONObject("header")
                        ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                    val shelfTitle = firstRunText(basicHeader?.optJSONObject("title")).orEmpty()
                    val isSingles = shelfTitle.contains("Single", ignoreCase = true) ||
                            shelfTitle.contains("Sencillo", ignoreCase = true) ||
                            shelfTitle.contains("EP", ignoreCase = true)
                    val isAlbums = !isSingles && (
                            shelfTitle.contains("Álbum", ignoreCase = true) ||
                                    shelfTitle.contains("Album", ignoreCase = true)
                            )
                    if (!isSingles && !isAlbums) return@let

                    val parsedItems = mutableListOf<YtItem>()
                    val items = carousel.optJSONArray("contents")
                    if (items != null) {
                        for (j in 0 until items.length()) {
                            val twoRow = items.optJSONObject(j)
                                ?.optJSONObject("musicTwoRowItemRenderer") ?: continue
                            parseCarouselRelease(twoRow)?.let(parsedItems::add)
                        }
                    }

                    val moreBrowse = basicHeader?.optJSONObject("moreContentButton")
                        ?.optJSONObject("buttonRenderer")
                        ?.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                    val moreId = moreBrowse?.optString("browseId")?.takeIf { it.isNotBlank() }
                    val moreParams = moreBrowse?.optString("params")?.takeIf { it.isNotBlank() }
                    if (moreId != null) {
                        val expanded = runCatching {
                            fetchDiscographyGrid(moreId, moreParams)
                        }.getOrNull().orEmpty()
                        if (expanded.size > parsedItems.size) {
                            parsedItems.clear()
                            parsedItems.addAll(expanded)
                        }
                    }

                    if (isSingles) singles.addAll(parsedItems) else albums.addAll(parsedItems)
                }
            }
        }

        return YtArtistDetail(
            name = name,
            browseId = resolvedId,
            subscribers = subscribers,
            thumbnail = headerThumb,
            topSongs = topSongs,
            albums = albums,
            singlesAndEps = singles
        )
    }

    private fun fetchDiscographyGrid(browseId: String, params: String?): List<YtItem> {
        val body = JSONObject().put("browseId", browseId)
        if (!params.isNullOrBlank()) body.put("params", params)
        val json = postInnerTube("browse", body)
        val sectionContents = json.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()

        val result = mutableListOf<YtItem>()
        for (i in 0 until sectionContents.length()) {
            val sec = sectionContents.optJSONObject(i) ?: continue
            val gridItems = sec.optJSONObject("gridRenderer")?.optJSONArray("items")
            if (gridItems != null) {
                for (j in 0 until gridItems.length()) {
                    val twoRow = gridItems.optJSONObject(j)
                        ?.optJSONObject("musicTwoRowItemRenderer") ?: continue
                    parseCarouselRelease(twoRow)?.let(result::add)
                }
            }
        }
        return result
    }

    private fun fetchShelfTracksByBrowse(
        browseId: String,
        params: String? = null,
        defaultArtist: String,
        fallbackThumb: String?,
        limit: Int = 30,
        albumTitle: String? = null,
        albumBrowseId: String? = null
    ): List<YtTrack> {
        val body = JSONObject().put("browseId", browseId)
        if (!params.isNullOrBlank()) body.put("params", params)
        val json = postInnerTube("browse", body)
        return extractTracksFromBrowseJson(json, defaultArtist, fallbackThumb, limit, albumTitle, albumBrowseId)
    }

    private fun extractTracksFromBrowseJson(
        json: JSONObject,
        defaultArtist: String,
        fallbackThumb: String?,
        limit: Int = 100,
        albumTitle: String? = null,
        albumBrowseId: String? = null
    ): List<YtTrack> {
        val contentsRoot = json.optJSONObject("contents") ?: return emptyList()
        val sectionList = contentsRoot
            .optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?: contentsRoot
                .optJSONObject("twoColumnBrowseResultsRenderer")
                ?.optJSONObject("secondaryContents")
                ?.optJSONObject("sectionListRenderer")
            ?: return emptyList()

        val sectionContents = sectionList.optJSONArray("contents") ?: return emptyList()
        val result = ArrayList<YtTrack>(minOf(limit, 40))

        for (i in 0 until sectionContents.length()) {
            if (result.size >= limit) break
            val sec = sectionContents.optJSONObject(i) ?: continue
            val shelfItems = sec.optJSONObject("musicPlaylistShelfRenderer")?.optJSONArray("contents")
                ?: sec.optJSONObject("musicShelfRenderer")?.optJSONArray("contents")
                ?: continue

            for (j in 0 until shelfItems.length()) {
                if (result.size >= limit) break
                val renderer = shelfItems.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                parseShelfTrack(
                    renderer = renderer,
                    defaultArtist = defaultArtist,
                    fallbackThumb = fallbackThumb,
                    albumTitle = albumTitle,
                    albumBrowseId = albumBrowseId
                )?.let(result::add)
            }
        }
        return result
    }

    /** Resuelve la ficha de un álbum o playlist en YT Music (carátula, artista, año, duración y pistas). */
    fun fetchAlbumDetail(
        albumTitle: String,
        artistName: String = "",
        trackTitle: String = "",
        browseId: String? = null,
        fallbackThumb: String? = null,
        trackUrl: String? = null
    ): YtAlbumDetail {
        val cleanAlbum = albumTitle.takeUnless { it.equals("YouTube Music", ignoreCase = true) }.orEmpty().trim()
        val cleanArtistName = cleanArtist(artistName)
        val targetVideoId = trackUrl?.let(::extractVideoId)

        val resolvedId = (if (isCollectionBrowseId(browseId)) browseId else null)
            ?: fetchTrackBrowseIds(trackUrl).second
            ?: (if (cleanAlbum.isNotBlank()) findAlbumBrowseIdBySearch(cleanAlbum, cleanArtistName) else null)
            ?: (if (trackTitle.isNotBlank() && targetVideoId != null) findAlbumBrowseIdFromSongSearch(trackTitle, cleanArtistName, targetVideoId) else null)
            ?: return YtAlbumDetail(
                title = cleanAlbum.ifBlank { trackTitle.ifBlank { "Álbum no disponible" } },
                artist = cleanArtistName.ifBlank { "Artista desconocido" },
                year = null,
                trackCountText = null,
                durationText = null,
                thumbnail = fallbackThumb,
                browseId = null,
                tracks = emptyList()
            )

        val isPlaylist = !resolvedId.startsWith("MPREb")
        val json = postInnerTube("browse", JSONObject().put("browseId", resolvedId))

        val headerRoot = json.optJSONObject("header")
        val editableHeader = headerRoot?.optJSONObject("musicEditablePlaylistDetailHeaderRenderer")?.optJSONObject("header")
        val twoColSection0 = json.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.optJSONObject(0)

        val header = headerRoot?.optJSONObject("musicDetailHeaderRenderer")
            ?: editableHeader?.optJSONObject("musicDetailHeaderRenderer")
            ?: editableHeader?.optJSONObject("musicResponsiveHeaderRenderer")
            ?: twoColSection0?.optJSONObject("musicResponsiveHeaderRenderer")
            ?: twoColSection0?.optJSONObject("musicEditablePlaylistDetailHeaderRenderer")
                ?.optJSONObject("header")
                ?.optJSONObject("musicResponsiveHeaderRenderer")

        val title = firstRunText(header?.optJSONObject("title")) ?: cleanAlbum.ifBlank { "Álbum" }
        val subtitleRuns = header?.optJSONObject("subtitle")?.optJSONArray("runs")
        val straplineRuns = header?.optJSONObject("straplineTextOne")?.optJSONArray("runs")

        var parsedArtist = if (isPlaylist) "" else cleanArtistName
        var parsedYear: String? = null
        if (straplineRuns != null && straplineRuns.length() > 0) {
            parsedArtist = straplineRuns.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() } ?: parsedArtist
        }
        if (subtitleRuns != null) {
            for (i in 0 until subtitleRuns.length()) {
                val txt = subtitleRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                if (Regex("^\\d{4}$").matches(txt)) parsedYear = txt
                else if (parsedArtist.isBlank() && txt.isNotBlank() && txt != "•" && !isMetadataNoise(txt)) {
                    parsedArtist = txt
                }
            }
        }

        val secondRuns = header?.optJSONObject("secondSubtitle")?.optJSONArray("runs")
        var trackCountText: String? = null
        var durationText: String? = null
        if (secondRuns != null) {
            for (i in 0 until secondRuns.length()) {
                val txt = secondRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                if (txt.isBlank() || txt == "•") continue
                if (trackCountText == null) trackCountText = txt else durationText = txt
            }
        }

        val coverThumb = bestThumbnailUrl(
            header?.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
                ?: header?.optJSONObject("thumbnail")
                    ?.optJSONObject("croppedSquareThumbnailRenderer")
                    ?.optJSONObject("thumbnail")
                    ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl) ?: fallbackThumb

        val tracks = extractTracksFromBrowseJson(
            json = json,
            defaultArtist = if (isPlaylist) "" else parsedArtist.ifBlank { "Artista desconocido" },
            fallbackThumb = coverThumb,
            limit = 100,
            albumTitle = if (isPlaylist) null else title,
            albumBrowseId = if (isPlaylist) null else resolvedId
        )

        return YtAlbumDetail(
            title = title,
            artist = parsedArtist.ifBlank { cleanArtistName.ifBlank { "YouTube Music" } },
            year = parsedYear,
            trackCountText = trackCountText ?: if (tracks.isNotEmpty()) "${tracks.size} canciones" else null,
            durationText = durationText,
            thumbnail = coverThumb,
            browseId = resolvedId,
            tracks = tracks
        )
    }

    private fun findArtistBrowseIdBySearch(artistName: String): String? {
        if (artistName.isBlank()) return null
        val candidates = buildList {
            add(artistName.trim())
            val primary = artistName.split(Regex("\\s*(?:,|&|\\by\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b)\\s*", RegexOption.IGNORE_CASE))
                .firstOrNull()?.trim().orEmpty()
            if (primary.isNotBlank() && !primary.equals(artistName.trim(), ignoreCase = true)) {
                add(primary)
            }
        }
        for (query in candidates) {
            val json = postInnerTube("search", JSONObject().apply {
                put("query", query)
                put("params", "EgWKAQIgAWoKEAMQBBAJEAoQBQ==")
            })
            val sections = json.optJSONObject("contents")
                ?.optJSONObject("tabbedSearchResultsRenderer")
                ?.optJSONArray("tabs")
                ?.optJSONObject(0)
                ?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: continue

            for (i in 0 until sections.length()) {
                val items = sections.optJSONObject(i)
                    ?.optJSONObject("musicShelfRenderer")
                    ?.optJSONArray("contents") ?: continue
                for (j in 0 until items.length()) {
                    val renderer = items.optJSONObject(j)
                        ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                    val id = renderer.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId")
                        ?.takeIf { it.startsWith("UC") } ?: continue
                    val foundName = firstRunText(
                        renderer.optJSONArray("flexColumns")
                            ?.optJSONObject(0)
                            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.optJSONObject("text")
                    ).orEmpty()
                    if (matchesText(foundName, query)) return id
                }
            }
        }
        return null
    }

    private fun findAlbumBrowseIdBySearch(albumTitle: String, artistName: String): String? {
        if (albumTitle.isBlank()) return null
        val query = "$albumTitle $artistName".trim()
        val json = postInnerTube("search", JSONObject().apply {
            put("query", query)
            put("params", "EgWKAQIYAWoKEAMQBBAJEAoQBQ==")
        })
        val sections = json.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return null

        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)
                ?.optJSONObject("musicShelfRenderer")
                ?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val renderer = items.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                val id = renderer.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId")
                    ?.takeIf { it.startsWith("MPREb") } ?: continue
                val flexCols = renderer.optJSONArray("flexColumns") ?: continue
                val foundTitle = firstRunText(
                    flexCols.optJSONObject(0)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                ).orEmpty()
                if (!matchesText(foundTitle, albumTitle)) continue

                if (artistName.isNotBlank()) {
                    val col1Text = buildString {
                        val runs = flexCols.optJSONObject(1)
                            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.optJSONObject("text")
                            ?.optJSONArray("runs")
                        if (runs != null) {
                            for (r in 0 until runs.length()) {
                                append(runs.optJSONObject(r)?.optString("text").orEmpty())
                            }
                        }
                    }
                    if (!matchesText(col1Text, artistName)) continue
                }
                return id
            }
        }
        return null
    }

    private fun findAlbumBrowseIdFromSongSearch(
        trackTitle: String,
        artistName: String,
        targetVideoId: String? = null
    ): String? {
        val query = "$trackTitle $artistName".trim()
        if (query.isBlank()) return null
        val json = postInnerTube("search", JSONObject().apply {
            put("query", query)
            put("params", "EgWKAQIIAWoKEAMQBBAJEAoQBQ==")
        })
        val sections = json.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return null

        var fallbackMatchId: String? = null
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)
                ?.optJSONObject("musicShelfRenderer")
                ?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val renderer = items.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                val vid = renderer.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
                val flexCols = renderer.optJSONArray("flexColumns") ?: continue
                val foundTitle = firstRunText(
                    flexCols.optJSONObject(0)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                ).orEmpty()

                var foundAlbumId: String? = null
                val col1Builder = StringBuilder()
                val runs = flexCols.optJSONObject(1)
                    ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                    ?.optJSONObject("text")
                    ?.optJSONArray("runs")
                if (runs != null) {
                    for (r in 0 until runs.length()) {
                        val run = runs.optJSONObject(r) ?: continue
                        col1Builder.append(run.optString("text"))
                        val bId = run.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("browseEndpoint")
                            ?.optString("browseId").orEmpty()
                        if (foundAlbumId == null && bId.startsWith("MPREb")) foundAlbumId = bId
                    }
                }
                if (foundAlbumId == null) continue

                if (!targetVideoId.isNullOrBlank() && vid == targetVideoId) {
                    return foundAlbumId
                }
                if (fallbackMatchId == null && normalizeCompare(foundTitle) == normalizeCompare(trackTitle) &&
                    (artistName.isBlank() || matchesText(col1Builder.toString(), artistName))
                ) {
                    fallbackMatchId = foundAlbumId
                }
            }
        }
        return fallbackMatchId
    }

    private fun parseShelfTrack(
        renderer: JSONObject,
        defaultArtist: String,
        fallbackThumb: String?,
        albumTitle: String? = null,
        albumBrowseId: String? = null
    ): YtTrack? {
        val flexCols = renderer.optJSONArray("flexColumns") ?: return null
        val col0Text = flexCols.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
        val rawTitle = firstRunText(col0Text) ?: return null

        val watchEp = col0Text?.optJSONArray("runs")
            ?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?: renderer.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
            ?: renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")

        val videoId = renderer.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: watchEp?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: return null

        val artists = mutableListOf<String>()
        var firstArtistId: String? = null
        var parsedAlbum = albumTitle
        var parsedAlbumId = albumBrowseId
        var durationSec = 0L
        var explicitVideoLabel = false
        var isLive = false

        val col1Runs = flexCols.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
        if (col1Runs != null) {
            for (r in 0 until col1Runs.length()) {
                val run = col1Runs.optJSONObject(r) ?: continue
                val txt = run.optString("text").trim()
                if (txt.equals("vídeo", ignoreCase = true) || txt.equals("video", ignoreCase = true)) {
                    explicitVideoLabel = true
                    continue
                }
                if (isLiveLabel(txt)) {
                    isLive = true
                    continue
                }
                if (txt.isBlank() || txt == "•" || txt == "," || txt == "&" || txt.equals("y", ignoreCase = true) || isMetadataNoise(txt)) continue
                val bId = run.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId").orEmpty()
                when {
                    bId.startsWith("UC") -> {
                        val cleaned = cleanArtist(txt)
                        if (cleaned.isNotBlank() && cleaned !in artists) artists.add(cleaned)
                        if (firstArtistId == null) firstArtistId = bId
                    }
                    bId.startsWith("MPREb") || bId.startsWith("OLAK5uy_") -> {
                        parsedAlbum = txt
                        parsedAlbumId = bId
                    }
                    Regex("^\\d+:\\d{2}(:\\d{2})?$").matches(txt) -> durationSec = parseDurationSec(txt)
                    parsedAlbum == null -> {
                        val cleaned = cleanArtist(txt)
                        if (cleaned.isNotBlank() && cleaned !in artists) artists.add(cleaned)
                    }
                }
            }
        }

        if (durationSec == 0L) {
            val fixedRuns = renderer.optJSONArray("fixedColumns")
                ?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
            durationSec = parseDurationSec(fixedRuns?.optJSONObject(0)?.optString("text"))
        }

        val badges = renderer.optJSONArray("badges")
        if (badges != null) {
            for (b in 0 until badges.length()) {
                val badgeObj = badges.optJSONObject(b) ?: continue
                if (badgeObj.has("liveBadgeRenderer")) isLive = true
                val style = badgeObj.optJSONObject("musicInlineBadgeRenderer")
                    ?.optJSONObject("icon")
                    ?.optString("iconType").orEmpty()
                if (style.contains("LIVE", ignoreCase = true)) isLive = true
            }
        }

        val rawThumbs = renderer.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
        val rawThumbUrl = bestThumbnailUrl(rawThumbs)
        val thumb = rawThumbUrl?.let(::upgradeThumbnailUrl) ?: fallbackThumb
        val videoType = isVideoMusicType(watchEp)
        val isVideo = when {
            parsedAlbumId != null -> false
            videoType != null -> videoType
            explicitVideoLabel -> true
            else -> hasPanoramicThumbnail(rawThumbs) || isVideoThumbnailUrl(rawThumbUrl)
        }

        val url = "https://music.youtube.com/watch?v=$videoId"
        val titleArtistFallback = YoutubeTitleCleaner.parseFileName(rawTitle).cleanArtist
            .takeIf { it.isNotBlank() && it != "Artista desconocido" }

        val finalArtist = when {
            artists.isNotEmpty() -> artists.joinToString(", ")
            defaultArtist.isNotBlank() -> cleanArtist(defaultArtist)
            !titleArtistFallback.isNullOrBlank() -> cleanArtist(titleArtistFallback)
            else -> if (isLive) "Radio en vivo" else "Artista desconocido"
        }

        if (isLive) liveVideoIds.add(videoId)
        if (isVideo) markVideoTrack(url)
        return YtTrack(
            url = url,
            title = cleanTitle(rawTitle, finalArtist),
            artist = finalArtist,
            durationSec = durationSec,
            thumbnail = thumb,
            album = parsedAlbum,
            albumBrowseId = parsedAlbumId,
            artistBrowseId = firstArtistId,
            isVideo = isVideo,
            isLive = isLive
        )
    }
    private fun parseCarouselRelease(twoRow: JSONObject): YtItem? {
        val browseId = twoRow.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId")
            ?.takeIf { it.isNotBlank() } ?: return null
        val title = firstRunText(twoRow.optJSONObject("title")) ?: return null
        val subRuns = twoRow.optJSONObject("subtitle")?.optJSONArray("runs")
        val subtitle = buildString {
            if (subRuns != null) {
                for (i in 0 until subRuns.length()) {
                    append(subRuns.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
        }.trim()
        val thumb = bestThumbnailUrl(
            twoRow.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl)
        return YtItem(
            title = title,
            subtitle = subtitle,
            thumbnail = thumb,
            track = null,
            browseId = browseId
        )
    }
    private fun firstRunText(obj: JSONObject?): String? =
        obj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }

    private fun extractArtistFromByline(byline: JSONObject?): String? {
        val runs = byline?.optJSONArray("runs") ?: return  null
        val sb = StringBuilder()
        for (i in 0 until runs.length()){
            val text = runs.optJSONObject(i)?.optString("text").orEmpty()
            if (text.contains("•")) break
            sb.append(text)
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() } ?: firstRunText(byline)
    }

    private fun bestThumbnailUrl(thumbs: JSONArray?): String? {
        if (thumbs == null ||  thumbs.length() == 0) return null
        var bestUrl: String? = null
        var maxWidth = -1
        for (i in 0 until thumbs.length()){
            val t = thumbs.optJSONObject(i) ?: continue
            val w = t.optInt("width", 0)
            val u = t.optString("url")
            if (u.isNotBlank() && w >= maxWidth){
                maxWidth = w
                bestUrl = u
            }
        }
        return bestUrl
    }

    private fun parseDurationSec(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val parts = raw.split(":").mapNotNull { it.trim().toLongOrNull() }
        if (parts.isEmpty()) return 0L
        return parts.fold(0L) {acc, value -> acc * 60L + value}
    }

    /** Descargador mínimo que pide el extractor. */
    private object Http : Downloader() {
        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = 15000
                c.requestMethod = request.httpMethod()
                c.setRequestProperty("User-Agent", USER_AGENT_STRING)
                request.headers().forEach { (k, values) ->
                    c.setRequestProperty(k, values.joinToString(", "))
                }
                request.dataToSend()?.let { c.doOutput = true; c.outputStream.use { o -> o.write(it) } }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("YouTube pide verificación", request.url())
                val body = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
                val headers = c.headerFields.filterKeys { it != null }.mapKeys { it.key!! }
                return Response(code, c.responseMessage.orEmpty(), headers, String(body, Charsets.UTF_8), c.url.toString())
            } finally { c.disconnect() }
        }

        internal const val USER_AGENT_STRING = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"
    }

    suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO){
        if (query.isBlank()) return@withContext emptyList()
        try {
            val response = postInnerTube("music/get_search_suggestions", JSONObject().put("input", query))
            val contents = response
                .optJSONArray("contents")
                ?.optJSONObject(0)
                ?.optJSONObject("searchSuggestionsSectionRenderer")
                ?.optJSONArray("contents") ?: return@withContext emptyList()

            buildList {
                for (i in 0 until contents.length()){
                    val runs = contents.optJSONObject(i)
                        ?.optJSONObject("searchSuggestionRenderer")
                        ?.optJSONObject("suggestion")
                        ?.optJSONArray("runs") ?: continue

                    val text = buildString {
                        for (j in 0 until runs.length()){
                            append(runs.optJSONObject(j)?.optString("text").orEmpty())
                        }
                    }.trim()

                    if (text.isNotEmpty()) add(text)
                    if (size >= 6) break
                }
            }
        }catch (_: Exception){
            emptyList()
        }
    }

    suspend fun searchAll(query: String): YtSearchResponse = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext YtSearchResponse()

        var firstError: Throwable? = null

        suspend fun queryInnerTube(params: String? = null): JSONObject? {
            return runCatching {
                val body = JSONObject().put("query", cleanQuery)
                if (!params.isNullOrBlank()) body.put("params", params)
                postInnerTube("search", body)
            }.onFailure { if (firstError == null) firstError = it }.getOrNull()
        }

        val (mainJson, songsJson, albumsJson, playlistsJson, artistsJson) = coroutineScope {
            val mainDef = async { queryInnerTube() }
            val songsDef = async { queryInnerTube("EgWKAQIIAWoKEAMQBBAJEAoQBQ==") }
            val albumsDef = async { queryInnerTube("EgWKAQIYAWoKEAMQBBAJEAoQBQ==") }
            val playlistsDef = async { queryInnerTube("EgeKAQQoAEABagoQAxAEEAkQChAF") }
            val artistsDef = async { queryInnerTube("EgWKAQIgAWoKEAMQBBAJEAoQBQ==") }
            listOf(
                mainDef.await(),
                songsDef.await(),
                albumsDef.await(),
                playlistsDef.await(),
                artistsDef.await()
            )
        }

        if (mainJson == null && songsJson == null && albumsJson == null && playlistsJson == null && artistsJson == null) {
            firstError?.let { throw it }
        }

        var topResult: YtTopResult? = null
        val tracks = mutableListOf<YtTrack>()
        val albums = mutableListOf<YtTopResult.Album>()
        val playlists = mutableListOf<YtTopResult.Playlist>()
        val artists = mutableListOf<YtTopResult.Artist>()
        val seenVideoIds = HashSet<String>()
        val seenBrowseIds = HashSet<String>()

        fun mergeResponse(part: YtSearchResponse, allowTopResult: Boolean) {
           val tr = part.topResult
            if (allowTopResult && topResult == null && tr != null) {
                topResult = tr
                when (tr) {
                    is YtTopResult.Artist -> seenBrowseIds.add(tr.browseId)
                    is YtTopResult.Album -> seenBrowseIds.add(tr.browseId)
                    is YtTopResult.Playlist -> seenBrowseIds.add(tr.browseId)
                }
            }
            for (t in part.tracks) {
                val vid = extractVideoId(t.url) ?: continue
                if (seenVideoIds.add(vid)) tracks.add(t)
            }
            for (a in part.albums) {
                if (seenBrowseIds.add(a.browseId)) albums.add(a)
            }
            for (p in part.playlists) {
                if (seenBrowseIds.add(p.browseId)) playlists.add(p)
            }
            for (ar in part.artists) {
                if (seenBrowseIds.add(ar.browseId)) artists.add(ar)
            }
        }

        mainJson?.let { mergeResponse(parseFullSearchResponse(it), allowTopResult = true) }
        songsJson?.let { mergeResponse(parseFullSearchResponse(it), allowTopResult = false) }
        albumsJson?.let { mergeResponse(parseFullSearchResponse(it), allowTopResult = false) }
        playlistsJson?.let { mergeResponse(parseFullSearchResponse(it), allowTopResult = false) }
        artistsJson?.let { mergeResponse(parseFullSearchResponse(it), allowTopResult = false) }

        if (tracks.isEmpty() && topResult == null && albums.isEmpty() && playlists.isEmpty() && artists.isEmpty()) {
            return@withContext YtSearchResponse(tracks = search(cleanQuery))
        }

        YtSearchResponse(
            topResult = topResult,
            tracks = tracks,
            albums = albums,
            playlists = playlists,
            artists = artists
        )
    }

    private fun parseFullSearchResponse(json: JSONObject): YtSearchResponse {
        val sections = json.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return YtSearchResponse()

        var topResult: YtTopResult? = null
        val tracks = mutableListOf<YtTrack>()
        val albums = mutableListOf<YtTopResult.Album>()
        val playlists = mutableListOf<YtTopResult.Playlist>()
        val artists = mutableListOf<YtTopResult.Artist>()
        val seenVideoIds = HashSet<String>()
        val seenBrowseIds = HashSet<String>()

        fun addTrack(track: YtTrack?) {
            if (track == null) return
            val vid = extractVideoId(track.url) ?: return
            if (!seenVideoIds.add(vid)) return
            if (UGC_FILTER.any { track.title.lowercase().contains(it) }) return
            if (isBlocked(track.url, track.artist, videoId = vid)) return
            tracks.add(track)
        }

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue

            sec.optJSONObject("musicCardShelfRenderer")?.let { card ->
                var cardArtistContext = ""
                if (topResult == null) {
                    val parsedTop = parseCardShelfTopResult(card)
                    topResult = parsedTop
                    when (parsedTop) {
                        is YtTopResult.Artist -> {
                            seenBrowseIds.add(parsedTop.browseId)
                            cardArtistContext = parsedTop.name
                        }
                        is YtTopResult.Album -> {
                            seenBrowseIds.add(parsedTop.browseId)
                            cardArtistContext = parsedTop.artist
                        }
                        is YtTopResult.Playlist -> {
                            seenBrowseIds.add(parsedTop.browseId)
                        }
                        null -> {
                            val cardTrack = parseCardShelfTrack(card)
                            addTrack(cardTrack)
                            cardArtistContext = cardTrack?.artist.orEmpty()
                        }
                    }
                }
                val cardItems = card.optJSONArray("contents")
                if (cardItems != null) {
                    for (j in 0 until cardItems.length()) {
                        val r = cardItems.optJSONObject(j)
                            ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                        addTrack(parseShelfTrack(r, defaultArtist = cardArtistContext, fallbackThumb = null))
                    }
                }
            }

            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                val items = shelf.optJSONArray("contents") ?: return@let
                for (j in 0 until items.length()) {
                    val renderer = items.optJSONObject(j)
                        ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue

                    val track = parseShelfTrack(renderer, defaultArtist = "", fallbackThumb = null)
                    if (track != null) {
                        addTrack(track)
                        continue
                    }

                    when (val entity = parseShelfBrowseEntity(renderer)) {
                        is YtTopResult.Artist -> {
                            if (!isBlocked("", entity.name) && seenBrowseIds.add(entity.browseId)) {
                                artists.add(entity)
                            }
                        }
                        is YtTopResult.Album -> {
                            if (!isBlocked("", entity.artist) && seenBrowseIds.add(entity.browseId)) {
                                albums.add(entity)
                            }
                        }
                        is YtTopResult.Playlist -> {
                            if (seenBrowseIds.add(entity.browseId)) {
                                playlists.add(entity)
                            }
                        }
                        null -> Unit
                    }
                }
            }
        }

        return YtSearchResponse(
            topResult = topResult,
            tracks = tracks,
            albums = albums,
            playlists = playlists,
            artists = artists
        )
    }

    private fun parseCardShelfTopResult(card: JSONObject): YtTopResult? {
        val titleRun = card.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)
            ?: card.optJSONObject("header")
                ?.optJSONObject("musicCardShelfHeaderBasicRenderer")
                ?.optJSONObject("title")
                ?.optJSONArray("runs")
                ?.optJSONObject(0)
        val rawTitle = titleRun?.optString("text")?.takeIf { it.isNotBlank() } ?: return null
        val nav = titleRun.optJSONObject("navigationEndpoint") ?: card.optJSONObject("onTap")
        val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.isNotBlank() }
            ?: return null

        val thumb = bestThumbnailUrl(
            card.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl).orEmpty()

        val subRuns = card.optJSONObject("subtitle")?.optJSONArray("runs")

        return when {
            browseId.startsWith("UC") -> {
                val subtitle = buildString {
                    if (subRuns != null) {
                        for (i in 0 until subRuns.length()) {
                            append(subRuns.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim().ifBlank { "Artista" }
                YtTopResult.Artist(
                    browseId = browseId,
                    name = cleanArtist(rawTitle),
                    subtitle = subtitle,
                    thumbnail = thumb
                )
            }
            browseId.startsWith("MPREb") || browseId.startsWith("OLAK5uy_") -> {
                var artist = ""
                var year = ""
                if (subRuns != null) {
                    for (i in 0 until subRuns.length()) {
                        val txt = subRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                        if (txt.isBlank() || txt == "•" || txt == "," || txt == "&" || isMetadataNoise(txt)) continue
                        if (Regex("^\\d{4}$").matches(txt)) {
                            year = txt
                        } else if (artist.isBlank()) {
                            artist = cleanArtist(txt)
                        }
                    }
                }
                YtTopResult.Album(
                    browseId = browseId,
                    title = rawTitle,
                    artist = artist.ifBlank { "Artista desconocido" },
                    year = year,
                    thumbnail = thumb
                )
            }
            browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> {
                val subtitle = buildString {
                    if (subRuns != null) {
                        for (i in 0 until subRuns.length()) {
                            append(subRuns.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim().ifBlank { "Playlist" }
                YtTopResult.Playlist(
                    browseId = browseId,
                    title = rawTitle,
                    subtitle = subtitle,
                    thumbnail = thumb
                )
            }
            else -> null
        }
    }

    private fun parseShelfBrowseEntity(renderer: JSONObject): YtTopResult? {
        val flexCols = renderer.optJSONArray("flexColumns") ?: return null
        val col0Text = flexCols.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
        val title = firstRunText(col0Text) ?: return null

        val browseId = renderer.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId")
            ?.takeIf { it.isNotBlank() }
            ?: col0Text?.optJSONArray("runs")
                ?.optJSONObject(0)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.isNotBlank() }
            ?: return null

        val thumb = bestThumbnailUrl(
            renderer.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl).orEmpty()

        val col1Runs = flexCols.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")

        return when {
            browseId.startsWith("UC") -> {
                val subtitle = buildString {
                    if (col1Runs != null) {
                        for (i in 0 until col1Runs.length()) {
                            append(col1Runs.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim().ifBlank { "Artista" }
                YtTopResult.Artist(
                    browseId = browseId,
                    name = cleanArtist(title),
                    subtitle = subtitle,
                    thumbnail = thumb
                )
            }
            browseId.startsWith("MPREb") || browseId.startsWith("OLAK5uy_") -> {
                var artist = ""
                var year = ""
                if (col1Runs != null) {
                    for (i in 0 until col1Runs.length()) {
                        val txt = col1Runs.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                        if (txt.isBlank() || txt == "•" || txt == "," || txt == "&" || isMetadataNoise(txt)) continue
                        if (Regex("^\\d{4}$").matches(txt)) {
                            year = txt
                        } else if (artist.isBlank()) {
                            artist = cleanArtist(txt)
                        }
                    }
                }
                YtTopResult.Album(
                    browseId = browseId,
                    title = title,
                    artist = artist.ifBlank { "Artista desconocido" },
                    year = year,
                    thumbnail = thumb
                )
            }
            browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") -> {
                val subtitle = buildString {
                    if (col1Runs != null) {
                        for (i in 0 until col1Runs.length()) {
                            append(col1Runs.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim().ifBlank { "Playlist" }
                YtTopResult.Playlist(
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumbnail = thumb
                )
            }
            else -> null
        }
    }

    fun getVideoQuality(context: android.content.Context): VideoQuality{
        val raw = context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE)
            .getString("yt_video_quality", null)
        return runCatching { VideoQuality.valueOf(raw.orEmpty()) }.getOrDefault(VideoQuality.AUTO)
    }

    fun setVideoQuality(context: android.content.Context, quality: VideoQuality){
        context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putString("yt_video_quality", quality.name).apply()
    }

    private val videoTracksIds = ConcurrentHashMap.newKeySet<String>()

    fun markVideoTrack(urlOrId: String){
        val vid = extractVideoId(urlOrId) ?: urlOrId.takeIf { it.length == 11 }
        if (vid != null) videoTracksIds.add(vid)
    }

    fun isKnownVideo(url: String): Boolean {
        val vid = extractVideoId(url)
        return vid != null && vid in videoTracksIds
    }
}
