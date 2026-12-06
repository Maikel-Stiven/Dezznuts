package com.example.creproductor.innertube

import com.example.creproductor.data.CoverFetcher
import com.example.creproductor.data.YtMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object ArtboxFetcher {
    private val client = OkHttpClient()
    private val cache = ConcurrentHashMap<String, String>()
    private val sizeRegex = Regex("""\d+x\d+bb""")

    /**
     * Busca la portada en alta resolución (1000x1000) via iTunes search API,
     * Si no la encuentra, retorna enlace original de Yt Music
     */

    suspend fun getHdCoverUrl(artist: String, title: String, fallbackUrl: String): String = withContext(Dispatchers.IO) {
        val safeFallback = YtMusic.upgradeThumbnailUrl(fallbackUrl)
        if (safeFallback.contains("googleusercontent.com") || safeFallback.contains("ggpht.com")) {
            return@withContext safeFallback
        }
        val cleanArtist = YtMusic.cleanArtist(artist).trim()
        val cleanTitle = YtMusic.cleanTitle(title, cleanArtist).trim()
        val cacheKey = "${cleanArtist.lowercase()}|${cleanTitle.lowercase()}"
        cache[cacheKey]?.let { return@withContext it }

        val resolved = runCatching {
            val query = URLEncoder.encode("$cleanArtist $cleanTitle", "UTF-8")
            val url = "https://itunes.apple.com/search?term=$query&entity=song&limit=5"
            val request = Request.Builder().url(url).build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use safeFallback
                val body = response.body?.string() ?: return@use safeFallback
                val results = JSONObject(body).optJSONArray("results") ?: return@use safeFallback
                val compilationWords = listOf(
                    "greatest hits", "best of", "compilation",
                    "now that's what i call", "anthology"
                )

                var firstValid: String? = null
                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val trackName = item.optString("trackName", "")
                    val artistName = item.optString("artistName", "")
                    val collectionName = item.optString("collectionName", "").lowercase()
                    if (CoverFetcher.isSameSong(cleanTitle, cleanArtist, trackName, artistName)) {
                        val artworkUrl = item.optString("artworkUrl100", "")
                        if (artworkUrl.isNotBlank()) {
                            val hd = artworkUrl.replace(sizeRegex, "1000x1000bb")
                            if (firstValid == null) firstValid = hd
                            if (compilationWords.none { collectionName.contains(it) }) {
                                return@use hd
                            }
                        }
                    }
                }
                firstValid ?: safeFallback
            }
        }.getOrDefault(safeFallback)

        cache[cacheKey] = resolved
        resolved
    }
}