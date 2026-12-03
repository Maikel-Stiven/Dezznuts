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
    val thumbnail: String?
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
