package com.example.creproductor.gui


import com.example.creproductor.i18n.tr
import androidx.activity.compose.BackHandler
import com.example.creproductor.data.coverModel
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.creproductor.data.RepeatMode
import com.example.creproductor.data.Song
import com.example.creproductor.data.isYoutube
import java.util.concurrent.TimeUnit
import kotlin.math.absoluteValue
import kotlinx.coroutines.Dispatchers
import androidx.compose.material.icons.filled.MotionPhotosOn
import androidx.compose.material.icons.outlined.MotionPhotosOff
import androidx.compose.runtime.DisposableEffect
import com.example.creproductor.data.VideoQuality
import android.view.Surface
import android.view.TextureView
import android.graphics.SurfaceTexture
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.viewinterop.AndroidView
import com.example.creproductor.service.MusicService

/**
 * Reproductor a pantalla completa, superpuesto sobre el resto de la app.
 *
 * Reúne el carrusel de carátulas, la barra de progreso con *seek*, los controles
 * de reproducción, los modos aleatorio/repetición y la cola deslizable.
 *
 * @param song canción que está sonando en este momento.
 * @param songs lista usada por el carrusel (normalmente la cola o la biblioteca).
 * @param isShuffleEnabled estado del modo aleatorio, controlado por el ViewModel.
 * @param onToggleShuffle alterna el modo aleatorio en el ViewModel.
 * @param onMoveQueueItem reordena la cola (índice origen → índice destino).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenPlayer(
    song: Song,
    songs: List<Song>,
    isPlaying: Boolean,
    currentPositionMs: () -> Long,
    repeatMode: RepeatMode = RepeatMode.OFF,
    isShuffleEnabled: Boolean = false,
    audioInfo: String = "",
    onOpenEqualizer: () -> Unit = {},
    onEditSong: (Song) -> Unit = {},
    onToggleShuffle: () -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onNextClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSongSelected: (Song) -> Unit,
    onToggleRepeatMode: () -> Unit,
    onDismiss: () -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onMoveQueueItem: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onRemoveQueue: (Song) -> Unit,
    onOpenYtTrackMenu: (Song) -> Unit = {},
    onAddYtToPlaylist: ((Song) -> Unit)? = null,
    onSaveQueue: (name: String) -> Unit = {},
    onOpenQueueClick: () -> Unit = {},
    videoQuality: VideoQuality = VideoQuality.P1080,
    onSelectVideoQuality: (VideoQuality) -> Unit = {},
    onSetVideoActive: (Boolean) -> Unit = {}
) {

    BackHandler {
        onDismiss()
    }

    var showQueueBottomSheet by remember { mutableStateOf(false) }
    var showTrackInfo by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }


    var lastClickTime by remember { mutableStateOf(0L) }
    fun safeClick(action: () -> Unit) {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastClickTime > 300) {
            lastClickTime = currentTime
            action()
        }
    }

    val (repeatIcon, repeatTint, modelLabel) = when (repeatMode) {
        RepeatMode.OFF -> Triple(
            Icons.Default.Repeat,
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            "Repetición desactivada"
        )

        RepeatMode.ALL -> Triple(
            Icons.Default.Repeat,
            MaterialTheme.colorScheme.primary,
            "Repetir cola de reproducción"
        )

        RepeatMode.ONE -> Triple(
            Icons.Default.RepeatOne,
            MaterialTheme.colorScheme.primary,
            "Repetir canción"
        )

        RepeatMode.STOP_AFTER_CURRENT -> Triple(
            Icons.Default.Stop,
            MaterialTheme.colorScheme.primary,
            "Detener playlist al finalizar canción"
        )
    }

    val targetSongIndex = remember(song.id, songs) {
        songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = targetSongIndex, pageCount = { songs.size })

    LaunchedEffect(targetSongIndex) {
        if (pagerState.currentPage != targetSongIndex) {
            pagerState.scrollToPage(targetSongIndex)
        }
    }

    LaunchedEffect(pagerState.settledPage) {
        if (songs.isNotEmpty() && pagerState.settledPage in songs.indices) {
            val selectedSongFromPager = songs[pagerState.settledPage]
            if (selectedSongFromPager.id != song.id) {
                onSongSelected(selectedSongFromPager)
            }
        }
    }

    // Deslizar hacia abajo cierra el reproductor (si no se suelta lo bastante abajo, vuelve a su sitio).
    var dragY by remember { mutableFloatStateOf(0f) }
    val dismissPx = with(LocalDensity.current) { 100.dp.toPx() }
    val dragState = rememberDraggableState { delta -> dragY = (dragY + delta).coerceAtLeast(0f) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            // El arrastre va por fuera de la capa que se desplaza: si no, el dedo y la capa se mueven juntos y el delta es 0.
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (dragY > dismissPx || velocity > 2500f) onDismiss()
                    else animate(dragY, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> dragY = v }
                }
            )
            .graphicsLayer { translationY = dragY },
        color = MaterialTheme.colorScheme.background
    ) {
        val coverContext = LocalContext.current
        val visualEffectsEnabled = rememberVisualEffectsEnabled()
        val coverPlayer = remember(coverContext) { AnimatedCoverPlayer(coverContext) }
        var animatedCoverOn by remember { mutableStateOf(isAnimatedCoverOn(coverContext)) }

        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { coverPlayer.release() }
        }
        LaunchedEffect(animatedCoverOn) {
            if (!animatedCoverOn) coverPlayer.release()
        }
        val (tiltX, tiltY) = rememberCoverTilt(remember { isCoverMotionOn(coverContext) })
        Box(Modifier.fillMaxSize()) {
            val isCurrentVideoActive = !showLyrics &&
                    (song.isVideoTrack || song.isLive) &&
                    videoQuality != VideoQuality.AUDIO_ONLY
            CoverBackdrop(song, isPlaying && !isCurrentVideoActive)
            // Visualizador tipo CAVA (opcional): barras de fondo en la mitad baja del reproductor.
            if (remember { com.example.creproductor.data.Visualizer.isOn(coverContext) }) {
                CavaVisualizer(
                    isPlaying,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.45f)
                        .padding(horizontal = 8.dp)
                        .graphicsLayer { alpha = 0.55f }
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Con targetSdk 37 la app es edge-to-edge: este padding evita que el
                    // header quede bajo la barra de estado o el cutout, y el pie bajo la barra de gestos.
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                // Encabezado: cerrar · de dónde suena · información técnica
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = tr("Cerrar reproductor"),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = tr(if (song.isLive) "TRANSMISIÓN EN VIVO" else "REPRODUCIENDO DESDE"),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                        val liveSource = song.album.takeUnless {
                            it.isBlank() || it.equals("<unknown>", true) || it.equals("YouTube Music", true)
                        } ?: tr("Radio en vivo")
                        Text(
                            text = if (song.isLive) liveSource else (song.album.takeUnless { it.isBlank() || it.equals("<unknown>", true) } ?: tr("Álbum desconocido")),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                    }
                    IconButton(onClick = {
                        if (song.isYoutube) onOpenYtTrackMenu(song)
                        else showTrackInfo = true
                    }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = tr(if (song.isYoutube) "Opciones" else "Información técnica")
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (!song.isLive) {
                    PlayerTabs(showLyrics) { showLyrics = it }
                }

                if (showLyrics && !song.isLive) LyricsPane(
                    song = song,
                    currentPositionMs = currentPositionMs,
                    onSeekTo = onSeekTo,
                    modifier = Modifier.weight(1f)
                ) else HorizontalPager(
                        state = pagerState,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        pageSpacing = 16.dp,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) { page ->

                        val currentPagerSong = songs.getOrNull(page)
                        val isVideo = currentPagerSong?.isVideoTrack == true
                        val isLive = currentPagerSong?.isLive == true
                        val isWideMedia = isVideo || isLive
                        val isAudioOnlyMode = videoQuality == VideoQuality.AUDIO_ONLY
                        val showVideoSurface = page == pagerState.currentPage && isWideMedia && !showLyrics && !isAudioOnlyMode

                        var videoAspectRatio by remember { mutableFloatStateOf(MusicService.VideoSurfaceBridge.aspectRatio) }
                        if (page == pagerState.currentPage) {
                            LaunchedEffect(showLyrics, isWideMedia, videoQuality) {
                                onSetVideoActive(!showLyrics && isWideMedia && !isAudioOnlyMode)
                            }
                            DisposableEffect(Unit) {
                                MusicService.VideoSurfaceBridge.onAspectRatioChanged = { ratio ->
                                    if (ratio > 0f) videoAspectRatio = ratio
                                }
                                onDispose {
                                    MusicService.VideoSurfaceBridge.onAspectRatioChanged = null
                                    onSetVideoActive(false)
                                }
                            }
                        }

                        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            // Directo en "Solo audio": vuelve al formato panorámico sin recortar a 1:1.
                            // Video (con o sin video activo) y Directo con video activo: contenedor cuadrado 1:1.
                            val usePanoramicCard = isLive && isAudioOnlyMode
                            val cardModifier = if (usePanoramicCard) {
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                            } else {
                                Modifier.size(minOf(maxWidth, maxHeight))
                            }

                            Box(
                                modifier = cardModifier
                                    .graphicsLayer {
                                        val pageOffset = (pagerState.currentPage - page + pagerState.currentPageOffsetFraction).absoluteValue
                                        val scale = (1f - (pageOffset * 0.12f)).coerceIn(0.88f, 1f)
                                        scaleX = scale
                                        scaleY = scale
                                        if (page == pagerState.currentPage) {
                                            cameraDistance = 16f * density
                                            rotationX = tiltX.value
                                            rotationY = -tiltY.value
                                        }
                                    }
                                    .shadow(24.dp, MaterialTheme.shapes.large)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(
                                        if (showVideoSurface) Color.Black
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (currentPagerSong?.coverModel != null) {
                                    val context = LocalContext.current
                                    var resolvedCover by remember(currentPagerSong.id, currentPagerSong.coverModel) {
                                        mutableStateOf<Any?>(currentPagerSong.coverModel)
                                    }
                                    LaunchedEffect(currentPagerSong.id) {
                                        if (currentPagerSong.isYoutube && !currentPagerSong.isLive && !currentPagerSong.isVideoTrack) {
                                            val rawUrl = currentPagerSong.albumArtUri?.toString().orEmpty()
                                            if (rawUrl.isNotBlank()) {
                                                resolvedCover = com.example.creproductor.innertube.ArtboxFetcher.getHdCoverUrl(
                                                    artist = currentPagerSong.artist,
                                                    title = currentPagerSong.title,
                                                    fallbackUrl = rawUrl
                                                )
                                            }
                                        }
                                    }
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(resolvedCover)
                                            .fetcherDispatcher(Dispatchers.IO)
                                            .decoderDispatcher(Dispatchers.IO)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = tr("Portada"),
                                        onError = {
                                            if (resolvedCover != currentPagerSong.coverModel) {
                                                resolvedCover = currentPagerSong.coverModel
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { alpha = if (showVideoSurface) 0.25f else 1f },
                                        contentScale = ContentScale.Crop
                                    )

                                    AnimatedCoverLayer(
                                        song = currentPagerSong,
                                        isPlaying,
                                        active = page == pagerState.currentPage && animatedCoverOn && !isWideMedia,
                                        coverPlayer = coverPlayer
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        modifier = Modifier.size(120.dp),
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                    )
                                }

                                // Video centrado en su relación de aspecto real dentro del contenedor 1:1
                                if (showVideoSurface) {
                                    AndroidView(
                                        factory = { ctx ->
                                            TextureView(ctx).apply {
                                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                                    private var boundSurface: Surface? = null
                                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                                        val s = Surface(st)
                                                        boundSurface = s
                                                        MusicService.VideoSurfaceBridge.surface = s
                                                    }
                                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
                                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                        if (MusicService.VideoSurfaceBridge.surface == boundSurface) {
                                                            MusicService.VideoSurfaceBridge.surface = null
                                                        }
                                                        boundSurface?.release()
                                                        boundSurface = null
                                                        return true
                                                    }
                                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .fillMaxWidth()
                                            .aspectRatio(videoAspectRatio.coerceIn(0.5f, 2.5f))
                                    )
                                }

                                // Píldora "Opciones" en la esquina superior derecha
                                if (page == pagerState.currentPage && isWideMedia) {
                                    var qualityMenuExpanded by remember { mutableStateOf(false) }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp)
                                    ) {
                                        Text(
                                            text = tr("Opciones"),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(Color.Black.copy(alpha = 0.55f))
                                                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(50))
                                                .clickable { qualityMenuExpanded = true }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                        DropdownMenu(
                                            expanded = qualityMenuExpanded,
                                            onDismissRequest = { qualityMenuExpanded = false }
                                        ) {
                                            VideoQuality.entries.forEach { q ->
                                                val selected = q == videoQuality
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = tr(q.label),
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                        )
                                                    },
                                                    onClick = {
                                                        onSelectVideoQuality(q)
                                                        qualityMenuExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Calidad y formato (Opus) abajo a la izquierda
                                if (page == pagerState.currentPage && currentPagerSong != null) {
                                    CoverChips(currentPagerSong, audioInfo, Modifier.align(Alignment.BottomStart).padding(12.dp))
                                }
                            }
                        }
                    }
                // Título y artista a la izquierda, favorito a la derecha
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        Text(
                            text = song.artist.takeUnless { it.isBlank() || it.equals("<unknown>", true) } ?: tr("Artista desconocido"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Los favoritos son de la biblioteca local: una canción de YouTube Music no se puede guardar ahí.
                    if (song.isYoutube) {
                        IconButton(onClick = { (onAddYtToPlaylist ?: onOpenYtTrackMenu)(song) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                contentDescription = tr("Añadir a playlist"),
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    } else {
                        IconButton(onClick = { onToggleFavorite(song) }) {
                            Icon(
                                imageVector = if (song.isFavorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = tr(if (song.isFavorite) "Quitar de favoritos" else "Añadir a favoritos"),
                                tint = if (song.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                if (song.isLive) {
                    LiveStreamBar(isPlaying = isPlaying)
                } else {
                    PlayerSeekBar(positionMs = currentPositionMs, durationMs = song.duration, onSeekTo = onSeekTo)
                }

                // Controles
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = onToggleShuffle) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = tr(if (isShuffleEnabled) "Desactivar aleatorio" else "Activar aleatorio"),
                            tint = if (isShuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                    IconButton(
                        onClick = {
                            safeClick {
                                if (!song.isLive && currentPositionMs() > 5000L) onSeekTo(0L) else onPreviousClick()
                            }
                        },
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = tr("Anterior"), modifier = Modifier.size(40.dp))
                    }
                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier.size(76.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = tr(if (isPlaying) "Pausar" else "Reproducir"),
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    IconButton(onClick = { safeClick { onNextClick() } }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Default.SkipNext, contentDescription = tr("Siguiente"), modifier = Modifier.size(40.dp))
                    }
                    IconButton(onClick = onToggleRepeatMode) {
                        Icon(imageVector = repeatIcon, contentDescription = tr(modelLabel), tint = repeatTint)
                    }
                }

                // Acciones secundarias
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onOpenEqualizer) {
                        Icon(Icons.Default.Tune, contentDescription = tr("Ecualizador"), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    }

                    if (visualEffectsEnabled) {
                        IconButton(onClick = {
                            val next = !animatedCoverOn
                            animatedCoverOn = next
                            setAnimatedCover(coverContext, next)
                        }) {
                            Icon(
                                imageVector = if (animatedCoverOn) Icons.Default.MotionPhotosOn else Icons.Outlined.MotionPhotosOff,
                                contentDescription = tr(if (animatedCoverOn) "Desactivar portada animada" else "Activar portada animada"),
                                tint = if (animatedCoverOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    }
                    IconButton(onClick = {
                        showQueueBottomSheet = true
                        onOpenQueueClick()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = tr("Cola de reproducción"), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
    if (showTrackInfo) TrackInfoDialog(song, audioInfo, onEdit = { onEditSong(song) }) { showTrackInfo = false }
    if (showQueueBottomSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val queueLazyListState = rememberLazyListState()

        var draggedIndex by remember { mutableStateOf<Int?>(null) }
        var draggingOffset by remember { mutableFloatStateOf(0f) }

        val stopNestedScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource
                ): Offset {
                    return available
                }
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showQueueBottomSheet = false },
            sheetState = sheetState,
            dragHandle = null,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { showQueueBottomSheet = false },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = tr("Cerrar Cola"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr("Cola de reproducción"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        var naming by remember { mutableStateOf<String?>(null) }
                        IconButton(onClick = {
                            naming = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                        }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = tr("Guardar la cola como lista"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        naming?.let { current ->
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { naming = null },
                                title = { Text(tr("Guardar la cola como lista")) },
                                text = {
                                    androidx.compose.material3.OutlinedTextField(
                                        value = current, onValueChange = { naming = it }, singleLine = true,
                                        label = { Text(tr("Nombre de la lista")) }
                                    )
                                },
                                confirmButton = { androidx.compose.material3.TextButton(onClick = { onSaveQueue(current.trim()); naming = null }) { Text(tr("Guardar")) } },
                                dismissButton = { androidx.compose.material3.TextButton(onClick = { naming = null }) { Text(tr("Cancelar")) } }
                            )
                        }
                        IconButton(onClick = onToggleShuffle) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = tr("Aleatorio"),
                                tint = if (isShuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(onClick = onToggleRepeatMode) {
                            Icon(
                                imageVector = repeatIcon,
                                contentDescription = tr(modelLabel),
                                tint = repeatTint
                            )
                        }

                    }
                }

                LazyColumn(
                    state = queueLazyListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .nestedScroll(stopNestedScrollConnection),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { index, songItem -> Pair(songItem.id, index) }
                    ) { index, queueSong ->
                        val isCurrent = queueSong.id == song.id
                        val isBeingDragged = draggedIndex == index

                        val currentIndex by rememberUpdatedState(index)
                        val currentLastIndex by rememberUpdatedState(songs.lastIndex)
                        val currentOnMoveQueueItem by rememberUpdatedState(onMoveQueueItem)

                        val itemBackgroundColor = when {
                            isBeingDragged -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            isCurrent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem()
                                .zIndex(if (isBeingDragged) 2f else 0f)
                                .graphicsLayer {
                                    if (isBeingDragged) {
                                        translationY = draggingOffset
                                        scaleX = 1.03f
                                        scaleY = 1.03f
                                    }
                                }
                                .shadow(
                                    elevation = if (isBeingDragged) 8.dp else 0.dp,
                                    shape = MaterialTheme.shapes.small
                                )
                                .clip(MaterialTheme.shapes.small)
                                .background(itemBackgroundColor)
                                .clickable {
                                    onSongSelected(queueSong)
                                    showQueueBottomSheet = false
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 2.dp, end = 6.dp)
                                    .size(32.dp)
                                    .pointerInput(queueSong.id, index) {
                                        detectDragGestures(
                                            onDragStart = {
                                                draggedIndex = currentIndex
                                                draggingOffset = 0f
                                            },
                                            onDragEnd = {
                                                draggedIndex = null
                                                draggingOffset = 0f
                                            },
                                            onDragCancel = {
                                                draggedIndex = null
                                                draggingOffset = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                draggedIndex?.let { activeIdx ->
                                                    draggingOffset += dragAmount.y
                                                    val rowHeightPx = 58.dp.toPx()
                                                    val steps = (draggingOffset / rowHeightPx).toInt()

                                                    if (steps != 0) {
                                                        val targetIndex = (activeIdx + steps).coerceIn(0, currentLastIndex)
                                                        if (targetIndex != activeIdx) {
                                                            val indexDiff = targetIndex - activeIdx
                                                            currentOnMoveQueueItem(activeIdx, targetIndex)
                                                            draggedIndex = targetIndex
                                                            draggingOffset -= indexDiff * rowHeightPx
                                                        }
                                                    }
                                                }
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DragHandle,
                                    contentDescription = tr("Reordenar pista"),
                                    tint = if (isBeingDragged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(20.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(
                                        if (queueSong.albumArtUri != null) MaterialTheme.colorScheme.surfaceVariant
                                        else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                // La nota queda debajo: si la portada no carga, se ve ella y no un cuadro vacío.
                                if (queueSong.albumArtUri != null) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(queueSong.coverModel)
                                            .fetcherDispatcher(Dispatchers.IO)
                                            .decoderDispatcher(Dispatchers.IO)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = queueSong.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                val artistText = if (queueSong.artist.isBlank() || queueSong.artist.equals("<unknown>", ignoreCase = true)) {
                                    tr("Artista desconocido")
                                } else {
                                    queueSong.artist
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (queueSong.isLive) {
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
                                    }
                                    Text(
                                        text = artistText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (isCurrent) {
                                PlayingEqualizerIcon(
                                    color = MaterialTheme.colorScheme.primary,
                                    isPlaying = isPlaying,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }

                            IconButton(
                                onClick = { onRemoveQueue(queueSong) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.RemoveCircleOutline,
                                    contentDescription = tr("Quitar de la cola"),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    if (queueSong.isYoutube) onOpenYtTrackMenu(queueSong)
                                    else onEditSong(queueSong)
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = tr("Opciones"),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


private fun formatTime(ms: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms)
    val seconds = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
    return String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

/**
 * Barra de progreso + tiempos. Es el **único** lugar que lee la posición (que cambia cada
 * 500 ms): al recibirla como lambda, solo esta función se recompone y no todo el reproductor
 * (carrusel, cabecera, botones).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSeekBar(positionMs: () -> Long, durationMs: Long, onSeekTo: (Long) -> Unit) {
    var isDragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableFloatStateOf(0f) }
    val value = (if (isDragging) dragMs else positionMs().toFloat()).coerceIn(0f, durationMs.toFloat())

    val sliderInteractionSource = remember { MutableInteractionSource() }

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = value,
            onValueChange = {
                isDragging = true
                dragMs = it
            },
            onValueChangeFinished = {
                isDragging = false
                onSeekTo(dragMs.toLong())
            },
            valueRange = 0f..(if (durationMs > 0) durationMs.toFloat() else 1f),
            interactionSource = sliderInteractionSource,
            thumb = {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape
                        )
                )
            },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    modifier = Modifier.height(5.dp),
                    colors = SliderDefaults.colors(
                        activeTickColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                )
            }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(value.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatTime(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Indicador continuo que reemplaza la barra de progreso cuando suena una transmisión en vivo. */
