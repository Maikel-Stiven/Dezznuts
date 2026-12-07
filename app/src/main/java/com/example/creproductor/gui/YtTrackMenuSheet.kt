package com.example.creproductor.gui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.NotInterested
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.creproductor.data.YtMusic
import com.example.creproductor.data.YtTrack
import com.example.creproductor.i18n.tr

/**
 * Menú contextual inferior (ModalBottomSheet) exclusivo para canciones de YouTube Music.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtTrackMenuSheet(
    track: YtTrack,
    onDismiss: () -> Unit,
    onPlay: (YtTrack) -> Unit,
    onGoToArtist: (String) -> Unit = {},
    onGoToAlbum: ((YtTrack) -> Unit)? = null,
    onAddToPlaylist: (YtTrack) -> Unit = {},
    downloaded: Boolean = false,
    onDownload: ((YtTrack) -> Unit)? = null,
    onRemoveDownload: (YtTrack) -> Unit = {},
    onNotInterested: ((YtTrack, Boolean) -> Unit)? = null
) {
    val isLive = track.isLive || YtMusic.isLiveUrl(track.url)
    val validArtist = track.artist.trim()
    val hasValidArtist = validArtist.isNotEmpty() &&
            !validArtist.equals("Artista desconocido", ignoreCase = true) &&
            !validArtist.equals("Radio en vivo", ignoreCase = true)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = track.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(MaterialTheme.shapes.small)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist.ifEmpty { if (isLive) tr("Radio en vivo") else "YouTube Music" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            ListItem(
                headlineContent = { Text(tr("Reproducir")) },
                leadingContent = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onDismiss()
                    onPlay(track)
                }
            )

            if (onNotInterested != null) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                ListItem(
                    headlineContent = { Text(tr("No me interesa esta canción")) },
                    leadingContent = { Icon(Icons.Outlined.NotInterested, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onDismiss()
                        onNotInterested(track, false)
                    }
                )

                if (hasValidArtist) {
                    ListItem(
                        headlineContent = { Text(tr("No me interesa este artista")) },
                        leadingContent = { Icon(Icons.Outlined.PersonOff, contentDescription = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            onDismiss()
                            onNotInterested(track, true)
                        }
                    )
                }
            }

            if (hasValidArtist) {
                ListItem(
                    headlineContent = { Text(tr("Ir al artista")) },
                    leadingContent = { Icon(Icons.Default.Person, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onDismiss()
                        onGoToArtist(validArtist)
                    }
                )
            }

            // Solo si quien abre el menú sabe llegar al álbum: un resultado de búsqueda o un directo no tienen álbum.
            if (onGoToAlbum != null && !isLive) {
                ListItem(
                    headlineContent = { Text(tr("Ir al álbum")) },
                    leadingContent = { Icon(Icons.Default.Album, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onDismiss()
                        onGoToAlbum(track)
                    }
                )
            }

            ListItem(
                headlineContent = { Text(tr("Agregar a la playlist")) },
                leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onDismiss()
                    onAddToPlaylist(track)
                }
            )

            if (onDownload != null && (!isLive || downloaded)) {
                ListItem(
                    headlineContent = { Text(tr(if (downloaded) "Quitar descarga" else "Descargar para escuchar sin conexión")) },
                    leadingContent = { Icon(if (downloaded) Icons.Default.DownloadDone else Icons.Default.Download, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onDismiss()
                        if (downloaded) onRemoveDownload(track) else onDownload(track)
                    }
                )
            }
        }
    }
}