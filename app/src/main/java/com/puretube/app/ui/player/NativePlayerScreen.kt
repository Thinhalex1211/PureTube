package com.puretube.app.ui.player

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.puretube.app.R
import com.puretube.app.data.extractor.CommentsUiState
import com.puretube.app.data.extractor.InitialVideoPreview
import com.puretube.app.data.extractor.RelatedVideoItem
import com.puretube.app.data.extractor.VideoQualityOption
import com.puretube.app.data.playlist.PlaylistRepository
import com.puretube.app.data.playlist.PlaylistVideoItem
import com.puretube.app.player.AutoplayCountdownState
import com.puretube.app.player.PlaybackProgress
import com.puretube.app.player.PlaybackQueueState
import com.puretube.app.player.PlayerManager
import com.puretube.app.player.PlayerUiState
import com.puretube.app.player.RepeatMode
import com.puretube.app.ui.playlist.AddToPlaylistSheet
import com.puretube.app.ui.playlist.PlaylistThumbnail
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Display state of the Native Media3 player inside [MainActivity].
 */
enum class PlayerDisplayMode {
    HIDDEN,
    EXPANDED,
    MINI
}

enum class SeekDirection {
    BACKWARD,
    FORWARD
}

data class DoubleTapSeekFeedback(
    val direction: SeekDirection,
    val totalSeconds: Int,
    val token: Long
)

/**
 * Stateful host composable connecting [PlayerManager] flows to [NativePlayerContent].
 */
