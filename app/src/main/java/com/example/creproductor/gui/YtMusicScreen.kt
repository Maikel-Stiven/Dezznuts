package com.example.creproductor.gui

import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.creproductor.data.YtItem
import com.example.creproductor.data.YtLibrary
import com.example.creproductor.data.YtMusic
import com.example.creproductor.data.YtSearchResponse
import com.example.creproductor.data.YtTopResult
import com.example.creproductor.data.YtTrack
import com.example.creproductor.data.isYoutube
import com.example.creproductor.i18n.I18n
import com.example.creproductor.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pestaña "YT Music": buscador, el inicio de YouTube Music (estantes y estados de ánimo) y, con sesión, tus "Me gusta". Todo es opcional: mientras
 * YouTube Music esté apagado solo explica qué es y ofrece activarlo. La reproducción pasa por el mismo reproductor.
 */
@Composable
fun YtMusicScreen(
    viewModel: MusicViewModel = viewModel(),
    onPlay: (YtTrack) -> Unit,
    onPlayQueue: (tracks: List<YtTrack>, startIndex: Int) -> Unit = { list, index -> list.getOrNull(index)?.let(onPlay) },
    externalItem: YtItem? = null,
    onExternalItemConsumed: () -> Unit = {}
) {
    val ytPlaylists by viewModel.ytPlaylists.collectAsState()
    val currentSong by viewModel.currentSong.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val ytDownloading by viewModel.ytDownloading.collectAsState()

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var trackToAddToPlaylist by remember { mutableStateOf<YtTrack?>(null) }
    var enabled by remember { mutableStateOf(YtMusic.isEnabled(context)) }
    var loggedIn by remember { mutableStateOf(YtLibrary.isLoggedIn(context)) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var submittedQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(true) }
    var selectedFilter by remember { mutableStateOf("Todos") }

    var liveSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchResponse by remember { mutableStateOf<YtSearchResponse?>(null) }
    var isLoadingSearch by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }

    var selectedItemForDetail by remember { mutableStateOf<YtItem?>(null) }
    var selectedPlaylistIdForDetail by remember { mutableStateOf<String?>(null) }
    var selectedTrackForMenu by remember { mutableStateOf<YtTrack?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }

    // Búsquedas recientes reales y guardadas (una por línea).
    val historyPrefs = remember { context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE) }
    var searchHistory by remember {
        mutableStateOf(historyPrefs.getString("yt_search_history", "").orEmpty().lines().filter { it.isNotBlank() })
    }
    LaunchedEffect(searchHistory) {
        historyPrefs.edit().putString("yt_search_history", searchHistory.joinToString("\n")).apply()
    }
    fun addToHistory(q: String) {
        val clean = q.trim()
        if (clean.isNotEmpty()) searchHistory = (listOf(clean) + searchHistory.filter { it != clean }).take(10)
    }

    LaunchedEffect(externalItem) {
        if (externalItem != null) {
            searching = false
            selectedPlaylistIdForDetail = null
            selectedItemForDetail = externalItem
            onExternalItemConsumed()
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val playTrack: (YtTrack) -> Unit = { track ->
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onPlay(track)
    }

    fun submitSearch(term: String) {
        val clean = term.trim()
        if (clean.isEmpty()) return
        query = clean
        submittedQuery = clean
        isSearchFocused = false
        addToHistory(clean)
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    LaunchedEffect(searching, query, isSearchFocused) {
        if (!searching || !isSearchFocused || query.isBlank()) {
            liveSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250L)
        liveSuggestions = YtMusic.getSearchSuggestions(query.trim())
    }

    LaunchedEffect(submittedQuery) {
        if (submittedQuery.isBlank()) {
            searchResponse = null
            searchFailed = false
            isLoadingSearch = false
            return@LaunchedEffect
        }
        isLoadingSearch = true
        searchFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching { YtMusic.searchAll(submittedQuery) }
        }
        searchResponse = result.getOrNull()
        searchFailed = result.isFailure
        isLoadingSearch = false
    }

    if (!enabled) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 16.dp))
            Text(tr("YouTube Music"), style = MaterialTheme.typography.headlineSmall)
            Text(
                tr("Función no oficial (NewPipeExtractor): puede dejar de funcionar sin aviso y va contra los términos de YouTube. Usa internet y no necesita cuenta"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            Button(onClick = { YtMusic.setEnabled(context, true); enabled = true }) { Text(tr("Activar YouTube Music")) }
        }
        return
    }

    LaunchedEffect(YtLogin.authVersion) {
        if (YtLogin.authVersion > 0) {
            loggedIn = YtLibrary.isLoggedIn(context)
            reload++
        }
    }

    val preload = remember { canPreloadWebView(context) }
    LaunchedEffect(loggedIn) { YtLogin.warm = !loggedIn && preload }
    DisposableEffect(Unit) { onDispose { YtLogin.warm = false } }

    val activeItem = selectedItemForDetail
    val activePlaylist = ytPlaylists.find { it.id == selectedPlaylistIdForDetail }

    if (activeItem != null) {
        BackHandler { selectedItemForDetail = null }

        val isAlbum = activeItem.browseId?.startsWith("MPREb") == true ||
                activeItem.browseId?.startsWith("FEmusic_album") == true
        val isArtist = !isAlbum && (
                activeItem.browseId?.startsWith("UC") == true ||
                        activeItem.browseId?.startsWith("FEmusic_artist") == true ||
                        activeItem.subtitle.contains("Artista", ignoreCase = true) ||
                        activeItem.subtitle.contains("Artist", ignoreCase = true)
                )

        if (isArtist) {
            YtArtistScreen(
                item = activeItem,
                onBackClick = { selectedItemForDetail = null },
                onPlayQueue = onPlayQueue,
                onOpenItem = { newItem -> selectedItemForDetail = newItem },
                onTrackOptionsClick = { selectedTrackForMenu = it }
            )
        } else {
            YtAlbumScreen(
                item = activeItem,
                onBackClick = { selectedItemForDetail = null },
                onPlayQueue = onPlayQueue,
                onTrackOptionsClick = { selectedTrackForMenu = it }
            )
        }
    } else if (activePlaylist != null) {
        BackHandler { selectedPlaylistIdForDetail = null }
        val currentYtUrl = currentSong?.takeIf { it.isYoutube }?.contentUri?.toString()
        YtPlaylistDetailScreen(
            playlist = activePlaylist,
            currentSongUrl = currentYtUrl,
            isPlaying = isPlaying,
            onTrackClick = { index -> viewModel.playYtPlaylist(activePlaylist, startIndex = index) },
            onPlayAllClick = {
                if (activePlaylist.tracks.isNotEmpty()) {
                    viewModel.playYtPlaylist(activePlaylist, startIndex = 0)
                }
            },
            onShuffleClick = {
                if (activePlaylist.tracks.isNotEmpty()) {
                    viewModel.playYtQueue(activePlaylist.tracks.shuffled(), startIndex = 0, isStatic = true)
                }
            },
            onAddSongsClick = {
                selectedPlaylistIdForDetail = null
                searching = true
                isSearchFocused = true
            },
            onBackClick = { selectedPlaylistIdForDetail = null },
            onRemoveTrackFromPlaylist = { track ->
                viewModel.removeTrackFromYtPlaylist(activePlaylist.id, track.url)
            },
            onTrackOptionsClick = { track -> selectedTrackForMenu = track },
            onDownloadAll = { viewModel.downloadYt(activePlaylist.tracks) },
            downloading = ytDownloading,
            onDeletePlaylist = {
                val idToDelete = activePlaylist.id
                selectedPlaylistIdForDetail = null
                viewModel.deleteYtPlaylist(idToDelete)
            }
        )
    } else {
        Column(Modifier.fillMaxSize()) {
            // Cabecera de la interfaz: título, lupa y sesión.
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(tr("YT Music"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    searching = !searching
                    if (!searching) {
                        query = ""
                        submittedQuery = ""
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    } else {
                        isSearchFocused = true
                    }
                }) {
                    Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = tr("Buscar en YouTube Music"))
                }
                OutlinedButton(
                    onClick = {
                        if (loggedIn) {
                            YtLibrary.logout(context)
                            CookieManager.getInstance().removeAllCookies(null)
                            loggedIn = false
                        } else {
                            YtLogin.open = true
                        }
                    },
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(tr(if (loggedIn) "Cerrar sesión" else "Iniciar sesión"), style = MaterialTheme.typography.labelMedium)
                }
            }

            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        isSearchFocused = true
                    },
                    singleLine = true,
                    placeholder = { Text(tr("Buscar en YouTube Music")) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = {
                                query = ""
                                submittedQuery = ""
                                isSearchFocused = true
                            }) {
                                Icon(Icons.Default.Close, contentDescription = tr("Limpiar"))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch(query) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .onFocusChanged { state ->
                            if (state.isFocused) isSearchFocused = true
                        }
                )

                if (isSearchFocused || submittedQuery.isBlank()) {
                    val filteredHistory = remember(query, searchHistory) {
                        if (query.isBlank()) searchHistory.take(8)
                        else searchHistory.filter { it.contains(query, ignoreCase = true) }.take(5)
                    }
                    val filteredSuggestions = remember(filteredHistory, liveSuggestions) {
                        liveSuggestions.filterNot { sug ->
                            filteredHistory.any { it.equals(sug, ignoreCase = true) }
                        }
                    }

                    LazyColumn(Modifier.fillMaxSize()) {
                        if (filteredHistory.isNotEmpty()) {
                            item {
                                Text(
                                    tr("Búsquedas recientes"),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            items(filteredHistory, key = { "hist_$it" }) { item ->
                                ListItem(
                                    headlineContent = { Text(item, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingContent = { Icon(Icons.Default.History, contentDescription = null) },
                                    trailingContent = {
                                        IconButton(onClick = { searchHistory = searchHistory.filter { it != item } }) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = tr("Eliminar del historial"),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.clickable { submitSearch(item) }
                                )
                            }
                        }

                        items(filteredSuggestions, key = { "sug_$it" }) { suggestion ->
                            ListItem(
                                headlineContent = { Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(Icons.Default.Search, contentDescription = null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable { submitSearch(suggestion) }
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Todos", "Canciones", "Álbumes", "Playlists", "Artistas").forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = { Text(tr(filter)) }
                            )
                        }
                    }

                    val resp = searchResponse
                    val visibleTracks = remember(resp, reload) {
                        resp?.tracks.orEmpty().filterNot { YtMusic.isBlocked(it.url, it.artist) }
                    }
                    val visibleAlbums = remember(resp, reload) {
                        resp?.albums.orEmpty().filterNot { YtMusic.isBlocked("", it.artist) }
                    }
                    val visiblePlaylists = remember(resp) {
                        resp?.playlists.orEmpty()
                    }
                    val visibleArtists = remember(resp, reload) {
                        resp?.artists.orEmpty().filterNot { YtMusic.isBlocked("", it.name) }
                    }

                    when {
                        isLoadingSearch -> {
                            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        resp == null || (resp.topResult == null && visibleTracks.isEmpty() && visibleAlbums.isEmpty() && visiblePlaylists.isEmpty() && visibleArtists.isEmpty()) -> {
                            Text(
                                text = if (searchFailed) tr("Sin conexión con YouTube Music. Revisa tu internet")
                                else tr("No se encontraron resultados para \"%s\"").format(submittedQuery),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                        else -> {
                            val isAllTab = selectedFilter == "Todos"
                            val shownTracks = if (isAllTab) visibleTracks.take(6) else visibleTracks
                            val shownAlbums = if (isAllTab) visibleAlbums.take(4) else visibleAlbums
                            val shownPlaylists = if (isAllTab) visiblePlaylists.take(4) else visiblePlaylists
                            val shownArtists = if (isAllTab) visibleArtists.take(3) else visibleArtists

                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 24.dp)
                            ) {
                                val topResult = resp.topResult
                                if (isAllTab && topResult != null) {
                                    item(key = "yt_top_result") {
                                        when (topResult) {
                                            is YtTopResult.Artist -> {
                                                Surface(
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                                        .clickable {
                                                            selectedItemForDetail = YtItem(
                                                                title = topResult.name,
                                                                subtitle = topResult.subtitle,
                                                                thumbnail = topResult.thumbnail.ifBlank { null },
                                                                track = null,
                                                                browseId = topResult.browseId
                                                            )
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(14.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        AsyncImage(
                                                            model = topResult.thumbnail,
                                                            contentDescription = topResult.name,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.size(68.dp).clip(CircleShape)
                                                        )
                                                        Spacer(Modifier.width(14.dp))
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = topResult.name,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = topResult.subtitle,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Spacer(Modifier.height(8.dp))
                                                            Button(
                                                                onClick = {
                                                                    coroutineScope.launch(Dispatchers.IO) {
                                                                        val detail = runCatching {
                                                                            YtMusic.fetchArtistDetail(topResult.name, topResult.browseId, topResult.thumbnail)
                                                                        }.getOrNull()
                                                                        val songs = detail?.topSongs.orEmpty()
                                                                        if (songs.isNotEmpty()) {
                                                                            withContext(Dispatchers.Main) {
                                                                                focusManager.clearFocus(force = true)
                                                                                keyboardController?.hide()
                                                                                onPlayQueue(songs, 0)
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                                modifier = Modifier.height(34.dp)
                                                            ) {
                                                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                                                Spacer(Modifier.width(6.dp))
                                                                Text(tr("Reproducir mix"), style = MaterialTheme.typography.labelMedium)
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            is YtTopResult.Album -> {
                                                Surface(
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                                        .clickable {
                                                            selectedItemForDetail = YtItem(
                                                                title = topResult.title,
                                                                subtitle = listOf(topResult.artist, topResult.year).filter { it.isNotBlank() }.joinToString(" • "),
                                                                thumbnail = topResult.thumbnail.ifBlank { null },
                                                                track = null,
                                                                browseId = topResult.browseId
                                                            )
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(14.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        AsyncImage(
                                                            model = topResult.thumbnail,
                                                            contentDescription = topResult.title,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
                                                        )
                                                        Spacer(Modifier.width(14.dp))
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = topResult.title,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = listOf(topResult.artist, topResult.year).filter { it.isNotBlank() }.joinToString(" • "),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Spacer(Modifier.height(8.dp))
                                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                Button(
                                                                    onClick = {
                                                                        coroutineScope.launch(Dispatchers.IO) {
                                                                            val detail = runCatching {
                                                                                YtMusic.fetchAlbumDetail(
                                                                                    topResult.title,
                                                                                    topResult.artist,
                                                                                    browseId = topResult.browseId,
                                                                                    fallbackThumb = topResult.thumbnail
                                                                                )
                                                                            }.getOrNull()
                                                                            val tracks = detail?.tracks.orEmpty()
                                                                            if (tracks.isNotEmpty()) {
                                                                                withContext(Dispatchers.Main) {
                                                                                    focusManager.clearFocus(force = true)
                                                                                    keyboardController?.hide()
                                                                                    onPlayQueue(tracks, 0)
                                                                                }
                                                                            }
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(32.dp)
                                                                ) {
                                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(tr("Reproducir"), style = MaterialTheme.typography.labelSmall)
                                                                }
                                                                OutlinedButton(
                                                                    onClick = {
                                                                        coroutineScope.launch(Dispatchers.IO) {
                                                                            val detail = runCatching {
                                                                                YtMusic.fetchAlbumDetail(
                                                                                    topResult.title,
                                                                                    topResult.artist,
                                                                                    browseId = topResult.browseId,
                                                                                    fallbackThumb = topResult.thumbnail
                                                                                )
                                                                            }.getOrNull()
                                                                            val tracks = detail?.tracks.orEmpty()
                                                                            if (tracks.isNotEmpty()) {
                                                                                withContext(Dispatchers.Main) {
                                                                                    focusManager.clearFocus(force = true)
                                                                                    keyboardController?.hide()
                                                                                    onPlayQueue(tracks.shuffled(), 0)
                                                                                }
                                                                            }
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(32.dp)
                                                                ) {
                                                                    Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(tr("Aleatorio"), style = MaterialTheme.typography.labelSmall)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            is YtTopResult.Playlist -> {
                                                Surface(
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                                        .clickable {
                                                            selectedItemForDetail = YtItem(
                                                                title = topResult.title,
                                                                subtitle = topResult.subtitle,
                                                                thumbnail = topResult.thumbnail.ifBlank { null },
                                                                track = null,
                                                                browseId = topResult.browseId
                                                            )
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(14.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        AsyncImage(
                                                            model = topResult.thumbnail,
                                                            contentDescription = topResult.title,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
                                                        )
                                                        Spacer(Modifier.width(14.dp))
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = topResult.title,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = topResult.subtitle,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Spacer(Modifier.height(8.dp))
                                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                Button(
                                                                    onClick = {
                                                                        coroutineScope.launch(Dispatchers.IO) {
                                                                            val detail = runCatching {
                                                                                YtMusic.fetchAlbumDetail(
                                                                                    topResult.title,
                                                                                    browseId = topResult.browseId,
                                                                                    fallbackThumb = topResult.thumbnail
                                                                                )
                                                                            }.getOrNull()
                                                                            val tracks = detail?.tracks.orEmpty()
                                                                            if (tracks.isNotEmpty()) {
                                                                                withContext(Dispatchers.Main) {
                                                                                    focusManager.clearFocus(force = true)
                                                                                    keyboardController?.hide()
                                                                                    onPlayQueue(tracks, 0)
                                                                                }
                                                                            }
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(32.dp)
                                                                ) {
                                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(tr("Reproducir"), style = MaterialTheme.typography.labelSmall)
                                                                }
                                                                OutlinedButton(
                                                                    onClick = {
                                                                        coroutineScope.launch(Dispatchers.IO) {
                                                                            val detail = runCatching {
                                                                                YtMusic.fetchAlbumDetail(
                                                                                    topResult.title,
                                                                                    browseId = topResult.browseId,
                                                                                    fallbackThumb = topResult.thumbnail
                                                                                )
                                                                            }.getOrNull()
                                                                            val tracks = detail?.tracks.orEmpty()
                                                                            if (tracks.isNotEmpty()) {
                                                                                withContext(Dispatchers.Main) {
                                                                                    focusManager.clearFocus(force = true)
                                                                                    keyboardController?.hide()
                                                                                    onPlayQueue(tracks.shuffled(), 0)
                                                                                }
                                                                            }
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(32.dp)
                                                                ) {
                                                                    Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(tr("Aleatorio"), style = MaterialTheme.typography.labelSmall)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if ((isAllTab || selectedFilter == "Canciones") && shownTracks.isNotEmpty()) {
                                    if (isAllTab) {
                                        item(key = "yt_sec_tracks") {
                                            Text(
                                                tr("Canciones"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                    items(shownTracks, key = { "yt_res_" + it.url }) { track ->
                                        ListItem(
                                            headlineContent = { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = {
                                                if (track.isLive || track.isVideo) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        if (track.isLive) {
                                                            Surface(
                                                                color = MaterialTheme.colorScheme.errorContainer,
                                                                shape = RoundedCornerShape(4.dp)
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
                                                                shape = RoundedCornerShape(4.dp)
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
                                                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                } else {
                                                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            },
                                            leadingContent = {
                                                val isWideThumb = track.isVideo || track.isLive || YtMusic.isVideoThumbnailUrl(track.thumbnail)
                                                AsyncImage(
                                                    model = track.thumbnail,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .width(if (isWideThumb) 84.dp else 48.dp)
                                                        .height(48.dp)
                                                        .clip(MaterialTheme.shapes.small)
                                                )
                                            },
                                            trailingContent = {
                                                IconButton(onClick = { selectedTrackForMenu = track }) {
                                                    Icon(
                                                        imageVector = Icons.Default.MoreVert,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable { playTrack(track) }
                                        )
                                    }
                                }

                                if ((isAllTab || selectedFilter == "Álbumes") && shownAlbums.isNotEmpty()) {
                                    if (isAllTab) {
                                        item(key = "yt_sec_albums") {
                                            Text(
                                                tr("Álbumes"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                    items(shownAlbums, key = { "yt_alb_" + it.browseId }) { album ->
                                        ListItem(
                                            headlineContent = { Text(album.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = {
                                                Text(
                                                    listOf(album.artist, album.year).filter { it.isNotBlank() }.joinToString(" • "),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingContent = {
                                                AsyncImage(
                                                    model = album.thumbnail,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small)
                                                )
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable {
                                                selectedItemForDetail = YtItem(
                                                    title = album.title,
                                                    subtitle = listOf(album.artist, album.year).filter { it.isNotBlank() }.joinToString(" • "),
                                                    thumbnail = album.thumbnail.ifBlank { null },
                                                    track = null,
                                                    browseId = album.browseId
                                                )
                                            }
                                        )
                                    }
                                }

                                if ((isAllTab || selectedFilter == "Playlists") && shownPlaylists.isNotEmpty()) {
                                    if (isAllTab) {
                                        item(key = "yt_sec_playlists") {
                                            Text(
                                                tr("Playlists"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                    items(shownPlaylists, key = { "yt_pl_" + it.browseId }) { playlist ->
                                        ListItem(
                                            headlineContent = { Text(playlist.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = { Text(playlist.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            leadingContent = {
                                                AsyncImage(
                                                    model = playlist.thumbnail,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small)
                                                )
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable {
                                                selectedItemForDetail = YtItem(
                                                    title = playlist.title,
                                                    subtitle = playlist.subtitle,
                                                    thumbnail = playlist.thumbnail.ifBlank { null },
                                                    track = null,
                                                    browseId = playlist.browseId
                                                )
                                            }
                                        )
                                    }
                                }

                                if ((isAllTab || selectedFilter == "Artistas") && shownArtists.isNotEmpty()) {
                                    if (isAllTab) {
                                        item(key = "yt_sec_artists") {
                                            Text(
                                                tr("Artistas"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                    items(shownArtists, key = { "yt_art_" + it.browseId }) { artist ->
                                        ListItem(
                                            headlineContent = { Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = { Text(artist.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            leadingContent = {
                                                AsyncImage(
                                                    model = artist.thumbnail,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(48.dp).clip(CircleShape)
                                                )
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable {
                                                selectedItemForDetail = YtItem(
                                                    title = artist.name,
                                                    subtitle = artist.subtitle,
                                                    thumbnail = artist.thumbnail.ifBlank { null },
                                                    track = null,
                                                    browseId = artist.browseId
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                YtHomeContent(
                    loggedIn = loggedIn,
                    reload = reload,
                    ytPlaylists = ytPlaylists,
                    onPlay = playTrack,
                    onOpenYtPlaylist = { playlist -> selectedPlaylistIdForDetail = playlist.id },
                    onLogin = { YtLogin.open = true },
                    onOpenItem = { item -> selectedItemForDetail = item },
                    onTrackOptionsClick = { selectedTrackForMenu = it },
                    onCreatePlaylistClick = { showCreatePlaylistDialog = true },
                    onPlayQueue = onPlayQueue
                )
            }
        }
    }

    selectedTrackForMenu?.let { track ->
        YtTrackMenuSheet(
            track = track,
            onDismiss = { selectedTrackForMenu = null },
            onPlay = playTrack,
            onGoToArtist = { artistName ->
                selectedItemForDetail = YtItem(
                    title = artistName,
                    subtitle = I18n.tr(context, "Artista"),
                    thumbnail = track.thumbnail,
                    track = track,
                    browseId = track.artistBrowseId ?: "FEmusic_artist"
                )
            },
            onGoToAlbum = { t ->
                selectedItemForDetail = YtItem(
                    title = t.album?.takeIf { it.isNotBlank() } ?: t.title,
                    subtitle = listOfNotNull(t.artist.takeIf { it.isNotBlank() }, t.title).joinToString(" • "),
                    thumbnail = t.thumbnail,
                    track = t,
                    browseId = t.albumBrowseId ?: "FEmusic_album"
                )
            },
            onAddToPlaylist = {
                trackToAddToPlaylist = track
                selectedTrackForMenu = null
            },
            downloaded = viewModel.isYtDownloaded(track.url),
            onDownload = { viewModel.downloadYt(listOf(it)) },
            onRemoveDownload = { viewModel.deleteYtDownload(it.url) },
            onNotInterested = { targetTrack, blockArtist ->
                viewModel.markYtTrackNotInterested(targetTrack, blockArtist)
                reload++
            }
        )
    }

    trackToAddToPlaylist?.let { track ->
        YtAddToPlaylistDialog(
            playlists = ytPlaylists,
            track = track,
            onDismiss = { trackToAddToPlaylist = null },
            onSelectedPlaylist = { targetPlaylist ->
                viewModel.addTrackToYtPlaylist(targetPlaylist.id, track)
                trackToAddToPlaylist = null
            },
            onCreateNewClick = {
                showCreatePlaylistDialog = true
            }
        )
    }

    if (showCreatePlaylistDialog) {
        YtCreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            onCreate = { name ->
                viewModel.createYtPlaylist(name)
                trackToAddToPlaylist?.let { track ->
                    val newPlaylist = viewModel.ytPlaylists.value.lastOrNull()
                    newPlaylist?.let { viewModel.addTrackToYtPlaylist(it.id, track) }
                    trackToAddToPlaylist = null
                }
                showCreatePlaylistDialog = false
            }
        )
    }
}
