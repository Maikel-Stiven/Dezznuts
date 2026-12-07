package com.example.creproductor.data

import android.content.Context
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** Una tarjeta del inicio de YouTube Music: una canción (se toca y suena) o un álbum/lista (se abre para ver sus canciones). */
data class YtItem(val title: String, val subtitle: String, val thumbnail: String?, val track: YtTrack?, val browseId: String?)
data class YtShelf(val title: String, val items: List<YtItem>)
/** Un estado de ánimo del inicio ("Relax", "Entrenar"…); [params] es lo que YouTube pide para filtrar. */
data class YtMood(val label: String, val params: String)
data class YtHomeFeed(val moods: List<YtMood>, val shelves: List<YtShelf>)

/**
 * Inicio de YouTube Music (`FEmusic_home`): estantes y estados de ánimo. Sin sesión es el inicio genérico; con la
 * cookie de la cuenta (ver [YtLibrary]) es el personalizado. Idea de la pantalla de Maikel (rama temas/interfaces),
 * montada sobre el mismo cliente InnerTube que ya pide los "Me gusta". Se guarda 10 min para no repetir peticiones.
 */
object YtHome {
    private const val TTL_MS = 10 * 60_000L
    /** browseId de mentira para abrir un artista por su nombre (ver [tracksOf]). */
    const val ARTIST_BY_NAME = "FEmusic_artist"
    private val cache = object : LinkedHashMap<String, Pair<Long, YtHomeFeed>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, YtHomeFeed>>) = size > 8
    }

    /**
     * Lanza [IOException] si no hay red y no hay nada guardado. Sin red se muestra el último inicio que se cargó
     * (de memoria o del disco): mejor algo viejo que una pantalla vacía. Bloquea: llamar fuera del hilo principal.
     */
    fun load(context: Context, params: String? = null, force: Boolean = false): YtHomeFeed {
        YtMusic.isEnabled(context)
        val cookie = YtLibrary.cookie(context)?.takeIf { YtLibrary.sapisid(it) != null }
        val key = "${cookie != null}|${java.util.Locale.getDefault().language}|${params.orEmpty()}"
        val stale = synchronized(cache) { cache[key] }
        if (!force) stale?.let { (at, feed) -> if (System.currentTimeMillis() - at < TTL_MS) return filterFeed(feed) }
        val disk = java.io.File(context.cacheDir, "yt_home/${key.hashCode()}.json")
        val feed = try {
            val json = YtLibrary.browse("FEmusic_home", cookie, params)
            parse(json).also { if (it.shelves.isNotEmpty()) runCatching { disk.parentFile?.mkdirs(); disk.writeText(json) } }
        } catch (e: IOException) {
            val fallback = stale?.second ?: runCatching { parse(disk.readText()) }.getOrNull()?.takeIf { it.shelves.isNotEmpty() } ?: throw e
            return filterFeed(fallback)
        }
        if (feed.shelves.isEmpty()) return filterFeed(stale?.second ?: throw IOException("Inicio vacío"))
        synchronized(cache) { cache[key] = System.currentTimeMillis() to feed }
        return filterFeed(feed)
    }

    private val tracksCache = object : LinkedHashMap<String, Pair<Long, List<YtTrack>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<YtTrack>>>) = size > 30
    }

    /** Canciones de un álbum o lista del inicio. El artista que falte en cada fila se toma del subtítulo de la tarjeta.
     *  Se guardan 10 min: la hoja y la pantalla del álbum piden lo mismo y volver a abrirlo no repite la petición. */
    fun tracksOf(context: Context, item: YtItem): List<YtTrack> {
        YtMusic.isEnabled(context)
        val id = item.browseId ?: return emptyList()
        // "Ir al artista" desde una canción suelta no trae el id del canal: sus canciones salen de la búsqueda.
        if (id == ARTIST_BY_NAME) return YtMusic.search(item.title)
            .filter { YtMusic.cleanArtist(it.artist).contains(item.title, true) }
            .filterNot { YtMusic.isBlocked(it.url, it.artist) }
        synchronized(tracksCache) { tracksCache[id] }?.let { (at, list) ->
            if (System.currentTimeMillis() - at < TTL_MS) return list.filterNot { YtMusic.isBlocked(it.url, it.artist) }
        }
        val cookie = YtLibrary.cookie(context)?.takeIf { YtLibrary.sapisid(it) != null }
        val artist = artistOf(item.subtitle)
        return YtLibrary.parse(YtLibrary.browse(id, cookie)).map {
            it.copy(artist = it.artist.ifBlank { artist }, thumbnail = it.thumbnail ?: item.thumbnail)
        }.also { if (it.isNotEmpty()) synchronized(tracksCache) { tracksCache[id] = System.currentTimeMillis() to it } }
            .filterNot { YtMusic.isBlocked(it.url, it.artist) }
    }

    internal fun parse(json: String): YtHomeFeed {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return YtHomeFeed(emptyList(), emptyList())
        val list = findSectionList(root) ?: return YtHomeFeed(emptyList(), emptyList())
        val moods = list.optJSONObject("header")?.optJSONObject("chipCloudRenderer")?.optJSONArray("chips").objects().mapNotNull { c ->
            val chip = c.optJSONObject("chipCloudChipRenderer") ?: return@mapNotNull null
            val label = chip.optJSONObject("text")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
            val params = chip.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("params").orEmpty()
            if (label.isBlank() || params.isBlank()) null else YtMood(label, params)
        }
        val shelves = list.optJSONArray("contents").objects().mapNotNull { section ->
            val shelf = section.optJSONObject("musicCarouselShelfRenderer") ?: return@mapNotNull null
            val title = shelf.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                ?.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
            val items = shelf.optJSONArray("contents").objects().mapNotNull(::toItem).take(20)
            if (title.isBlank() || items.isEmpty()) null else YtShelf(title, items)
        }
        return YtHomeFeed(moods, shelves)
    }

    /** El `sectionListRenderer` de la primera pestaña (la ruta puede variar un poco: se busca en profundidad). */
    private fun findSectionList(o: Any?): JSONObject? = when (o) {
        is JSONObject -> o.optJSONObject("sectionListRenderer") ?: o.keys().asSequence().firstNotNullOfOrNull { findSectionList(o.opt(it)) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { findSectionList(o.opt(it)) }
        else -> null
    }

    private fun toItem(entry: JSONObject): YtItem? {
        entry.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
            // La segunda columna del inicio trae "Artista • 476 M reproducciones": solo interesa el artista.
            val rawTrack = YtLibrary.toTrack(r) ?: return null
            val parts = rawTrack.artist.split("•", "·").map { it.trim() }
            val live = rawTrack.isLive || parts.any(::isLiveText) || hasLiveBadge(r)
            if (live) YtMusic.markLiveVideo(rawTrack.url)
            val cleanArtist = parts.firstOrNull { it.isNotBlank() && it.lowercase() !in KIND && !isLiveText(it) }
                .orEmpty()
                .ifBlank { if (live) "Radio en vivo" else "" }
            val t = rawTrack.copy(
                artist = cleanArtist,
                durationSec = if (live) 0L else rawTrack.durationSec,
                isLive = live
            )
            return YtItem(t.title, if (live && t.artist == "Radio en vivo") "En vivo" else t.artist, t.thumbnail, t, null)
        }
        val r = entry.optJSONObject("musicTwoRowItemRenderer") ?: return null
        val title = r.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty().ifBlank { return null }
        val subRuns = r.optJSONObject("subtitle")?.optJSONArray("runs").objects()
        val subtitle = subRuns.joinToString("") { it.optString("text") }
        val thumbs = r.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val rawThumb = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")
        val thumb = rawThumb?.let { YtMusic.upgradeThumbnailUrl(it) }
        val nav = r.optJSONObject("navigationEndpoint")
        val videoId = nav?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
        if (videoId != null) {
            val isLive = subRuns.any { isLiveText(it.optString("text")) } ||
                    subtitle.split("•", "·").any(::isLiveText) ||
                    hasLiveBadge(r)
            if (isLive) YtMusic.markLiveVideo(videoId)
            val isVideo = hasPanoramicThumb(thumbs) || YtMusic.isVideoThumbnailUrl(rawThumb) ||
                    subtitle.split("•", "·").any { it.trim().equals("video", true) || it.trim().equals("vídeo", true) }
            val artist = artistOf(subtitle).ifBlank { if (isLive) "Radio en vivo" else "" }
            val track = YtTrack(
                url = "https://music.youtube.com/watch?v=$videoId",
                title = title,
                artist = artist,
                durationSec = 0L,
                thumbnail = thumb,
                isVideo = isVideo,
                isLive = isLive
            )
            return YtItem(title, subtitle, thumb, track, null)
        }
        val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPRE") || it.startsWith("VL") || it.startsWith("OLAK5uy_") || it.startsWith("RDCLAK") || it.startsWith("UC") }
        return browseId?.let { YtItem(title, subtitle, thumb, null, it) }
    }

    private val KIND = setOf("canción", "cancion", "song", "video", "vídeo", "álbum", "album", "sencillo", "single", "ep", "lista", "playlist", "podcast", "episodio", "episode")

    private fun isLiveText(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower == "en vivo" || lower == "live" || lower == "en directo" ||
                Regex("^\\d+([.,]\\d+)?\\s*[kmb]?\\s*(de\\s+)?(viendo|watching|espectadores|spectators|usuarios viendo|personas viendo)$").matches(lower)
    }

    private fun hasLiveBadge(obj: JSONObject): Boolean {
        val badges = obj.optJSONArray("badges") ?: obj.optJSONArray("subtitleBadges") ?: return false
        for (i in 0 until badges.length()) {
            val b = badges.optJSONObject(i) ?: continue
            if (b.has("liveBadgeRenderer")) return true
            val iconType = b.optJSONObject("musicInlineBadgeRenderer")
                ?.optJSONObject("icon")
                ?.optString("iconType").orEmpty()
            if (iconType.contains("LIVE", ignoreCase = true)) return true
        }
        return false
    }

    private fun hasPanoramicThumb(thumbs: JSONArray?): Boolean {
        if (thumbs == null || thumbs.length() == 0) return false
        var bestW = 0
        var bestH = 0
        for (i in 0 until thumbs.length()) {
            val t = thumbs.optJSONObject(i) ?: continue
            val w = t.optInt("width", 0)
            val h = t.optInt("height", 0)
            if (w >= bestW && w > 0 && h > 0) {
                bestW = w
                bestH = h
            }
        }
        return bestW > 0 && bestH > 0 && bestW > bestH
    }

    /** "Canción • Artista • 1,2 M" → "Artista" (se salta la etiqueta del tipo y contadores en vivo). */
    internal fun artistOf(subtitle: String) =
        subtitle.split("•", "·")
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && it.lowercase() !in KIND && !isLiveText(it) }
            .orEmpty()

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun filterFeed(feed: YtHomeFeed): YtHomeFeed{
        val filteredShelves = feed.shelves.mapNotNull { shelf ->
            val visibleItems = shelf.items.filterNot (::isItemBlocked)
            if (visibleItems.isEmpty()) null else shelf.copy(items = visibleItems)
        }
        return feed.copy(shelves = filteredShelves)
    }

    private fun isItemBlocked(item: YtItem): Boolean{
        item.track?.let { t ->
            return YtMusic.isBlocked(t.url, t.artist)
        }
        val candidateArtist = if (
            item.browseId?.startsWith("UC") == true ||
            item.browseId?.startsWith("FEmusic_artist") == true
        ) item.title else artistOf(item.subtitle)
        if (candidateArtist.isBlank() || candidateArtist.equals("YouTube Music", ignoreCase = true)) return false
        return YtMusic.isBlocked("", candidateArtist)
    }
}