@Composable
fun NativePlayerScreen(
    playerManager: PlayerManager,
    playlistRepository: PlaylistRepository,
    displayMode: PlayerDisplayMode,
    isClosingMini: Boolean,
    isInPipMode: Boolean,
    isLandscape: Boolean,
    isAutoplayEnabled: Boolean,
    youtubeBottomBarHeightDp: Dp,
    onToggleAutoplay: (Boolean) -> Unit,
    onMinimizeToMini: () -> Unit,
    onExpandFromMini: () -> Unit,
    onClosePlayer: () -> Unit,
    onEnterPip: () -> Unit,
    onEnterBackgroundAudioMode: () -> Unit,
    onToggleOrientation: () -> Unit,
    onOpenWebViewFallback: (String) -> Unit,
    onOpenGoogleSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by playerManager.uiState.collectAsStateWithLifecycle()
    val commentsState by playerManager.commentsState.collectAsStateWithLifecycle()
    val queueState by playerManager.queueState.collectAsStateWithLifecycle()
    val autoplayCountdown by playerManager.autoplayCountdown.collectAsStateWithLifecycle()
    val canSkipPrevious by playerManager.canSkipPrevious.collectAsStateWithLifecycle()
    val canSkipNext by playerManager.canSkipNext.collectAsStateWithLifecycle()
    val playlists by playlistRepository.playlists.collectAsStateWithLifecycle()
    val player by playerManager.player.collectAsStateWithLifecycle()

    val isSavedInPlaylist = remember(playlists, uiState.videoId) {
        uiState.videoId.isNotBlank() && playlists.any { pl ->
            pl.items.any { it.videoId == uiState.videoId }
        }
    }

    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var isScrubbing by remember { mutableStateOf(false) }
    var activeSheetPage by rememberSaveable { mutableStateOf<PlayerSheetPage?>(null) }
    var showCommentsSheet by rememberSaveable { mutableStateOf(false) }
    var showAddToPlaylistSheet by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var isDescriptionExpanded by rememberSaveable(uiState.videoId) { mutableStateOf(false) }
    var interactionTick by remember { mutableLongStateOf(0L) }
    var seekFeedback by remember { mutableStateOf<DoubleTapSeekFeedback?>(null) }

    LaunchedEffect(isInPipMode, displayMode) {
        if (isInPipMode || displayMode != PlayerDisplayMode.EXPANDED) {
            activeSheetPage = null
            showCommentsSheet = false
            showAddToPlaylistSheet = false
            showQueueSheet = false
            seekFeedback = null
            isScrubbing = false
        }
        if (displayMode == PlayerDisplayMode.EXPANDED && !isInPipMode) {
            controlsVisible = true
            interactionTick++
        }
    }

    LaunchedEffect(seekFeedback?.token) {
        val current = seekFeedback ?: return@LaunchedEffect
        delay(DOUBLE_TAP_FEEDBACK_MS)
        if (seekFeedback?.token == current.token) {
            seekFeedback = null
        }
    }

    val shouldPollProgress = !isInPipMode &&
        !isClosingMini &&
        !uiState.isLoadingStreams &&
        uiState.errorMessage == null &&
        ((displayMode == PlayerDisplayMode.EXPANDED && controlsVisible) ||
            displayMode == PlayerDisplayMode.MINI)

    DisposableEffect(shouldPollProgress) {
        playerManager.setProgressUpdatesEnabled(shouldPollProgress)
        onDispose {
            playerManager.setProgressUpdatesEnabled(false)
        }
    }

    LaunchedEffect(
        displayMode,
        controlsVisible,
        isScrubbing,
        uiState.isPlaying,
        activeSheetPage,
        showCommentsSheet,
        showAddToPlaylistSheet,
        showQueueSheet,
        autoplayCountdown,
        isInPipMode,
        interactionTick
    ) {
        if (displayMode == PlayerDisplayMode.EXPANDED &&
            controlsVisible &&
            !isScrubbing &&
            uiState.isPlaying &&
            activeSheetPage == null &&
            !showCommentsSheet &&
            !showAddToPlaylistSheet &&
            !showQueueSheet &&
            autoplayCountdown == null &&
            !isInPipMode
        ) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    val openWebViewFallback: () -> Unit = {
        val targetUrl = uiState.watchUrl.ifBlank {
            if (uiState.videoId.isNotBlank()) {
                "https://m.youtube.com/watch?v=${uiState.videoId}"
            } else {
                "https://m.youtube.com"
            }
        }
        onOpenWebViewFallback(targetUrl)
    }

    val performDoubleTapSeek: (SeekDirection) -> Unit = { direction ->
        if (!uiState.isLoadingStreams && uiState.errorMessage == null) {
            if (direction == SeekDirection.BACKWARD) {
                playerManager.seekBack10s()
            } else {
                playerManager.seekForward10s()
            }
            val prev = seekFeedback
            val nextSeconds = if (prev != null && prev.direction == direction) {
                prev.totalSeconds + SEEK_STEP_SECONDS
            } else {
                SEEK_STEP_SECONDS
            }
            seekFeedback = DoubleTapSeekFeedback(
                direction = direction,
                totalSeconds = nextSeconds,
                token = (prev?.token ?: 0L) + 1L
            )
        }
    }

    NativePlayerContent(
        uiState = uiState,
        commentsState = commentsState,
        queueState = queueState,
        autoplayCountdown = autoplayCountdown,
        canSkipPrevious = canSkipPrevious,
        canSkipNext = canSkipNext,
        isSavedInPlaylist = isSavedInPlaylist,
        progressFlow = playerManager.progress,
        player = player,
        displayMode = displayMode,
        isClosingMini = isClosingMini,
        isInPipMode = isInPipMode,
        isLandscape = isLandscape,
        youtubeBottomBarHeightDp = youtubeBottomBarHeightDp,
        controlsVisible = controlsVisible,
        isScrubbing = isScrubbing,
        isDescriptionExpanded = isDescriptionExpanded,
        doubleTapSeekFeedback = seekFeedback,
        onToggleDescription = { isDescriptionExpanded = !isDescriptionExpanded },
        onToggleControls = {
            controlsVisible = !controlsVisible
            interactionTick++
        },
        onDoubleTapSeek = performDoubleTapSeek,
        onKeepControlsAlive = { interactionTick++ },
        onScrubStateChanged = { scrubbing ->
            isScrubbing = scrubbing
            if (scrubbing) interactionTick++
        },
        onMinimizeToMini = onMinimizeToMini,
        onExpandFromMini = onExpandFromMini,
        onClosePlayer = onClosePlayer,
        onTogglePlayPause = {
            interactionTick++
            playerManager.togglePlayPause()
        },
        onSkipPrevious = {
            interactionTick++
            playerManager.skipToPrevious()
        },
        onSkipNext = {
            interactionTick++
            playerManager.skipToNext(fromAutoEnd = false)
        },
        onCancelAutoplay = playerManager::cancelAutoplayCountdown,
        onPlayAutoplayNow = playerManager::playAutoplayNextNow,
        onToggleShuffle = playerManager::toggleShuffle,
        onCycleRepeat = playerManager::cycleRepeatMode,
        onOpenQueueSheet = { showQueueSheet = true },
        onOpenAddToPlaylist = {
            if (uiState.videoId.isNotBlank() && !uiState.isLoadingStreams) {
                showAddToPlaylistSheet = true
            }
        },
        onSeekTo = { positionMs ->
            interactionTick++
            playerManager.seekTo(positionMs)
        },
        onOpenSpeedSheet = {
            interactionTick++
            activeSheetPage = PlayerSheetPage.SPEED
        },
        onOpenSettingsSheet = {
            interactionTick++
            activeSheetPage = PlayerSheetPage.SETTINGS
        },
        onOpenCommentsSheet = {
            showCommentsSheet = true
        },
        onEnterPip = {
            controlsVisible = false
            onEnterPip()
        },
        onEnterBackgroundAudioMode = {
            controlsVisible = false
            onEnterBackgroundAudioMode()
        },
        onToggleOrientation = {
            interactionTick++
            onToggleOrientation()
        },
        onRetry = playerManager::retryCurrentVideo,
        onOpenWebViewFallback = openWebViewFallback,
        onOpenGoogleSignIn = onOpenGoogleSignIn,
        onSelectRelatedVideo = { related ->
            controlsVisible = true
            seekFeedback = null
            showCommentsSheet = false
            showAddToPlaylistSheet = false
            showQueueSheet = false
            activeSheetPage = null
            interactionTick++
            playerManager.playVideo(
                InitialVideoPreview(
                    videoId = related.videoId,
                    watchUrl = related.watchUrl,
                    title = related.title,
                    uploaderName = related.uploaderName,
                    thumbnailUrl = related.thumbnailUrl,
                    clickedAtElapsedMs = SystemClock.elapsedRealtime()
                )
            )
        },
        modifier = modifier
    )

    val currentSheetPage = activeSheetPage
    if (!isInPipMode && displayMode == PlayerDisplayMode.EXPANDED && currentSheetPage != null) {
        PlayerSettingsSheet(
            initialPage = currentSheetPage,
            qualityOptions = uiState.qualityOptions,
            selectedQuality = uiState.selectedQuality,
            isLiveStream = uiState.isLiveStream,
            isAutoplayEnabled = isAutoplayEnabled,
            currentSpeed = uiState.playbackSpeed,
            currentQualityLabel = qualityChipText(uiState.selectedQuality, uiState.isLiveStream),
            currentSpeedLabel = formatPlaybackSpeed(uiState.playbackSpeed),
            streamSourceLabel = uiState.streamSourceLabel,
            onSelectQuality = playerManager::selectQuality,
            onSelectSpeed = playerManager::setSpeed,
            onToggleAutoplay = { enabled ->
                interactionTick++
                onToggleAutoplay(enabled)
            },
            onSwitchToWebView = {
                activeSheetPage = null
                openWebViewFallback()
            },
            onPageChanged = { interactionTick++ },
            onDismiss = {
                activeSheetPage = null
                interactionTick++
            }
        )
    }

    if (!isInPipMode && displayMode == PlayerDisplayMode.EXPANDED && showAddToPlaylistSheet) {
        val currentItem = PlaylistVideoItem(
            videoId = uiState.videoId,
            title = uiState.title.ifBlank { "Video YouTube" },
            channelName = uiState.uploaderName.ifBlank { "YouTube" },
            thumbnailUrl = uiState.thumbnailUrl
                ?: "https://i.ytimg.com/vi/${uiState.videoId}/hqdefault.jpg",
            durationSeconds = (uiState.durationMs / 1000L).coerceAtLeast(0L)
        )
        AddToPlaylistSheet(
            videoItem = currentItem,
            playlistRepository = playlistRepository,
            onDismiss = { showAddToPlaylistSheet = false }
        )
    }

    if (!isInPipMode && displayMode == PlayerDisplayMode.EXPANDED && showQueueSheet && queueState.isActive) {
        PlaylistQueueBottomSheet(
            queueState = queueState,
            onToggleShuffle = playerManager::toggleShuffle,
            onCycleRepeat = playerManager::cycleRepeatMode,
            onSelectIndex = { index ->
                showQueueSheet = false
                controlsVisible = true
                interactionTick++
                playerManager.jumpToQueueIndex(index)
            },
            onDismiss = { showQueueSheet = false }
        )
    }

    if (!isInPipMode && displayMode == PlayerDisplayMode.EXPANDED && showCommentsSheet) {
        CommentsBottomSheet(
            state = commentsState,
            onRetry = playerManager::retryComments,
            onLoadMore = playerManager::loadMoreComments,
            onToggleReplies = playerManager::toggleCommentReplies,
            onLoadMoreReplies = playerManager::loadMoreCommentReplies,
            onOpenWebViewToComment = {
                showCommentsSheet = false
                openWebViewFallback()
            },
            onDismiss = {
                showCommentsSheet = false
            }
        )
    }
}

/**
 * Presentation composable hosting a single persistent Media3 [PlayerView] across:
 * - Portrait 16:9 expanded layout with downward drag-to-mini gesture
 * - Docked bottom [MiniPlayerBar] with tap or upward drag-to-expand
 * - Landscape fullscreen immersive layout
 * - Clean video-only PiP window
 *
 * Strictly forbids brightness/volume vertical drag gestures; uses `detectTapGestures`
 * for controls toggle / double-tap seek, and `draggable(Orientation.Vertical)` solely
 * for collapsing portrait video to MiniPlayer (or expanding MiniPlayer upward).
 */
@SuppressLint("UnusedBoxWithConstraintsScope")
@OptIn(UnstableApi::class)
@Composable
fun NativePlayerContent(
    uiState: PlayerUiState,
    commentsState: CommentsUiState,
    queueState: PlaybackQueueState,
    autoplayCountdown: AutoplayCountdownState?,
    canSkipPrevious: Boolean,
    canSkipNext: Boolean,
    isSavedInPlaylist: Boolean,
    progressFlow: StateFlow<PlaybackProgress>,
    player: Player?,
    displayMode: PlayerDisplayMode,
    isClosingMini: Boolean,
    isInPipMode: Boolean,
    isLandscape: Boolean,
    youtubeBottomBarHeightDp: Dp,
    controlsVisible: Boolean,
    isScrubbing: Boolean,
    isDescriptionExpanded: Boolean,
    doubleTapSeekFeedback: DoubleTapSeekFeedback?,
    onToggleDescription: () -> Unit,
    onToggleControls: () -> Unit,
    onDoubleTapSeek: (SeekDirection) -> Unit,
    onKeepControlsAlive: () -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    onMinimizeToMini: () -> Unit,
    onExpandFromMini: () -> Unit,
    onClosePlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onCancelAutoplay: () -> Unit,
    onPlayAutoplayNow: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onOpenCommentsSheet: () -> Unit,
    onEnterPip: () -> Unit,
    onEnterBackgroundAudioMode: () -> Unit,
    onToggleOrientation: () -> Unit,
    onRetry: () -> Unit,
    onOpenWebViewFallback: () -> Unit,
    onOpenGoogleSignIn: () -> Unit,
    onSelectRelatedVideo: (RelatedVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    val effectiveFullscreen = isInPipMode ||
        (displayMode == PlayerDisplayMode.EXPANDED && isLandscape)
    val isMiniActive = !effectiveFullscreen && displayMode == PlayerDisplayMode.MINI
    val isPortraitExpanded = !effectiveFullscreen && displayMode == PlayerDisplayMode.EXPANDED

    val expandProgress = remember(displayMode) {
        Animatable(if (isPortraitExpanded) 0f else 1f)
    }
    val miniEnterProgress = remember(displayMode) {
        Animatable(if (isMiniActive) 0f else 1f)
    }
    val miniDismissProgress = remember(displayMode) { Animatable(0f) }
    val expandedDragOffsetY = remember { Animatable(0f) }
    val miniDragOffsetY = remember { Animatable(0f) }

    val miniBarVisibleState = remember(displayMode) { MutableTransitionState(false) }
    LaunchedEffect(isMiniActive, isClosingMini) {
        miniBarVisibleState.targetState = isMiniActive && !isClosingMini
    }

    LaunchedEffect(displayMode, effectiveFullscreen) {
        if (effectiveFullscreen) {
            expandProgress.snapTo(1f)
            miniEnterProgress.snapTo(1f)
            miniDismissProgress.snapTo(0f)
            expandedDragOffsetY.snapTo(0f)
            miniDragOffsetY.snapTo(0f)
            return@LaunchedEffect
        }
        if (isPortraitExpanded) {
            expandedDragOffsetY.snapTo(0f)
            if (expandProgress.value < 1f) {
                expandProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                )
            }
        } else if (isMiniActive) {
            miniDragOffsetY.snapTo(0f)
            if (miniEnterProgress.value < 1f) {
                miniEnterProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                )
            }
        } else {
            expandedDragOffsetY.snapTo(0f)
            miniDragOffsetY.snapTo(0f)
        }
    }

    LaunchedEffect(isClosingMini, isMiniActive) {
        if (isMiniActive && isClosingMini) {
            miniDismissProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
            )
        } else if (!isClosingMini) {
            miniDismissProgress.snapTo(0f)
        }
    }

    var gestureVideoBoxWidthPx by remember { mutableIntStateOf(0) }

    val animatedBottomBarDpState = animateDpAsState(
        targetValue = if (isMiniActive) youtubeBottomBarHeightDp else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "mini_bottom_bar_offset"
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val statusBarTopPx = WindowInsets.statusBars.getTop(density)
        val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
        val screenWidthPx = constraints.maxWidth
        val screenHeightPx = constraints.maxHeight

        val portraitVideoHeightPx = (screenWidthPx * 9f / 16f).roundToInt()
        val miniVideoWidthPx = with(density) { MINI_VIDEO_WIDTH.roundToPx() }
        val miniVideoHeightPx = with(density) { MINI_BAR_HEIGHT.roundToPx() }
        val miniProgressHeightPx = with(density) { MINI_PROGRESS_HEIGHT.roundToPx() }
        val miniDividerHeightPx = with(density) { MINI_DIVIDER_HEIGHT.roundToPx() }
        val miniBarTotalPx = miniProgressHeightPx + miniVideoHeightPx + miniDividerHeightPx

        val collapseDistanceThresholdPx = with(density) { COLLAPSE_DRAG_THRESHOLD_DP.toPx() }
        val collapseFlingVelocityPx = with(density) { COLLAPSE_FLING_VELOCITY_DP.toPx() }
        val minFlingDragPx = with(density) { 18.dp.toPx() }
        val dragHideControlsThresholdPx = with(density) { 8.dp.toPx() }
        val maxExpandedDragPx = (screenHeightPx - statusBarTopPx - miniVideoHeightPx - navBarBottomPx)
            .toFloat()
            .coerceAtLeast(collapseDistanceThresholdPx * 1.5f)

        val miniExpandThresholdPx = with(density) { 44.dp.toPx() }
        val miniExpandVelocityPx = with(density) { 600.dp.toPx() }
        val maxMiniLiftPx = with(density) { 110.dp.toPx() }

        val collapseRangePx = with(density) { 260.dp.toPx() }.coerceAtLeast(1f)
        val expandEntranceTravelPx = (screenHeightPx * 0.42f)
            .coerceAtLeast(with(density) { 220.dp.toPx() })
        val miniSlideHideDistancePx = (miniBarTotalPx + navBarBottomPx + with(density) { 56.dp.toPx() })

        val isActivelyDraggedDown by remember(isPortraitExpanded, dragHideControlsThresholdPx) {
            derivedStateOf {
                isPortraitExpanded && expandedDragOffsetY.value > dragHideControlsThresholdPx
            }
        }
        val needsExpandTransform by remember(isPortraitExpanded) {
            derivedStateOf {
                isPortraitExpanded &&
                    (expandProgress.value < 0.999f || expandedDragOffsetY.value > 0.5f)
            }
        }
        val needsMiniTransform by remember(isMiniActive) {
            derivedStateOf {
                isMiniActive && (
                    miniEnterProgress.value < 0.999f ||
                        miniDismissProgress.value > 0.001f ||
                        kotlin.math.abs(miniDragOffsetY.value) > 0.5f
                    )
            }
        }
        val isMiniDragging by remember(isMiniActive) {
            derivedStateOf {
                isMiniActive && kotlin.math.abs(miniDragOffsetY.value) > 0.5f
            }
        }

        val expandedDraggableState = rememberDraggableState { delta ->
            coroutineScope.launch {
                val next = (expandedDragOffsetY.value + delta).coerceIn(0f, maxExpandedDragPx)
                expandedDragOffsetY.snapTo(next)
            }
        }

        val miniDraggableState = rememberDraggableState { delta ->
            coroutineScope.launch {
                val next = (miniDragOffsetY.value + delta).coerceIn(-maxMiniLiftPx, 0f)
                miniDragOffsetY.snapTo(next)
            }
        }

        val handleExpandedDragStop: suspend (Float) -> Unit = { velocity ->
            val distance = expandedDragOffsetY.value
            val shouldCollapse = distance >= collapseDistanceThresholdPx ||
                (velocity >= collapseFlingVelocityPx && distance > minFlingDragPx)
            if (shouldCollapse) {
                expandedDragOffsetY.snapTo(0f)
                onMinimizeToMini()
            } else if (distance > 0f) {
                expandedDragOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }

        val handleMiniDragStop: suspend (Float) -> Unit = { velocity ->
            val lifted = -miniDragOffsetY.value
            val shouldExpand = lifted >= miniExpandThresholdPx ||
                (velocity <= -miniExpandVelocityPx && lifted > minFlingDragPx)
            if (shouldExpand) {
                miniDragOffsetY.snapTo(0f)
                onExpandFromMini()
            } else if (lifted > 0f) {
                miniDragOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }

        // Layer 1: Background & Portrait details sheet behind the video slot
        if (effectiveFullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
        } else if (isPortraitExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (needsExpandTransform) {
                            Modifier.graphicsLayer {
                                val dragFade = (1f - (expandedDragOffsetY.value / collapseRangePx) * 0.45f)
                                    .coerceIn(0.45f, 1f)
                                alpha = (expandProgress.value * dragFade).coerceIn(0f, 1f)
                            }
                        } else {
                            Modifier
                        }
                    )
                    .background(PlayerSurfaceBackground)
            )

            if (statusBarTopPx > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { statusBarTopPx.toDp() })
                        .then(
                            if (needsExpandTransform) {
                                Modifier.graphicsLayer {
                                    val dragFade = (1f - (expandedDragOffsetY.value / collapseRangePx) * 0.6f)
                                        .coerceIn(0.3f, 1f)
                                    alpha = (expandProgress.value * dragFade).coerceIn(0f, 1f)
                                }
                            } else {
                                Modifier
                            }
                        )
                        .background(Color.Black)
                )
            }

            val detailsHeightPx = (screenHeightPx - statusBarTopPx - portraitVideoHeightPx)
                .coerceAtLeast(0)

            if (detailsHeightPx > 0) {
                PortraitVideoDetailsSection(
                    uiState = uiState,
                    commentsState = commentsState,
                    queueState = queueState,
                    isSavedInPlaylist = isSavedInPlaylist,
                    isDescriptionExpanded = isDescriptionExpanded,
                    onToggleDescription = onToggleDescription,
                    onOpenAddToPlaylist = onOpenAddToPlaylist,
                    onOpenCommentsSheet = onOpenCommentsSheet,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onOpenQueueSheet = onOpenQueueSheet,
                    onSelectRelatedVideo = onSelectRelatedVideo,
                    modifier = Modifier
                        .offset { IntOffset(0, statusBarTopPx + portraitVideoHeightPx) }
                        .fillMaxWidth()
                        .height(with(density) { detailsHeightPx.toDp() })
                        .then(
                            if (needsExpandTransform) {
                                Modifier.graphicsLayer {
                                    val entranceOffset = (1f - expandProgress.value) * expandEntranceTravelPx
                                    translationY = entranceOffset + expandedDragOffsetY.value
                                    val dragAlpha = (1f - (expandedDragOffsetY.value / collapseRangePx) * 1.45f)
                                        .coerceIn(0f, 1f)
                                    alpha = (expandProgress.value * dragAlpha).coerceIn(0f, 1f)
                                }
                            } else {
                                Modifier
                            }
                        )
                )
            }
        }

        // Layer 2: MiniPlayerBar docked smoothly above YouTube's bottom navigation bar
        if (isMiniActive) {
            Box(
                modifier = Modifier
                    .offset {
                        val bottomPx = navBarBottomPx + animatedBottomBarDpState.value.roundToPx()
                        IntOffset(0, (screenHeightPx - bottomPx - miniBarTotalPx).coerceAtLeast(0))
                    }
                    .then(
                        if (isMiniDragging) {
                            Modifier.graphicsLayer { translationY = miniDragOffsetY.value }
                        } else {
                            Modifier
                        }
                    )
                    .fillMaxWidth()
            ) {
                AnimatedVisibility(
                    visibleState = miniBarVisibleState,
                    enter = slideInVertically(
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    ) { it } + fadeIn(animationSpec = tween(durationMillis = 180)),
                    exit = slideOutVertically(
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                    ) { it } + fadeOut(animationSpec = tween(durationMillis = 160))
                ) {
                    MiniPlayerBar(
                        uiState = uiState,
                        progressFlow = progressFlow,
                        isInteractive = !isClosingMini,
                        miniDragState = miniDraggableState,
                        onDragStopped = { velocity ->
                            coroutineScope.launch { handleMiniDragStop(velocity) }
                        },
                        onExpand = onExpandFromMini,
                        onTogglePlayPause = onTogglePlayPause,
                        onClose = onClosePlayer,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Layer 3: Single persistent Media3 PlayerView slot across Expanded, Mini, Landscape, and PiP
        // Zero alpha and zero leftover graphicsLayer when settled so SurfaceView never flickers.
        val slotWidthPx: Int
        val slotHeightPx: Int

        when {
            effectiveFullscreen -> {
                slotWidthPx = screenWidthPx
                slotHeightPx = screenHeightPx
            }
            isMiniActive -> {
                slotWidthPx = miniVideoWidthPx
                slotHeightPx = miniVideoHeightPx
            }
            else -> {
                slotWidthPx = screenWidthPx
                slotHeightPx = portraitVideoHeightPx
            }
        }

        val showThumbnailCover = !isMiniActive &&
            uiState.errorMessage == null &&
            autoplayCountdown == null &&
            (uiState.isLoadingStreams || !uiState.hasRenderedFirstFrame)

        val showInteractiveControls = !isInPipMode &&
            !isMiniActive &&
            !showThumbnailCover &&
            controlsVisible &&
            !isActivelyDraggedDown &&
            uiState.errorMessage == null &&
            autoplayCountdown == null

        Box(
            modifier = Modifier
                .then(
                    when {
                        effectiveFullscreen -> Modifier
                        isMiniActive -> Modifier.offset {
                            val bottomPx = navBarBottomPx + animatedBottomBarDpState.value.roundToPx()
                            IntOffset(
                                0,
                                (screenHeightPx - bottomPx - miniDividerHeightPx - miniVideoHeightPx)
                                    .coerceAtLeast(0)
                            )
                        }
                        statusBarTopPx != 0 -> Modifier.offset { IntOffset(0, statusBarTopPx) }
                        else -> Modifier
                    }
                )
                .then(
                    when {
                        needsExpandTransform -> Modifier.graphicsLayer {
                            val entranceOffset = (1f - expandProgress.value) * expandEntranceTravelPx
                            translationY = entranceOffset + expandedDragOffsetY.value
                        }
                        needsMiniTransform -> Modifier.graphicsLayer {
                            val slideOffset =
                                ((1f - miniEnterProgress.value) + miniDismissProgress.value) *
                                    miniSlideHideDistancePx
                            translationY = miniDragOffsetY.value + slideOffset
                        }
                        else -> Modifier
                    }
                )
                .size(
                    width = with(density) { slotWidthPx.toDp() },
                    height = with(density) { slotHeightPx.toDp() }
                )
                .then(if (!isMiniActive) Modifier.background(Color.Black) else Modifier)
                .draggable(
                    state = expandedDraggableState,
                    orientation = Orientation.Vertical,
                    enabled = isPortraitExpanded && !isScrubbing,
                    onDragStopped = { velocity ->
                        coroutineScope.launch { handleExpandedDragStop(velocity) }
                    }
                )
        ) {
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

            // MiniPlayer video thumbnail interaction overlay (tap or upward drag to expand)
            if (isMiniActive) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .draggable(
                            state = miniDraggableState,
                            orientation = Orientation.Vertical,
                            enabled = !isClosingMini,
                            onDragStopped = { velocity ->
                                coroutineScope.launch { handleMiniDragStop(velocity) }
                            }
                        )
                        .clickable(
                            enabled = !isClosingMini,
                            role = Role.Button,
                            onClick = onExpandFromMini
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (uiState.isLoadingStreams) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    } else if (uiState.errorMessage != null) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = PlayerAccentRed,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Tap & double-tap gesture surface inside Expanded / Fullscreen (NO brightness/volume gestures)
            if (!isInPipMode && !isMiniActive) {
                val latestSeekFeedback by rememberUpdatedState(doubleTapSeekFeedback)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { gestureVideoBoxWidthPx = it.width }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val activeFeedback = latestSeekFeedback
                                    val width = gestureVideoBoxWidthPx
                                    if (activeFeedback != null && width > 0) {
                                        val tappedSameZone = when (activeFeedback.direction) {
                                            SeekDirection.BACKWARD -> offset.x < width * 0.4f
                                            SeekDirection.FORWARD -> offset.x > width * 0.6f
                                        }
                                        if (tappedSameZone) {
                                            onDoubleTapSeek(activeFeedback.direction)
                                            return@detectTapGestures
                                        }
                                    }
                                    onToggleControls()
                                },
                                onDoubleTap = { offset ->
                                    val width = gestureVideoBoxWidthPx
                                    if (width <= 0) return@detectTapGestures
                                    when {
                                        offset.x < width * 0.4f ->
                                            onDoubleTapSeek(SeekDirection.BACKWARD)
                                        offset.x > width * 0.6f ->
                                            onDoubleTapSeek(SeekDirection.FORWARD)
                                    }
                                }
                            )
                        }
                )
            }

            if (!isInPipMode && !isMiniActive) {
                DoubleTapSeekVisualOverlay(
                    feedback = doubleTapSeekFeedback,
                    modifier = Modifier.fillMaxSize()
                )
            }

            AnimatedVisibility(
                visible = showInteractiveControls,
                enter = fadeIn(
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                ),
                exit = fadeOut(
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                YouTubeControlsOverlay(
                    uiState = uiState,
                    progressFlow = progressFlow,
                    isFullscreen = isLandscape,
                    isScrubbing = isScrubbing,
                    canSkipPrevious = canSkipPrevious,
                    canSkipNext = canSkipNext,
                    onKeepControlsAlive = onKeepControlsAlive,
                    onScrubStateChanged = onScrubStateChanged,
                    onTopLeftAction = if (isLandscape) onToggleOrientation else onMinimizeToMini,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipPrevious = onSkipPrevious,
                    onSkipNext = onSkipNext,
                    onSeekTo = onSeekTo,
                    onOpenSpeedSheet = onOpenSpeedSheet,
                    onOpenSettingsSheet = onOpenSettingsSheet,
                    onEnterPip = onEnterPip,
                    onEnterBackgroundAudioMode = onEnterBackgroundAudioMode,
                    onToggleOrientation = onToggleOrientation
                )
            }

            AnimatedVisibility(
                visible = !isInPipMode && !isMiniActive && autoplayCountdown != null,
                enter = fadeIn(tween(durationMillis = 180)),
                exit = fadeOut(tween(durationMillis = 160)),
                modifier = Modifier.fillMaxSize()
            ) {
                autoplayCountdown?.let { countdown ->
                    AutoplayCountdownOverlay(
                        countdown = countdown,
                        isFullscreen = isLandscape,
                        onCancel = onCancelAutoplay,
                        onPlayNow = onPlayAutoplayNow
                    )
                }
            }

            AnimatedVisibility(
                visible = showThumbnailCover,
                enter = EnterTransition.None,
                exit = fadeOut(
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                ThumbnailLoadingCover(
                    thumbnailUrl = uiState.thumbnailUrl,
                    title = uiState.title,
                    isFullscreen = isLandscape,
                    isInPipMode = isInPipMode,
                    onBack = if (isLandscape) onToggleOrientation else onMinimizeToMini
                )
            }

            if (!isInPipMode && !isMiniActive && uiState.errorMessage != null) {
                CompactVideoErrorOverlay(
                    message = uiState.errorMessage,
                    diagnosticDetail = uiState.diagnosticDetail,
                    isFullscreen = isLandscape,
                    canFallbackToWebView = uiState.canFallbackToWebView,
                    showGoogleSignInHint = uiState.showGoogleSignInHint,
                    onRetry = onRetry,
                    onOpenWebViewFallback = onOpenWebViewFallback,
                    onOpenGoogleSignIn = onOpenGoogleSignIn,
                    onBack = if (isLandscape) onToggleOrientation else onMinimizeToMini
                )
            }
        }
    }
}

