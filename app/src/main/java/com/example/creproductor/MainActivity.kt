package com.example.creproductor


import com.example.creproductor.gui.CoverAccentTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.os.Build
import android.widget.Toast
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.creproductor.data.ArtistImageFetcher
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.creproductor.data.Song
import com.example.creproductor.data.SongCover
import com.example.creproductor.data.SongCoverFetcher
import com.example.creproductor.gui.AboutDialog
import com.example.creproductor.gui.AppAction
import com.example.creproductor.gui.BottomPlayerBar
import com.example.creproductor.gui.AppSection
import com.example.creproductor.gui.OptionsScreen
import com.example.creproductor.gui.StatusScreen
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.creproductor.gui.LocalAnimationsEnabled
import com.example.creproductor.gui.AudioCutterDialog
import com.example.creproductor.gui.ClearImageCacheDialog
import com.example.creproductor.gui.EditTagDialog
import com.example.creproductor.gui.FullScreenPlayer
import com.example.creproductor.gui.DuplicatesDialog
import com.example.creproductor.gui.EqualizerDialog
import com.example.creproductor.gui.FixUnknownArtistsDialog
import com.example.creproductor.gui.HiFiAudioDialog
import com.example.creproductor.gui.MainScreen
import com.example.creproductor.gui.MusicViewModel
import com.example.creproductor.gui.NavRequest
import com.example.creproductor.gui.ScanScreen
import com.example.creproductor.gui.SleepTimerDialog
import com.example.creproductor.gui.SongMenuActions
import com.example.creproductor.gui.SongMenuSheet
import com.example.creproductor.gui.TrackInfoDialog
import com.example.creproductor.gui.UiState
import com.example.creproductor.ui.theme.DEZZNUTStheme
import coil.Coil
import com.example.creproductor.data.YtTrack
import com.example.creproductor.gui.YtAddToPlaylistDialog
import com.example.creproductor.gui.YtCreatePlaylistDialog
import com.example.creproductor.gui.YtTrackMenuSheet
import com.example.creproductor.gui.isLive
import com.example.creproductor.gui.isVideoTrack


private const val FEEDBACK_URL = "https://github.com/Maikel-Stiven/Dezznuts/issues/new"

/**
 * Al mandar la app al fondo, suelta el foco de cualquier campo de texto y cierra el teclado.
 * Android recuerda el campo enfocado y, al volver, reabre el IME aunque el usuario ya esté en otra
 * pantalla (por ejemplo, el menú de una canción). Sin foco no hay teclado que reaparezca.
 */
@Composable
private fun ClearImeOnBackground() {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
    }
}

/**
 * Al abrir el reproductor completo, la búsqueda (por ejemplo la de YT Music) puede conservar el foco.
 * Ocultar solo el IME no basta: al escribir o al volver a la pantalla, Android lo reabre encima del
 * reproductor. Se suelta el foco para que el teclado no pueda abrirse desde el reproductor.
 */
@Composable
private fun ClearImeOnFullPlayer(visible: Boolean) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(visible) {
        if (visible) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }
}

class MainActivity : ComponentActivity() {

    private val viewModel: MusicViewModel by viewModels()

