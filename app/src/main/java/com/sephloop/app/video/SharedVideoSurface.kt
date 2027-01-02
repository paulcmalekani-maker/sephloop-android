package com.sephloop.app.video

import android.view.ViewGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Shared player engine for the feed and profile video viewers.
 * Screens supply the URL, active state and (when needed) their cache-aware
 * media source factory. This composable owns player creation, playback state,
 * lifecycle pausing and release.
 */
@OptIn(UnstableApi::class)
@Composable
fun rememberSharedVideoPlayer(
    playerKey: String,
    mediaUri: String?,
    active: Boolean,
    shouldPlay: Boolean,
    mediaSourceFactory: MediaSource.Factory? = null,
    cacheKey: String? = null,
    onPlayerError: (PlaybackException) -> Unit = {}
): ExoPlayer? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnPlayerError by rememberUpdatedState(onPlayerError)
    val player = remember(playerKey, mediaUri, active, mediaSourceFactory, cacheKey) {
        if (!active || mediaUri.isNullOrBlank()) {
            null
        } else {
            val sourceFactory = mediaSourceFactory ?: DefaultMediaSourceFactory(
                DefaultDataSource.Factory(
                    context.applicationContext,
                    DefaultHttpDataSource.Factory()
                        .setConnectTimeoutMs(15_000)
                        .setReadTimeoutMs(30_000)
                        .setAllowCrossProtocolRedirects(false)
                )
            )
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(sourceFactory)
                .build()
                .apply {
                    val item = MediaItem.Builder().setUri(mediaUri).apply {
                        if (!cacheKey.isNullOrBlank()) setCustomCacheKey(cacheKey)
                    }.build()
                    setMediaItem(item)
                    repeatMode = Player.REPEAT_MODE_ONE
                    playWhenReady = shouldPlay
                    prepare()
                }
        }
    }

    DisposableEffect(player) {
        onDispose { player?.release() }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                currentOnPlayerError(error)
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    DisposableEffect(lifecycleOwner, player, shouldPlay) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (shouldPlay) player?.play()
                Lifecycle.Event.ON_STOP -> player?.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player, shouldPlay) {
        player?.playWhenReady = shouldPlay
        if (shouldPlay) player?.play() else player?.pause()
    }
    return player
}

/** Shared rendering surface and tap-gesture handling for every video viewer. */
@Composable
fun SharedVideoSurface(
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    onTap: () -> Unit = {},
    onDoubleTap: () -> Unit = {}
) {
    AndroidView(
        modifier = modifier.pointerInput(player, onTap, onDoubleTap) {
            detectTapGestures(
                onTap = { onTap() },
                onDoubleTap = { onDoubleTap() }
            )
        },
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                this.player = player
            }
        },
        update = { view -> view.player = player }
    )
}
