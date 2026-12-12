package com.example.creproductor.gui


import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.example.creproductor.data.LibraryBackup
import com.example.creproductor.data.M3u
import com.example.creproductor.data.SongMatcher
import android.widget.Toast
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.creproductor.data.AudioCutter
import com.example.creproductor.data.AudioQuality
import com.example.creproductor.data.AudioTagWriter
import com.example.creproductor.data.TagSuggestion
import com.example.creproductor.data.TagSuggestions
import com.example.creproductor.data.HiFiAudio
import com.example.creproductor.data.QualityTier
import com.example.creproductor.data.FileScanner
import com.example.creproductor.data.MediaStoreScanner
import com.example.creproductor.data.ScanProgress
import com.example.creproductor.data.ScanSettings
import com.example.creproductor.data.Song
import com.example.creproductor.data.SongCoverCache
import com.example.creproductor.data.trackPlaybackPosition
import com.example.creproductor.data.YtTrack
import com.example.creproductor.service.MusicService
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import com.example.creproductor.data.isYoutube
import com.example.creproductor.data.withoutBrokenTwins
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.example.creproductor.data.YtOffline
import androidx.core.content.edit
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import com.example.creproductor.data.Playlist
import com.example.creproductor.data.PlaylistSerializer
import com.example.creproductor.data.RepeatMode
import com.example.creproductor.data.SongOrganizer
import com.example.creproductor.data.next
import com.example.creproductor.service.PlaybackDiagnostics
import com.example.creproductor.ui.theme.AppAccentPreset
import com.example.creproductor.ui.theme.AppStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.example.creproductor.data.CoverFetcher
import com.example.creproductor.data.RemoteMetaDataResult
import com.example.creproductor.data.YtMusic
import com.example.creproductor.data.YtPlaylist
import com.example.creproductor.data.YtPlaylistSerializer
import com.example.creproductor.data.VideoQuality

/** Petición de ir a la ficha de un álbum o artista desde el menú de una canción; la consume `MainScreen`. */
sealed interface NavRequest {
    data class Album(val name: String) : NavRequest
    data class Artist(val name: String) : NavRequest
    data class YtAlbum(
        val albumTitle: String,
        val artistName: String,
        val trackTitle: String = "",
        val browseId: String? = null,
        val thumbnail: String? = null
    ) : NavRequest
    data class YtArtist(
        val artistName: String,
        val browseId: String? = null,
        val thumbnail: String? = null
    ) : NavRequest
}

sealed interface UiState {
    object PermissionRequired : UiState
    object Loading : UiState
    data class Success(val songs: List<Song>) : UiState
    object Empty : UiState
}

enum class SongFilter{
    ALL,
    FAVORITES,
    RECENT,
    LOSSLESS,
    HIRES
}

/** Orden de la pestaña "Canciones". Los textos se comparan con [java.text.Collator]: sin distinguir mayúsculas ni tildes. */
enum class SongSort(val label: String) {
    TITLE("Título"),
    ARTIST("Artista"),
    ALBUM("Álbum"),
    DURATION("Duración"),
    RECENT("Recién agregadas");

    fun comparator(): Comparator<Song> {
        val text = java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }
        return when (this) {
            TITLE -> compareBy(text) { it.title }
            ARTIST -> compareBy<Song, String>(text) { it.artist }.thenBy(text) { it.title }
            ALBUM -> compareBy<Song, String>(text) { it.album }.thenBy { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
            DURATION -> compareByDescending { it.duration }
            // El id de MediaStore crece con cada archivo nuevo: es el mismo criterio que "Recién agregadas".
            RECENT -> compareByDescending { it.id }
        }
    }
}

/** Tamaño de la primera publicación de la biblioteca y factor de crecimiento de las siguientes. */
private const val FIRST_PUBLISH_SIZE = 100
private const val PUBLISH_GROWTH = 4
private const val MAX_DELETED_PLAYLISTS = 10

/** Extras del MediaItem de YouTube Music: permiten reconstruir la canción desde la sesión de medios. */
private const val YT_EXTRA_URL = "yt_url"
private const val YT_EXTRA_DURATION_MS = "yt_duration_ms"
private const val YT_EXTRA_IS_LIVE = "yt_is_live"

private const val YT_EXTRA_IS_VIDEO = "yt_is_video"


val Song.isVideoTrack: Boolean get() = isYoutube && !isLive && (isVideo || YtMusic.isVideoThumbnailUrl(albumArtUri?.toString()) || YtMusic.isKnownVideo(contentUri.toString()))

/** Indica si la pista de YouTube Music corresponde a una transmisión o radio en vivo. */
val Song.isLive: Boolean
    get() = isYoutube && (album == "Radio en vivo" || YtMusic.isLiveUrl(contentUri.toString()))
class MusicViewModel (application: Application) : AndroidViewModel(application) {

    private val scanner = MediaStoreScanner(application.applicationContext)
    private val prefs = application.getSharedPreferences("dezznuts_prefs", Context.MODE_PRIVATE)

