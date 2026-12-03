package com.example.creproductor.data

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
import org.json.JSONArray
import org.json.JSONObject

/** Una canción de YouTube Music tal como la devuelve la búsqueda. */
data class YtTrack(
    val url: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumbnail: String?,
    val album: String? = null,
    val albumBrowseId: String? = null,
    val artistBrowseId: String? = null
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

/**
 * YouTube Music sin cuenta, con [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPLv3): él se
 * encarga de InnerTube, de descifrar las direcciones y de seguir los cambios de YouTube. Es una vía no oficial: puede
 * dejar de funcionar sin aviso y va contra los términos de YouTube, por eso es opcional y apagada por defecto.
 * Todo bloquea: llamar fuera del hilo principal.
 */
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

    /** Lo que sale de abrir una canción: el audio y las recomendadas de YouTube ("a continuación"). */
    class Resolved(val audioUrl: String, val related: List<YtTrack>, val durationSec: Long = 0, val bitrate: Int = 0, val at: Long = System.currentTimeMillis())

    // Las direcciones de audio duran horas: volver a una canción ya abierta (o la siguiente, que se prepara antes de
    // que acabe la actual) no repite la ida y vuelta a YouTube, que es lo que más tarda.
    private val cache = object : LinkedHashMap<String, Resolved>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Resolved>) = size > 40
    }
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private const val TTL_MS = 3L * 3600 * 1000

    /** Audio + recomendadas en una sola petición. Caduca en unas horas. Bloquea: llamar fuera del hilo principal. */
    fun resolve(trackUrl: String, metered: Boolean = false, preferLength: Long? = null): Resolved = synchronized(locks.getOrPut(trackUrl) { Any() }) {
        // Un cerrojo por canción: si la precarga de la búsqueda aún está en curso cuando la tocas, esperas a que termine
        // en vez de pedirla dos veces; otras canciones no se bloquean entre sí.
        synchronized(cache) {
            cache[trackUrl]?.takeIf { System.currentTimeMillis() - it.at < TTL_MS }?.let { cached ->
                return@synchronized Resolved (
                    audioUrl = cached.audioUrl,
                    related = cached.related.filterNot { isBlocked(it.url, it.artist) },
                    durationSec = cached.durationSec,
                    bitrate = cached.bitrate,
                    at = cached.at
                )
            }
        }
        init
        val info = StreamInfo.getInfo(ServiceList.YouTube, trackUrl)
        // Wi-Fi: el de más bitrate. Datos móviles: el mejor hasta ~130 kbps (Opus 128/AAC 128 suenan casi igual y
        // pesan la mitad que Opus 160). ExoPlayer reproduce tanto Opus/WebM como AAC/M4A.
        val streams = info.audioStreams.filter { !it.content.isNullOrBlank() }
        // Si ya hay un trozo en disco, la misma versión (mismo tamaño): mezclar dos codificaciones lo corrompería.
        val best = (preferLength?.let { len -> streams.firstOrNull { clen(it.content) == len } })
            ?: (if (metered) streams.filter { it.averageBitrate in 1..130 }.maxByOrNull { it.averageBitrate } else null)
            ?: streams.maxByOrNull { it.averageBitrate } ?: throw IOException("Sin audio disponible")
        val audio = best.content
        val related = info.relatedItems.filterIsInstance<StreamInfoItem>()
            .filter { item ->
                val nameLower = item.name.lowercase()
                val cleanArtistName = cleanArtist(item.uploaderName.orEmpty())
                item.duration >= 1L && UGC_FILTER.none { nameLower.contains(it) } && !isBlocked(item.url, cleanArtistName)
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
        // ponytail: el cerrojo por canción no se borra (quitarlo mientras otro hilo espera abría la puerta a pedirla dos
        // veces); son unos bytes por canción abierta en la sesión.
        Resolved(audio, related, info.duration, best.averageBitrate).also { synchronized(cache) { cache[trackUrl] = it } }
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
                        rawUrl.replace(Regex("=w\\d+-h\\d+[^&?]*"),  "=w800-h800-l90-rj")
                    Regex("=s\\d+").containsMatchIn(rawUrl) ->
                        rawUrl.replace(Regex("=s\\d+[^&?]*"), "=s800-c-k-c0x00ffffff-no-rj")
                    else -> rawUrl
                }
            }
            rawUrl.contains("ytimg.com/vi/") || rawUrl.contains("youtube.com/vi/") ->
                rawUrl.replace(Regex("/(default|mqdefault|hqdefault|sddefault)\\.(jpg|webp)"), "/maxresdefault.$2")
            else -> rawUrl
        }
    }

    /** "Artista - Topic" / "ArtistaVEVO" → "Artista", para buscar la portada oficial. */
    fun cleanArtist(raw: String) = raw.replace(Regex("(?i)\\s*-\\s*topic$"), "").replace(Regex("(?i)vevo$"), "").trim()

    private val VIDEO_ID_REGEX = Regex("(?:[?&]v=|youtu\\.be/)([a-zA-Z0-9_-]{11})")

    fun extractVideoId(url: String): String? =
        VIDEO_ID_REGEX.find(url)?.groupValues?.get(1)

    fun fetchRadioQueue(trackUrl: String, limit: Int = 49): List<YtTrack> {
        val videoId = extractVideoId(trackUrl) ?: return emptyList()
        val payload = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20260101.01.00")
                put("hl", "es")
                put("gl", "CO")
            }))
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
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

        return  parseRadioContents(rawJson, excludeVideoId = videoId, limit = limit)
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
            val bestThumb = bestThumbnailUrl(thumbs)?.let(::upgradeThumbnailUrl)

            result.add(
                YtTrack(
                    url = "https://music.youtube.com/watch?v=$vid",
                    title = cleanedTitle,
                    artist = cleanedArtist,
                    durationSec = durationSec,
                    thumbnail = bestThumb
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

    fun fetchArtistDetail(
        artistName: String,
        browseId: String? = null,
        fallbackThumb: String? = null
    ): YtArtistDetail {
        val cleanName = cleanArtist(artistName).ifBlank { artistName }
        val resolvedId = if (!browseId.isNullOrBlank() && browseId.startsWith("UC")) {
            browseId
        } else {
            findBrowseIdBySearch(cleanName, params = "EgWKAQIgAWoKEAMQBBAJEAoQBQ%3D%3D", prefix = "UC")
        } ?: return YtArtistDetail(cleanName, null, null, fallbackThumb, emptyList(), emptyList(), emptyList())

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
                    val shelfTitle = firstRunText(
                        carousel.optJSONObject("header")
                            ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                            ?.optJSONObject("title")
                    ).orEmpty()
                    val items = carousel.optJSONArray("contents") ?: return@let
                    val parsedItems = mutableListOf<YtItem>()
                    for (j in 0 until items.length()) {
                        val twoRow = items.optJSONObject(j)
                            ?.optJSONObject("musicTwoRowItemRenderer") ?: continue
                        parseCarouselRelease(twoRow)?.let(parsedItems::add)
                    }
                    when {
                        shelfTitle.contains("Single", ignoreCase = true) ||
                                shelfTitle.contains("Sencillo", ignoreCase = true) ||
                                shelfTitle.contains("EP", ignoreCase = true) -> singles.addAll(parsedItems)
                        shelfTitle.contains("Álbum", ignoreCase = true) ||
                                shelfTitle.contains("Album", ignoreCase = true) -> albums.addAll(parsedItems)
                    }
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

    private fun fetchShelfTracksByBrowse(
        browseId: String,
        params: String? = null,
        defaultArtist: String,
        fallbackThumb: String?,
        limit: Int = 30
    ): List<YtTrack> {
        val body = JSONObject().put("browseId", browseId)
        if (!params.isNullOrBlank()) body.put("params", params)
        val json = postInnerTube("browse", body)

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
        val result = ArrayList<YtTrack>(limit)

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
                    fallbackThumb = fallbackThumb
                )?.let(result::add)
            }
        }
        return result
    }

    /** Resuelve la ficha de un álbum en YT Music (carátula, artista, año, duración y pistas). */
    fun fetchAlbumDetail(
        albumTitle: String,
        artistName: String = "",
        trackTitle: String = "",
        browseId: String? = null,
        fallbackThumb: String? = null
    ): YtAlbumDetail {
        val cleanAlbum = albumTitle.takeUnless { it.equals("YouTube Music", ignoreCase = true) }.orEmpty().trim()
        val cleanArtistName = cleanArtist(artistName)

        val resolvedId = (if (!browseId.isNullOrBlank() && browseId.startsWith("MPREb")) browseId else null)
            ?: (if (cleanAlbum.isNotBlank()) findBrowseIdBySearch(
                "$cleanAlbum $cleanArtistName".trim(),
                params = "EgWKAQIYAWoKEAMQBBAJEAoQBQ%3D%3D",
                prefix = "MPREb"
            ) else null)
            ?: (if (trackTitle.isNotBlank()) findAlbumBrowseIdFromSongSearch("$trackTitle $cleanArtistName".trim()) else null)
            ?: return YtAlbumDetail(
            title = cleanAlbum.ifBlank { trackTitle.ifBlank { "Álbum desconocido" } },
            artist = cleanArtistName.ifBlank { "Artista desconocido" },
            year = null,
            trackCountText = null,
            durationText = null,
            thumbnail = fallbackThumb,
            browseId = null,
            tracks = emptyList()
        )

        val json = postInnerTube("browse", JSONObject().put("browseId", resolvedId))
        val header = json.optJSONObject("header")?.optJSONObject("musicDetailHeaderRenderer")
            ?: json.optJSONObject("contents")
                ?.optJSONObject("twoColumnBrowseResultsRenderer")
                ?.optJSONArray("tabs")
                ?.optJSONObject(0)
                ?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")
                ?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveHeaderRenderer")

        val title = firstRunText(header?.optJSONObject("title")) ?: cleanAlbum.ifBlank { "Álbum" }
        val subtitleRuns = header?.optJSONObject("subtitle")?.optJSONArray("runs")
        val straplineRuns = header?.optJSONObject("straplineTextOne")?.optJSONArray("runs")

        var parsedArtist = cleanArtistName
        var parsedYear: String? = null
        if (straplineRuns != null && straplineRuns.length() > 0) {
            parsedArtist = straplineRuns.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() } ?: parsedArtist
        }
        if (subtitleRuns != null) {
            for (i in 0 until subtitleRuns.length()) {
                val txt = subtitleRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                if (Regex("^\\d{4}$").matches(txt)) parsedYear = txt
                else if (parsedArtist.isBlank() && txt.isNotBlank() && txt != "•" &&
                    !txt.equals("Álbum", true) && !txt.equals("Album", true) &&
                    !txt.equals("Single", true) && !txt.equals("Sencillo", true) && !txt.equals("EP", true)
                ) {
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

        val tracks = mutableListOf<YtTrack>()
        val shelfContents = json.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.optJSONObject(0)
            ?.optJSONObject("musicShelfRenderer")
            ?.optJSONArray("contents")
            ?: json.optJSONObject("contents")
                ?.optJSONObject("twoColumnBrowseResultsRenderer")
                ?.optJSONObject("secondaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")
                ?.optJSONObject(0)
                ?.optJSONObject("musicShelfRenderer")
                ?.optJSONArray("contents")

        if (shelfContents != null) {
            for (i in 0 until shelfContents.length()) {
                val renderer = shelfContents.optJSONObject(i)
                    ?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                parseShelfTrack(
                    renderer = renderer,
                    defaultArtist = parsedArtist.ifBlank { "Artista desconocido" },
                    fallbackThumb = coverThumb,
                    albumTitle = title,
                    albumBrowseId = resolvedId
                )?.let(tracks::add)
            }
        }

        return YtAlbumDetail(
            title = title,
            artist = parsedArtist.ifBlank { "Artista desconocido" },
            year = parsedYear,
            trackCountText = trackCountText ?: if (tracks.isNotEmpty()) "${tracks.size} canciones" else null,
            durationText = durationText,
            thumbnail = coverThumb,
            browseId = resolvedId,
            tracks = tracks
        )
    }

    private fun findBrowseIdBySearch(query: String, params: String, prefix: String): String? {
        if (query.isBlank()) return null
        val json = postInnerTube("search", JSONObject().apply {
            put("query", query)
            put("params", params)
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
                val id = items.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer")
                    ?.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId")
                if (!id.isNullOrBlank() && id.startsWith(prefix)) return id
            }
        }
        return null
    }

    private fun findAlbumBrowseIdFromSongSearch(query: String): String? {
        if (query.isBlank()) return null
        val json = postInnerTube("search", JSONObject().apply {
            put("query", query)
            put("params", "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D")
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
                val flexCols = items.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer")
                    ?.optJSONArray("flexColumns") ?: continue
                for (c in 0 until flexCols.length()) {
                    val runs = flexCols.optJSONObject(c)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                        ?.optJSONArray("runs") ?: continue
                    for (r in 0 until runs.length()) {
                        val browseId = runs.optJSONObject(r)
                            ?.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("browseEndpoint")
                            ?.optString("browseId")
                        if (!browseId.isNullOrBlank() && browseId.startsWith("MPREb")) return browseId
                    }
                }
            }
        }
        return null
    }

    private fun parseShelfTrack(
        renderer: JSONObject,
        defaultArtist: String,
        fallbackThumb: String?,
        albumTitle: String? = null,
        albumBrowseId: String? = null
    ): YtTrack? {
        val videoId = renderer.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: renderer.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotBlank() }
            ?: return null

        val flexCols = renderer.optJSONArray("flexColumns") ?: return null
        val rawTitle = firstRunText(
            flexCols.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
        ) ?: return null

        var artist = defaultArtist
        var parsedAlbum = albumTitle
        var parsedAlbumId = albumBrowseId
        var durationSec = 0L

        val col1Runs = flexCols.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
        if (col1Runs != null) {
            for (r in 0 until col1Runs.length()) {
                val run = col1Runs.optJSONObject(r) ?: continue
                val txt = run.optString("text").trim()
                if (txt.isBlank() || txt == "•") continue
                val bId = run.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("browseId").orEmpty()
                when {
                    bId.startsWith("UC") -> artist = cleanArtist(txt)
                    bId.startsWith("MPREb") -> {
                        parsedAlbum = txt
                        parsedAlbumId = bId
                    }
                    Regex("^\\d+:\\d{2}(:\\d{2})?$").matches(txt) -> durationSec = parseDurationSec(txt)
                    artist.isBlank() -> artist = cleanArtist(txt)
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

        val thumb = bestThumbnailUrl(
            renderer.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )?.let(::upgradeThumbnailUrl) ?: fallbackThumb

        val url = "https://music.youtube.com/watch?v=$videoId"
        val finalArtist = artist.ifBlank { "Artista desconocido" }
        return YtTrack(
            url = url,
            title = cleanTitle(rawTitle, finalArtist),
            artist = finalArtist,
            durationSec = durationSec,
            thumbnail = thumb,
            album = parsedAlbum,
            albumBrowseId = parsedAlbumId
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
}