@Composable
private fun LiveStreamBar(isPlaying: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(
                    if (isPlaying) Color(0xFFE53935).copy(alpha = 0.85f)
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                )
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (isPlaying) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                    .border(
                        1.dp,
                        if (isPlaying) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(50)
                    )
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isPlaying) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Text(
                    text = tr("EN VIVO"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isPlaying) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = tr("Streaming continuo"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


/**
 * Fondo "cristal" del reproductor: capas de la carátula desenfocadas, más saturadas, que flotan y giran despacio.
 *
 * Coste (medido en emulador, ver docs/OPTIMIZACION.md): cada capa a pantalla completa y cada fotograma cuestan GPU y
 * CPU de dibujo, así que:
 * - Desenfoque: la imagen se pide a 24×24 px y se estira (el suavizado bilineal hace de blur); la saturación se
 *   hornea UNA vez en ese bitmap ([SaturateTransformation]) en vez de aplicar un filtro de color a cada capa y fotograma.
 * - Dos capas (no tres) con escala, desplazamiento y giro distintos, movidas por un solo valor leído en `graphicsLayer`
 *   (fase de dibujo: sin recomposición).
 * - El valor se actualiza ~15 veces por segundo, no 60: el movimiento es lentísimo (28 s por ciclo) y entre
 *   actualizaciones no se dibuja nada.
 * - Solo se anima mientras suena, y no en equipos de poca RAM o de 2 núcleos, con ahorro de batería ni con las
 *   animaciones del sistema desactivadas.
 */
@Composable
private fun CoverBackdrop(song: Song, playing: Boolean) {
    val context = LocalContext.current
    val painter = coil.compose.rememberAsyncImagePainter(
        remember(song.id) { ImageRequest.Builder(context).data(song.coverModel).size(24).transformations(SaturateTransformation(1.35f)).build() }
    )
    val canAnimate = rememberVisualEffectsEnabled()
    val t = remember { mutableFloatStateOf(0.5f) }
    LaunchedEffect(canAnimate && playing) {
        if (!(canAnimate && playing)) return@LaunchedEffect
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                val phase = ((now - start) / 1_000_000_000f) % 56f / 28f      // 0..2
                t.floatValue = if (phase <= 1f) phase else 2f - phase          // ida y vuelta
            }
            kotlinx.coroutines.delay(55)
        }
    }

    val bg = MaterialTheme.colorScheme.background
    fun lerp(a: Float, b: Float, x: Float) = a + (b - a) * x

    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.Image(
            painter, null, Modifier.fillMaxSize().graphicsLayer {
                val x = t.floatValue
                scaleX = 2.0f; scaleY = 2.0f
                translationX = size.width * lerp(-0.12f, 0.12f, x); translationY = size.height * lerp(0.05f, -0.05f, x)
                rotationZ = lerp(-8f, 8f, x)
            },
            contentScale = ContentScale.Crop
        )
        androidx.compose.foundation.Image(
            painter, null, Modifier.fillMaxSize().graphicsLayer {
                val x = t.floatValue
                scaleX = 2.6f; scaleY = 2.6f; alpha = 0.55f
                translationX = size.width * lerp(0.14f, -0.14f, x); translationY = size.height * lerp(-0.08f, 0.08f, x)
                rotationZ = lerp(14f, -14f, x)
            },
            contentScale = ContentScale.Crop, alignment = Alignment.TopEnd
        )
        // Oscurece para que texto y controles se lean con cualquier carátula (más fuerte abajo, donde van los controles).
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(bg.copy(alpha = 0.22f), bg.copy(alpha = 0.6f)))
            )
        )
    }
}