    // Mantiene la UI sincronizada cuando los favoritos cambian fuera del ViewModel
    // (por ejemplo, al pulsar el botón de favorito en la notificación).
    private val favPrefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "fav_ids") syncFavoritesFromPrefs()
            else if (key == HiFiAudio.KEY_REAL_ROUTE) refreshAudioInfo()
            else if (key == MusicService.KEY_SLEEP_END) _sleepTimerEnd.value =
                prefs.getLong(MusicService.KEY_SLEEP_END, 0L)
        }

    private val _uiState = MutableStateFlow<UiState>(UiState.PermissionRequired)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()


    private var mediaController: MediaController? = null
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** Modo aleatorio (shuffle); se sincroniza con el controlador de Media3. */
    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    /** Canción en reproducción (o `null` si no hay ninguna). */
    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    /** Datos técnicos de la pista que suena (códec, bits, kHz, kbps) y ruta de salida; vacío si no hay. */
    private val _audioInfo = MutableStateFlow("")
    val audioInfo: StateFlow<String> = _audioInfo.asStateFlow()

    /** Posición de reproducción en milisegundos (la actualiza el *tracker* cada 500 ms). */
    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    /** Filtro activo de la pestaña "Canciones" (todas / favoritas / recientes). */
    private val _currentFilter = MutableStateFlow(SongFilter.ALL)
    val currentFilter: StateFlow<SongFilter> = _currentFilter.asStateFlow()

    /** Orden activo de la pestaña "Canciones" (se recuerda entre sesiones). */
    private val _currentSort = MutableStateFlow(
        runCatching { SongSort.valueOf(prefs.getString("song_sort", null) ?: "") }.getOrDefault(
            SongSort.TITLE
        )
    )
    val currentSort: StateFlow<SongSort> = _currentSort.asStateFlow()

    /** Texto de búsqueda actual. */
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /** Respaldo en memoria de `id → nº de reproducciones` (origen de "Más reproducidas"). */
    private val playCountMap = mutableMapOf<Long, Int>()

    /** Reproducciones por id de canción (para las estadísticas). */
    fun playCounts(): Map<Long, Int> = playCountMap.toMap()

    /** Canciones ordenadas por número de reproducciones (descendente). */
    private val _mostPlayedSongs = MutableStateFlow<List<Song>>(emptyList())
    val mostPlayedSongs: StateFlow<List<Song>> = _mostPlayedSongs.asStateFlow()

    /** Últimas canciones reproducidas, de la más reciente a la más antigua. */
    private val _recentPlayedSongs = MutableStateFlow<List<Song>>(emptyList())
    val recentPlayedSongs: StateFlow<List<Song>> = _recentPlayedSongs.asStateFlow()

    /** Derivado de [uiState]: solo las canciones marcadas como favoritas. */
    val favoriteSongs: StateFlow<List<Song>> = uiState.map { state ->
        if (state is UiState.Success) state.songs.filter { it.isFavorite } else emptyList()
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    /** Historial de búsquedas recientes (la más reciente primero). */
    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    /** Cola de reproducción actual, en el orden que ve el usuario. */
    private val _currentQueue = MutableStateFlow<List<Song>>(emptyList())
    val currentQueue: StateFlow<List<Song>> = _currentQueue.asStateFlow()

    /** Modo de repetición actual (ver [RepeatMode]). */
    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    /** Listas borradas que se pueden restaurar (las más recientes primero, hasta [MAX_DELETED_PLAYLISTS]). */
    private val _deletedPlaylists = MutableStateFlow<List<Playlist>>(emptyList())
    val deletedPlaylists: StateFlow<List<Playlist>> = _deletedPlaylists.asStateFlow()

    /** Listas de reproducción creadas por el usuario. */
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()


    // Estado y persistencia exclusiva de listas de YT Music
    private val _ytPlaylists = MutableStateFlow<List<YtPlaylist>>(emptyList())
    val ytPlaylists: StateFlow<List<YtPlaylist>> = _ytPlaylists.asStateFlow()

    private val MAX_YT_QUEUE_SIZE = 100
    private val _appStyle = MutableStateFlow(
        runCatching {
            AppStyle.valueOf(prefs.getString("app_style", null) ?: "")
        }.getOrDefault(AppStyle.MATERIAL_3)
    )

    val appStyle: StateFlow<AppStyle> = _appStyle.asStateFlow()

    fun setAppStyle(style: AppStyle) {
        _appStyle.value = style
        prefs.edit().putString("app_style", style.name).apply()
    }

    private val _isAdaptiveAccent = MutableStateFlow(
        prefs.getBoolean("is_adaptive_accent", true)
    )
    val isAdaptiveAccent: StateFlow<Boolean> = _isAdaptiveAccent.asStateFlow()

    fun setAdaptiveAccent(enabled: Boolean) {
        _isAdaptiveAccent.value = enabled
        prefs.edit().putBoolean("is_adaptive_accent", enabled).apply()
    }

    private val _accentPreset = MutableStateFlow(
        runCatching {
            AppAccentPreset.valueOf(prefs.getString("accent_preset", null) ?: "")
        }.getOrDefault(AppAccentPreset.DEFAULT)
    )

    val accentPreset: StateFlow<AppAccentPreset> = _accentPreset.asStateFlow()

    fun setAccentPreset(preset: AppAccentPreset) {
        _accentPreset.value = preset
        prefs.edit().putString("accent_preset", preset.name).apply()
    }

    private val _customAccentColor = MutableStateFlow(
        Color(prefs.getInt("custom_accent_color", 0xFF85D667.toInt()))
    )

    val customAccentColor: StateFlow<Color> = _customAccentColor.asStateFlow()

    fun setCustomAccentColor(color: Color) {
        _customAccentColor.value = color
        prefs.edit().putInt("custom_accent_color", color.toArgb()).apply()
    }

    /**
     * Canciones visibles en la pestaña "Canciones". Combina tres fuentes:
     * la biblioteca ([uiState]), el [currentFilter] y el [searchQuery]
     * (que busca en título, artista o álbum).
     */
    val filteredSongs: StateFlow<List<Song>> = combine(
        uiState,
        _currentFilter,
        _searchQuery,
        _currentSort
    ) { state, filter, query, sort ->
        if (state !is UiState.Success) return@combine emptyList()

        state.songs.filter { song ->
            val matchesFilter = when (filter) {
                SongFilter.ALL -> true
                SongFilter.FAVORITES -> song.isFavorite
                SongFilter.RECENT -> true
                SongFilter.LOSSLESS -> song.quality != QualityTier.LOSSY
                SongFilter.HIRES -> song.quality == QualityTier.HIRES
            }
            val matchesQuery =
                SongOrganizer.matchesQuery(song.title, song.artist, song.album, query)
            matchesFilter && matchesQuery
        }.sortedWith(sort.comparator())
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())


    private val _navRequest = MutableStateFlow<NavRequest?>(null)
    val navRequest: StateFlow<NavRequest?> = _navRequest.asStateFlow()
    fun requestNav(request: NavRequest) {
        _navRequest.value = request
    }

    fun clearNav() {
        _navRequest.value = null
    }

    /** Añade la canción al final de la cola; si no hay nada sonando, la reproduce. */
    fun addToQueue(song: Song) {
        val controller = mediaController
        if (controller == null || controller.mediaItemCount == 0) {
            playSong(song, customQueue = listOf(song)); return
        }
        _currentQueue.value = _currentQueue.value.ifEmpty {
            (_uiState.value as? UiState.Success)?.songs ?: emptyList()
        } + song
        saveCurrentQueueIds(_currentQueue.value.map { it.id })
        controller.addMediaItems(buildMediaItems(listOf(song)))
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(getApplication(), "Agregada a la cola"),
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * Pone la canción justo después de la que suena; si no hay nada sonando, la reproduce.
     * Con el aleatorio activo el servicio reordena el orden aleatorio para que de verdad sea la siguiente.
     */
    fun playNextInQueue(song: Song) {
        val controller = mediaController
        if (controller == null || controller.mediaItemCount == 0) {
            playSong(song, customQueue = listOf(song)); return
        }
        val queue = _currentQueue.value.ifEmpty {
            (_uiState.value as? UiState.Success)?.songs ?: emptyList()
        }
        val at = (controller.currentMediaItemIndex + 1).coerceAtMost(queue.size)
        _currentQueue.value = queue.subList(0, at) + song + queue.subList(at, queue.size)
        saveCurrentQueueIds(_currentQueue.value.map { it.id })
        controller.addMediaItems(at, buildMediaItems(listOf(song)))
        if (controller.shuffleModeEnabled) {
            controller.sendCustomCommand(
                SessionCommand(MusicService.ACTION_PLAY_NEXT_SHUFFLE, Bundle.EMPTY),
                Bundle().apply { putInt(MusicService.EXTRA_INDEX, at) }
            )
        }
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(getApplication(), "Suena a continuación"),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Borra el archivo (Android < 11; en 11+ lo hace el sistema con su propia confirmación) y recarga la biblioteca. */
    fun deleteSongLegacy(song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                getApplication<Application>().contentResolver.delete(
                    song.contentUri,
                    null,
                    null
                ) > 0
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (!ok) Toast.makeText(
                    getApplication(),
                    com.example.creproductor.i18n.I18n.tr(getApplication(), "No se pudo eliminar"),
                    Toast.LENGTH_LONG
                ).show()
                loadSongs(silent = true)
            }
        }
    }

    fun addSongToPlaylist(playlistId: String, song: Song) {
        addSongsToPlaylist(playlistId, listOf(song.id))
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(getApplication(), "Agregada a la lista"),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Estado del temporizador de apagado: 0 = apagado, -1 = al final de la canción, otro = hora de fin (ms). */
    private val _sleepTimerEnd = MutableStateFlow(0L)
    val sleepTimerEnd: StateFlow<Long> = _sleepTimerEnd.asStateFlow()

    /** [minutes]: > 0 minutos, [MusicService.SLEEP_END_OF_TRACK] o 0 para cancelar. */
    fun setSleepTimer(minutes: Int) {
        mediaController?.sendCustomCommand(
            SessionCommand(MusicService.ACTION_SLEEP_TIMER, Bundle.EMPTY),
            Bundle().apply { putInt(MusicService.EXTRA_MINUTES, minutes) }
        )
    }

    /** Escaneo manual de carpetas ("Escanear archivos"): `null` = sin escaneo en curso ni resultado que mostrar. */
    private val _scanProgress = MutableStateFlow<ScanProgress?>(null)
    val scanProgress: StateFlow<ScanProgress?> = _scanProgress.asStateFlow()
    private var scanJob: Job? = null

    fun startScan(roots: List<java.io.File>, settings: ScanSettings) {
        if (scanJob?.isActive == true || roots.isEmpty()) return
        settings.save(getApplication())
        scanJob = viewModelScope.launch {
            FileScanner.scan(getApplication(), roots, settings).collect { _scanProgress.value = it }
            loadSongs(silent = true)   // aplica también los filtros nuevos a la biblioteca
        }
    }

    fun cancelScan() {
        scanJob?.cancel(); _scanProgress.value = null
    }

    /** Cierra el resultado del escaneo (y guarda los filtros aunque no se haya escaneado). */
    fun dismissScan(settings: ScanSettings) {
        if (scanJob?.isActive == true) return
        if (settings != ScanSettings.read(getApplication())) {
            settings.save(getApplication()); loadSongs(silent = true)
        }
        _scanProgress.value = null
    }

    /** Recorte de audio en curso (el diálogo del cortador se bloquea mientras tanto). */
    private val _cutting = MutableStateFlow(false)
    val cutting: StateFlow<Boolean> = _cutting.asStateFlow()

    fun cutAudio(song: Song, startMs: Long, endMs: Long, onDone: () -> Unit) {
        if (_cutting.value) return
        viewModelScope.launch {
            _cutting.value = true
            val result = withContext(Dispatchers.IO) {
                AudioCutter.cut(
                    getApplication(),
                    song,
                    startMs,
                    endMs
                )
            }
            _cutting.value = false
            Toast.makeText(
                getApplication(),
                com.example.creproductor.i18n.I18n.tr(getApplication(), if (result != null) "Guardado: %s (Música/DEZZNUTS)" else "No se pudo cortar este archivo").format(result?.displayName),
                Toast.LENGTH_LONG
            ).show()
            if (result != null) {
                onDone(); loadSongs(silent = true)
            }
        }
    }

    /** Pausa si suena (el cortador se abre con la música en silencio para poder previsualizar). */
    fun pauseIfPlaying() {
        mediaController?.takeIf { it.isPlaying }?.pause()
    }

    private var loadJob: Job? = null
    private var observerJob: Job? = null

    /**
     * MediaStore avisa varias veces seguidas por cada archivo nuevo, así que se
     * espera a que se calme y se recarga una sola vez, en silencio (sin pasar
     * por `Loading`, para no tapar la lista ni interrumpir lo que suena).
     */
    private val mediaStoreObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (_uiState.value is UiState.PermissionRequired) return
            observerJob?.cancel()
            observerJob = viewModelScope.launch {
                delay(1500)
                loadSongs(silent = true)
            }
        }
    }

    init {
        loadSavedPlaycounts()
        initMediaController()
        startPositionTracker()
        loadSearchHistory()
        loadPlaylist()
        loadYtPlaylists()
        prefs.registerOnSharedPreferenceChangeListener(favPrefsListener)
        application.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver
        )
    }

    private fun initMediaController() {
        val context = getApplication<Application>()
        val sessionToken = SessionToken(
            context,
            ComponentName(context, MusicService::class.java)
        )

        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture.addListener(
            {

                val controller = controllerFuture.get()
                mediaController = controller

                _isPlaying.value = controller.isPlaying
                _isShuffleEnabled.value = controller.shuffleModeEnabled

                controller.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _isPlaying.value = isPlaying
                        if (!isPlaying) persistPosition()
                    }

                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                        _isShuffleEnabled.value = shuffleModeEnabled
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        lastTracks = tracks
                        _audioInfo.value = describeAudio(tracks)
                    }

                    // Una canción que no se puede abrir (archivo borrado, YouTube sin red y sin copia en disco) no
                    // debe dejar la cola parada: se avisa y se salta, hasta 3 seguidas para no recorrer toda la cola.
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        val s = _currentSong.value
                        if (s != null && s.isVideoTrack && _videoQuality.value != VideoQuality.AUDIO_ONLY && lastVideoModeActive){
                            lastVideoModeActive = false
                            return
                        }
                        val app = getApplication<Application>()
                        Toast.makeText(app, com.example.creproductor.i18n.I18n.tr(app, "No se pudo reproducir la canción"), Toast.LENGTH_SHORT).show()
                        if (++consecutiveErrors <= 3 && controller.hasNextMediaItem()) {
                            controller.seekToNextMediaItem()
                            controller.prepare()
                            controller.play()
                        }
                    }

                    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                        if (controller.isCurrentMediaItemLive) {
                            _currentSong.value?.takeIf { it.isYoutube && !it.isLive }?.let { s ->
                                val updated = s.copy(duration = 0L, album = "Radio en vivo")
                                _currentSong.value = updated
                                _currentQueue.value = _currentQueue.value.map { if (it.id == s.id) updated else it }
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            consecutiveErrors = 0
                            val isLivePlayback = controller.isCurrentMediaItemLive ||
                                    _currentSong.value?.let { it.isLive || YtMusic.isLiveUrl(it.contentUri.toString()) } == true
                            if (isLivePlayback) {
                                _currentSong.value?.takeIf { it.isYoutube && (!it.isLive || it.duration > 0L) }?.let { s ->
                                    val updated = s.copy(duration = 0L, album = "Radio en vivo")
                                    _currentSong.value = updated
                                    _currentQueue.value = _currentQueue.value.map { if (it.id == s.id) updated else it }
                                }
                            } else {
                                // Las canciones del inicio de YT llegan sin duración: la del archivo, para que se pueda adelantar.
                                val d = mediaController?.duration ?: C.TIME_UNSET
                                _currentSong.value?.takeIf { it.isYoutube && it.duration <= 0 && d != C.TIME_UNSET && d > 0 }?.let { s ->
                                    val updated = s.copy(duration = d)
                                    _currentSong.value = updated
                                    _currentQueue.value = _currentQueue.value.map { if (it.id == s.id) updated else it }
                                }
                            }
                        }
                        if (playbackState == Player.STATE_ENDED) {
                            _isPlaying.value = false
                            persistPosition()
                        }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && _repeatMode.value == RepeatMode.STOP_AFTER_CURRENT) {
                            controller.pause()
                            controller.seekTo(0, 0L)
                            return
                        }
                        mediaItem?.mediaId?.let { idStr ->

                            val allSongs =
                                (_uiState.value as? UiState.Success)?.songs ?: emptyList()
                            val activeQueue = _currentQueue.value.ifEmpty { allSongs }

                            val foundSong = activeQueue.find { it.id.toString() == idStr }
                                ?: (_uiState.value as? UiState.Success)?.songs?.find { it.id.toString() == idStr }

                            // Una canción de YouTube no está en la biblioteca local: si la app se cerró
                            // desde recientes, la cola en memoria se perdió, pero el MediaItem sigue en el
                            // servicio. Se reconstruye para que la UI no quede vacía mientras suena.
                            val song = foundSong ?: mediaItem?.let {
                                ytSongFromMediaItem(it, controller.duration.coerceAtLeast(0L))
                            }
                            if (song !== null){
                                _currentSong.value = song
                                if (foundSong !== null) registerSongPlay(foundSong)
                                if (song.isYoutube) {
                                    if (foundSong === null) restoreQueueFromController(controller, song)
                                    ytContinue(song)
                                }
                            }
                        }
                        // Un cambio de cola (incluida la restauración inicial de setMediaItems) no es una
                        // reproducción: guardar aquí escribiría 0 y pisaría last_position_ms.
                        // AUTO, SEEK y REPEAT sí son movimientos reales.
                        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) persistPosition()
                    }

                })
                // El servicio sobrevive a deslizar la app fuera de recientes y puede seguir sonando.
                restoreCurrentFromController(controller)
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    /**
     * Describe la pista de audio activa con los datos reales que ve el reproductor y,
     * debajo, la ruta de salida **solicitada** (offload / float / PCM): si el chip no
     * soporta offload, ExoPlayer cae a PCM por su cuenta sin avisar a la app.
     */
    private var lastTracks: Tracks? = null

    private fun refreshAudioInfo() {
        lastTracks?.let { _audioInfo.value = describeAudio(it) }
    }

    @OptIn(UnstableApi::class)
    private fun describeAudio(tracks: Tracks): String {
        val format = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { g ->
                (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                    ?.let { g.getTrackFormat(it) }
            }
            ?: return ""
        val song = _currentSong.value
        val bits = AudioQuality.bitsOfPcmEncoding(format.pcmEncoding).takeIf { it > 0 }
            ?: song?.bitsPerSample ?: 0
        val label = AudioQuality.label(
            format.sampleMimeType,
            format.sampleRate.takeIf { it > 0 } ?: song?.sampleRate ?: 0,
            bits,
            format.bitrate.takeIf { it > 0 } ?: song?.bitrate ?: 0
        )
        val ctx = getApplication<Application>()
        // Ruta real publicada por el servicio; hasta que llegue, la solicitada.
        val route = prefs.getString(HiFiAudio.KEY_REAL_ROUTE, null) ?: when {
            HiFiAudio.isOffloadEnabled(ctx) -> "Offload"
            HiFiAudio.isFloatOutputEnabled(ctx) && bits > 16 -> "Float 32 bit"
            else -> "PCM"
        }
        return if (label.isEmpty()) "" else "$label → $route"
    }

    /**
     * Pide al servicio que recree el reproductor para aplicar los ajustes de
     * audio de alta fidelidad (salida float / offload) sin reiniciar la app ni
     * perder la cola de reproducción. Va por el mismo canal de comandos de
     * sesión que ya usan favorito y cerrar.
     */
    fun refreshAudioOutput() {
        mediaController?.sendCustomCommand(
            SessionCommand(MusicService.ACTION_REFRESH_AUDIO, Bundle.EMPTY),
            Bundle.EMPTY
        )
    }

    /**
     * Sondea la posición solo mientras la barra la observa y hay reproducción.
     *
     * El bucle vive en [trackPlaybackPosition] (lógica pura, con pruebas). `subscriptionCount`
     * cuenta los colectores de [_currentPositionMs] (el `asStateFlow()` delega en él); hoy el
     * único es MainActivity, dentro de `if (isPlayerFullScreenVisible…)`. Si alguien más empieza
     * a recolectar `currentPositionMs`, el bucle correrá también con la pantalla cerrada.
     */
    private fun startPositionTracker() {
        viewModelScope.trackPlaybackPosition(
            position = _currentPositionMs,
            isPlaying = _isPlaying,
            readPosition = {
                mediaController?.takeIf { it.currentMediaItem != null }?.currentPosition
            }
        )
    }

    /**
     * Guarda la posición y la canción actuales.
     *
     * Se llama en eventos reales del reproductor (pausa, fin, transición y cierre), nunca con un
     * temporizador: así no hay una escritura por segundo mientras suena.
     */
    private fun persistPosition() {
        val controller = mediaController ?: return
        val songId = controller.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        // Una canción de YouTube no se puede restaurar al reabrir: no pisa la última canción local ni su posición.
        if (songId <= -(1L shl 61)) return
        // Al terminar la pista la posición es la duración; guardar 0 evita reabrir en el final.
        val position =
            if (controller.playbackState == Player.STATE_ENDED) 0L else controller.currentPosition
        prefs.edit {
            putLong("last_position_ms", position)
            putLong("last_song_id", songId)
        }
    }


    private fun loadSearchHistory() {
        val raw = prefs.getString("search_history_str", "") ?: ""
        _searchHistory.value = if (raw.isBlank()) emptyList() else raw.split("|")
    }

    fun addSearchHistory(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        val currentList = _searchHistory.value.toMutableList()
        currentList.remove(cleanQuery)
        currentList.add(0, cleanQuery)
        val updatedList = currentList.take(10)
        _searchHistory.value = updatedList
        prefs.edit { putString("search_history_str", updatedList.joinToString("|")) }
    }

    fun removeFromHistory(query: String) {
        val updatedList = _searchHistory.value.filter { it != query }
        _searchHistory.value = updatedList
        prefs.edit { putString("search_history_str", updatedList.joinToString("|")) }
    }

    fun setFilter(filter: SongFilter) {
        _currentFilter.value = filter
    }

    fun setSort(sort: SongSort) {
        _currentSort.value = sort
        prefs.edit { putString("song_sort", sort.name) }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /**
     * Construye los items de reproducción de una cola.
     *
     * El `mediaId` es el id de la canción porque el servicio lo usa para saber
     * si el tema actual es favorito (ver `MusicService.toggleCurrentFavorite`).
     */
    private fun buildMediaItems(queue: List<Song>): List<MediaItem> {
        var porRuta = 0
        val t0 = SystemClock.elapsedRealtime()
        val items = queue.map { song ->
            // YouTube: la página de la canción; el servicio pide el audio al cargarla.
            if (song.isYoutube) return@map ytItem(song)
            val uri = playbackUri(song)
            if (uri.scheme == "file") porRuta++
            MediaItem.Builder()
                .setMediaId(song.id.toString())
                .setUri(uri)
                .apply {
                    // Pista de una hoja CUE: se reproduce solo su tramo del archivo largo.
                    if (song.cueStartMs >= 0) {
                        setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(song.cueStartMs)
                                .setEndPositionMs(song.cueEndMs)
                                .build()
                        )
                    }
                }
                .build()
        }
        // Si la ruta no es legible, la app cae a content:// sin avisar y el
        // ahorro de `playbackUri` no se aplica; esta línea lo deja claro.
        Log.i(
            "DezzSeek",
            "cola de ${queue.size} pistas: $porRuta por file://, " +
                    "${queue.size - porRuta} por content:// (${SystemClock.elapsedRealtime() - t0} ms)"
        )
        return items
    }

    /**
     * URI con el que se le entrega el archivo a ExoPlayer.
     *
     * Se prefiere la **ruta directa** (`file://`) al `content://` de MediaStore
     * por una razón concreta y medida: cada *seek* que cae fuera del búfer
     * obliga a ExoPlayer a **reabrir la fuente**, y `content://` suma en cada
     * apertura una llamada al proveedor de medios (además del paso por la capa
     * de almacenamiento). Con la ruta directa se ahorra esa llamada, lo que se
     * nota justo cuando el extractor necesita varios accesos seguidos
     * (p. ej. un FLAC sin bloque `SEEKTABLE`).
     *
     * Si la ruta no existe o no se puede leer (permisos, almacenamiento
     * extraíble, archivos que solo expone el proveedor), se vuelve al
     * `content://`, que siempre funciona.
     */
    private fun playbackUri(song: Song): Uri {
        val cached = playbackUriCache[song.id]
        if (cached != null && cached.path == song.path) return cached.uri   // la ruta no cambió: sigue valiendo
        val path = song.path
        val file = if (path.isNotEmpty()) File(path) else null
        val uri = if (file != null && file.canRead()) Uri.fromFile(file) else song.contentUri
        playbackUriCache[song.id] = ResolvedUri(path, uri)
        return uri
    }

    private class ResolvedUri(val path: String, val uri: Uri)

    /**
     * `id → URI` ya resuelto: evita un `canRead()` (un acceso al almacenamiento) por canción en cada cambio de cola.
     * Se guarda con la ruta con la que se resolvió, así que una canción cuya ruta cambia se vuelve a resolver sola y
     * **no hace falta vaciarla cuando la biblioteca se recarga** (antes, cada canción nueva obligaba a repetir los miles
     * de accesos en la siguiente reproducción: justo el "se demora al entrar a la canción").
     */
    private val playbackUriCache = java.util.concurrent.ConcurrentHashMap<Long, ResolvedUri>()

    /**
     * Resuelve en segundo plano los URI que faltan, para que tocar una canción no pague esos accesos. Va por tandas y
     * con paralelismo limitado: en el almacenamiento de un móvil cada acceso es lento y la espera es de E/S, no de CPU.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun warmUpPlaybackUris(songs: List<Song>) {
        val missing = songs.filter { playbackUriCache[it.id]?.path != it.path }
        if (missing.isEmpty()) return
        val t0 = SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO.limitedParallelism(4)) {
            coroutineScope {
                missing.chunked(250).map { chunk -> async { chunk.forEach { playbackUri(it) } } }
                    .awaitAll()
            }
        }
        Log.i(
            "DezzSeek",
            "URI de reproducción precalculados: ${missing.size} en ${SystemClock.elapsedRealtime() - t0} ms"
        )
    }

    fun seekTo(positionMs: Long) {
        if (_currentSong.value?.isLive == true) return
        // Marca el inicio de la medición para la traza de PlaybackDiagnostics.
        PlaybackDiagnostics.markSeekRequest(positionMs)
        _currentPositionMs.value = positionMs
        mediaController?.seekTo(positionMs)
    }

    fun loadSongs(silent: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // Traza de carga: `adb logcat -s DezzLoad` (ver también DezzSeek).
            val t0 = SystemClock.elapsedRealtime()
            var publishes = 0
            if (!silent) _uiState.value = UiState.Loading
            val accumulatedSongs = mutableListOf<Song>()

            // Cada publicación repinta toda la interfaz y rehace los agrupados, así
            // que se publica en tramos que crecen x4 (100, 400, 1600…): se ve algo
            // enseguida y el total de repintados es logarítmico, no n/100.
            var nextPublishAt = FIRST_PUBLISH_SIZE
            scanner.scanAudioFiles(chunkSize = 100).collect { chunk ->
                accumulatedSongs.addAll(chunk)
                // En una recarga silenciosa se publica al final: publicar por
                // trozos haría que la lista encoja y vuelva a crecer.
                if (!silent && accumulatedSongs.size >= nextPublishAt) {
                    nextPublishAt *= PUBLISH_GROWTH
                    publishSongs(accumulatedSongs.toList())
                    if (++publishes == 1) {
                        Log.i(
                            "DezzLoad",
                            "[+${SystemClock.elapsedRealtime() - t0} ms] primera lista publicada (${accumulatedSongs.size} canciones)"
                        )
                    }
                }
            }

            if (accumulatedSongs.isEmpty()) {
                _uiState.value = UiState.Empty
            } else if (silent || (_uiState.value as? UiState.Success)?.songs?.size != accumulatedSongs.size) {
                publishSongs(accumulatedSongs)
                publishes++
            }
            Log.i(
                "DezzLoad",
                "[+${SystemClock.elapsedRealtime() - t0} ms] carga terminada: ${accumulatedSongs.size} canciones, $publishes publicaciones, silent=$silent"
            )
        }
    }

    // --- Carpetas excluidas: sus canciones no aparecen en ninguna pestaña (no se borra nada del teléfono) ---
    private val _excludedFolders = MutableStateFlow(prefs.getStringSet("excluded_folders", emptySet()).orEmpty().toSet())
    val excludedFolders: StateFlow<Set<String>> = _excludedFolders.asStateFlow()
    /** Lo último escaneado sin filtrar: al volver a mostrar una carpeta no hace falta escanear de nuevo. */
    @Volatile private var lastScanned: List<Song> = emptyList()

    fun setFolderHidden(folder: String, hidden: Boolean) {
        val set = if (hidden) _excludedFolders.value + folder else _excludedFolders.value - folder
        _excludedFolders.value = set
        prefs.edit { putStringSet("excluded_folders", set) }
        publishSongs(lastScanned)
    }

    private fun publishSongs(songs: List<Song>) {
        lastScanned = songs
        val excluded = _excludedFolders.value.map { it.trimEnd('/') + "/" }
        viewModelScope.launch(Dispatchers.Default) {
            val savedFavIds = getSavedFavoritesIds()
            val visible = if (excluded.isEmpty()) songs else songs.filterNot { s -> excluded.any { s.path.startsWith(it) } }
            val updated = visible.withoutBrokenTwins().map { song ->
                if (savedFavIds.contains(song.id)) song.copy(isFavorite = true) else song
            }
            // Canciones que ya no están: fuera de la caché (las nuevas se resuelven en el precalentamiento).
            val ids = updated.mapTo(HashSet()) { it.id }
            playbackUriCache.keys.retainAll(ids)
            withContext(Dispatchers.Main) {
                _uiState.value = UiState.Success(updated)
                restoreDashboardLists(updated)
            }
            warmUpPlaybackUris(updated)
        }
    }

    private fun registerSongPlay(song: Song) {

        viewModelScope.launch(Dispatchers.Default) {
            val currentCount = playCountMap.getOrDefault(song.id, 0) + 1
            playCountMap[song.id] = currentCount
            savePlayCounts()

            val allSongs = (_uiState.value as? UiState.Success)?.songs ?: return@launch

            val mostPlayed = allSongs
                .filter { (playCountMap[it.id] ?: 0) > 0 }
                .sortedByDescending { playCountMap[it.id] ?: 0 }
                .take(30)

            // YouTube Music es opcional: "Reproducción reciente" es solo de la biblioteca local.
            val updatedRecent =
                (if (song.isYoutube) _recentPlayedSongs.value else listOf(song) + _recentPlayedSongs.value)
                    .distinctBy { it.id }
                    .take(30)

            withContext(Dispatchers.Main) {
                _mostPlayedSongs.value = mostPlayed
                _recentPlayedSongs.value = updatedRecent
            }

            saveRecentIds(updatedRecent.map { it.id })
            // Las de YouTube no existen en la biblioteca: al reabrir la app no se podrían restaurar.
            if (!song.isYoutube) prefs.edit { putLong("last_song_id", song.id) }
        }
    }

    fun playQueue(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty() || startIndex !in songs.indices) return
        val targetSong = songs[startIndex]
        playSong(targetSong, customQueue = songs)
    }

    fun playSong(song: Song, customQueue: List<Song>? = null) {
        // Una canción de YouTube Music no tiene archivo: su "uri" es la dirección de la página y el audio se pide al
        // abrirla. Así también suenan desde Reproducción reciente, Más reproducidas o la cola.
        if (song.isYoutube) {
            ytRadioJob?.cancel()
           val currentQueue = _currentQueue.value
           val targetIndex = currentQueue.indexOfFirst { it.id == song.id }

           if (targetIndex != -1 && customQueue == null){
               playYtTrackAtIndex(targetIndex)
               return
           }

           // Cola mixta (locales + YouTube): va por el camino general, que ya sabe cargar las dos.
            if (!customQueue.isNullOrEmpty() && customQueue.all { it.isYoutube }) {
                val ytTracks = customQueue.map { s ->
                    val thumbStr = s.albumArtUri?.toString()
                    YtTrack(
                        url = s.contentUri.toString(),
                        title = s.title,
                        artist = s.artist,
                        durationSec = if (s.isLive) 0L else s.duration / 1000,
                        thumbnail = thumbStr,
                        album = s.album.takeUnless { it == "YouTube Music" || it == "Radio en vivo" },
                        isVideo = s.isVideoTrack,
                        isLive = s.isLive
                    )
                }
                val index = customQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                playYtQueue(ytTracks, index, isStatic = true)
                return
            }
            if (customQueue.isNullOrEmpty()) {
                val thumbStr = song.albumArtUri?.toString()
                playYt(
                    YtTrack(
                        url = song.contentUri.toString(),
                        title = song.title,
                        artist = song.artist,
                        durationSec = if (song.isLive) 0L else song.duration / 1000,
                        thumbnail = thumbStr,
                        album = song.album.takeUnless { it == "YouTube Music" || it == "Radio en vivo" },
                        isVideo = song.isVideoTrack,
                        isLive = song.isLive
                    )
                )
                return
            }
        }

        val queueToUse =
            if (!customQueue.isNullOrEmpty()) customQueue else (_uiState.value as? UiState.Success)?.songs
                ?: listOf(song)

        _currentQueue.value = queueToUse
        saveCurrentQueueIds(queueToUse.map { it.id })
        registerSongPlay(song)

        // Pista elegida por el usuario: empieza en 0, así que la posición guardada debe ser 0.
        // En las transiciones PLAYLIST_CHANGED no se persiste; esto cubre ese hueco.
        _currentPositionMs.value = 0L
        prefs.edit {
            putLong("last_song_id", song.id)
            putLong("last_position_ms", 0L)
        }

        val controller = mediaController ?: return
        val targetIndex = queueToUse.indexOfFirst { it.id == song.id }.coerceAtLeast(0)

        // Solo se reutiliza la cola cargada si es la misma (mismas pistas en el mismo orden); con el mismo
        // tamaño pero otras canciones sonaría la pista equivocada.
        val sameQueue = controller.mediaItemCount == queueToUse.size &&
                queueToUse.indices.all { controller.getMediaItemAt(it).mediaId == queueToUse[it].id.toString() }
        if (sameQueue) {
            controller.seekTo(targetIndex, 0L)
            controller.play()
        } else {
            viewModelScope.launch(Dispatchers.Default) {
                // Misma ruta que togglePlayPause: caché de URI y respaldo a content:// si la ruta no es legible.
                val mediaItems = buildMediaItems(queueToUse)

                withContext(Dispatchers.Main) {
                    controller.setMediaItems(mediaItems, targetIndex, 0L)
                    controller.prepare()
                    controller.play()
                }
            }
        }
    }


    fun loadYtPlaylists() {
        val raw = prefs.getString("yt_saved_playlists", "") ?: ""
        _ytPlaylists.value = YtPlaylistSerializer.decode(raw)
    }

    private fun saveYtPlaylists(list: List<YtPlaylist>) {
        _ytPlaylists.value = list
        prefs.edit().putString("yt_saved_playlists", YtPlaylistSerializer.encode(list)).apply()
    }

    fun createYtPlaylist(name: String) {
        if (name.isBlank()) return
        val updated = _ytPlaylists.value + YtPlaylist(name = name)
        saveYtPlaylists(updated)
    }

    fun deleteYtPlaylist(playlistId: String) {
        if (playlistId == YtOffline.PLAYLIST_ID) _ytPlaylists.value.firstOrNull { it.id == playlistId }
            ?.tracks?.forEach { YtOffline.remove(getApplication(), it.url) }
        val updated = _ytPlaylists.value.filter { it.id != playlistId }
        saveYtPlaylists(updated)
    }

    fun addTrackToYtPlaylist(playlistId: String, track: YtTrack) {
        val updated = _ytPlaylists.value.map { playlist ->
            if (playlist.id == playlistId) {
                if (playlist.tracks.any { it.url == track.url }) playlist
                else playlist.copy(tracks = playlist.tracks + track)
            } else playlist
        }
        saveYtPlaylists(updated)
    }

    fun removeTrackFromYtPlaylist(playlistId: String, trackUrl: String) {
        if (playlistId == YtOffline.PLAYLIST_ID) YtOffline.remove(getApplication(), trackUrl)
        val updated = _ytPlaylists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(tracks = playlist.tracks.filter { it.url != trackUrl })
            } else playlist
        }
        saveYtPlaylists(updated)
    }

    // --- Descargas sin conexión (YtOffline) ---
    private val _ytDownloading = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** URL de página → progreso 0..1 de lo que se está descargando ahora. */
    val ytDownloading: StateFlow<Map<String, Float>> = _ytDownloading.asStateFlow()
    // ponytail: una descarga a la vez y solo mientras vive el proceso; WorkManager si hacen falta listas enormes.
    private val downloadLock = kotlinx.coroutines.sync.Mutex()

    fun downloadYt(tracks: List<YtTrack>) {
        val app = getApplication<Application>()
        val downloadable = tracks.filterNot { it.isLive || YtMusic.isLiveUrl(it.url) }
        if (downloadable.isEmpty()) {
            toast("Las transmisiones en vivo no se pueden descargar")
            return
        }
        if (_ytPlaylists.value.none { it.id == YtOffline.PLAYLIST_ID })
            saveYtPlaylists(listOf(YtPlaylist(YtOffline.PLAYLIST_ID, com.example.creproductor.i18n.I18n.tr(app, "Descargadas"))) + _ytPlaylists.value)
        val pending = downloadable.filter { it.url !in _ytDownloading.value && !YtOffline.isDownloaded(app, it.url) }
        pending.forEach { addTrackToYtPlaylist(YtOffline.PLAYLIST_ID, it) }
        if (pending.isEmpty()) { toast("Ya está descargada"); return }
        _ytDownloading.value = _ytDownloading.value + pending.associate { it.url to 0f }
        toast(if (pending.size == 1) "Descargando para escuchar sin conexión…" else "Descargando la lista para escuchar sin conexión…")
        viewModelScope.launch(Dispatchers.IO) {
            var failed = 0
            for (t in pending) downloadLock.withLock {
                var shown = 0f
                val ok = runCatching {
                    YtOffline.download(app, t.url) { p ->
                        // Solo cada 2 %: cada bloque recibido redibujaría la lista cientos de veces.
                        if (p - shown >= 0.02f) { shown = p; _ytDownloading.value = _ytDownloading.value + (t.url to p) }
                    }
                }.isSuccess
                if (!ok) { failed++; YtOffline.remove(app, t.url) }
                _ytDownloading.value = _ytDownloading.value - t.url
            }
            withContext(Dispatchers.Main) {
                if (failed == 0) toast(if (pending.size == 1) "Descargada: ya suena sin conexión" else "Lista descargada: ya suena sin conexión")
                else toast("Algunas canciones no se pudieron descargar. Revisa tu conexión")
            }
        }
    }

    fun isYtDownloaded(url: String) = YtOffline.isDownloaded(getApplication(), url)

    fun deleteYtDownload(url: String) = removeTrackFromYtPlaylist(YtOffline.PLAYLIST_ID, url)

    private var isStaticQueue = false
    fun playYtPlaylist(playlist: YtPlaylist, startIndex: Int = 0){
        if (playlist.tracks.isNotEmpty()){
            playYtQueue(playlist.tracks, startIndex, isStatic = true)
        }
    }

    private val ytPlayed = LinkedHashSet<String>()

    private fun sameTitle(a: String, b: String): Boolean {
        fun n(t: String) = t.lowercase().substringBefore("(").filter { it.isLetterOrDigit() }
        val x = n(a);
        val y = n(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    private fun ytSong(
        track: YtTrack,
        meta: RemoteMetaDataResult?
    ): Song {
        val live = track.isLive || YtMusic.isLiveUrl(track.url)
        val trackThumb = track.thumbnail?.takeIf { it.isNotBlank() }
        val isVideoThumb = track.isVideo || YtMusic.isVideoThumbnailUrl(trackThumb)
        val isVideoTrack = !live && (track.isVideo || YtMusic.isVideoThumbnailUrl(trackThumb) || YtMusic.isKnownVideo(track.url))
        val resolvedCover = if (!isVideoThumb && trackThumb != null) trackThumb else (meta?.highResCoverUrl ?: trackThumb)
        return Song(
            id = -(1L shl 62) - (track.url.hashCode().toLong() and 0xFFFFFFFFL),
            title = YtMusic.cleanTitle(track.title, track.artist),
            artist = YtMusic.cleanArtist(track.artist),
            album = if (live) "Radio en vivo" else (track.album?.takeIf { it.isNotBlank() } ?: meta?.album?.takeIf { it.isNotBlank() } ?: "YouTube Music"),
            duration = if (live) 0L else track.durationSec * 1000,
            contentUri = Uri.parse(track.url),
            albumArtUri = resolvedCover?.let(Uri::parse),
            genre = "YouTube Music",
            isVideo = isVideoTrack
        )
    }

    private suspend fun ytMeta(track: YtTrack) =
        kotlinx.coroutines.withTimeoutOrNull(2500) {
            CoverFetcher.fetchOfficialCover(
                YtMusic.cleanTitle(
                    track.title,
                    track.artist
                ), YtMusic.cleanArtist(track.artist)
            )
        }

    // La URI es la página de la canción: el servicio pide el audio al cargarla (ver YtAudioCache) y lo guarda en disco.
    private fun ytItem(song: Song) = MediaItem.Builder().setMediaId(song.id.toString()).setUri(song.contentUri)
        .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
            .setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album).setArtworkUri(song.albumArtUri)
            // La sesión de medios sobrevive al cierre de la app; estos extras permiten reconstruir la
            // canción con su URL de YouTube y su duración (la URL de audio caduca y no sirve para repetirla).
            .setExtras(Bundle().apply {
                putString(YT_EXTRA_URL, song.contentUri.toString())
                putLong(YT_EXTRA_DURATION_MS, song.duration)
                putBoolean(YT_EXTRA_IS_LIVE, song.isLive)
                putBoolean(YT_EXTRA_IS_VIDEO, song.isVideo)
            })
            .build())
        .build()

    /**
     * Reconstruye una canción de YouTube desde el MediaItem que quedó en la sesión de medios.
     * Devuelve null para canciones locales: esas se restauran desde `last_song_id` y la biblioteca.
     */
    private fun ytSongFromMediaItem(item: MediaItem, durationFallbackMs: Long = 0L): Song? {
        val id = item.mediaId.toLongOrNull() ?: return null
        if (id > -(1L shl 61)) return null
        val meta = item.mediaMetadata
        val title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val extras = meta.extras
        val url = extras?.getString(YT_EXTRA_URL) ?: item.localConfiguration?.uri?.toString().orEmpty()
        val albumTitle = meta.albumTitle?.toString()?.takeIf { it.isNotBlank() } ?: "YouTube Music"
        val isLive = extras?.getBoolean(YT_EXTRA_IS_LIVE, false) == true ||
                albumTitle == "Radio en vivo" ||
                YtMusic.isLiveUrl(url)
        val isVideo = !isLive && (extras?.getBoolean(YT_EXTRA_IS_VIDEO, false) == true || YtMusic.isVideoThumbnailUrl(meta.artworkUri?.toString()) || YtMusic.isKnownVideo(url))
        val duration = if (isLive) 0L else (extras?.getLong(YT_EXTRA_DURATION_MS, 0L)?.takeIf { it > 0L } ?: durationFallbackMs)
        return Song(
            id = id,
            title = title,
            artist = meta.artist?.toString().orEmpty(),
            album = if (isLive) "Radio en vivo" else albumTitle,
            duration = duration,
            contentUri = Uri.parse(url),
            albumArtUri = meta.artworkUri,
            isVideo = isVideo,
            genre = "YouTube Music"
        )
    }

    /** Reconstruye la cola visible desde la sesión (por si el proceso murió mientras seguía sonando). */
    private fun restoreQueueFromController(controller: MediaController, current: Song) {
        val allSongs = (_uiState.value as? UiState.Success)?.songs.orEmpty()
        val items = (0 until controller.mediaItemCount).mapNotNull { index ->
            val item = controller.getMediaItemAt(index)
            val id = item.mediaId.toLongOrNull() ?: return@mapNotNull null
            val fallback = if (index == controller.currentMediaItemIndex) controller.duration.coerceAtLeast(0L) else 0L
            if (id <= -(1L shl 61)) ytSongFromMediaItem(item, fallback)
            else allSongs.find { it.id == id }
        }
        if (items.size == controller.mediaItemCount && items.any { it.id == current.id }) {
            _currentQueue.value = items
        } else if (_currentQueue.value.none { it.id == current.id }) {
            _currentQueue.value = listOf(current)
        }
    }

    /** Al conectar con el servicio, muestra la canción de YouTube que sigue sonando aunque la app se haya cerrado. */
    private fun restoreCurrentFromController(controller: MediaController) {
        val item = controller.currentMediaItem ?: return
        val id = item.mediaId.toLongOrNull() ?: return
        if (id > -(1L shl 61)) return // local: lo restaura `restoreDashboardLists`
        val song = ytSongFromMediaItem(item, controller.duration.coerceAtLeast(0L)) ?: return
        _currentSong.value = song
        _currentPositionMs.value = controller.currentPosition.coerceAtLeast(0L)
        restoreQueueFromController(controller, song)
    }

    /**
     * Reproduce la cola de YouTube Music desde [index]. Toda la cola va al reproductor con la dirección de la página de
     * cada canción; el servicio pide el audio al cargarla (ver YtAudioCache), así que siguiente/anterior funcionan
     * también desde la notificación y los auriculares, y la música sigue con la app cerrada. No se guarda como
     * "última canción" ni en recientes porque no vive en MediaStore. Id sintético muy negativo: no choca con los de
     * MediaStore (>0) ni con los de CUE.
     */
    fun playYtTrackAtIndex(index: Int) {
        val queue = _currentQueue.value
        if (index !in queue.indices) return
        val controller = mediaController ?: return
        _currentSong.value = queue[index]
        _currentPositionMs.value = 0L
        ytPlayed += queue[index].contentUri.toString()
        val same = controller.mediaItemCount == queue.size &&
            queue.indices.all { controller.getMediaItemAt(it).mediaId == queue[it].id.toString() }
        if (same) controller.seekTo(index, 0L)
        else controller.setMediaItems(queue.map(::ytItem), index, 0L)
        controller.prepare()
        controller.play()
        // La portada y la recomendada las pone ytContinue desde onMediaItemTransition.
    }

    private var ytMetaJob: Job? = null
    private var ytRadioJob: Job? = null
    private var consecutiveErrors = 0

    /**
     * Al entrar en una canción de YouTube: su portada oficial (iTunes) sustituye a la miniatura sin cortar el audio y,
     * si es la última de la cola, se añade la siguiente recomendada por YouTube (la dirección ya la pidió el servicio,
     * así que sale de la caché de [YtMusic]).
     */

    private fun ytContinue(song: Song) {
        ytMetaJob?.cancel()
        ytWarmNext(song) // prepara la siguiente pista de la radio aunque la actual sea un directo
        ytMetaJob = viewModelScope.launch {
            val url = song.contentUri.toString()
            launch { ytAppendRecommendation(song, url) } // sigue extendiendo la cola al llegar al final

            // Para directos no buscamos metadata/álbum en iTunes ni pisamos "Radio en vivo"
            if (song.isLive) return@launch

            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    val currentArt = song.albumArtUri?.toString()
                    ytMeta(
                        YtTrack(
                            url = url,
                            title = song.title,
                            artist = song.artist,
                            durationSec = song.duration / 1000,
                            thumbnail = currentArt,
                            album = song.album.takeUnless { it == "YouTube Music" },
                            isVideo = song.isVideoTrack
                        )
                    )
                }.getOrNull()
            }
            val controller = mediaController ?: return@launch
            if (meta != null) {
                val currentArt = song.albumArtUri?.toString()
                val shouldReplaceArt = currentArt.isNullOrBlank() || YtMusic.isVideoThumbnailUrl(currentArt)
                val updated = song.copy(
                    album = if (song.album.isBlank() || song.album == "YouTube Music") {
                        meta.album.takeIf { it.isNotBlank() } ?: song.album
                    } else song.album,
                    albumArtUri = if (shouldReplaceArt) {
                        meta.highResCoverUrl?.let(Uri::parse) ?: song.albumArtUri
                    } else song.albumArtUri
                )
                val q = _currentQueue.value.toMutableList()
                val i = q.indexOfFirst { it.id == song.id }
                if (i != -1) { q[i] = updated; _currentQueue.value = q }
                if (_currentSong.value?.id == song.id) _currentSong.value = updated
                if (i != -1 && i < controller.mediaItemCount && controller.getMediaItemAt(i).mediaId == song.id.toString() &&
                    controller.getMediaItemAt(i).mediaMetadata.artworkUri != updated.albumArtUri)
                    controller.replaceMediaItem(i, ytItem(updated))
            }
        }
    }

    private suspend fun ytAppendRecommendation(song: Song, url: String) {
        val app = getApplication<Application>()
        val queue = _currentQueue.value
        if (queue.lastOrNull()?.id != song.id || queue.size >= MAX_YT_QUEUE_SIZE ||
            !YtMusic.isAutoNext(app)) return

        val fallbackQuery = if (song.isLive) {
            buildLiveRadioFallbackQuery(song.title, song.artist)
        } else null

        val batch = withContext(Dispatchers.IO) {
            runCatching { YtMusic.fetchRadioQueue(url, limit = 49, fallbackQuery = fallbackQuery) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching { YtMusic.resolve(url).related }
                    .getOrDefault(emptyList())
        }
        if (batch.isEmpty() || _currentQueue.value.lastOrNull()?.id != song.id) return

        isStaticQueue = false
        val maxToAdd = (MAX_YT_QUEUE_SIZE - _currentQueue.value.size).coerceAtLeast(0)
        val filtered = batch.filter {
            !it.isLive && it.url !in ytPlayed && it.durationSec in 30..1200 && !sameTitle(it.title, song.title)
        }.take(maxToAdd)

        if (filtered.isEmpty()) return
        filtered.forEach { ytPlayed += it.url }

        val newSongs = filtered.map { ytSong(it, null) }
        val controller = mediaController ?: return
        _currentQueue.value = _currentQueue.value + newSongs
        controller.addMediaItems(newSongs.map(::ytItem))
        android.util.Log.i("DezzYt", "Cola radio extendida al final: +${newSongs.size} canciones")
        ytWarmNext(song)
    }

    /** Pide ya la dirección de la que sigue (queda en la caché de [YtMusic]): al pasar de canción no hay espera. */
    private fun ytWarmNext(current: Song) {
        val q = _currentQueue.value
        val next = q.getOrNull(q.indexOfFirst { it.id == current.id } + 1)?.takeIf { it.isYoutube } ?: return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val metered = YtMusic.saveData(app)
            runCatching { YtMusic.resolve(next.contentUri.toString(), metered) }
        }
    }

    fun playYt(track: YtTrack) {
        ytRadioJob?.cancel()
        isStaticQueue = false
        ytPlayed.clear()
        ytPlayed += track.url
        val quick = ytSong(track, null)
        _currentQueue.value = listOf(quick)
        playYtTrackAtIndex(0)

        val app = getApplication<Application>()
        if (!YtMusic.isAutoNext(app)) return

        val isLiveTrack = track.isLive || YtMusic.isLiveUrl(track.url)
        val fallbackQuery = if (isLiveTrack) {
            buildLiveRadioFallbackQuery(track.title, track.artist)
        } else null

        ytRadioJob = viewModelScope.launch {
            val batch = withContext(Dispatchers.IO) {
                runCatching { YtMusic.fetchRadioQueue(track.url, limit = 49, fallbackQuery = fallbackQuery) }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: runCatching { YtMusic.resolve(track.url).related }
                        .getOrDefault(emptyList())
            }
            if (batch.isEmpty() || isStaticQueue) return@launch
            if (_currentQueue.value.firstOrNull()?.contentUri?.toString() != track.url) return@launch

            val maxToAdd = (MAX_YT_QUEUE_SIZE - _currentQueue.value.size).coerceAtLeast(0)
            val filtered = batch.filter {
                !it.isLive && it.url !in ytPlayed && it.durationSec in 30..1200 && !sameTitle(it.title, track.title)
            }.take(maxToAdd)

            if (filtered.isEmpty()) return@launch
            filtered.forEach { ytPlayed += it.url }

            val newSongs = filtered.map { ytSong(it, null) }
            val controller = mediaController ?: return@launch

            _currentQueue.value = _currentQueue.value + newSongs
            controller.addMediaItems(newSongs.map(::ytItem))
            Log.i("DezzYt", "Cola cargada en lote: +${newSongs.size} canciones")
            _currentSong.value?.let { ytWarmNext(it) }
        }
    }
    private fun buildLiveRadioFallbackQuery(title: String, artist: String): String {
        val cleanTitle = title
            .replace(Regex("(?i)\\b(24/7|en vivo|en directo|live stream|live radio|radio en vivo|live)\\b"), " ")
            .replace(Regex("[|\\[\\]()•-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val cleanArtist = artist.takeUnless {
            it.equals("Radio en vivo", ignoreCase = true) ||
                    it.equals("Artista desconocido", ignoreCase = true)
        }.orEmpty()
        return listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
    }

    fun markYtNotInterested(song: Song, blockArtist: Boolean = false){
        if (!song.isYoutube) return
        val app = getApplication<Application>()
       YtMusic.blockTrack(app, song.contentUri.toString())
        if (blockArtist) {
           YtMusic.blockArtist(app, song.artist)
        }
        pruneBlockedFromQueue(extraSongId = song.id)
        toast(
            if (blockArtist) "Artista ocultado de las recomendaciones"
            else "Canción ocultada de las recomendaciones"
        )
    }


    fun markYtTrackNotInterested(track: YtTrack, blockArtist: Boolean = false){
        val app = getApplication<Application>()
      YtMusic.blockTrack(app, track.url)
        if (blockArtist){
            YtMusic.blockArtist(app, track.artist)
        }
        pruneBlockedFromQueue()
        toast(
            if (blockArtist) "Artista ocultado de las recomendaciones"
            else "Canción oculta de las recomendaciones"
        )
    }

    private fun pruneBlockedFromQueue(extraSongId: Long? = null){
        val removeIds = _currentQueue.value.filter { item ->
            item.isYoutube && (
                    item.id == extraSongId ||
                            YtMusic.isBlocked(item.contentUri.toString(), item.artist)
                    )
        }.mapTo(HashSet()) { it.id }

        if (removeIds.isEmpty()) return

        val remaining = _currentQueue.value.filterNot { it.id in removeIds }
        _currentQueue.value = remaining
        mediaController?.let { controller ->
            for (i in controller.mediaItemCount - 1 downTo 0) {
                val id = controller.getMediaItemAt(i).mediaId.toLongOrNull()
                if (id != null && id in removeIds) {
                    controller.removeMediaItem(i)
                }
            }
        }
        if (remaining.isEmpty() || mediaController?.currentMediaItem == null) {
            _currentSong.value = null
            _currentPositionMs.value = 0L
        }
    }


    fun togglePlayPause() {
        mediaController?.let { controller ->
            if (controller.isPlaying) {
                controller.pause()
            } else {
                if (controller.mediaItemCount == 0 || controller.currentMediaItem == null) {
                    val song = _currentSong.value ?: return
                    val queueToUse = _currentQueue.value.ifEmpty {
                        (_uiState.value as? UiState.Success)?.songs ?: listOf()
                    }

                    viewModelScope.launch(Dispatchers.Default) {
                        val targetIndex =
                            queueToUse.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                        val savedPosition = _currentPositionMs.value
                        val mediaItems = buildMediaItems(queueToUse)

                        withContext(Dispatchers.Main) {
                            controller.setMediaItems(mediaItems, targetIndex, savedPosition)
                            controller.prepare()
                            controller.play()
                        }
                    }
                } else if (controller.playbackState == Player.STATE_ENDED) {
                    controller.seekTo(0, 0L)
                    controller.prepare()
                    controller.play()
                } else if (controller.playbackState == Player.STATE_IDLE) {
                    controller.prepare()
                    controller.play()
                } else {
                    controller.play()
                }
            }
        }
    }

    /**
     * Alterna el modo aleatorio. Se apoya en `shuffleModeEnabled` del reproductor
     * (que reordena la cola de verdad) y refleja el resultado en [isShuffleEnabled].
     */
    fun toggleShuffle() {
        mediaController?.let { controller ->
            val newValue = !controller.shuffleModeEnabled
            controller.shuffleModeEnabled = newValue
            _isShuffleEnabled.value = newValue
        }
    }

    fun toggleRepeatMode() {
        val nextMode = _repeatMode.value.next()
        _repeatMode.value = nextMode

        mediaController?.let { controller ->
            when (nextMode) {
                RepeatMode.OFF -> controller.repeatMode = Player.REPEAT_MODE_OFF
                RepeatMode.ALL -> controller.repeatMode = Player.REPEAT_MODE_ALL
                RepeatMode.ONE -> controller.repeatMode = Player.REPEAT_MODE_ONE
                RepeatMode.STOP_AFTER_CURRENT -> controller.repeatMode = Player.REPEAT_MODE_OFF
            }
        }
    }

    /**
     * Corrige varias canciones a la vez con las sugerencias (artista y título del nombre del archivo). Una a una y en
     * segundo plano: cada escritura copia el archivo, así que no se paraleliza. Informa del resultado al final.
     */
    fun applyTagSuggestions(items: List<Pair<Song, TagSuggestion>>) {
        if (items.isEmpty()) return
        Toast.makeText(getApplication(), com.example.creproductor.i18n.I18n.tr(getApplication(), "Corrigiendo %d canciones…").format(items.size), Toast.LENGTH_SHORT)
            .show()
        viewModelScope.launch {
            var ok = 0
            for ((song, suggestion) in items) {
                // El álbum desconocido se deja como está (vacío = no tocar).
                val album = if (TagSuggestions.isUnknown(song.album)) "" else song.album
                if (AudioTagWriter.writeMetaData(
                        getApplication(),
                        song,
                        suggestion.title,
                        suggestion.artist,
                        album,
                        null
                    )
                ) ok++
            }
            loadSongs(silent = true)
            Toast.makeText(
                getApplication(),
                com.example.creproductor.i18n.I18n.tr(getApplication(), "Se corrigieron %d de %d").format(ok, items.size),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun updatedSongTags(
        song: Song,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        coverUriOrUrl: String?
    ) {
        viewModelScope.launch {
            val success = AudioTagWriter.writeMetaData(
                context = getApplication(),
                song = song,
                newTitle = newTitle,
                newArtist = newArtist,
                newAlbum = newAlbum,
                coverUrlOrUri = coverUriOrUrl
            )
            if (success) {
                SongCoverCache.invalidate(getApplication(), song)
                loadSongs(silent = true)
            } else {
                Toast.makeText(
                    getApplication(),
                    com.example.creproductor.i18n.I18n.tr(
                        getApplication(),
                        "No se pudieron guardar los tags"
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onCleared() {
        persistPosition()
        prefs.unregisterOnSharedPreferenceChangeListener(favPrefsListener)
        getApplication<Application>().contentResolver.unregisterContentObserver(mediaStoreObserver)
        mediaController?.release()
    }

    /**
     * Relee los favoritos guardados y actualiza la biblioteca y la canción actual.
     *
     * Se invoca desde [favPrefsListener] cuando el botón de favorito de la
     * **notificación** cambia `fav_ids` fuera del ViewModel, para que la UI no
     * quede desincronizada.
     */
    private fun syncFavoritesFromPrefs() {
        val currentState = _uiState.value as? UiState.Success ?: return
        val favIds = getSavedFavoritesIds()
        // toggleFavorite ya actualizó el estado antes de guardar: evita remapear toda la biblioteca otra vez.
        if (currentState.songs.none { it.isFavorite != favIds.contains(it.id) }) return
        val updatedSongs = currentState.songs.map { it.copy(isFavorite = favIds.contains(it.id)) }
        _uiState.value = UiState.Success(updatedSongs)

        _currentSong.value =
            _currentSong.value?.let { it.copy(isFavorite = favIds.contains(it.id)) }
    }

    fun playNext() {
        mediaController?.let { controller ->
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            }
        }
    }

    fun playPrevious() {

        mediaController?.let { controller ->
            if (controller.hasPreviousMediaItem()) {
                controller.seekToPreviousMediaItem()
            }
        }
    }

    fun toggleFavorite(song: Song) {
        val currentState = _uiState.value
        if (currentState is UiState.Success) {
            val updatedSongs = currentState.songs.map { item ->
                if (item.id == song.id) {
                    item.copy(isFavorite = !item.isFavorite)
                } else {
                    item
                }
            }

            _uiState.value = UiState.Success(updatedSongs)

            if (_currentSong.value?.id == song.id) {
                _currentSong.value = _currentSong.value?.copy(isFavorite = !song.isFavorite)
            }

            val favIds = updatedSongs.filter { it.isFavorite }.map { it.id }.toSet()
            saveFavoriteIds(favIds)
        }
    }

    fun removeFromQueue(song: Song) {
        val updateQueue = _currentQueue.value.filter { it.id != song.id }
        _currentQueue.value = updateQueue
        saveCurrentQueueIds(updateQueue.map { it.id })

        mediaController?.let { controller ->
            val indexToRemove = (0 until controller.mediaItemCount).firstOrNull { index ->
                controller.getMediaItemAt(index).mediaId == song.id.toString()
            }

            if (indexToRemove != null) {
                controller.removeMediaItem(indexToRemove)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val currentList = _currentQueue.value.toMutableList()
        if (fromIndex in currentList.indices && toIndex in currentList.indices) {
            val movedItem = currentList.removeAt(fromIndex)
            currentList.add(toIndex, movedItem)
            _currentQueue.value = currentList
            saveCurrentQueueIds(currentList.map { it.id })

            mediaController?.moveMediaItem(fromIndex, toIndex)
        }
    }

    private fun getSavedQueueIds(): List<Long> {
        val str = prefs.getString("last_queue_ids", "") ?: ""
        if (str.isBlank()) return emptyList()
        return str.split(",").mapNotNull { it.trim().toLongOrNull() }
    }

    private fun saveCurrentQueueIds(queueIds: List<Long>) {
        viewModelScope.launch(Dispatchers.IO) {
            prefs.edit { putString("last_queue_ids", queueIds.joinToString(",")) }
        }
    }


    fun createPlaylist(name: String, coverUri: String?) {
        val newPlaylist = Playlist(name = name, coverUri = coverUri)
        val updated = _playlists.value + newPlaylist
        _playlists.value = updated
        savePlaylists(updated)
    }

    private fun saveDeleted(list: List<Playlist>) {
        _deletedPlaylists.value = list
        prefs.edit { putString("deleted_playlists", PlaylistSerializer.encode(list)) }
    }

    fun restorePlaylist(playlistId: String) {
        val playlist = _deletedPlaylists.value.firstOrNull { it.id == playlistId } ?: return
        saveDeleted(_deletedPlaylists.value.filter { it.id != playlistId })
        val updated = _playlists.value + playlist
        _playlists.value = updated
        savePlaylists(updated)
    }

    fun deletePlaylist(playlistId: String) {
        _playlists.value.firstOrNull { it.id == playlistId }?.let { gone ->
            saveDeleted((listOf(gone) + _deletedPlaylists.value).take(MAX_DELETED_PLAYLISTS))
        }
        val updated = _playlists.value.filter { it.id != playlistId }
        _playlists.value = updated
        savePlaylists(updated)
    }

    /** La cola que suena, como lista nueva. Las de YouTube no entran: las listas locales guardan canciones del teléfono. */
    fun saveQueueAsPlaylist(name: String) {
        val ids = _currentQueue.value.filterNot { it.isYoutube }.map { it.id }.distinct()
        if (ids.isEmpty()) return toast("La cola no tiene canciones de tu biblioteca")
        val updated = _playlists.value + Playlist(name = name.ifBlank { com.example.creproductor.i18n.I18n.tr(getApplication(), "Cola guardada") }, songIds = ids)
        _playlists.value = updated
        savePlaylists(updated)
        toastf("Lista «%s» creada con %d canciones", updated.last().name, ids.size)
    }

    fun addSongsToPlaylist(playlistId: String, newSongsIds: List<Long>) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val combinedIds = (playlist.songIds + newSongsIds).distinct()
                playlist.copy(songIds = combinedIds)
            } else playlist
        }
        _playlists.value = updated
        savePlaylists(updated)
    }

    fun removeSongFromPlaylist(playlistId: String, songId: Long) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(songIds = playlist.songIds.filter { it != songId })
            } else playlist
        }
        _playlists.value = updated
        savePlaylists(updated)
    }

    // ---- Copia de seguridad y listas M3U (archivos elegidos por el usuario con el selector del sistema) ----

    private val librarySongs get() = (_uiState.value as? UiState.Success)?.songs.orEmpty()

    private suspend fun readText(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver.openInputStream(uri)!!.bufferedReader()
                .use { it.readText() }
        }.getOrNull()
    }

    private suspend fun writeText(uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!
                .bufferedWriter().use { it.write(text) }
        }.isSuccess
    }

    private fun toastf(es: String, vararg args: Any?) =
        Toast.makeText(getApplication(), com.example.creproductor.i18n.I18n.tr(getApplication(), es).format(*args), Toast.LENGTH_LONG).show()

    private fun toast(text: String) = Toast.makeText(
        getApplication(),
        com.example.creproductor.i18n.I18n.tr(getApplication(), text),
        Toast.LENGTH_LONG
    ).show()

    fun exportBackup(uri: Uri) {
        val byId = librarySongs.associateBy { it.id }
        val backup = LibraryBackup(
            favorites = getSavedFavoritesIds().mapNotNull { byId[it]?.path },
            playCounts = playCountMap.toMap()
                .mapNotNull { (id, n) -> byId[id]?.path?.let { it to n } }.toMap(),
            playlists = _playlists.value.map { p -> p.name to p.songIds.mapNotNull { byId[it]?.path } }
        )
        viewModelScope.launch {
            if (writeText(uri, backup.encode())) toastf("Copia guardada: %d listas y %d favoritas", backup.playlists.size, backup.favorites.size)
            else toast("No se pudo guardar la copia")
        }
    }

    /** Suma la copia a lo que ya hay: favoritas unidas, reproducciones al máximo y listas fusionadas por nombre. */
    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            val backup = readText(uri)?.let(LibraryBackup::decode)
                ?: return@launch toast("Ese archivo no es una copia de DEZZNUTS")
            val songs = librarySongs
            val matcher = SongMatcher(songs) { it.path }

            val favIds = matcher.match(backup.favorites).map { it.id }
            saveFavoriteIds(getSavedFavoritesIds() + favIds)   // el listener de preferencias repinta los corazones

            backup.playCounts.forEach { (path, n) ->
                matcher.find(path)?.let { playCountMap[it.id] = maxOf(playCountMap[it.id] ?: 0, n) }
            }
            savePlayCounts()
            restoreDashboardLists(songs)

            var lists = _playlists.value
            backup.playlists.forEach { (name, paths) ->
                lists = mergePlaylist(lists, name, matcher.match(paths).map { it.id })
            }
            _playlists.value = lists
            savePlaylists(lists)
            toastf("Copia restaurada: %d listas y %d favoritas", backup.playlists.size, favIds.size)
        }
    }

    private fun mergePlaylist(
        lists: List<Playlist>,
        name: String,
        ids: List<Long>
    ): List<Playlist> {
        val existing = lists.firstOrNull { it.name == name }
            ?: return lists + Playlist(name = name, songIds = ids.distinct())
        return lists.map { if (it.id == existing.id) it.copy(songIds = (it.songIds + ids).distinct()) else it }
    }

    fun exportPlaylistM3u(playlistId: String, uri: Uri) {
        val playlist = _playlists.value.firstOrNull { it.id == playlistId } ?: return
        val byId = librarySongs.associateBy { it.id }
        val songs = playlist.songIds.mapNotNull { byId[it] }
        viewModelScope.launch {
            if (writeText(uri, M3u.write(songs))) toastf("\"%s\" exportada (%d canciones)", playlist.name, songs.size)
            else toast("No se pudo exportar la lista")
        }
    }

    fun importM3u(uri: Uri, name: String) {
        viewModelScope.launch {
            val paths = readText(uri)?.let(M3u::parse).orEmpty()
            val ids = SongMatcher(librarySongs) { it.path }.match(paths).map { it.id }
            if (ids.isEmpty()) return@launch toast("No se encontró en tu biblioteca ninguna canción de esa lista")
            val lists = mergePlaylist(_playlists.value, name, ids)
            _playlists.value = lists
            savePlaylists(lists)
            toastf("\"%s\": %d de %d canciones encontradas", name, ids.size, paths.size)
        }
    }

    private fun savePlaylists(list: List<Playlist>) {
        prefs.edit { putString("saved_playlist", PlaylistSerializer.encode(list)) }
    }

    private fun loadPlaylist() {
        _deletedPlaylists.value =
            PlaylistSerializer.decode(prefs.getString("deleted_playlists", "") ?: "")
        val str = prefs.getString("saved_playlist", "") ?: ""
        _playlists.value = PlaylistSerializer.decode(str)
    }


    private fun saveFavoriteIds(favIds: Set<Long>) {
        prefs.edit { putStringSet("fav_ids", favIds.map { it.toString() }.toSet()) }
    }

    private fun getSavedFavoritesIds(): Set<Long> {
        return prefs.getStringSet("fav_ids", emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
    }

    private fun saveRecentIds(recentIds: List<Long>) {
        prefs.edit { putString("recent_ids", recentIds.joinToString(",")) }
    }

    private fun getSavedRecentIds(): List<Long> {
        val str = prefs.getString("recent_ids", "") ?: ""
        if (str.isBlank()) return emptyList()
        return str.split(",").mapNotNull { it.trim().toLongOrNull() }
    }

    private fun savePlayCounts() {
        val str = playCountMap.entries.joinToString(",") { "${it.key}:${it.value}" }
        prefs.edit { putString("play_counts", str) }
    }

    private fun loadSavedPlaycounts() {
        val str = prefs.getString("play_counts", "") ?: ""
        if (str.isNotBlank()) {
            str.split(",").forEach { pair ->
                val parts = pair.split(":")
                if (parts.size == 2) {
                    val id = parts[0].toLongOrNull()
                    val count = parts[1].toIntOrNull()
                    if (id != null && count != null) {
                        playCountMap[id] = count
                    }
                }
            }
        }
    }

    private fun restoreDashboardLists(allSongs: List<Song>) {
        _mostPlayedSongs.value = allSongs
            .filter { (playCountMap[it.id] ?: 0) > 0 }
            .sortedByDescending { playCountMap[it.id] ?: 0 }
            .take(30)

        val recentIds = getSavedRecentIds()
        val songMap = allSongs.associateBy { it.id }
        _recentPlayedSongs.value = recentIds.mapNotNull { songMap[it] }.take(30)

        if (_currentSong.value == null) {
            val savedQueueIds = getSavedQueueIds()
            if (savedQueueIds.isNotEmpty()) {
                val restoredQueue = savedQueueIds.mapNotNull { songMap[it] }
                if (restoredQueue.isNotEmpty()) {
                    _currentQueue.value = restoredQueue
                }
            }
        }
        val lastSongId = prefs.getLong("last_song_id", -1L)
        if (lastSongId != -1L && _currentSong.value == null) {
            songMap[lastSongId]?.let { lastSong ->
                _currentSong.value = lastSong
                _currentPositionMs.value = prefs.getLong("last_position_ms", 0L)
            }
        }
    }

    /** Añadé las canciones a la lista de reproducción que este sonando en ese momento **/
    fun addPlaylistToQueue(playlist: Playlist) {
        val allSongs = (_uiState.value as? UiState.Success)?.songs ?: return
        val songMap = allSongs.associateBy { it.id }
        val playlistSongs = playlist.songIds.mapNotNull { songMap[it] }
        if (playlistSongs.isEmpty()) return

        val updatedQueue = _currentQueue.value + playlistSongs
        _currentQueue.value = updatedQueue
        saveCurrentQueueIds(updatedQueue.map { it.id })

        mediaController?.addMediaItems(buildMediaItems(playlistSongs))
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(getApplication(), "Lista agregada a la cola"),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Copia las canciones de una playlist a otra */
    fun appendPlaylistToPlaylist(sourcePlaylist: Playlist, targetPlaylistId: String) {
        addSongsToPlaylist(targetPlaylistId, sourcePlaylist.songIds)
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(
                getApplication(),
                "Canciones añadidas a la playlist"
            ),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun updatedPlaylist(playlistId: String, newName: String, newCoverUri: String?) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(name = newName, coverUri = newCoverUri)
            } else playlist
        }
        _playlists.value = updated
        savePlaylists(updated)
    }

    /** Elimina IDs duplicadas (canciones) dentro de la playlist */
    fun removeDuplicatesFromPlaylist(playlistId: String) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(songIds = playlist.songIds.distinct())
            } else playlist
        }
        _playlists.value = updated
        savePlaylists(updated)
        Toast.makeText(
            getApplication(),
            com.example.creproductor.i18n.I18n.tr(getApplication(), "Duplicados eliminados"),
            Toast.LENGTH_LONG
        ).show()
    }

    /** Elimina del dispositivo las canciones dentro de la playlist*/
    fun deletePlaylistSongsFromStorage(playlist: Playlist) {
        val allSongs = (_uiState.value as? UiState.Success)?.songs ?: return
        val songMap = allSongs.associateBy { it.id }
        val playlistSongs = playlist.songIds.mapNotNull { songMap[it] }

        viewModelScope.launch(Dispatchers.IO) {
            var deleteCount = 0
            for (song in playlistSongs) {
                val ok = runCatching {
                    getApplication<Application>().contentResolver.delete(
                        song.contentUri,
                        null,
                        null
                    ) > 0
                }.getOrDefault(false)
                if (ok) deleteCount++
            }

            withContext(Dispatchers.Main) {
                Toast.makeText(
                    getApplication(),
                    com.example.creproductor.i18n.I18n.tr(getApplication(), "Se eliminaron %d archivos del dispositivo").format(deleteCount),
                    Toast.LENGTH_SHORT
                ).show()
                loadSongs(silent = true)
            }
        }
    }

    /** Mueve la posición de una canción dentro de una playlist y guarda el cambio. */
    fun movePlaylistSong(playlistId: String, fromIndex: Int, toIndex: Int) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val currentList = playlist.songIds.toMutableList()
                if (fromIndex in currentList.indices && toIndex in currentList.indices) {
                    val moveId = currentList.removeAt(fromIndex)
                    currentList.add(toIndex, moveId)
                    playlist.copy(songIds = currentList)
                } else playlist
            } else playlist
        }
        _playlists.value = updated
        savePlaylists(updated)
    }

    fun playYtQueue(tracks: List<YtTrack>, startIndex: Int = 0, isStatic: Boolean = true){
        ytRadioJob?.cancel()

        if (tracks.isEmpty() || startIndex !in tracks.indices) return
        isStaticQueue = isStatic
        val limitedTracks = tracks.take(MAX_YT_QUEUE_SIZE)
        ytPlayed.clear()
        ytPlayed.addAll(limitedTracks.map { it.url })

        val songQueue = limitedTracks.map { ytSong(it, null) }
        _currentQueue.value = songQueue

        playYtTrackAtIndex(startIndex)
    }

    private val _videoQuality = MutableStateFlow(YtMusic.getVideoQuality(application))
    val videoQuality: StateFlow<VideoQuality> = _videoQuality.asStateFlow()

    private var lastVideoModeActive = false

    fun setVideoPlayerActive(active: Boolean) {
        lastVideoModeActive = active
        mediaController?.sendCustomCommand(
            SessionCommand(MusicService.ACTION_SET_VIDEO_MODE, Bundle.EMPTY),
            Bundle().apply { putBoolean(MusicService.EXTRA_VIDEO_ENABLED, active) }
        )
    }

    fun setVideoQuality(quality: VideoQuality) {
        YtMusic.setVideoQuality(getApplication(), quality)
        _videoQuality.value = quality
        setVideoPlayerActive(lastVideoModeActive)
    }
}