@Composable
private fun YouTubeControlsOverlay(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    isFullscreen: Boolean,
    isScrubbing: Boolean,
    canSkipPrevious: Boolean,
    canSkipNext: Boolean,
    onKeepControlsAlive: () -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    onTopLeftAction: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onEnterPip: () -> Unit,
    onEnterBackgroundAudioMode: () -> Unit,
    onToggleOrientation: () -> Unit
) {
    val overlayModifier = if (isFullscreen) {
        Modifier
            .fillMaxSize()
            .background(YouTubeOverlayScrimBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    } else {
        Modifier
            .fillMaxSize()
            .background(YouTubeOverlayScrimBrush)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    }

    Box(modifier = overlayModifier) {
        val topLeftInteraction = remember { MutableInteractionSource() }
        val headphonesInteraction = remember { MutableInteractionSource() }
        val speedInteraction = remember { MutableInteractionSource() }
        val pipInteraction = remember { MutableInteractionSource() }
        val settingsInteraction = remember { MutableInteractionSource() }
        val playInteraction = remember { MutableInteractionSource() }

        // Top Bar: Down arrow left (+ Title/Channel in Fullscreen), Headphones / Speed / PiP / Settings right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onTopLeftAction,
                interactionSource = topLeftInteraction,
                modifier = Modifier
                    .size(48.dp)
                    .pressScale(topLeftInteraction)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (isFullscreen) {
                        "Thoát toàn màn hình"
                    } else {
                        "Thu nhỏ thành trình phát mini"
                    },
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }

            if (isFullscreen) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = uiState.title.ifBlank { "Neyako YT" },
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
                            color = Color.White.copy(alpha = 0.80f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            IconButton(
                onClick = onEnterBackgroundAudioMode,
                interactionSource = headphonesInteraction,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(headphonesInteraction)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = "Nghe âm thanh nền",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            // Transparent compact 1x-8x speed button
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                    .pressScale(speedInteraction)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = speedInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenSpeedSheet
                    )
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = formatPlaybackSpeed(uiState.playbackSpeed),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.65f),
                            offset = Offset(0f, 1f),
                            blurRadius = 4f
                        )
                    ),
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            IconButton(
                onClick = onEnterPip,
                interactionSource = pipInteraction,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(pipInteraction)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureInPictureAlt,
                    contentDescription = "Hình trong hình (PiP)",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = onOpenSettingsSheet,
                interactionSource = settingsInteraction,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(settingsInteraction)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Cài đặt video",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Center row: compact Previous / Play-Pause / Next spaced comfortably away from double-tap outer edges
        val prevInteraction = remember { MutableInteractionSource() }
        val nextInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onSkipPrevious,
                enabled = canSkipPrevious,
                interactionSource = prevInteraction,
                color = Color.Black.copy(alpha = if (canSkipPrevious) 0.42f else 0.18f),
                contentColor = Color.White.copy(alpha = if (canSkipPrevious) 1f else 0.35f),
                shape = CircleShape,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(prevInteraction)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Bài trước",
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Surface(
                onClick = onTogglePlayPause,
                interactionSource = playInteraction,
                color = Color.Black.copy(alpha = 0.45f),
                contentColor = Color.White,
                shape = CircleShape,
                modifier = Modifier
                    .size(56.dp)
                    .pressScale(playInteraction)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    PlayPauseAnimatedIcon(
                        isPlaying = uiState.isPlaying,
                        isBuffering = uiState.isBuffering,
                        iconSize = 32.dp,
                        spinnerSize = 26.dp,
                        spinnerStrokeWidth = 2.5.dp
                    )
                }
            }

            Surface(
                onClick = onSkipNext,
                enabled = canSkipNext,
                interactionSource = nextInteraction,
                color = Color.Black.copy(alpha = if (canSkipNext) 0.42f else 0.18f),
                contentColor = Color.White.copy(alpha = if (canSkipNext) 1f else 0.35f),
                shape = CircleShape,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(nextInteraction)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Bài tiếp theo",
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }

        // Bottom timestamp + single Fullscreen toggle + thin YouTube SeekBar hugging bottom edge
        PlayerProgressSection(
            progressFlow = progressFlow,
            isLiveStream = uiState.isLiveStream,
            isFullscreen = isFullscreen,
            isScrubbing = isScrubbing,
            onKeepControlsAlive = onKeepControlsAlive,
            onScrubStateChanged = onScrubStateChanged,
            onSeekTo = onSeekTo,
            onToggleOrientation = onToggleOrientation,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        )
    }
}