/** Sube la saturación de un bitmap pequeño una sola vez (Coil lo cachea ya transformado). */
private class SaturateTransformation(private val amount: Float) : coil.transform.Transformation {
    override val cacheKey = "saturate-$amount"
    override suspend fun transform(input: android.graphics.Bitmap, size: coil.size.Size): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(input.width, input.height, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint().apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(amount) })
        }
        android.graphics.Canvas(out).drawBitmap(input, 0f, 0f, paint)
        return out
    }
}

/** Selector "Canción | Letra" bajo el encabezado: pastilla de cristal, como el de la referencia. */
@Composable
private fun PlayerTabs(showLyrics: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
            .padding(3.dp)
    ) {
        listOf(false to "Canción", true to "Letra").forEach { (lyrics, label) ->
            val selected = showLyrics == lyrics
            Text(
                text = tr(label),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.6f),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelect(lyrics) }
                    .padding(horizontal = 22.dp, vertical = 7.dp)
            )
        }
    }
}

/**
 * Calidad y formato de la pista sobre la portada: "Hi-Res" / "Lossless", el códec con su profundidad y frecuencia
 * (o el bitrate si tiene pérdida) y, si aplica, Bit-perfect u Offload. El detalle completo sigue en "Información
 * técnica" (⋮).
 */
