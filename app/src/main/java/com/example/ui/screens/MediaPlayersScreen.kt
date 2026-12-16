package com.example.ui.screens

import android.media.MediaPlayer
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.FileFormatters
import com.example.data.HeifHevcMediaSupport
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay
import java.io.File

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerScreen(
    playlist: List<String>,
    initialIndex: Int,
    onTranslateAudio: (File) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var currentIndex by remember(playlist, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
    }
    val currentFile = remember(playlist, currentIndex) {
        playlist.getOrNull(currentIndex)?.let { File(it) }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isLooping by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }
    var playerInstance by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(currentFile?.absolutePath) {
        val mp = MediaPlayer()
        val path = currentFile?.absolutePath
        if (path != null) {
            runCatching {
                mp.setDataSource(path)
                mp.setOnPreparedListener {
                    durationMs = it.duration.toLong().coerceAtLeast(1L)
                    it.isLooping = isLooping
                    it.start()
                    isPlaying = true
                }
                mp.setOnCompletionListener {
                    if (!isLooping) {
                        if (currentIndex < playlist.lastIndex) {
                            currentIndex++
                        } else {
                            isPlaying = false
                            positionMs = 0L
                        }
                    }
                }
                mp.prepareAsync()
                playerInstance = mp
            }
        }
        onDispose {
            runCatching { mp.stop() }
            runCatching { mp.release() }
            if (playerInstance === mp) playerInstance = null
        }
    }

    LaunchedEffect(isPlaying, playerInstance) {
        while (isPlaying) {
            playerInstance?.let { mp ->
                runCatching {
                    if (mp.isPlaying) {
                        positionMs = mp.currentPosition.toLong()
                    }
                }
            }
            delay(250L)
        }
    }

    val pulseScale = if (isPlaying) {
        val pulseTransition = rememberInfiniteTransition(label = "audio_pulse")
        pulseTransition.animateFloat(
            initialValue = 0.96f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "pulse_scale"
        ).value
    } else {
        1f
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "${currentIndex + 1} / ${playlist.size.coerceAtLeast(1)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 14.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("audio_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    if (currentFile != null) {
                        IconButton(
                            onClick = { onTranslateAudio(currentFile) },
                            modifier = Modifier.testTag("audio_ai_translate_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Translate,
                                contentDescription = "Terjemahkan Audio ke Teks AI",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(180.dp)
                    .scale(if (isPlaying) pulseScale else 1f)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
                            )
                        )
                    )
            ) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(82.dp)
                )
            }

            Spacer(Modifier.height(28.dp))

            Text(
                text = currentFile?.name ?: "-",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = currentFile?.let { FileFormatters.formatBytes(it.length()) }.orEmpty(),
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(28.dp))

            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = { next ->
                    positionMs = next.toLong()
                    runCatching { playerInstance?.seekTo(next.toInt()) }
                },
                valueRange = 0f..durationMs.toFloat(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(FileFormatters.formatDuration(positionMs), fontFamily = JetBrainsMonoFontFamily, fontSize = 11.5.sp)
                Text(FileFormatters.formatDuration(durationMs), fontFamily = JetBrainsMonoFontFamily, fontSize = 11.5.sp)
            }

            Spacer(Modifier.height(24.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                IconButton(
                    onClick = {
                        isLooping = !isLooping
                        runCatching { playerInstance?.isLooping = isLooping }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.Repeat,
                        contentDescription = "Repeat",
                        tint = if (isLooping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = { if (currentIndex > 0) currentIndex-- },
                    enabled = currentIndex > 0
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(34.dp))
                }

                FilledIconButton(
                    onClick = {
                        playerInstance?.let { mp ->
                            runCatching {
                                if (mp.isPlaying) {
                                    mp.pause()
                                    isPlaying = false
                                } else {
                                    mp.start()
                                    isPlaying = true
                                }
                            }
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("audio_play_pause_btn")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Play/Pause",
                        modifier = Modifier.size(34.dp)
                    )
                }

                IconButton(
                    onClick = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                    enabled = currentIndex < playlist.lastIndex
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(34.dp))
                }

                Spacer(Modifier.size(48.dp))
            }
        }
    }
}