/**
 * Isolated timeline & custom Canvas YouTube SeekBar so periodic position ticks
 * only recompose this lightweight section instead of the entire player tree.
 */
@Composable
private fun PlayerProgressSection(
    progressFlow: StateFlow<PlaybackProgress>,
    isLiveStream: Boolean,
    isFullscreen: Boolean,
    isScrubbing: Boolean,
    onKeepControlsAlive: () -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleOrientation: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress by progressFlow.collectAsStateWithLifecycle()
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    val totalDurationMs = progress.durationMs.coerceAtLeast(0L)
    val rawPositionMs = if (isScrubbing) scrubPositionMs else progress.positionMs
    val displayedPositionMs = if (totalDurationMs > 0L) {
        rawPositionMs.coerceIn(0L, totalDurationMs)
    } else {
        rawPositionMs.coerceAtLeast(0L)
    }
    val bufferedFraction = if (totalDurationMs > 0L) {
        (progress.bufferedPositionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val playedFraction = if (totalDurationMs > 0L) {
        (displayedPositionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isLiveStream && totalDurationMs <= 0L) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(YouTubeSeekRed)
                    )
                    Text(
                        text = "TRỰC TIẾP",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            } else {
                Text(
                    text = "${formatDurationMs(displayedPositionMs)} / ${formatDurationMs(totalDurationMs)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.7f),
                            offset = Offset(0f, 1f),
                            blurRadius = 3f
                        )
                    ),
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
            }

            val fullscreenInteraction = remember { MutableInteractionSource() }
            IconButton(
                onClick = onToggleOrientation,
                interactionSource = fullscreenInteraction,
                modifier = Modifier
                    .size(44.dp)
                    .pressScale(fullscreenInteraction)
            ) {
                Icon(
                    imageVector = if (isFullscreen) {
                        Icons.Rounded.FullscreenExit
                    } else {
                        Icons.Rounded.Fullscreen
                    },
                    contentDescription = if (isFullscreen) "Thu nhỏ" else "Toàn màn hình",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        YouTubeSeekBar(
            playedFraction = playedFraction,
            bufferedFraction = bufferedFraction,
            totalDurationMs = totalDurationMs,
            isScrubbing = isScrubbing,
            onScrubStart = { positionMs ->
                scrubPositionMs = positionMs
                onScrubStateChanged(true)
            },
            onScrubMove = { positionMs ->
                scrubPositionMs = positionMs
                onKeepControlsAlive()
            },
            onScrubEnd = { finalPositionMs ->
                onSeekTo(finalPositionMs)
                onScrubStateChanged(false)
            },
            onScrubCancel = {
                onScrubStateChanged(false)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
        )
    }
}

@Composable
private fun YouTubeSeekBar(
    playedFraction: Float,
    bufferedFraction: Float,
    totalDurationMs: Long,
    isScrubbing: Boolean,
    onScrubStart: (Long) -> Unit,
    onScrubMove: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val trackHeightState = animateDpAsState(
        targetValue = if (isScrubbing) 5.dp else 3.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "seekbar_track_height"
    )
    val thumbDiameterState = animateDpAsState(
        targetValue = if (isScrubbing) 15.dp else 10.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "seekbar_thumb_diameter"
    )

    val latestScrubStart by rememberUpdatedState(onScrubStart)
    val latestScrubMove by rememberUpdatedState(onScrubMove)
    val latestScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestScrubCancel by rememberUpdatedState(onScrubCancel)
    val latestDurationMs by rememberUpdatedState(totalDurationMs)

    Canvas(
        modifier = modifier
            .height(32.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = playedFraction.coerceIn(0f, 1f),
                    range = 0f..1f
                )
            }
            .pointerInput(Unit) {
                val horizontalInsetPx = 8.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val durationMs = latestDurationMs
                    if (durationMs <= 0L) return@awaitEachGesture
                    down.consume()
                    var completed = false
                    var latestPosMs = positionMsForX(
                        x = down.position.x,
                        width = size.width.toFloat(),
                        durationMs = durationMs,
                        insetPx = horizontalInsetPx
                    )
                    try {
                        latestScrubStart(latestPosMs)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                completed = true
                                break
                            }
                            change.consume()
                            val currentDurationMs = latestDurationMs.coerceAtLeast(1L)
                            latestPosMs = positionMsForX(
                                x = change.position.x,
                                width = size.width.toFloat(),
                                durationMs = currentDurationMs,
                                insetPx = horizontalInsetPx
                            )
                            latestScrubMove(latestPosMs)
                        }
                    } finally {
                        if (completed) {
                            latestScrubEnd(latestPosMs)
                        } else {
                            latestScrubCancel()
                        }
                    }
                }
            }
    ) {
        val horizontalInset = 8.dp.toPx()
        val trackWidth = (size.width - horizontalInset * 2f).coerceAtLeast(1f)
        val trackH = trackHeightState.value.toPx()
        val thumbRadius = thumbDiameterState.value.toPx() / 2f
        val centerY = (size.height - 9.dp.toPx()).coerceAtLeast(8.dp.toPx())
        val trackTop = centerY - trackH / 2f
        val radius = CornerRadius(trackH / 2f, trackH / 2f)

        // Background track
        drawRoundRect(
            color = Color.White.copy(alpha = 0.28f),
            topLeft = Offset(horizontalInset, trackTop),
            size = Size(trackWidth, trackH),
            cornerRadius = radius
        )

        // Buffered progress track
        val clampedBuffered = bufferedFraction.coerceIn(0f, 1f)
        if (clampedBuffered > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.54f),
                topLeft = Offset(horizontalInset, trackTop),
                size = Size(trackWidth * clampedBuffered, trackH),
                cornerRadius = radius
            )
        }

        // Played YouTube Red track + thumb dot
        val clampedPlayed = playedFraction.coerceIn(0f, 1f)
        val playedWidth = trackWidth * clampedPlayed
        if (playedWidth > 0f) {
            drawRoundRect(
                color = YouTubeSeekRed,
                topLeft = Offset(horizontalInset, trackTop),
                size = Size(playedWidth, trackH),
                cornerRadius = radius
            )
        }

        if (totalDurationMs > 0L) {
            drawCircle(
                color = YouTubeSeekRed,
                radius = thumbRadius,
                center = Offset(horizontalInset + playedWidth, centerY)
            )
        }
    }
}