@Composable
private fun CoverChips(song: Song, audioInfo: String, modifier: Modifier = Modifier) {
    val parts = audioInfo.substringBefore(" → ").split(" · ").filter { it.isNotBlank() }
    val format = if (song.quality == com.example.creproductor.data.QualityTier.LOSSY)
        parts.filter { it == parts.firstOrNull() || it.endsWith("kbps") }
    else parts.filterNot { it.endsWith("kbps") }
    val route = audioInfo.substringAfter(" → ", "").let { r ->
        when {
            r.startsWith("Bit-perfect") -> "Bit-perfect"
            r.startsWith("Offload") -> "Offload"
            else -> ""
        }
    }
    val labels = listOfNotNull(
        when (song.quality) {
            com.example.creproductor.data.QualityTier.HIRES -> "Hi-Res"
            com.example.creproductor.data.QualityTier.LOSSLESS -> "Lossless"
            else -> null
        },
        format.joinToString(" · ").ifEmpty { null },
        route.ifEmpty { null }
    )
    if (labels.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, text ->
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (i == 0 && song.quality != com.example.creproductor.data.QualityTier.LOSSY) FontWeight.Bold else FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            )
        }
    }
}

/**
 * Tema con el acento de la carátula: sustituye `primary` (botón de reproducir, progreso, favorito…) por el tono
 * dominante de la portada. Es opcional ([isCoverAccentOn], apagado por defecto): sin ella, o sin carátula, o si es casi gris, se queda el morado de la marca. La transición de color
 * solo se anima donde los efectos visuales están permitidos (ver [rememberVisualEffectsEnabled]).
 */
