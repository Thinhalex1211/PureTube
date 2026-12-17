package com.puretube.app.ui.player

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.puretube.app.R
import com.puretube.app.data.extractor.RelatedVideoItem
import com.puretube.app.data.extractor.VideoQualityOption
import com.puretube.app.player.PlaybackProgress
import com.puretube.app.player.PlayerManager
import com.puretube.app.player.PlayerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Stateful host composable connecting [PlayerManager] flows to [NativePlayerContent].
 */
@Composable
fun NativePlayerScreen(
    playerManager: PlayerManager,
    isInPipMode: Boolean,
    isLandscape: Boolean,
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleOrientation: () -> Unit,
    onOpenWebViewFallback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by playerManager.uiState.collectAsStateWithLifecycle()
    val player by playerManager.player.collectAsStateWithLifecycle()

    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var showSpeedSheet by rememberSaveable { mutableStateOf(false) }
    var showQualitySheet by rememberSaveable { mutableStateOf(false) }
    var isDescriptionExpanded by rememberSaveable(uiState.videoId) { mutableStateOf(false) }
    var interactionTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            showSpeedSheet = false
            showQualitySheet = false
        }
    }

    // Only poll playback progress while controls overlay is actively visible
    val shouldPollProgress = !isInPipMode &&
        controlsVisible &&
        !uiState.isLoadingStreams &&
        uiState.errorMessage == null

    DisposableEffect(shouldPollProgress) {
        playerManager.setProgressUpdatesEnabled(shouldPollProgress)
        onDispose {
            playerManager.setProgressUpdatesEnabled(false)
        }
    }

    // Auto-hide controls after ~3 seconds while playing
    LaunchedEffect(
        controlsVisible,
        uiState.isPlaying,
        showSpeedSheet,
        showQualitySheet,
        isInPipMode,
        interactionTick
    ) {
        if (controlsVisible &&
            uiState.isPlaying &&
            !showSpeedSheet &&
            !showQualitySheet &&
            !isInPipMode
        ) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    NativePlayerContent(
        uiState = uiState,
        progressFlow = playerManager.progress,
        player = player,
        isInPipMode = isInPipMode,
        isLandscape = isLandscape,
        controlsVisible = controlsVisible,
        isDescriptionExpanded = isDescriptionExpanded,
        onToggleDescription = { isDescriptionExpanded = !isDescriptionExpanded },
        onToggleControls = {
            controlsVisible = !controlsVisible
            interactionTick++
        },
        onKeepControlsAlive = { interactionTick++ },
        onBack = onBack,
        onTogglePlayPause = {
            interactionTick++
            playerManager.togglePlayPause()
        },
        onSeekBack10s = {
            interactionTick++
            playerManager.seekBack10s()
        },
        onSeekForward10s = {
            interactionTick++
            playerManager.seekForward10s()
        },
        onSeekTo = { positionMs ->
            interactionTick++
            playerManager.seekTo(positionMs)
        },
        onOpenSpeedSheet = {
            interactionTick++
            showSpeedSheet = true
        },
        onOpenQualitySheet = {
            interactionTick++
            showQualitySheet = true
        },
        onEnterPip = {
            controlsVisible = false
            onEnterPip()
        },
        onToggleOrientation = {
            interactionTick++
            onToggleOrientation()
        },
        onRetry = playerManager::retryCurrentVideo,
        onOpenWebViewFallback = {
            val targetUrl = uiState.watchUrl.ifBlank {
                if (uiState.videoId.isNotBlank()) {
                    "https://m.youtube.com/watch?v=${uiState.videoId}"
                } else {
                    "https://m.youtube.com"
                }
            }
            onOpenWebViewFallback(targetUrl)
        },
        onSelectRelatedVideo = { related ->
            controlsVisible = true
            interactionTick++
            playerManager.playVideo(related.videoId)
        },
        modifier = modifier
    )

    if (!isInPipMode && showSpeedSheet) {
        SpeedSelectorSheet(
            currentSpeed = uiState.playbackSpeed,
            onSelectSpeed = playerManager::setSpeed,
            onDismiss = {
                showSpeedSheet = false
                interactionTick++
            }
        )
    }

    if (!isInPipMode && showQualitySheet) {
        QualitySelectorSheet(
            options = uiState.qualityOptions,
            selectedOption = uiState.selectedQuality,
            isLiveStream = uiState.isLiveStream,
            onSelectQuality = playerManager::selectQuality,
            onDismiss = {
                showQualitySheet = false
                interactionTick++
            }
        )
    }
}