/**
 * Compact YouTube-style MiniPlayer bar anchored at the bottom above system navigation bar.
 * Leaves the left 114.dp x 64.dp thumbnail region transparent so the persistent [PlayerView]
 * (`SurfaceView`) shows cleanly without any opaque surface obstructing it.
 */
@Composable
private fun MiniPlayerBar(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    isInteractive: Boolean,
    miniDragState: androidx.compose.foundation.gestures.DraggableState,
    onDragStopped: (Float) -> Unit,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        MiniPlayerProgressTrack(
            progressFlow = progressFlow,
            isLoadingStreams = uiState.isLoadingStreams
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MINI_BAR_HEIGHT),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left 114.dp x 64.dp space kept transparent for single shared PlayerView in Layer 3
            Spacer(modifier = Modifier.width(MINI_VIDEO_WIDTH))

            // Center title/channel + right Play/Pause & Close buttons
            val miniPlayInteraction = remember { MutableInteractionSource() }
            val miniCloseInteraction = remember { MutableInteractionSource() }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MiniPlayerSurfaceColor)
                    .draggable(
                        state = miniDragState,
                        orientation = Orientation.Vertical,
                        enabled = isInteractive,
                        onDragStopped = { velocity -> onDragStopped(velocity) }
                    )
                    .clickable(
                        enabled = isInteractive,
                        role = Role.Button,
                        onClick = onExpand
                    )
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = uiState.title.ifBlank { "Đang tải video..." },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (uiState.uploaderName.isNotBlank()) {
                        Text(
                            text = uiState.uploaderName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedMetadataColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onTogglePlayPause,
                    enabled = isInteractive,
                    interactionSource = miniPlayInteraction,
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(miniPlayInteraction)
                ) {
                    PlayPauseAnimatedIcon(
                        isPlaying = uiState.isPlaying,
                        isBuffering = uiState.isLoadingStreams,
                        iconSize = 26.dp,
                        spinnerSize = 20.dp,
                        spinnerStrokeWidth = 2.dp
                    )
                }

                IconButton(
                    onClick = onClose,
                    enabled = isInteractive,
                    interactionSource = miniCloseInteraction,
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(miniCloseInteraction)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Đóng trình phát",
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = MINI_DIVIDER_HEIGHT,
            color = Color.White.copy(alpha = 0.08f)
        )
    }
}

