package com.example.creproductor.gui

import android.content.Context
import android.graphics.Matrix
import android.net.ConnectivityManager
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.creproductor.data.AnimatedCover
import com.example.creproductor.data.Song
import kotlin.time.Duration.Companion.milliseconds

private const val KEY_ANIMATED_COVER = "animated_cover"

fun isAnimatedCoverOn(context: Context): Boolean =
    context.getSharedPreferences("dezznuts_prefs", Context.MODE_PRIVATE).getBoolean(KEY_ANIMATED_COVER, false)

fun setAnimatedCover(context: Context, on: Boolean) =
    context.getSharedPreferences("dezznuts_prefs", Context.MODE_PRIVATE).edit { putBoolean(KEY_ANIMATED_COVER, on) }

/** Con datos móviles no se descarga video sin que lo pidas: solo Wi-Fi o redes sin límite. */
private fun networkAllowsVideo(context: Context): Boolean =
    !(context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

private fun applyCenterCrop(view: TextureView, videoSize: VideoSize){
    val vw = videoSize.width
    val vh = videoSize.height
    val viewW = view.width
    val viewH = view.height
    if (vw <= 0 || vh <= 0 || viewW <= 0 || viewH <= 0) return

    val videoAspect = vw.toFloat() / vh.toFloat()
    val viewAspect = viewW.toFloat() / viewH.toFloat()
    val scaleX = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
    val scaleY = if (videoAspect < viewAspect) viewAspect / videoAspect else 1f

    val matrix = Matrix().apply {
        setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
    }
    view.setTransform(matrix)
}

@OptIn(UnstableApi::class)
class AnimatedCoverPlayer (context: Context) {

    private val appContext = context.applicationContext
    private var player: ExoPlayer? = null
    private var currentUrl: String? = null
    private var currentView: TextureView? = null
    private var activeListener: Player.Listener? = null

    private fun obtain(): ExoPlayer{
        return player ?: ExoPlayer.Builder(appContext).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setMaxVideoSize(1080, 1080)
                .setForceHighestSupportedBitrate(true)
                .build()
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ALL
        }.also { player = it }
    }

    fun attachAndPlay(
        url: String,
        textureView: TextureView,
        isPlaying: Boolean,
        onFirstFrame: () -> Unit,
        onVideoSize: (VideoSize) -> Unit
    ){
        val exo = obtain()

        activeListener?.let { exo.removeListener(it) }
        val listener = object : Player.Listener{
            override fun onRenderedFirstFrame() = onFirstFrame()
            override fun onVideoSizeChanged(size: VideoSize) = onVideoSize(size)
        }
        activeListener = listener
        exo.addListener(listener)

        if (currentView !== textureView) {
            currentView?.let { exo.clearVideoTextureView(it) }
            currentView = textureView
            exo.setVideoTextureView(textureView)
        }

        if (currentUrl != url){
            currentUrl = url
            exo.stop()
            exo.clearMediaItems()
            exo.setMediaItem(MediaItem.fromUri(url))
            exo.prepare()
        }
        exo.playWhenReady = isPlaying
    }

    fun setPlaying(isPlaying: Boolean){
        player?.playWhenReady = isPlaying
    }

    fun detach(textureView: TextureView){
        val exo = player?: return
        if (currentView == textureView){
            exo.clearVideoTextureView(textureView)
            currentView = null
            exo.playWhenReady = false
        }
    }

    fun release(){
        val exo = player ?: return
        activeListener?.let { exo.removeListener(it) }
        activeListener = null
        currentView?.let {exo.clearVideoTextureView(it)}
        currentView = null
        currentUrl = null
        exo.stop()
        exo.clearMediaItems()
        exo.release()
        player = null
    }
}



/**
 * Bucle de video encima de la portada fija (que sigue debajo como respaldo). Sin sonido ni foco de audio, solo
 * 720p como máximo, y pausado si la música lo está. Si no hay bucle, red o efectos permitidos, no dibuja nada.
 */
@Composable
fun AnimatedCoverLayer(song: Song, isPlaying: Boolean, active: Boolean, modifier: Modifier = Modifier, coverPlayer: AnimatedCoverPlayer? = null) {
    val context = LocalContext.current
    val allowed = rememberVisualEffectsEnabled()
    if (!active || !allowed) return

    val ownedPlayer = if (coverPlayer == null) remember(context) { AnimatedCoverPlayer(context) } else null
    if (ownedPlayer != null) {
        DisposableEffect(ownedPlayer) {
            onDispose { ownedPlayer.release() }
        }
    }
    val activePlayer = coverPlayer ?: ownedPlayer!!

    var url by remember(song.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        // Al saltar de canción en cadena no se pregunta por cada una: se espera a que la elegida se quede un momento.
        kotlinx.coroutines.delay(500.milliseconds)
        url = if (!networkAllowsVideo(context)) null
        else runCatching { AnimatedCover.find(context, song) }.getOrNull()
    }
    val videoUrl = url ?: return

    var shown by remember(videoUrl) { mutableStateOf(false) }
    var videoSize by remember (videoUrl) { mutableStateOf(VideoSize.UNKNOWN) }
    var textureView by remember (videoUrl) { mutableStateOf<TextureView?>(null) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, label = "animatedCoverAlpha")

    LaunchedEffect(textureView, videoSize) {
        textureView?.let { applyCenterCrop(it, videoSize) }
    }

    LaunchedEffect(videoUrl, textureView) {
        val tv = textureView ?: return@LaunchedEffect
        activePlayer.attachAndPlay(
            url = videoUrl,
            textureView = tv,
            isPlaying = isPlaying,
            onFirstFrame = { shown = true },
            onVideoSize = { videoSize = it }
        )
    }

    LaunchedEffect(isPlaying, videoUrl) {
        activePlayer.setPlaying(isPlaying)
    }

    DisposableEffect(videoUrl) {
        onDispose {
            textureView?.let { activePlayer.detach(it) }
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                textureView = tv
                tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    applyCenterCrop(tv, videoSize)
                }
            }
        },
        modifier = modifier.fillMaxSize().alpha(alpha)
    )
}