/**
 * Presentation composable supporting:
 * - Portrait 16:9 pinned player with scrollable metadata, quick-action chips, and related videos
 * - Landscape fullscreen immersive player
 * - Clean video-only PiP window
 *
 * Uses a single persistent [PlayerView] (`SurfaceView`, `useController = false`) across mode
 * transitions to avoid surface teardown flicker. Vertical swipe gestures are never attached.
 */
@OptIn(UnstableApi::class)
@Composable
fun NativePlayerContent(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    player: Player?,
    isInPipMode: Boolean,
    isLandscape: Boolean,
    controlsVisible: Boolean,
    isDescriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onToggleControls: () -> Unit,
    onKeepControlsAlive: () -> Unit,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBack10s: () -> Unit,
    onSeekForward10s: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleOrientation: () -> Unit,
    onRetry: () -> Unit,
    onOpenWebViewFallback: () -> Unit,
    onSelectRelatedVideo: (RelatedVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val isFullScreenContainer = isInPipMode || isLandscape
    val showInteractiveControls = !isInPipMode &&
        controlsVisible &&
        !uiState.isLoadingStreams &&
        uiState.errorMessage == null

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (isFullScreenContainer) Color.Black else PlayerSurfaceBackground)
    ) {
        val videoContainerModifier = if (isFullScreenContainer) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .statusBarsPadding()
                .aspectRatio(16f / 9f)
        }

        Box(modifier = videoContainerModifier) {
            AndroidView(
                factory = { context ->
                    (LayoutInflater.from(context).inflate(
                        R.layout.puretube_player_view,
                        null,
                        false
                    ) as PlayerView).apply {
                        useController = false
                        keepScreenOn = true
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) {
                        view.player = player
                    }
                    val shouldKeepOn = uiState.isPlaying || uiState.isBuffering
                    if (view.keepScreenOn != shouldKeepOn) {
                        view.keepScreenOn = shouldKeepOn
                    }
                },
                onRelease = { view ->
                    view.player = null
                },
                modifier = Modifier.fillMaxSize()
            )

            // Tap-only surface to toggle controls (NO vertical swipe gestures for brightness/volume)
            if (!isInPipMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { onToggleControls() })
                        }
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showInteractiveControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                if (isLandscape) {
                    FullscreenControlsOverlay(
                        uiState = uiState,
                        progressFlow = progressFlow,
                        onKeepControlsAlive = onKeepControlsAlive,
                        onExitFullscreen = onToggleOrientation,
                        onTogglePlayPause = onTogglePlayPause,
                        onSeekBack10s = onSeekBack10s,
                        onSeekForward10s = onSeekForward10s,
                        onSeekTo = onSeekTo,
                        onOpenSpeedSheet = onOpenSpeedSheet,
                        onOpenQualitySheet = onOpenQualitySheet,
                        onEnterPip = onEnterPip,
                        onOpenWebViewFallback = onOpenWebViewFallback
                    )
                } else {
                    PortraitInFrameControlsOverlay(
                        uiState = uiState,
                        progressFlow = progressFlow,
                        onKeepControlsAlive = onKeepControlsAlive,
                        onMinimize = onBack,
                        onTogglePlayPause = onTogglePlayPause,
                        onSeekBack10s = onSeekBack10s,
                        onSeekForward10s = onSeekForward10s,
                        onSeekTo = onSeekTo,
                        onEnterFullscreen = onToggleOrientation,
                        onEnterPip = onEnterPip,
                        onOpenWebViewFallback = onOpenWebViewFallback
                    )
                }
            }

            if (!isInPipMode && uiState.isLoadingStreams) {
                CompactVideoLoadingOverlay(
                    isFullscreen = isLandscape,
                    onBack = if (isLandscape) onToggleOrientation else onBack
                )
            }

            if (!isInPipMode && uiState.errorMessage != null) {
                CompactVideoErrorOverlay(
                    message = uiState.errorMessage,
                    isFullscreen = isLandscape,
                    canFallbackToWebView = uiState.canFallbackToWebView,
                    onRetry = onRetry,
                    onOpenWebViewFallback = onOpenWebViewFallback,
                    onBack = if (isLandscape) onToggleOrientation else onBack
                )
            }
        }

        if (!isFullScreenContainer) {
            PortraitVideoDetailsSection(
                uiState = uiState,
                isDescriptionExpanded = isDescriptionExpanded,
                onToggleDescription = onToggleDescription,
                onOpenSpeedSheet = onOpenSpeedSheet,
                onOpenQualitySheet = onOpenQualitySheet,
                onEnterPip = onEnterPip,
                onOpenWebViewFallback = onOpenWebViewFallback,
                onSelectRelatedVideo = onSelectRelatedVideo,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PortraitInFrameControlsOverlay(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    onKeepControlsAlive: () -> Unit,
    onMinimize: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBack10s: () -> Unit,
    onSeekForward10s: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onEnterFullscreen: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenWebViewFallback: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.72f),
                    0.35f to Color.Black.copy(alpha = 0.24f),
                    0.65f to Color.Black.copy(alpha = 0.24f),
                    1.0f to Color.Black.copy(alpha = 0.82f)
                )
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top row strictly inside 16:9 frame
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onMinimize,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Thu gọn về trình duyệt",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(
                    onClick = onOpenWebViewFallback,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = "Chế độ dự phòng WebView",
                        tint = Color.White
                    )
                }
                IconButton(
                    onClick = onEnterPip,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = "Chế độ hình trong hình (PiP)",
                        tint = Color.White
                    )
                }
            }
        }

        // Center transport inside 16:9 frame
        Row(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            FilledTonalIconButton(
                onClick = onSeekBack10s,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = InFrameButtonBg,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Replay10,
                    contentDescription = "Tua lùi 10 giây",
                    modifier = Modifier.size(26.dp)
                )
            }

            FilledIconButton(
                onClick = onTogglePlayPause,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = PlayerAccentRed,
                    contentColor = Color.White
                ),
                shape = CircleShape,
                modifier = Modifier.size(56.dp)
            ) {
                if (uiState.isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(26.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (uiState.isPlaying) {
                            Icons.Rounded.Pause
                        } else {
                            Icons.Rounded.PlayArrow
                        },
                        contentDescription = if (uiState.isPlaying) "Tạm dừng" else "Phát",
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            FilledTonalIconButton(
                onClick = onSeekForward10s,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = InFrameButtonBg,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Forward10,
                    contentDescription = "Tua tới 10 giây",
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        // Bottom timeline + Fullscreen toggle strictly inside 16:9 frame
        PlayerProgressSection(
            progressFlow = progressFlow,
            isLiveStream = uiState.isLiveStream,
            onKeepControlsAlive = onKeepControlsAlive,
            onSeekTo = onSeekTo,
            trailingAction = {
                IconButton(
                    onClick = onEnterFullscreen,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = "Toàn màn hình",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun FullscreenControlsOverlay(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    onKeepControlsAlive: () -> Unit,
    onExitFullscreen: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBack10s: () -> Unit,
    onSeekForward10s: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenWebViewFallback: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.80f),
                    0.30f to Color.Black.copy(alpha = 0.28f),
                    0.70f to Color.Black.copy(alpha = 0.28f),
                    1.0f to Color.Black.copy(alpha = 0.86f)
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = onExitFullscreen,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ControlButtonContainer,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FullscreenExit,
                    contentDescription = "Thoát toàn màn hình"
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = uiState.title.ifBlank { "PureTube" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (uiState.uploaderName.isNotBlank()) {
                    Text(
                        text = uiState.uploaderName,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            FilledTonalButton(
                onClick = onOpenWebViewFallback,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = ControlButtonContainer,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "WebView",
                    style = MaterialTheme.typography.labelLarge
                )
            }

            FilledTonalIconButton(
                onClick = onEnterPip,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ControlButtonContainer,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureInPictureAlt,
                    contentDescription = "Chế độ hình trong hình (PiP)"
                )
            }
        }

        // Center Transport Controls
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            FilledTonalIconButton(
                onClick = onSeekBack10s,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ControlButtonContainer,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Replay10,
                    contentDescription = "Tua lùi 10 giây",
                    modifier = Modifier.size(28.dp)
                )
            }

            FilledIconButton(
                onClick = onTogglePlayPause,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = PlayerAccentRed,
                    contentColor = Color.White
                ),
                shape = CircleShape,
                modifier = Modifier.size(68.dp)
            ) {
                if (uiState.isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(30.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (uiState.isPlaying) {
                            Icons.Rounded.Pause
                        } else {
                            Icons.Rounded.PlayArrow
                        },
                        contentDescription = if (uiState.isPlaying) "Tạm dừng" else "Phát",
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            FilledTonalIconButton(
                onClick = onSeekForward10s,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ControlButtonContainer,
                    contentColor = Color.White
                ),
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Forward10,
                    contentDescription = "Tua tới 10 giây",
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Bottom Timeline & Fullscreen Action Chips
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        ) {
            PlayerProgressSection(
                progressFlow = progressFlow,
                isLiveStream = uiState.isLiveStream,
                onKeepControlsAlive = onKeepControlsAlive,
                onSeekTo = onSeekTo,
                trailingAction = {
                    uiState.selectedQuality?.let { quality ->
                        Text(
                            text = quality.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.80f),
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenSpeedSheet,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ControlButtonContainer,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = formatPlaybackSpeed(uiState.playbackSpeed),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = onOpenQualitySheet,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ControlButtonContainer,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = qualityChipText(uiState.selectedQuality, uiState.isLiveStream),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                FilledTonalButton(
                    onClick = onExitFullscreen,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ControlButtonContainer,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FullscreenExit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Thu nhỏ",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * Isolated timeline & buffered track composable so periodic position ticks
 * only recompose this lightweight section instead of the entire player tree.
 */
@Composable
private fun PlayerProgressSection(
    progressFlow: StateFlow<PlaybackProgress>,
    isLiveStream: Boolean,
    onKeepControlsAlive: () -> Unit,
    onSeekTo: (Long) -> Unit,
    trailingAction: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress by progressFlow.collectAsStateWithLifecycle()

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    val displayedPositionMs = if (isScrubbing) scrubPositionMs else progress.positionMs
    val totalDurationMs = progress.durationMs.coerceAtLeast(0L)
    val bufferedFraction = if (totalDurationMs > 0L) {
        (progress.bufferedPositionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isLiveStream && totalDurationMs <= 0L) {
                Surface(
                    color = PlayerAccentRed.copy(alpha = 0.25f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "TRỰC TIẾP",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            } else {
                Text(
                    text = "${formatDurationMs(displayedPositionMs)} / ${formatDurationMs(totalDurationMs)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum"
                    ),
                    color = Color.White
                )
            }

            trailingAction()
        }

        val sliderMax = totalDurationMs.coerceAtLeast(1L).toFloat()
        val sliderValue = displayedPositionMs
            .coerceIn(0L, totalDurationMs.coerceAtLeast(1L))
            .toFloat()

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterStart
        ) {
            // Unbuffered + buffered background tracks underneath transparent Slider inactive track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.26f))
            ) {
                if (bufferedFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(bufferedFraction)
                            .height(3.dp)
                            .background(Color.White.copy(alpha = 0.54f))
                    )
                }
            }

            Slider(
                value = sliderValue,
                onValueChange = { rawValue ->
                    isScrubbing = true
                    scrubPositionMs = rawValue.toLong()
                    onKeepControlsAlive()
                },
                onValueChangeFinished = {
                    if (isScrubbing) {
                        onSeekTo(scrubPositionMs)
                        isScrubbing = false
                    }
                },
                valueRange = 0f..sliderMax,
                enabled = totalDurationMs > 0L,
                colors = SliderDefaults.colors(
                    thumbColor = PlayerAccentRed,
                    activeTrackColor = PlayerAccentRed,
                    inactiveTrackColor = Color.Transparent,
                    disabledActiveTrackColor = Color.Transparent,
                    disabledInactiveTrackColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
            )
        }
    }
}

@Composable
private fun PortraitVideoDetailsSection(
    uiState: PlayerUiState,
    isDescriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenWebViewFallback: () -> Unit,
    onSelectRelatedVideo: (RelatedVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.videoId) {
        if (uiState.videoId.isNotBlank()) {
            listState.scrollToItem(0)
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = modifier
            .background(PlayerSurfaceBackground)
            .navigationBarsPadding()
    ) {
        item(key = "video_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleDescription)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = uiState.title.ifBlank { "Đang tải video..." },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = if (isDescriptionExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (isDescriptionExpanded) {
                            Icons.Rounded.ExpandLess
                        } else {
                            Icons.Rounded.ExpandMore
                        },
                        contentDescription = if (isDescriptionExpanded) "Thu gọn mô tả" else "Xem mô tả",
                        tint = MutedMetadataColor,
                        modifier = Modifier.size(22.dp)
                    )
                }

                val metadataLine = buildVideoMetaLine(
                    viewCount = uiState.viewCount,
                    uploadDateText = uiState.uploadDateText,
                    qualityLabel = uiState.selectedQuality?.label,
                    expanded = isDescriptionExpanded
                )
                if (metadataLine.isNotBlank()) {
                    Text(
                        text = metadataLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedMetadataColor
                    )
                }

                AnimatedVisibility(visible = isDescriptionExpanded) {
                    Surface(
                        color = CardSurfaceColor,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        Text(
                            text = uiState.description.ifBlank { "Video này không có mô tả." },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.86f),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        if (uiState.uploaderName.isNotBlank()) {
            item(key = "channel_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ChannelAvatar(
                        avatarUrl = uiState.uploaderAvatarUrl,
                        uploaderName = uiState.uploaderName
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.uploaderName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subText = formatSubscriberCount(uiState.uploaderSubscriberCount)
                        if (subText.isNotBlank()) {
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedMetadataColor
                            )
                        }
                    }
                }
            }
        }

        item(key = "quick_actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenSpeedSheet,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ActionChipBackground,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Tốc độ ${formatPlaybackSpeed(uiState.playbackSpeed)}",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = onOpenQualitySheet,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ActionChipBackground,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = qualityChipText(uiState.selectedQuality, uiState.isLiveStream),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = onEnterPip,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ActionChipBackground,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "PiP",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = onOpenWebViewFallback,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ActionChipBackground,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "WebView dự phòng",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        item(key = "related_header") {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                Text(
                    text = "Video đề xuất",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }

        if (uiState.isLoadingStreams && uiState.relatedVideos.isEmpty()) {
            item(key = "related_loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = PlayerAccentRed,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Đang tải video đề xuất...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedMetadataColor
                    )
                }
            }
        } else if (uiState.relatedVideos.isEmpty()) {
            item(key = "related_empty") {
                Text(
                    text = "Không có video đề xuất cho nội dung này.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedMetadataColor,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        } else {
            items(
                items = uiState.relatedVideos,
                key = { it.videoId }
            ) { item ->
                RelatedVideoRow(
                    item = item,
                    onClick = { onSelectRelatedVideo(item) }
                )
            }
        }
    }
}

@Composable
private fun ChannelAvatar(
    avatarUrl: String?,
    uploaderName: String
) {
    if (!avatarUrl.isNullOrBlank()) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = uploaderName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(ActionChipBackground)
        )
    } else {
        val initial = uploaderName.firstOrNull()?.uppercase() ?: "Y"
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(ActionChipBackground),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun RelatedVideoRow(
    item: RelatedVideoItem,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .width(148.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(CardSurfaceColor)
        ) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (item.durationSeconds > 0L) {
                Surface(
                    color = Color.Black.copy(alpha = 0.80f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = formatDurationMs(item.durationSeconds * 1000L),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.uploaderName,
                style = MaterialTheme.typography.bodySmall,
                color = MutedMetadataColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val viewsText = formatCompactViews(item.viewCount)
            if (viewsText.isNotBlank()) {
                Text(
                    text = viewsText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedMetadataColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CompactVideoLoadingOverlay(
    isFullscreen: Boolean,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .then(if (isFullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(8.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(48.dp)
                .align(Alignment.TopStart)
        ) {
            Icon(
                imageVector = if (isFullscreen) {
                    Icons.Rounded.FullscreenExit
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = "Quay lại",
                tint = Color.White
            )
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                color = PlayerAccentRed,
                strokeWidth = 3.dp,
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = "Đang tách luồng phát...",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun CompactVideoErrorOverlay(
    message: String,
    isFullscreen: Boolean,
    canFallbackToWebView: Boolean,
    onRetry: () -> Unit,
    onOpenWebViewFallback: () -> Unit,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.90f))
            .then(if (isFullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(12.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(48.dp)
                .align(Alignment.TopStart)
        ) {
            Icon(
                imageVector = if (isFullscreen) {
                    Icons.Rounded.FullscreenExit
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = "Quay lại",
                tint = Color.White
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = PlayerAccentRed,
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlayerAccentRed,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Thử lại")
                }

                if (canFallbackToWebView) {
                    TextButton(
                        onClick = onOpenWebViewFallback,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = "WebView dự phòng",
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

private fun qualityChipText(selected: VideoQualityOption?, isLiveStream: Boolean): String {
    return when {
        selected != null -> selected.label
        isLiveStream -> "Trực tiếp"
        else -> "Chất lượng"
    }
}

private fun buildVideoMetaLine(
    viewCount: Long,
    uploadDateText: String,
    qualityLabel: String?,
    expanded: Boolean
): String {
    val parts = buildList {
        val views = formatCompactViews(viewCount)
        if (views.isNotBlank()) add(views)
        if (uploadDateText.isNotBlank()) add(uploadDateText)
        if (!qualityLabel.isNullOrBlank()) add(qualityLabel)
        add(if (expanded) "Thu gọn" else "Xem thêm")
    }
    return parts.joinToString(" • ")
}

private fun formatCompactViews(viewCount: Long): String {
    if (viewCount < 0L) return ""
    return when {
        viewCount >= 1_000_000_000L ->
            String.format(Locale.US, "%.1f tỷ lượt xem", viewCount / 1_000_000_000.0)
        viewCount >= 1_000_000L ->
            String.format(Locale.US, "%.1fM lượt xem", viewCount / 1_000_000.0)
        viewCount >= 1_000L ->
            String.format(Locale.US, "%.1fK lượt xem", viewCount / 1_000.0)
        else -> "$viewCount lượt xem"
    }
}

private fun formatSubscriberCount(count: Long): String {
    if (count < 0L) return ""
    return when {
        count >= 1_000_000L ->
            String.format(Locale.US, "%.2fM người đăng ký", count / 1_000_000.0)
        count >= 1_000L ->
            String.format(Locale.US, "%.1fK người đăng ký", count / 1_000.0)
        else -> "$count người đăng ký"
    }
}

private fun formatDurationMs(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private const val CONTROLS_AUTO_HIDE_MS = 3_000L
private val PlayerAccentRed = Color(0xFFFF3B30)
private val PlayerSurfaceBackground = Color(0xFF0F0F13)
private val CardSurfaceColor = Color(0xFF1A1A22)
private val ActionChipBackground = Color(0xFF1E1E27)
private val ControlButtonContainer = Color(0xAA1E1E26)
private val InFrameButtonBg = Color(0x8814141A)
private val MutedMetadataColor = Color(0xFFB8B8C2)
