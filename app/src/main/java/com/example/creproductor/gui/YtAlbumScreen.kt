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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import com.example.creproductor.data.YtAlbumDetail
import com.example.creproductor.data.YtItem
import com.example.creproductor.data.YtMusic
import com.example.creproductor.data.YtTrack
import com.example.creproductor.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtAlbumScreen(
    item: YtItem,
    onBackClick: () -> Unit,
    onPlayQueue: (tracks: List<YtTrack>, startIndex: Int) -> Unit,
    onTrackOptionsClick: (YtTrack) -> Unit
) {
    val state by produceState<Result<YtAlbumDetail>?>(null, item.title, item.browseId, item.track?.url) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val track = item.track
                val parsedArtist = track?.artist ?: item.subtitle.substringBefore("•").trim()
                val parsedTrack = track?.title ?: item.subtitle.substringAfter("•", "").trim()
                val resolvedAlbumTitle = when {
                    !track?.album.isNullOrBlank() -> track!!.album.orEmpty()
                    track == null && item.title.isNotBlank() && !item.title.equals(parsedTrack, ignoreCase = true) -> item.title
                    else -> ""
                }
                YtMusic.fetchAlbumDetail(
                    albumTitle = resolvedAlbumTitle,
                    artistName = parsedArtist,
                    trackTitle = parsedTrack,
                    browseId = item.browseId ?: track?.albumBrowseId,
                    fallbackThumb = item.thumbnail,
                    trackUrl = track?.url
                )
            }
        }
    }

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
                        text = tr("No se pudo cargar el álbum"),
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
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AsyncImage(
                                model = detail.thumbnail ?: item.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(200.dp)
                                    .clip(MaterialTheme.shapes.large)
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = detail.artist,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(4.dp))
                            val heading = if (!detail.year.isNullOrBlank()) {
                                "${detail.title} - ${detail.year}"
                            } else {
                                detail.title
                            }
                            Text(
                                text = heading,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            val metaLine = listOfNotNull(
                                detail.trackCountText?.takeIf { it.isNotBlank() },
                                detail.durationText?.takeIf { it.isNotBlank() }
                            ).joinToString(" • ")
                            if (metaLine.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                            if (detail.tracks.isNotEmpty()) {
                                Spacer(Modifier.height(16.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Button(
                                        onClick = { onPlayQueue(detail.tracks, 0) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr("Reproducir"))
                                    }
                                    OutlinedButton(
                                        onClick = { onPlayQueue(detail.tracks.shuffled(), 0) },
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

                    if (detail.tracks.isEmpty()) {
                        item {
                            Text(
                                text = tr("No se encontraron canciones para este álbum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp)
                            )
                        }
                    } else {
                        itemsIndexed(detail.tracks, key = { idx, t -> "alb_${idx}_${t.url}" }) { index, track ->
                            ListItem(
                                headlineContent = {
                                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    val dur = formatTrackDuration(track.durationSec)
                                    val sub = listOfNotNull(
                                        track.artist.takeIf { it.isNotBlank() },
                                        dur.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ")
                                    Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                leadingContent = {
                                    Text(
                                        text = "${index + 1}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.width(28.dp)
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
                                modifier = Modifier.clickable { onPlayQueue(detail.tracks, index) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatTrackDuration(sec: Long): String {
    if (sec <= 0L) return ""
    val m = sec / 60
    val s = sec % 60
    return "%d:%02d".format(m, s)
}