@Composable
fun CoverAccentTheme(song: Song, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val base = MaterialTheme.colorScheme
    var accent by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(song.coverModel) {
        if (!isCoverAccentOn(context)) return@LaunchedEffect
        accent = song.coverModel?.let { model ->
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                val request = ImageRequest.Builder(context).data(model).size(24).allowHardware(false).build()
                val bitmap = (coil.Coil.imageLoader(context).execute(request).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                bitmap?.let {
                    val px = IntArray(it.width * it.height)
                    it.getPixels(px, 0, it.width, 0, 0, it.width, it.height)
                    com.example.creproductor.data.CoverAccent.fromPixels(px)?.let(::Color)
                }
            }
        }
    }
    if (!remember { isCoverAccentOn(context) }) { content(); return }
    val target = accent ?: base.primary
    val color = if (rememberVisualEffectsEnabled())
        androidx.compose.animation.animateColorAsState(target, androidx.compose.animation.core.tween(500), label = "acento").value
    else target
    MaterialTheme(
        colorScheme = base.copy(
            primary = color,
            onPrimary = Color(0xFF111111),
            primaryContainer = androidx.compose.ui.graphics.lerp(color, Color.Black, 0.6f)
        ),
        content = content
    )
}

private const val KEY_COVER_ACCENT = "cover_accent"

fun isCoverAccentOn(context: android.content.Context): Boolean =
    context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).getBoolean(KEY_COVER_ACCENT, false)

fun setCoverAccent(context: android.content.Context, on: Boolean) =
    context.getSharedPreferences("dezznuts_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY_COVER_ACCENT, on).apply()