@Composable
private fun MiniPlayerProgressTrack(
    progressFlow: StateFlow<PlaybackProgress>,
    isLoadingStreams: Boolean
) {
    if (isLoadingStreams) {
        LinearProgressIndicator(
            color = YouTubeSeekRed,
            trackColor = Color.White.copy(alpha = 0.16f),
            modifier = Modifier
                .fillMaxWidth()
                .height(MINI_PROGRESS_HEIGHT)
        )
        return
    }

    val progress by progressFlow.collectAsStateWithLifecycle()
    val duration = progress.durationMs.coerceAtLeast(0L)
    val clampedPos = if (duration > 0L) progress.positionMs.coerceIn(0L, duration) else 0L
    val fraction = if (duration > 0L) {
        (clampedPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(MINI_PROGRESS_HEIGHT)
            .background(Color.White.copy(alpha = 0.18f))
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(YouTubeSeekRed)
            )
        }
    }
}

@Composable
private fun DoubleTapSeekVisualOverlay(
    feedback: DoubleTapSeekFeedback?,
    modifier: Modifier = Modifier
) {
    var renderedFeedback by remember { mutableStateOf<DoubleTapSeekFeedback?>(null) }
    if (feedback != null) {
        renderedFeedback = feedback
    }

    Box(modifier = modifier) {
        DoubleTapSeekHalfRipple(
            visible = feedback?.direction == SeekDirection.BACKWARD,
            isForward = false,
            totalSeconds = renderedFeedback?.takeIf { it.direction == SeekDirection.BACKWARD }
                ?.totalSeconds ?: SEEK_STEP_SECONDS,
            token = renderedFeedback?.takeIf { it.direction == SeekDirection.BACKWARD }
                ?.token ?: 0L,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.46f)
                .fillMaxHeight()
        )

        DoubleTapSeekHalfRipple(
            visible = feedback?.direction == SeekDirection.FORWARD,
            isForward = true,
            totalSeconds = renderedFeedback?.takeIf { it.direction == SeekDirection.FORWARD }
                ?.totalSeconds ?: SEEK_STEP_SECONDS,
            token = renderedFeedback?.takeIf { it.direction == SeekDirection.FORWARD }
                ?.token ?: 0L,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.46f)
                .fillMaxHeight()
        )
    }
}

@Composable
private fun DoubleTapSeekHalfRipple(
    visible: Boolean,
    isForward: Boolean,
    totalSeconds: Int,
    token: Long,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 120)),
        exit = fadeOut(animationSpec = tween(durationMillis = 240)),
        modifier = modifier
    ) {
        var activeArrowStep by remember { mutableIntStateOf(0) }
        val arcExpand = remember { Animatable(0.82f) }
        val labelScale = remember { Animatable(1f) }

        LaunchedEffect(token) {
            arcExpand.snapTo(0.82f)
            arcExpand.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
            )
        }

        LaunchedEffect(token) {
            labelScale.snapTo(1.22f)
            labelScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }

        LaunchedEffect(token, isForward) {
            activeArrowStep = 0
            while (true) {
                delay(125L)
                activeArrowStep = (activeArrowStep + 1) % 3
            }
        }

        val clipShape = if (isForward) {
            RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50)
        } else {
            RoundedCornerShape(topEndPercent = 50, bottomEndPercent = 50)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(clipShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val progress = arcExpand.value
                val edgeCenterX = if (isForward) size.width * 1.08f else -size.width * 0.08f
                val centerY = size.height * 0.5f
                val maxRadius = maxOf(size.width, size.height * 0.72f) * (0.88f + 0.16f * progress)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.24f),
                            Color.White.copy(alpha = 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(edgeCenterX, centerY),
                        radius = maxRadius
                    ),
                    radius = maxRadius,
                    center = Offset(edgeCenterX, centerY)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy((-10).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (i in 0 until 3) {
                        val highlighted = if (isForward) {
                            i == activeArrowStep
                        } else {
                            (2 - i) == activeArrowStep
                        }
                        val arrowAlphaState = animateFloatAsState(
                            targetValue = if (highlighted) 1.0f else 0.30f,
                            animationSpec = tween(durationMillis = 100),
                            label = "seek_arrow_alpha_$i"
                        )
                        Icon(
                            imageVector = if (isForward) {
                                Icons.Rounded.ChevronRight
                            } else {
                                Icons.Rounded.ChevronLeft
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier
                                .size(26.dp)
                                .graphicsLayer { alpha = arrowAlphaState.value }
                        )
                    }
                }

                Text(
                    text = if (isForward) "+$totalSeconds giây" else "-$totalSeconds giây",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.graphicsLayer {
                        val s = labelScale.value
                        scaleX = s
                        scaleY = s
                    }
                )
            }
        }
    }
}

