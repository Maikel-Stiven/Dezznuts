package com.example.creproductor.gui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.creproductor.data.YtArtistDetail
import com.example.creproductor.data.YtItem
import com.example.creproductor.data.YtMusic
import com.example.creproductor.data.YtTrack
import com.example.creproductor.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtArtistScreen(
    item: YtItem,
    onBackClick: () -> Unit,
    onPlayQueue: (tracks: List<YtTrack>, startIndex: Int) -> Unit,
    onOpenItem: (YtItem) -> Unit,
    onTrackOptionsClick: (YtTrack) -> Unit
) {
    val state by produceState<Result<YtArtistDetail>?>(null, item.title, item.browseId, item.track?.url) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                YtMusic.fetchArtistDetail(
                    artistName = item.title,
                    browseId = item.browseId ?: item.track?.artistBrowseId,
                    fallbackThumb = item.thumbnail,
                    trackUrl = item.track?.url
                )
            }
        }
    }

    var expandTopSongs by remember { mutableStateOf(false) }
    var expandAlbums by remember { mutableStateOf(false) }
    var expandSingles by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Volver"))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        when {
            state == null -> {
                Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state?.isFailure == true -> {
                Box(Modifier.fillMaxSize().padding(innerPadding).padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = tr("No se pudo cargar la información del artista"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            else -> {
                val detail = state!!.getOrThrow()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AsyncImage(
                                model = detail.thumbnail ?: item.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(140.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = detail.name,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            detail.subscribers?.takeIf { it.isNotBlank() }?.let { subs ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = subs,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (detail.topSongs.isNotEmpty()) {
                                Spacer(Modifier.height(16.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Button(
                                        onClick = { onPlayQueue(detail.topSongs, 0) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr("Reproducir"))
                                    }
                                    OutlinedButton(
                                        onClick = { onPlayQueue(detail.topSongs.shuffled(), 0) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Shuffle, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr("Aleatorio"))
                                    }
                                }
                            }
                        }
                    }

                    if (detail.topSongs.isNotEmpty()) {
                        val visibleSongs = if (expandTopSongs) detail.topSongs else detail.topSongs.take(5)
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tr("Canciones más escuchadas"),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (detail.topSongs.size > 5) {
                                    TextButton(onClick = { expandTopSongs = !expandTopSongs }) {
                                        Text(tr(if (expandTopSongs) "Mostrar menos" else "Mostrar todo"))
                                    }
                                }
                            }
                        }
                        itemsIndexed(visibleSongs, key = { idx, t -> "top_${idx}_${t.url}" }) { index, track ->
                            val isLive = track.isLive || YtMusic.isLiveUrl(track.url)
                            ListItem(
                                headlineContent = {
                                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    val sub = listOfNotNull(
                                        track.artist.takeIf { it.isNotBlank() },
                                        track.album?.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ")
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isLive) {
                                            androidx.compose.material3.Surface(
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
                                        }
                                        Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                                leadingContent = {
                                    val thumbModifier = if (track.isVideo){
                                        Modifier.width(85.dp).height(48.dp)
                                    }else{
                                        Modifier.size(48.dp)
                                    }
                                    AsyncImage(
                                        model = track.thumbnail,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = thumbModifier
                                            .clip(MaterialTheme.shapes.small)
                                    )
                                },
                                trailingContent = {
                                    IconButton(onClick = { onTrackOptionsClick(track) }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable { onPlayQueue(detail.topSongs, index) }
                            )
                        }
                    }

                    if (detail.albums.isNotEmpty()) {
                        item {
                            ReleaseShelfSection(
                                title = tr("Álbumes"),
                                releases = detail.albums,
                                expanded = expandAlbums,
                                onToggleExpand = { expandAlbums = !expandAlbums },
                                onOpenItem = onOpenItem
                            )
                        }
                    }

                    if (detail.singlesAndEps.isNotEmpty()) {
                        item {
                            ReleaseShelfSection(
                                title = tr("Singles y EPs"),
                                releases = detail.singlesAndEps,
                                expanded = expandSingles,
                                onToggleExpand = { expandSingles = !expandSingles },
                                onOpenItem = onOpenItem
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseShelfSection(
    title: String,
    releases: List<YtItem>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenItem: (YtItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (releases.size > 3) {
                TextButton(onClick = onToggleExpand) {
                    Text(tr(if (expanded) "Mostrar menos" else "Mostrar todo"))
                }
            }
        }

        if (expanded) {
            Column(modifier = Modifier.fillMaxWidth()) {
                releases.forEach { release ->
                    ListItem(
                        headlineContent = { Text(release.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(release.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            AsyncImage(
                                model = release.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(MaterialTheme.shapes.small)
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { onOpenItem(release) }
                    )
                }
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(releases, key = { "${title}_${it.browseId}_${it.title}" }) { release ->
                    Column(
                        modifier = Modifier
                            .width(136.dp)
                            .clickable { onOpenItem(release) }
                    ) {
                        AsyncImage(
                            model = release.thumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(136.dp)
                                .clip(MaterialTheme.shapes.medium)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = release.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (release.subtitle.isNotBlank()) {
                            Text(
                                text = release.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}