    /** Se activa al tocar la notificación del reproductor; la interfaz lo consume para abrir el reproductor completo. */
    private val openPlayerRequest = mutableStateOf(false)

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
    }

    // Con launchMode singleTop, tocar la notificación con la app abierta llega aquí y no crea otra pantalla.
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) openPlayerRequest.value = true
    }

    override fun attachBaseContext(newBase: android.content.Context) =
        super.attachBaseContext(com.example.creproductor.i18n.AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) openPlayerRequest.value = true

        // Las portadas son miniaturas: Coil reserva por defecto el 25 % de la RAM de la app para ellas, demasiado en
        // móviles justos. 10 % (5 % en equipos de poca RAM) y RGB565 (la mitad de bytes por píxel) bastan.
        val lowRam = (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
        val imageLoader = ImageLoader.Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(if (lowRam) 0.05 else 0.10).build() }
            .allowRgb565(true)
            .crossfade(false)
            .components {
                // Carátulas: MediaStore o, si el proveedor no las indexa, la embebida del archivo.
                add(SongCoverFetcher.Factory(applicationContext))
                // Sin clave Coil no usa la caché en memoria para este modelo y re-lee/re-decodifica al volver a la fila.
                add(coil.key.Keyer<SongCover> { cover, _ -> cover.cacheKey })
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve(ArtistImageFetcher.IMAGE_CACHE_DIR))
                    .maxSizeBytes(30 * 1024 * 1024)
                    .build()
            }
            .build()
        Coil.setImageLoader (imageLoader)

        com.example.creproductor.ui.theme.ThemeSetting.load(this)
        com.example.creproductor.gui.NavSetting.load(this)
        setContent {
            DEZZNUTStheme {
                ClearImeOnBackground()
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    com.example.creproductor.gui.YtLoginHost()
                    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                    val currentSong by viewModel.currentSong.collectAsStateWithLifecycle()
                    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
                    val currentQueue by viewModel.currentQueue.collectAsStateWithLifecycle()
                    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
                    val isShuffleEnabled by viewModel.isShuffleEnabled.collectAsStateWithLifecycle()
                    val audioInfo by viewModel.audioInfo.collectAsStateWithLifecycle()

                    var songToEdit by remember { mutableStateOf<Song?>(null) }
                    var isPlayerFullScreenVisible by remember { mutableStateOf(false) }
                    ClearImeOnFullPlayer(isPlayerFullScreenVisible)
                    // Notificación tocada: se abre el reproductor completo (si aún no hay canción, se muestra en cuanto cargue).
                    LaunchedEffect(openPlayerRequest.value) {
                        if (openPlayerRequest.value) { isPlayerFullScreenVisible = true; openPlayerRequest.value = false }
                    }
                    var showClearImageCacheDialog by remember { mutableStateOf(false) }
                    var showHiFiAudioDialog by remember { mutableStateOf(false) }
                    var showEqualizerDialog by remember { mutableStateOf(false) }
                    var showDuplicatesDialog by remember { mutableStateOf(false) }
                    var showFixArtistsDialog by remember { mutableStateOf(false) }
                    var showAboutDialog by remember { mutableStateOf(false) }
                    var showScanScreen by remember { mutableStateOf(false) }
                    var songToCut by remember { mutableStateOf<Song?>(null) }
                    // Android 9 o menos: guardar en la carpeta pública de Música exige el permiso de escritura.
                    var pendingCut by remember { mutableStateOf<(() -> Unit)?>(null) }
                    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                        if (ok) pendingCut?.invoke() else Toast.makeText(this@MainActivity, com.example.creproductor.i18n.I18n.tr(this@MainActivity, "Sin permiso no se puede guardar el corte"), Toast.LENGTH_LONG).show()
                        pendingCut = null
                    }
                    var showSleepTimerDialog by remember { mutableStateOf(false) }
                    val versionName = remember {
                        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "—"
                    }
                    var checkUpdatesNow by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                    var showHiddenFolders by remember { mutableStateOf(false) }
                    if (showHiddenFolders) {
                        val hidden by viewModel.excludedFolders.collectAsStateWithLifecycle()
                        com.example.creproductor.gui.HiddenFoldersDialog(hidden, { viewModel.setFolderHidden(it, false) }) { showHiddenFolders = false }
                    }
                    com.example.creproductor.gui.UpdateChecker(versionName, checkUpdatesNow)
                    // Escribir etiquetas en archivos de audio exige el permiso del sistema (Android 11+): se pide para
                    // las canciones afectadas y, si el usuario acepta, se ejecuta la acción pendiente.
                    var pendingWrite by remember { mutableStateOf<(() -> Unit)?>(null) }
                    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                        if (result.resultCode == RESULT_OK) pendingWrite?.invoke()
                        pendingWrite = null
                    }
                    fun requestWrite(songs: List<Song>, action: () -> Unit) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            pendingWrite = action
                            val request = MediaStore.createWriteRequest(contentResolver, songs.map { it.contentUri })
                            writeLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } else action()
                    }
                    // El ⋮ de cualquier canción abre el menú de acciones (SongMenuSheet).
                    var songMenuFor by remember { mutableStateOf<Song?>(null) }
                    var songInfoFor by remember { mutableStateOf<Song?>(null) }
                    var ytSongForMenu by remember { mutableStateOf<Song?>(null) }
                    var ytTrackToAddToPlaylist by remember { mutableStateOf<YtTrack?>(null) }
                    var showCreateYtPlaylistDialog by remember { mutableStateOf(false) }
                    val focusManager = LocalFocusManager.current
                    val keyboardController = LocalSoftwareKeyboardController.current
                    // Abrir el menú de una canción también suelta el foco: si el buscador lo conserva,
                    // el IME queda encima de la hoja (y reaparece al volver a la app).
                    val editSong: (Song) -> Unit = { song ->
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        songMenuFor = song
                    }
                    fun openCutter(song: Song) {
                        // Las pistas de una hoja CUE son un tramo de un archivo largo: se cortaría el archivo entero.
                        if (song.cueStartMs >= 0) { Toast.makeText(this@MainActivity, com.example.creproductor.i18n.I18n.tr(this@MainActivity, "Las pistas de una hoja CUE no se pueden cortar"), Toast.LENGTH_LONG).show(); return }
                        viewModel.pauseIfPlaying()
                        songToCut = song
                    }
                    // Confirmación del sistema para borrar archivos (Android 11+); al terminar se recarga la biblioteca.
                    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                        viewModel.loadSongs(silent = true)
                    }
                    var section by rememberSaveable { mutableStateOf(AppSection.HOME) }
                    var showOptionsScreen by remember { mutableStateOf(false) }
                    var navReset by remember { mutableIntStateOf(0) }
                    val homePager = androidx.compose.foundation.pager.rememberPagerState(initialPage = 0, pageCount = { com.example.creproductor.gui.AppTab.entries.size })
                    var showStatsDialog by remember { mutableStateOf(false) }
                    // Copia de seguridad y M3U: el usuario elige el archivo con el selector del sistema (sin permisos extra).
                    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                        uri?.let(viewModel::exportBackup)
                    }
                    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                        uri?.let(viewModel::importBackup)
                    }
                    val openM3u = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                        uri?.let { viewModel.importM3u(it, displayName(it)?.substringBeforeLast('.') ?: com.example.creproductor.i18n.I18n.tr(this@MainActivity, "Lista importada")) }
                    }
                    var playlistToExport by remember { mutableStateOf<com.example.creproductor.data.Playlist?>(null) }
                    val saveM3u = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
                        val p = playlistToExport
                        if (uri != null && p != null) viewModel.exportPlaylistM3u(p.id, uri)
                        playlistToExport = null
                    }
                    val navStyle = com.example.creproductor.gui.rememberNavStyle()
                    fun runAction(action: AppAction) {
                        when (action) {
                            AppAction.Equalizer -> showEqualizerDialog = true
                            AppAction.SearchDuplicates -> showDuplicatesDialog = true
                            AppAction.FixUnknownArtists -> showFixArtistsDialog = true
                            AppAction.ScanFiles -> showScanScreen = true
                            AppAction.AudioCutter -> {
                                val playing = currentSong
                                if (playing != null) openCutter(playing)
                                else Toast.makeText(this@MainActivity, com.example.creproductor.i18n.I18n.tr(this@MainActivity, "Elige una canción desde su menú ⋮ → Cortador de audio"), Toast.LENGTH_LONG).show()
                            }
                            AppAction.SleepTimer -> showSleepTimerDialog = true
                            AppAction.ExportBackup -> saveBackup.launch("dezznuts-copia-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())}.txt")
                            AppAction.ImportBackup -> openBackup.launch(arrayOf("text/*", "application/octet-stream"))
                            AppAction.ImportM3u -> openM3u.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "text/*", "application/octet-stream"))
                            AppAction.ClearImageCache -> showClearImageCacheDialog = true
                            AppAction.HiFiAudio -> showHiFiAudioDialog = true
                            AppAction.About -> showAboutDialog = true
                            AppAction.CheckUpdates -> checkUpdatesNow++
                            AppAction.HiddenFolders -> showHiddenFolders = true
                            AppAction.Options -> if (navStyle == com.example.creproductor.gui.NavStyle.BOTTOM) section = AppSection.SETTINGS else showOptionsScreen = true
                            AppAction.Stats -> showStatsDialog = true
                            AppAction.SendFeedback -> {
                                // Los comentarios van a los "issues" del repositorio.
                                runCatching {
                                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(FEEDBACK_URL)))
                                }.onFailure { Toast.makeText(this@MainActivity, com.example.creproductor.i18n.I18n.tr(this@MainActivity, "No hay navegador para abrir el enlace"), Toast.LENGTH_LONG).show() }
                            }
                        }
                    }

                    val requiredPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Manifest.permission.READ_MEDIA_AUDIO
                    } else {
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    }

                    val permissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { isGranted ->
                        if (isGranted) {
                            viewModel.loadSongs()
                        }
                    }

                    LaunchedEffect(Unit) {
                        permissionLauncher.launch(requiredPermission)
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when (val state = uiState) {
                            is UiState.PermissionRequired -> StatusScreen(
                                title = "Tu música, sin anuncios ni suscripciones",
                                message = "DEZZNUTS necesita permiso para leer los archivos de audio de este teléfono. No sube nada a internet.",
                                actionLabel = "Permitir acceso",
                                onAction = { permissionLauncher.launch(requiredPermission) }
                            )
                            is UiState.Loading -> StatusScreen(
                                title = "Buscando tu música…",
                                message = "La primera vez puede tardar unos segundos si tienes muchas canciones.",
                                loading = true
                            )
                            is UiState.Empty -> StatusScreen(
                                title = "No encontramos música",
                                message = "Copia archivos de audio a las carpetas Música o Descargas y vuelve a buscar.",
                                actionLabel = "Buscar de nuevo",
                                onAction = { viewModel.loadSongs() },
                                secondaryLabel = "Escanear carpetas",
                                onSecondary = { showScanScreen = true }
                            )
                            is UiState.Success -> {
                                BackHandler(enabled = isPlayerFullScreenVisible) {
                                    isPlayerFullScreenVisible = false
                                }

                                    Box(modifier = Modifier.fillMaxSize()) {
                                        // Lo que queda bajo el reproductor a pantalla completa no anima (no se ve).
                                        CompositionLocalProvider(LocalAnimationsEnabled provides !isPlayerFullScreenVisible) {
                                        // Recorte y barras del sistema: a los lados en apaisado y abajo (barra de gestos/3 botones), que el
                                        // mini-reproductor ya no comparte con una barra de navegación propia.
                                        Row(modifier = Modifier.fillMaxSize().windowInsetsPadding(
                                            androidx.compose.foundation.layout.WindowInsets.displayCutout.union(androidx.compose.foundation.layout.WindowInsets.systemBars)
                                                .only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal + androidx.compose.foundation.layout.WindowInsetsSides.Bottom)
                                        )) {
                                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                            Box(modifier = Modifier.weight(1f)) {
                                                MainScreen(
                                                    viewModel = viewModel,
                                                    section = section,
                                                    onSectionChange = { section = it },
                                                    onEditSong = editSong,
                                                    onDeleteSongs = { list ->
                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                            val request = MediaStore.createDeleteRequest(contentResolver, list.map { it.contentUri })
                                                            deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                                                        } else list.forEach(viewModel::deleteSongLegacy)
                                                    },
                                                    onExportPlaylist = { playlistToExport = it; saveM3u.launch("${it.name}.m3u8") },
                                                    pagerState = homePager,
                                                    navReset = navReset,
                                                    versionName = versionName,
                                                    onAction = ::runAction
                                                )
                                            }

                                            AnimatedVisibility(
                                                visible = currentSong != null,
                                                enter = slideInVertically(initialOffsetY = { it }),
                                                exit = slideOutVertically(targetOffsetY = { it })
                                            ) {
                                                currentSong?.let { song ->
                                                    CoverAccentTheme(song) {
                                                        BottomPlayerBar(
                                                            song = song,
                                                            isPlaying = isPlaying,
                                                            onTogglePlayPause = { viewModel.togglePlayPause() },
                                                            onBarClick = { isPlayerFullScreenVisible = true },
                                                            onNext = { viewModel.playNext() },
                                                            onPrevious = { viewModel.playPrevious() }
                                                        )
                                                    }
                                                }
                                            }

                                            // Interfaz de Maikel: barra inferior (opcional), bajo el mini-reproductor.
                                            if (com.example.creproductor.gui.rememberNavStyle() == com.example.creproductor.gui.NavStyle.BOTTOM) {
                                                com.example.creproductor.gui.AppBottomBar(section, homePager, { section = it }, onNavigate = { navReset++ })
                                            }

                                        }
                                        }
                                        }

                                        AnimatedVisibility(
                                            visible = isPlayerFullScreenVisible && currentSong != null,
                                            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                                            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                                        ) {
                                            val playingSong = currentSong ?: return@AnimatedVisibility
                                            val activeSongsQueue = currentQueue.ifEmpty { state.songs }
                                            // Solo aquí se suscribe a la posición, y se entrega como lambda: la lee
                                            // únicamente la barra de progreso, así el resto del reproductor no se recompone cada 500 ms.
                                            val currentPositionMs by viewModel.currentPositionMs.collectAsStateWithLifecycle()
                                            val videoQuality by viewModel.videoQuality.collectAsStateWithLifecycle()

                                            // El reproductor reparte la altura entre portada y controles: con texto del sistema muy grande
                                            // la portada desaparecía, así que aquí el texto admite hasta 1,15×.
                                            val playerDensity = LocalDensity.current
                                            CompositionLocalProvider(
                                                LocalDensity provides Density(playerDensity.density, fontScale = playerDensity.fontScale.coerceAtMost(1.15f))
                                            ) {
                                            CoverAccentTheme(playingSong) {
                                            FullScreenPlayer(
                                                song = playingSong,
                                                songs = activeSongsQueue,
                                                isPlaying = isPlaying,
                                                currentPositionMs = { currentPositionMs },
                                                repeatMode = repeatMode,
                                                isShuffleEnabled = isShuffleEnabled,
                                                audioInfo = audioInfo,
                                                onOpenEqualizer = { showEqualizerDialog = true },
                                                onEditSong = editSong,
                                                onToggleShuffle = { viewModel.toggleShuffle() },
                                                onTogglePlayPause = { viewModel.togglePlayPause() },
                                                onNextClick = { viewModel.playNext() },
                                                onPreviousClick = { viewModel.playPrevious() },
                                                onSeekTo = { pos -> viewModel.seekTo(pos) },
                                                onSongSelected = { song -> viewModel.playSong(song, customQueue = activeSongsQueue) },
                                                onToggleRepeatMode = { viewModel.toggleRepeatMode() },
                                                onRemoveQueue = { song -> viewModel.removeFromQueue(song) },
                                                onSaveQueue = { viewModel.saveQueueAsPlaylist(it) },
                                                onOpenYtTrackMenu = { song ->
                                                    focusManager.clearFocus(force = true)
                                                    keyboardController?.hide()
                                                    ytSongForMenu = song
                                                },
                                                onAddYtToPlaylist = { song ->
                                                    focusManager.clearFocus(force = true)
                                                    keyboardController?.hide()
                                                    ytTrackToAddToPlaylist = YtTrack(
                                                        url = song.contentUri.toString(),
                                                        title = song.title,
                                                        artist = song.artist,
                                                        durationSec = song.duration / 1000L,
                                                        thumbnail = song.albumArtUri?.toString(),
                                                        isVideo = song.isVideoTrack,
                                                        isLive = song.isLive
                                                    )
                                                },
                                                onMoveQueueItem = { from, to -> viewModel.moveQueueItem(from, to) },
                                                onDismiss = { isPlayerFullScreenVisible = false },
                                                onToggleFavorite = { song -> viewModel.toggleFavorite(song) },
                                                videoQuality = videoQuality,
                                                onSelectVideoQuality = { viewModel.setVideoQuality(it) },
                                                onSetVideoActive = { viewModel.setVideoPlayerActive(it) }
                                            )
                                            }
                                            }
                                        }
                                    }
                            }
                        }

                        songMenuFor?.let { song ->
                            val playlists by viewModel.playlists.collectAsStateWithLifecycle()
                            SongMenuSheet(
                                song = song,
                                playlists = playlists,
                                onDismiss = { songMenuFor = null },
                                actions = SongMenuActions(
                                    onPlayNext = { viewModel.playNextInQueue(song) },
                                    onAddToQueue = { viewModel.addToQueue(song) },
                                    onAddToPlaylist = { id -> viewModel.addSongToPlaylist(id, song) },
                                    onGoToAlbum = { isPlayerFullScreenVisible = false; viewModel.requestNav(NavRequest.Album(song.album)) },
                                    onGoToArtist = { isPlayerFullScreenVisible = false; viewModel.requestNav(NavRequest.Artist(song.artist)) },
                                    onEditTags = { songToEdit = song },
                                    onAbout = { songInfoFor = song },
                                    onAudioCutter = { openCutter(song) },
                                    onDelete = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            val request = MediaStore.createDeleteRequest(contentResolver, listOf(song.contentUri))
                                            deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                                        } else viewModel.deleteSongLegacy(song)
                                    }
                                )
                            )
                        }

                        songInfoFor?.let { song ->
                            TrackInfoDialog(song, audioInfo) { songInfoFor = null }
                        }

                        ytSongForMenu?.let { song ->
                            val ytTrack = YtTrack(
                                url = song.contentUri.toString(),
                                title = song.title,
                                artist = song.artist,
                                durationSec = song.duration / 1000L,
                                thumbnail = song.albumArtUri?.toString(),
                                isVideo = song.isVideoTrack,
                                isLive = song.isLive
                            )
                            YtTrackMenuSheet(
                                track = ytTrack,
                                onDismiss = {ytSongForMenu = null},
                                onPlay = {
                                    viewModel.playSong(song)
                                    ytSongForMenu = null
                                },
                                onGoToArtist = {artistName ->
                                    ytSongForMenu = null
                                    isPlayerFullScreenVisible = false
                                    viewModel.requestNav(
                                        NavRequest.YtArtist(
                                            artistName = artistName,
                                            thumbnail = song.albumArtUri?.toString()
                                        )
                                    )
                                },
                                onGoToAlbum = { track ->
                                    ytSongForMenu = null
                                    isPlayerFullScreenVisible = false
                                    viewModel.requestNav(
                                        NavRequest.YtAlbum(
                                            albumTitle = song.album.takeUnless { it.equals("YouTube Music", ignoreCase = true) }.orEmpty(),
                                            artistName = song.artist,
                                            trackTitle = song.title,
                                            browseId = track.albumBrowseId,
                                            thumbnail = song.albumArtUri?.toString()
                                        )
                                    )
                                },
                                onAddToPlaylist ={
                                    ytTrackToAddToPlaylist = ytTrack
                                    ytSongForMenu = null
                                },
                                downloaded = viewModel.isYtDownloaded(ytTrack.url),
                                onDownload = {viewModel.downloadYt(listOf(it))},
                                onRemoveDownload = {viewModel.deleteYtDownload(it.url)},
                                onNotInterested = { _, blockArtist ->
                                    viewModel.markYtNotInterested(song, blockArtist)
                                    ytSongForMenu = null
                                }
                            )
                        }

                        ytTrackToAddToPlaylist?.let { track ->
                            val ytPlaylists by viewModel.ytPlaylists.collectAsStateWithLifecycle()
                            YtAddToPlaylistDialog(
                                playlists = ytPlaylists,
                                track = track,
                                onDismiss = {ytTrackToAddToPlaylist = null},
                                onSelectedPlaylist = {targetPlaylist ->
                                    viewModel.addTrackToYtPlaylist(targetPlaylist.id, track)
                                    ytTrackToAddToPlaylist = null
                                },
                                onCreateNewClick = {
                                    showCreateYtPlaylistDialog = true
                                }
                            )
                        }

                        if (showCreateYtPlaylistDialog){
                            YtCreatePlaylistDialog(
                                onDismiss = {showCreateYtPlaylistDialog = false},
                                onCreate = { name ->
                                    viewModel.createYtPlaylist(name)
                                    ytTrackToAddToPlaylist?.let { track ->
                                        viewModel.ytPlaylists.value.lastOrNull()?.let {
                                            viewModel.addTrackToYtPlaylist(it.id, track)
                                        }
                                        ytTrackToAddToPlaylist = null
                                    }
                                    showCreateYtPlaylistDialog = false
                                }
                            )
                        }

                        songToEdit?.let { song ->
                            EditTagDialog(
                                song = song,
                                onDismiss = { songToEdit = null },
                                onSave = { title, artist, album, coverUriOrUrl ->
                                    songToEdit = null
                                    requestWrite(listOf(song)) { viewModel.updatedSongTags(song, title, artist, album, coverUriOrUrl) }
                                }
                            )
                        }

                        songToCut?.let { song ->
                            val cutting by viewModel.cutting.collectAsStateWithLifecycle()
                            AudioCutterDialog(
                                song = song,
                                cutting = cutting,
                                onCut = { start, end ->
                                    val run = { viewModel.cutAudio(song, start, end) { songToCut = null } }
                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                        checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                        pendingCut = run
                                        writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    } else run()
                                },
                                onDismiss = { songToCut = null }
                            )
                        }

                        if (showScanScreen) {
                            val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
                            ScanScreen(
                                progress = scanProgress,
                                onStart = { roots, settings -> viewModel.startScan(roots, settings) },
                                onCancel = { viewModel.cancelScan() },
                                onClose = { settings -> viewModel.dismissScan(settings); showScanScreen = false }
                            )
                        }

                        if (showSleepTimerDialog) {
                            val sleepEnd by viewModel.sleepTimerEnd.collectAsStateWithLifecycle()
                            SleepTimerDialog(sleepEnd, onSelect = { viewModel.setSleepTimer(it) }) { showSleepTimerDialog = false }
                        }

                        if (showAboutDialog) AboutDialog(versionName) { showAboutDialog = false }
                        if (showOptionsScreen) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            OptionsScreen(versionName = versionName, onAction = ::runAction, onClose = { showOptionsScreen = false })
                        }
                        if (showStatsDialog) com.example.creproductor.gui.StatsDialog((uiState as? UiState.Success)?.songs.orEmpty(), viewModel.playCounts()) { showStatsDialog = false }

                        if (showClearImageCacheDialog) {
                            ClearImageCacheDialog(onDismiss = { showClearImageCacheDialog = false })
                        }

                        if (showHiFiAudioDialog) {
                            HiFiAudioDialog(
                                onDismiss = { showHiFiAudioDialog = false },
                                onSettingsChanged = { viewModel.refreshAudioOutput() },
                                onOpenEqualizer = { showEqualizerDialog = true }
                            )
                        }

                        if (showDuplicatesDialog) {
                            DuplicatesDialog(
                                songs = (uiState as? UiState.Success)?.songs.orEmpty(),
                                onDelete = { toDelete ->
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        val request = MediaStore.createDeleteRequest(contentResolver, toDelete.map { it.contentUri })
                                        deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                                    }
                                },
                                onDismiss = { showDuplicatesDialog = false }
                            )
                        }

                        if (showFixArtistsDialog) {
                            FixUnknownArtistsDialog(
                                songs = (uiState as? UiState.Success)?.songs.orEmpty(),
                                onApply = { items ->
                                    showFixArtistsDialog = false
                                    requestWrite(items.map { it.first }) { viewModel.applyTagSuggestions(items) }
                                },
                                onDismiss = { showFixArtistsDialog = false }
                            )
                        }

                        if (showEqualizerDialog) {
                            EqualizerDialog(onDismiss = { showEqualizerDialog = false })
                        }

                        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                            android.os.StrictMode.setVmPolicy(
                                android.os.StrictMode.VmPolicy.Builder()
                                    .detectLeakedClosableObjects()
                                    .penaltyLog()
                                    .build()
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Nombre visible de un archivo elegido con el selector del sistema. */
private fun android.content.Context.displayName(uri: android.net.Uri): String? =
    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