/**
 * High-Efficiency Video Player powered by Media3 ExoPlayer with:
 * - Native hardware & automatic software fallback HEVC / H.265 decoding (MP4, MKV, MOV, TS, M2TS, 10-bit HDR)
 * - On-the-fly Annex-B raw .hevc / .h265 / .265 -> MPEG-TS remuxing
 * - Live codec & resolution badge, aspect ratio cycling, playback speed, mute, and external fallback
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    playlist: List<String>,
    initialIndex: Int,
    onOpenExternal: (File) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var currentIndex by remember(playlist, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
    }
    val currentFile = remember(playlist, currentIndex) {
        playlist.getOrNull(currentIndex)?.let { File(it) }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }
    var isMuted by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var codecMeta by remember { mutableStateOf<HeifHevcMediaSupport.VideoCodecMeta?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    val exoPlayer = remember(context) {
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, renderersFactory).build().apply {
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                    durationMs = exoPlayer.duration.coerceAtLeast(1L)
                } else if (playbackState == Player.STATE_ENDED) {
                    if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    } else {
                        isPlaying = false
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                isPlaying = false
                playbackError = error.localizedMessage ?: "Format video tidak didukung oleh dekoder perangkat"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && exoPlayer.isPlaying) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(currentFile?.absolutePath) {
        val file = currentFile ?: return@LaunchedEffect
        playbackError = null
        isBuffering = true
        positionMs = 0L
        durationMs = 1L
        codecMeta = HeifHevcMediaSupport.inspectVideoCodec(file)
        val playableFile = runCatching {
            HeifHevcMediaSupport.ensurePlayableHevcFile(file, context.cacheDir)
        }.getOrElse { err ->
            playbackError = err.message ?: "Gagal menyiapkan aliran HEVC/H.265"
            isBuffering = false
            return@LaunchedEffect
        }
        exoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(playableFile)))
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        exoPlayer.volume = if (isMuted) 0f else 1f
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(exoPlayer, isPlaying, currentFile?.absolutePath) {
        fun syncPosition() {
            runCatching {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val dur = exoPlayer.duration
                positionMs = pos
                if (dur > 0L) durationMs = dur
            }
        }
        syncPosition()
        while (isPlaying) {
            delay(250L)
            syncPosition()
        }
    }

    val resizeLabel = when (resizeMode) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Potong"
        AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Penuh"
        else -> "Pas"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { showControls = !showControls }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    this.resizeMode = resizeMode
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { pv ->
                if (pv.player !== exoPlayer) pv.player = exoPlayer
                if (pv.resizeMode != resizeMode) pv.resizeMode = resizeMode
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering && playbackError == null) {
            CircularProgressIndicator(
                color = Color(0xFF4FC3F7),
                strokeWidth = 3.dp,
                modifier = Modifier.size(40.dp)
            )
        }

        playbackError?.let { errMsg ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xE6141A1F),
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFFF8A80),
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Tidak dapat memutar video",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = errMsg,
                        color = Color(0xFFB0BEC5),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                    if (currentFile != null) {
                        FilledTonalButton(
                            onClick = { onOpenExternal(currentFile) },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF0E4A72),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.testTag("video_open_external_fallback_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Buka di Pemutar Eksternal")
                        }
                    }
                }
            }
        }

        // Top overlay
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Color(0xB3000000),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("video_back_btn")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentFile?.name ?: "Video",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val badge = codecMeta?.badgeText.orEmpty()
                        if (badge.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (codecMeta?.isHevc == true) Color(0xFF0D47A1) else Color(0xFF263238),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Text(
                                    text = badge,
                                    color = if (codecMeta?.isHevc == true) Color(0xFF81D4FA) else Color(0xFFCFD8DC),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            resizeMode = when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        modifier = Modifier.testTag("video_aspect_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AspectRatio,
                            contentDescription = "Rasio layar: $resizeLabel",
                            tint = Color.White
                        )
                    }
                    if (currentFile != null) {
                        IconButton(
                            onClick = { onOpenExternal(currentFile) },
                            modifier = Modifier.testTag("video_external_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Buka di aplikasi lain",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Bottom controls overlay
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = Color(0xCC0A0E12),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                        onValueChange = { next ->
                            positionMs = next.toLong()
                            exoPlayer.seekTo(next.toLong())
                        },
                        valueRange = 0f..durationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF4FC3F7),
                            activeTrackColor = Color(0xFF4FC3F7),
                            inactiveTrackColor = Color(0x44FFFFFF)
                        )
                    )
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = FileFormatters.formatDuration(positionMs),
                            color = Color.White,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "${currentIndex + 1}/${playlist.size.coerceAtLeast(1)} · $resizeLabel · ${playbackSpeed}x",
                            color = Color(0xFFB0BEC5),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        )
                        Text(
                            text = FileFormatters.formatDuration(durationMs),
                            color = Color.White,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                exoPlayer.volume = if (isMuted) 0f else 1f
                            },
                            modifier = Modifier.testTag("video_mute_btn")
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Suara",
                                tint = if (isMuted) Color(0xFFFF8A80) else Color.White
                            )
                        }
                        IconButton(
                            onClick = { if (currentIndex > 0) currentIndex-- },
                            enabled = currentIndex > 0
                        ) {
                            Icon(Icons.Filled.SkipPrevious, contentDescription = "Video sebelumnya", tint = Color.White)
                        }
                        IconButton(onClick = {
                            val target = (positionMs - 10_000L).coerceAtLeast(0L)
                            positionMs = target
                            exoPlayer.seekTo(target)
                        }) {
                            Icon(Icons.Filled.Replay10, contentDescription = "-10 detik", tint = Color.White)
                        }
                        IconButton(
                            onClick = {
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.pause()
                                } else {
                                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                        exoPlayer.seekTo(0L)
                                    }
                                    exoPlayer.play()
                                }
                            },
                            modifier = Modifier.testTag("video_play_pause_btn")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = "Putar / Jeda",
                                tint = Color(0xFF4FC3F7),
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(onClick = {
                            val target = (positionMs + 10_000L).coerceAtMost(durationMs)
                            positionMs = target
                            exoPlayer.seekTo(target)
                        }) {
                            Icon(Icons.Filled.Forward10, contentDescription = "+10 detik", tint = Color.White)
                        }
                        IconButton(
                            onClick = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                            enabled = currentIndex < playlist.lastIndex
                        ) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "Video berikutnya", tint = Color.White)
                        }
                        IconButton(
                            onClick = {
                                val nextSpeed = when (playbackSpeed) {
                                    0.5f -> 1f
                                    1f -> 1.25f
                                    1.25f -> 1.5f
                                    1.5f -> 2f
                                    else -> 0.5f
                                }
                                playbackSpeed = nextSpeed
                                exoPlayer.playbackParameters = PlaybackParameters(nextSpeed)
                            },
                            modifier = Modifier.testTag("video_speed_btn")
                        ) {
                            Icon(Icons.Filled.Speed, contentDescription = "Kecepatan putar", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}
