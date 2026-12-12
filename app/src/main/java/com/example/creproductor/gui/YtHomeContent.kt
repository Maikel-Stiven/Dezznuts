package com.example.creproductor.gui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.creproductor.data.YtHome
import com.example.creproductor.data.YtHomeFeed
import com.example.creproductor.data.YtItem
import com.example.creproductor.data.YtMood
import com.example.creproductor.data.YtPlaylist
import com.example.creproductor.data.YtTrack
import com.example.creproductor.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.creproductor.data.YtMusic

/**
 * Inicio de la pestaña YT Music: estados de ánimo, "Me gusta" (con sesión) y los estantes de YouTube Music. Un álbum o
 * lista se abre en una hoja con sus canciones; una canción suena al tocarla.
 */
@Composable
internal fun YtHomeContent(
    loggedIn: Boolean,
    reload: Int,
    ytPlaylists: List<YtPlaylist> = emptyList(),
    onPlay: (YtTrack) -> Unit,
    onOpenYtPlaylist: (YtPlaylist) -> Unit = {},
    onLogin: () -> Unit,
    onOpenItem: (YtItem) -> Unit = {},
    onTrackOptionsClick: (YtTrack) -> Unit = {},
    onCreatePlaylistClick: () -> Unit = {},
    onPlayQueue: (List<YtTrack>, Int) -> Unit = { l, i -> l.getOrNull(i)?.let(onPlay) }
) {
    val context = LocalContext.current
    var mood by remember { mutableStateOf<YtMood?>(null) }
    var showLiked by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }

    // null = cargando; el estado de ánimo elegido se vuelve a pedir, el resto sale de la caché de 10 min.
    val result by produceState<Result<YtHomeFeed>?>(null, mood, loggedIn, reload, retry) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { YtHome.load(context, mood?.params) } }
    }
    // Los estados de ánimo cambian al elegir uno; se conservan los del inicio general para poder volver.
    var allMoods by remember { mutableStateOf<List<YtMood>>(emptyList()) }
    result?.getOrNull()?.moods?.takeIf { mood == null && it.isNotEmpty() }?.let { allMoods = it }

    if (showLiked) {
        androidx.activity.compose.BackHandler { showLiked = false }
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { showLiked = false }, modifier = Modifier.padding(start = 8.dp)) { Text("← " + tr("Inicio")) }
            YtLikedList(reload, onPlay)
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loggedIn) FilterChip(selected = false, onClick = { showLiked = true }, label = { Text(tr("Me gusta")) })
                allMoods.forEach { m ->
                    FilterChip(selected = mood == m, onClick = { mood = if (mood == m) null else m }, label = { Text(m.label) })
                }
            }
        }
        val feed = result?.getOrNull()
        when {
            result == null -> item { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            feed == null -> item {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("No se pudo consultar YouTube Music. Revisa la conexión o inténtalo más tarde."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { retry++ }) { Text(tr("Reintentar")) }
                }
            }
            else -> {
                // Orden de la pantalla: Selección rápida (con «Reproducir todo»), Accesos directos y los estantes.
                val quick = feed.shelves.firstOrNull()?.items?.mapNotNull { it.track }.orEmpty()
                val rest = feed.shelves.drop(1)
                if (quick.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(feed.shelves.first().title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Button(
                                onClick = { onPlayQueue(quick, 0) }, shape = MaterialTheme.shapes.extraSmall,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) { Text(tr("Reproducir todo"), style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                    itemsIndexed(quick.take(5), key = { i, t -> "q$i|${t.url}" }) { _, t ->
                        val isVideo = t.isVideo || YtMusic.isVideoThumbnailUrl(t.thumbnail)
                        val isWideThumb = isVideo || t.isLive
                        ListItem(
                            headlineContent = { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                if (t.isLive || isVideo) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (t.isLive) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = tr("EN VIVO"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        } else {
                                            Surface(
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = tr("VIDEO"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                } else {
                                    Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            },
                            leadingContent = {
                                AsyncImage(
                                    model = t.thumbnail,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .width(if (isWideThumb) 84.dp else 48.dp)
                                        .height(48.dp)
                                        .clip(MaterialTheme.shapes.small)
                                )
                            },
                            trailingContent = {
                                IconButton(onClick = { onTrackOptionsClick(t) }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { onPlay(t) }
                        )
                    }
                }
                val shortcuts = rest.flatMap { it.items }.distinctBy { it.track?.url ?: it.browseId ?: it.title }.take(5)
                item {
                    Text(tr("Accesos directos"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val likedLabel = tr("Música que te gustó")
                        val cells = listOf(Triple(likedLabel, null as String?) { if (loggedIn) showLiked = true else onLogin() }) +
                                shortcuts.map { Triple(it.title, it.thumbnail) { it.track?.let(onPlay) ?: onOpenItem(it) } }
                        cells.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (title, thumb, act) -> ShortcutTile(Modifier.weight(1f), title, thumb, act) }
                                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                itemsIndexed(rest, key = { i, sh -> "s$i|${sh.title}" }) { _, shelf ->
                    Text(shelf.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(shelf.items, key = { i, it -> "$i|${it.track?.url ?: it.browseId ?: it.title}" }) { _, item ->
                            YtItemCard(item) { item.track?.let(onPlay) ?: onOpenItem(item) }
                        }
                    }
                }
            }
        }
        // Sección "Tus playlists"
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tr("Tus playlists"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCreatePlaylistClick) {
                    Icon(Icons.Default.Add, contentDescription = tr("Crear playlist"))
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "yt_create_playlist_tile") {
                    Surface(
                        modifier = Modifier
                            .size(140.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(onClick = onCreatePlaylistClick),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                tr("Crear playlist"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                items(ytPlaylists, key = { "yt_pl" + it.id }) { pl ->
                    YtPlaylistCard(
                        playlist = pl,
                        onClick = { onOpenYtPlaylist(pl) }
                    )
                }
            }
        }
    }
}

@Composable
private fun YtPlaylistCard(playlist: YtPlaylist, onClick: () -> Unit) {
    val firstThumb = playlist.tracks.firstOrNull { !it.thumbnail.isNullOrBlank() }?.thumbnail
    Column(modifier = Modifier.width(140.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick)) {
        if (firstThumb != null) {
            AsyncImage(
                model = firstThumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(140.dp).clip(MaterialTheme.shapes.medium)
            )
        } else {
            Surface(
                modifier = Modifier.size(140.dp).clip(MaterialTheme.shapes.medium),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.CloudQueue,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        Text(playlist.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text("${playlist.tracks.size} " + tr("canciones"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun YtItemCard(item: YtItem, onClick: () -> Unit) {
    val isVideo = item.track?.isVideo == true || YtMusic.isVideoThumbnailUrl(item.thumbnail)
    val isLive = item.track?.isLive == true
    val cardWidth = if (isVideo || isLive) 248.dp else 140.dp
    Column(Modifier.width(cardWidth).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick)) {
        Box {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(cardWidth)
                    .height(140.dp)
                    .clip(MaterialTheme.shapes.medium)
            )
            if (isLive) {
                Surface(
                    color = Color(0xFFD32F2F),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = tr("EN VIVO"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            } else if (isVideo) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = tr("VIDEO"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        if (item.subtitle.isNotBlank()) Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Atajo cuadrado del inicio: portada (o el pulgar de "Me gusta") y título. */
@Composable
private fun ShortcutTile(modifier: Modifier, title: String, thumbnail: String?, onClick: () -> Unit) {
    Surface(modifier.height(124.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(8.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (thumbnail != null) AsyncImage(thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small))
            else Icon(Icons.Default.ThumbUp, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp).padding(12.dp))
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
    }
}