@Composable
private fun PortraitVideoDetailsSection(
    uiState: PlayerUiState,
    commentsState: CommentsUiState,
    queueState: PlaybackQueueState,
    isSavedInPlaylist: Boolean,
    isDescriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenCommentsSheet: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onSelectRelatedVideo: (RelatedVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.videoId) {
        if (uiState.videoId.isNotBlank() &&
            (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        ) {
            listState.animateScrollToItem(0)
        }
    }

    val latestStateSnapshot by rememberUpdatedState(uiState)

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = modifier
            .background(PlayerSurfaceBackground)
            .navigationBarsPadding()
    ) {
        item(key = "video_overview") {
            Crossfade(
                targetState = uiState.videoId,
                animationSpec = tween(durationMillis = 200),
                label = "video_info_crossfade"
            ) { targetVideoId ->
                val stateCache = remember(targetVideoId) {
                    object {
                        var snapshot: PlayerUiState = latestStateSnapshot
                    }
                }
                val state = if (targetVideoId == latestStateSnapshot.videoId) {
                    stateCache.snapshot = latestStateSnapshot
                    latestStateSnapshot
                } else {
                    stateCache.snapshot
                }
                val isInitialMetaSkeleton = state.isLoadingStreams &&
                    (state.title.isBlank() || state.title == "Đang tải video...") &&
                    state.uploaderName.isBlank()

                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isInitialMetaSkeleton) {
                        VideoHeaderLoadingSkeleton()
                        ChannelBarLoadingSkeleton()
                    } else {
                        val chevronRotationState = animateFloatAsState(
                            targetValue = if (isDescriptionExpanded) 180f else 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "description_chevron_rotation"
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize(
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                                .clickable(onClick = onToggleDescription)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = state.title.ifBlank { "Đang tải video..." },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = if (isDescriptionExpanded) Int.MAX_VALUE else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = if (isDescriptionExpanded) {
                                        "Thu gọn mô tả"
                                    } else {
                                        "Xem mô tả"
                                    },
                                    tint = MutedMetadataColor,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer { rotationZ = chevronRotationState.value }
                                )
                            }

                            val metadataLine = buildVideoMetaLine(
                                viewCount = state.viewCount,
                                uploadDateText = state.uploadDateText,
                                qualityLabel = state.selectedQuality?.label,
                                expanded = isDescriptionExpanded
                            )
                            if (metadataLine.isNotBlank()) {
                                Text(
                                    text = metadataLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedMetadataColor
                                )
                            }

                            AnimatedVisibility(
                                visible = isDescriptionExpanded,
                                enter = fadeIn(tween(durationMillis = 180)),
                                exit = fadeOut(tween(durationMillis = 120))
                            ) {
                                Surface(
                                    color = CardSurfaceColor,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                ) {
                                    Text(
                                        text = state.description.ifBlank { "Video này không có mô tả." },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.86f),
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }

                        if (state.uploaderName.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ChannelAvatar(
                                    avatarUrl = state.uploaderAvatarUrl,
                                    uploaderName = state.uploaderName
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.uploaderName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subText = formatSubscriberCount(state.uploaderSubscriberCount)
                                    if (subText.isNotBlank()) {
                                        Text(
                                            text = subText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MutedMetadataColor
                                        )
                                    }
                                }
                                Surface(
                                    onClick = onOpenAddToPlaylist,
                                    color = if (isSavedInPlaylist) {
                                        PlayerAccentRed.copy(alpha = 0.22f)
                                    } else {
                                        ActionChipBackground
                                    },
                                    contentColor = Color.White,
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSavedInPlaylist) {
                                                Icons.AutoMirrored.Rounded.PlaylistAddCheck
                                            } else {
                                                Icons.AutoMirrored.Rounded.PlaylistAdd
                                            },
                                            contentDescription = null,
                                            tint = if (isSavedInPlaylist) PlayerAccentRed else Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = if (isSavedInPlaylist) "Đã lưu" else "Lưu",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "comments_preview") {
            CommentsPreviewCard(
                commentsState = commentsState,
                isStreamLoading = uiState.isLoadingStreams,
                onClick = onOpenCommentsSheet,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }

        if (queueState.isActive) {
            item(key = "playlist_queue_card") {
                PlaylistQueueCard(
                    queueState = queueState,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onClick = onOpenQueueSheet,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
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
                RelatedVideosLoadingSkeleton(count = 3)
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
private fun CommentsPreviewCard(
    commentsState: CommentsUiState,
    isStreamLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = CardSurfaceColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Bình luận",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    if (commentsState.commentsCount >= 0 && !commentsState.isCommentsDisabled) {
                        Text(
                            text = formatCommentsCount(commentsState.commentsCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedMetadataColor
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Mở danh sách bình luận",
                    tint = MutedMetadataColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            when {
                commentsState.isCommentsDisabled -> {
                    Text(
                        text = "Tính năng bình luận đã tắt đối với video này.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedMetadataColor
                    )
                }

                commentsState.isLoadingInitial ||
                    (isStreamLoading && commentsState.comments.isEmpty()) -> {
                    CommentsPreviewLoadingSkeleton()
                }

                commentsState.comments.isNotEmpty() -> {
                    val topComment = commentsState.comments.first()
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CommentAvatar(
                            avatarUrl = topComment.authorAvatarUrl,
                            authorName = topComment.authorName,
                            size = 24.dp
                        )
                        Text(
                            text = topComment.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                commentsState.errorMessage != null -> {
                    Text(
                        text = "Không thể tải bình luận • Chạm để thử lại",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedMetadataColor
                    )
                }

                else -> {
                    Text(
                        text = "Chưa có bình luận nào",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedMetadataColor
                    )
                }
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
        val context = LocalContext.current
        val density = LocalDensity.current
        val sizePx = with(density) { 38.dp.roundToPx() }.coerceAtLeast(1)
        val imageRequest = remember(avatarUrl, sizePx, context) {
            ImageRequest.Builder(context)
                .data(avatarUrl)
                .size(sizePx, sizePx)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = imageRequest,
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
            val context = LocalContext.current
            val density = LocalDensity.current
            val widthPx = with(density) { 148.dp.roundToPx() }.coerceAtLeast(1)
            val heightPx = with(density) { 83.dp.roundToPx() }.coerceAtLeast(1)
            val imageRequest = remember(item.thumbnailUrl, widthPx, heightPx, context) {
                ImageRequest.Builder(context)
                    .data(item.thumbnailUrl)
                    .size(widthPx, heightPx)
                    .precision(Precision.INEXACT)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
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
private fun ThumbnailLoadingCover(
    thumbnailUrl: String?,
    title: String,
    isFullscreen: Boolean,
    isInPipMode: Boolean,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlayerSurfaceBackground)
    ) {
        if (!thumbnailUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val imageRequest = remember(thumbnailUrl, context) {
                ImageRequest.Builder(context)
                    .data(thumbnailUrl)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = title.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f))
        )

        if (!isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isFullscreen) {
                            Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .align(Alignment.TopStart)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = if (isFullscreen) "Thoát toàn màn hình" else "Thu nhỏ",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactVideoErrorOverlay(
    message: String,
    diagnosticDetail: String?,
    isFullscreen: Boolean,
    canFallbackToWebView: Boolean,
    showGoogleSignInHint: Boolean,
    onRetry: () -> Unit,
    onOpenWebViewFallback: () -> Unit,
    onOpenGoogleSignIn: () -> Unit,
    onBack: () -> Unit
) {
    var expandDiagnostic by remember(diagnosticDetail) { mutableStateOf(false) }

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
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (isFullscreen) "Thoát toàn màn hình" else "Thu nhỏ",
                tint = Color.White,
                modifier = Modifier.size(28.dp)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = PlayerAccentRed,
                modifier = Modifier.size(26.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.94f),
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            if (showGoogleSignInHint) {
                Text(
                    text = "Đăng nhập tài khoản Google trong app hoặc đổi mạng Wi-Fi/5G để khắc phục.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedMetadataColor,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(text = "Thử lại")
                }

                if (canFallbackToWebView) {
                    FilledTonalButton(
                        onClick = onOpenWebViewFallback,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White.copy(alpha = 0.14f),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Text(text = "WebView dự phòng")
                    }
                }
            }
            if (showGoogleSignInHint) {
                TextButton(
                    onClick = onOpenGoogleSignIn,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 34.dp)
                ) {
                    Text(
                        text = "Đăng nhập Google",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF60A5FA)
                    )
                }
            }
            if (!diagnosticDetail.isNullOrBlank()) {
                Text(
                    text = diagnosticDetail,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = Color.White.copy(alpha = 0.56f),
                    textAlign = TextAlign.Center,
                    maxLines = if (expandDiagnostic) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { expandDiagnostic = !expandDiagnostic }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun AutoplayCountdownOverlay(
    countdown: AutoplayCountdownState,
    isFullscreen: Boolean,
    onCancel: () -> Unit,
    onPlayNow: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.84f))
            .then(if (isFullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Tiếp theo trong ${countdown.remainingSeconds} giây...",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.92f)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(0.92f)
            ) {
                PlaylistThumbnail(
                    thumbnailUrl = countdown.nextVideo.thumbnailUrl,
                    durationSeconds = countdown.nextVideo.durationSeconds,
                    modifier = Modifier
                        .width(if (isFullscreen) 136.dp else 108.dp)
                        .aspectRatio(16f / 9f)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = countdown.nextVideo.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = countdown.nextVideo.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedMetadataColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color.White.copy(alpha = 0.16f),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.heightIn(min = 42.dp)
                ) {
                    Text(text = "Hủy")
                }
                Button(
                    onClick = onPlayNow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlayerAccentRed,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.heightIn(min = 42.dp)
                ) {
                    Text(text = "Phát ngay")
                }
            }
        }
    }
}

@Composable
private fun PlaylistQueueCard(
    queueState: PlaybackQueueState,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = CardSurfaceColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = null,
                tint = PlayerAccentRed,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = queueState.playlistName.ifBlank { "Danh sách phát" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${queueState.currentIndex + 1} / ${queueState.queueItems.size} • Chạm để xem hàng đợi",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MutedMetadataColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onToggleShuffle,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Trộn bài",
                    tint = if (queueState.isShuffleEnabled) PlayerAccentRed else MutedMetadataColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onCycleRepeat,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (queueState.repeatMode == RepeatMode.ONE) {
                        Icons.Rounded.RepeatOne
                    } else {
                        Icons.Rounded.Repeat
                    },
                    contentDescription = when (queueState.repeatMode) {
                        RepeatMode.OFF -> "Lặp lại: Tắt"
                        RepeatMode.ALL -> "Lặp lại: Danh sách"
                        RepeatMode.ONE -> "Lặp lại: 1 bài"
                    },
                    tint = if (queueState.repeatMode != RepeatMode.OFF) {
                        PlayerAccentRed
                    } else {
                        MutedMetadataColor
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistQueueBottomSheet(
    queueState: PlaybackQueueState,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = queueState.currentIndex.coerceAtLeast(0)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF18181E),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.78f)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = queueState.playlistName.ifBlank { "Hàng đợi phát" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${queueState.currentIndex + 1} / ${queueState.queueItems.size} video",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MutedMetadataColor
                    )
                }
                IconButton(
                    onClick = onToggleShuffle,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Trộn bài",
                        tint = if (queueState.isShuffleEnabled) PlayerAccentRed else MutedMetadataColor
                    )
                }
                IconButton(
                    onClick = onCycleRepeat,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = if (queueState.repeatMode == RepeatMode.ONE) {
                            Icons.Rounded.RepeatOne
                        } else {
                            Icons.Rounded.Repeat
                        },
                        contentDescription = "Chế độ lặp lại",
                        tint = if (queueState.repeatMode != RepeatMode.OFF) {
                            PlayerAccentRed
                        } else {
                            MutedMetadataColor
                        }
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Đóng hàng đợi",
                        tint = Color.White
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                itemsIndexed(
                    items = queueState.queueItems,
                    key = { index, item -> "${item.videoId}_$index" }
                ) { index, item ->
                    val isCurrent = index == queueState.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isCurrent) PlayerAccentRed.copy(alpha = 0.14f) else Color.Transparent
                            )
                            .clickable(role = Role.Button) { onSelectIndex(index) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier.width(22.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isCurrent) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Đang phát",
                                    tint = PlayerAccentRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = MutedMetadataColor
                                )
                            }
                        }
                        PlaylistThumbnail(
                            thumbnailUrl = item.thumbnailUrl,
                            durationSeconds = item.durationSeconds,
                            modifier = Modifier
                                .width(104.dp)
                                .aspectRatio(16f / 9f)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.90f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.channelName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedMetadataColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayPauseAnimatedIcon(
    isPlaying: Boolean,
    isBuffering: Boolean,
    iconSize: Dp,
    spinnerSize: Dp,
    spinnerStrokeWidth: Dp
) {
    AnimatedContent(
        targetState = Pair(isBuffering, isPlaying),
        transitionSpec = {
            (fadeIn(tween(durationMillis = 140)) +
                scaleIn(initialScale = 0.8f, animationSpec = tween(durationMillis = 140)))
                .togetherWith(
                    fadeOut(tween(durationMillis = 140)) +
                        scaleOut(targetScale = 0.8f, animationSpec = tween(durationMillis = 140))
                )
        },
        label = "play_pause_glyph_transition"
    ) { (buffering, playing) ->
        if (buffering) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = spinnerStrokeWidth,
                modifier = Modifier.size(spinnerSize)
            )
        } else {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Tạm dừng" else "Phát",
                tint = Color.White,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.88f
): Modifier {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "button_press_scale"
    )
    return graphicsLayer {
        val s = scaleState.value
        scaleX = s
        scaleY = s
    }
}

private fun positionMsForX(
    x: Float,
    width: Float,
    durationMs: Long,
    insetPx: Float
): Long {
    val usable = (width - insetPx * 2f).coerceAtLeast(1f)
    val fraction = ((x - insetPx) / usable).coerceIn(0f, 1f)
    return (durationMs * fraction).toLong().coerceIn(0L, durationMs)
}

private fun qualityChipText(selected: VideoQualityOption?, isLiveStream: Boolean): String {
    return when {
        selected != null -> selected.label.substringBefore(" (")
        isLiveStream -> "Trực tiếp"
        else -> "Tự động"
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
        if (!qualityLabel.isNullOrBlank()) add(qualityLabel.substringBefore(" ("))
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
private const val DOUBLE_TAP_FEEDBACK_MS = 700L
private const val SEEK_STEP_SECONDS = 10
private val COLLAPSE_DRAG_THRESHOLD_DP = 90.dp
private val COLLAPSE_FLING_VELOCITY_DP = 750.dp
private val MINI_VIDEO_WIDTH = 114.dp
private val MINI_BAR_HEIGHT = 64.dp
private val MINI_PROGRESS_HEIGHT = 2.dp
private val MINI_DIVIDER_HEIGHT = 1.dp
private val YouTubeSeekRed = Color(0xFFFF0000)
private val PlayerAccentRed = Color(0xFFFF3B30)
private val PlayerSurfaceBackground = Color(0xFF0F0F13)
private val MiniPlayerSurfaceColor = Color(0xFF181818)
private val CardSurfaceColor = Color(0xFF1A1A22)
private val ActionChipBackground = Color(0xFF1E1E27)
private val MutedMetadataColor = Color(0xFFB8B8C2)
private val YouTubeOverlayScrimBrush = Brush.verticalGradient(
    0.0f to Color.Black.copy(alpha = 0.62f),
    0.26f to Color.Transparent,
    0.72f to Color.Transparent,
    1.0f to Color.Black.copy(alpha = 0.78f)
)
