package com.puretube.app.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.puretube.app.data.extractor.CommentsRepository
import com.puretube.app.data.extractor.CommentsUiState
import com.puretube.app.data.extractor.ExtractedStreamData
import com.puretube.app.data.extractor.InitialVideoPreview
import com.puretube.app.data.extractor.RelatedVideoItem
import com.puretube.app.data.extractor.StreamExtractionState
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.extractor.VideoQualityOption
import com.puretube.app.data.extractor.WatchHistoryTracker
import com.puretube.app.data.extractor.YouTubeAuthHelper
import com.puretube.app.data.playlist.PlaylistVideoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * UI-friendly snapshot of playback metadata and discrete control states.
 *
 * High-frequency timeline fields are intentionally separated into [PlaybackProgress]
 * so Compose trees outside the progress bar do not recompose during playback ticks.
 */
data class PlayerUiState(
    val videoId: String = "",
    val watchUrl: String = "",
    val title: String = "",
    val uploaderName: String = "",
    val uploaderAvatarUrl: String? = null,
    val uploaderSubscriberCount: Long = -1L,
    val thumbnailUrl: String? = null,
    val viewCount: Long = -1L,
    val uploadDateText: String = "",
    val description: String = "",
    val isLoadingStreams: Boolean = false,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val hasRenderedFirstFrame: Boolean = false,
    val isLiveStream: Boolean = false,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val qualityOptions: List<VideoQualityOption> = emptyList(),
    val selectedQuality: VideoQualityOption? = null,
    val relatedVideos: List<RelatedVideoItem> = emptyList(),
    val errorMessage: String? = null,
    val canFallbackToWebView: Boolean = false,
    val isLoginRequiredError: Boolean = false,
    val showGoogleSignInHint: Boolean = false,
    val diagnosticDetail: String? = null,
    val streamSourceLabel: String? = null
)

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

data class AutoplayCountdownState(
    val nextVideo: PlaylistVideoItem,
    val remainingSeconds: Int
)

/**
 * Snapshot of active playlist queue state (local or YouTube playlist).
 */
data class PlaybackQueueState(
    val playlistId: String? = null,
    val playlistName: String = "",
    val isLocalPlaylist: Boolean = false,
    val originalItems: List<PlaylistVideoItem> = emptyList(),
    val queueItems: List<PlaylistVideoItem> = emptyList(),
    val currentIndex: Int = -1,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF
) {
    val isActive: Boolean
        get() = queueItems.isNotEmpty() && currentIndex in queueItems.indices

    val currentItem: PlaylistVideoItem?
        get() = queueItems.getOrNull(currentIndex)

    val hasNext: Boolean
        get() = isActive && (
            currentIndex < queueItems.lastIndex ||
                repeatMode == RepeatMode.ALL ||
                repeatMode == RepeatMode.ONE
            )

    val hasPrevious: Boolean
        get() = isActive && (currentIndex > 0 || repeatMode == RepeatMode.ALL)
}

/**
 * High-frequency playback position snapshot collected strictly inside the timeline UI.
 */
data class PlaybackProgress(
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L
)

/**
 * Coordinates [StreamRepository] extraction and [PlaybackService] control via [MediaController].
 */
class PlayerManager(
    context: Context,
    private val streamRepository: StreamRepository,
    private val commentsRepository: CommentsRepository,
    private val watchHistoryTracker: WatchHistoryTracker? = null,
    initialAutoplayEnabled: Boolean = true,
    private val autoWebViewOnIpBlockProvider: () -> Boolean = { true },
    private val onAutoWebViewFallback: ((videoId: String, watchUrl: String, diagnostic: String) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    val commentsState: StateFlow<CommentsUiState> = commentsRepository.uiState

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    private val _isBackgroundAudioMode = MutableStateFlow(false)
    val isBackgroundAudioMode: StateFlow<Boolean> = _isBackgroundAudioMode.asStateFlow()

    private val _isAutoplayEnabled = MutableStateFlow(initialAutoplayEnabled)
    val isAutoplayEnabled: StateFlow<Boolean> = _isAutoplayEnabled.asStateFlow()

    private val _queueState = MutableStateFlow(PlaybackQueueState())
    val queueState: StateFlow<PlaybackQueueState> = _queueState.asStateFlow()

    private val _autoplayCountdown = MutableStateFlow<AutoplayCountdownState?>(null)
    val autoplayCountdown: StateFlow<AutoplayCountdownState?> = _autoplayCountdown.asStateFlow()

    private val _canSkipPrevious = MutableStateFlow(false)
    val canSkipPrevious: StateFlow<Boolean> = _canSkipPrevious.asStateFlow()

    private val _canSkipNext = MutableStateFlow(false)
    val canSkipNext: StateFlow<Boolean> = _canSkipNext.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var loadJob: Job? = null
    private var commentsDelayJob: Job? = null
    private var relatedFetchJob: Job? = null
    private var progressJob: Job? = null
    private var positionTrackerJob: Job? = null
    private var prefetchJob: Job? = null
    private var firstFrameFallbackJob: Job? = null
    private var countdownJob: Job? = null

    private var currentStreamData: ExtractedStreamData? = null
    private var lastRequestedInput: String = ""
    @Volatile
    private var lastValidVideoId: String = ""
    @Volatile
    private var lastValidPositionMs: Long = 0L
    private var prematureEndRescueAnchorMs: Long = -1L
    private var activeIsHlsPlayback: Boolean = false
    private var hasAttemptedMuxedFallback: Boolean = false
    private var hasAttemptedHlsFallback: Boolean = false
    private var hasRetriedExpiredCache: Boolean = false
    private var hasRetriedBadHttpAlternateClient: Boolean = false
    private var activeLoadedFromCache: Boolean = false
    private var pendingCommentsVideo: Pair<String, String>? = null
    private var pendingRelatedVideoId: String? = null
    private var activeClickAtMs: Long = 0L
    private var activePrepareAtMs: Long = 0L
    private var loadSequenceToken: Long = 0L
    private var loggedStateReadyToken: Long = -1L
    private var loggedFirstFrameToken: Long = -1L
    private var progressUpdatesEnabled: Boolean = false
    private var immediateAdvanceAllowed: Boolean = false
    private var isTransitioningQueueTrack: Boolean = false
    private var lastHandledEndedKey: String = ""
    private val sessionPlayedIds = linkedSetOf<String>()
    private val standaloneBackStack = ArrayDeque<String>()

    private val controllerListener = object : MediaController.Listener {
        override fun onCustomCommand(
            controller: MediaController,
            command: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (command.customAction) {
                PlaybackService.ACTION_ON_SKIP_NEXT -> skipToNext(fromAutoEnd = false)
                PlaybackService.ACTION_ON_SKIP_PREVIOUS -> skipToPrevious()
                PlaybackService.ACTION_ON_FIRST_FRAME -> {
                    val mediaId = args.getString(PlaybackService.EXTRA_MEDIA_ID)
                    if (mediaId.isNullOrBlank() || mediaId == _uiState.value.videoId) {
                        markFirstFrameRendered(source = "service")
                    }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            recordLastValidPosition()
            val activeId = currentStreamData?.videoId ?: _uiState.value.videoId
            val posMs = mediaController?.currentPosition?.coerceAtLeast(0L) ?: lastValidPositionMs
            watchHistoryTracker?.onIsPlayingChanged(activeId, isPlaying, posMs)
            _uiState.update { it.copy(isPlaying = isPlaying) }
            syncProgressSnapshot()
            syncProgressPolling()
            syncPositionTracker()
            schedulePrefetchTimer()
        }

        override fun onRenderedFirstFrame() {
            markFirstFrameRendered(source = "controller")
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = mediaController
            val buffering = playbackState == Player.STATE_BUFFERING
            val duration = resolveDurationMs(ctrl, currentStreamData)

            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) {
                recordLastValidPosition()
            }

            if (playbackState == Player.STATE_READY && ctrl != null) {
                lastHandledEndedKey = ""
                isTransitioningQueueTrack = false
                syncQueueCapabilities()
                val activeData = currentStreamData
                if (activeData != null && !_uiState.value.isLiveStream) {
                    watchHistoryTracker?.onVideoReady(
                        videoId = activeData.videoId,
                        durationMs = duration,
                        preloadedTracking = activeData.playbackTracking,
                        currentPositionMs = ctrl.currentPosition.coerceAtLeast(0L),
                        isPlaying = ctrl.isPlaying
                    )
                }
                val targetSpeed = _uiState.value.playbackSpeed
                if (ctrl.playbackParameters.speed != targetSpeed) {
                    ctrl.playbackParameters = PlaybackParameters(targetSpeed, NORMAL_PITCH)
                }
                if (loggedStateReadyToken != loadSequenceToken && activePrepareAtMs > 0L) {
                    loggedStateReadyToken = loadSequenceToken
                    val readyMs = SystemClock.elapsedRealtime() - activePrepareAtMs
                    Log.d(
                        PERF_TAG,
                        "prepare() -> STATE_READY: ${readyMs}ms | videoId=${_uiState.value.videoId} | cacheHit=$activeLoadedFromCache"
                    )
                }
                if (!_uiState.value.hasRenderedFirstFrame) {
                    val expectedToken = loadSequenceToken
                    firstFrameFallbackJob?.cancel()
                    firstFrameFallbackJob = scope.launch {
                        delay(FIRST_FRAME_READY_FALLBACK_MS)
                        if (loadSequenceToken == expectedToken && !_uiState.value.hasRenderedFirstFrame) {
                            markFirstFrameRendered(source = "ready_fallback")
                        }
                    }
                }
                // Defer comments strictly until after player reaches STATE_READY so 100% of
                // bandwidth and CPU focus on delivering the first frame.
                pendingCommentsVideo?.let { (vId, url) ->
                    pendingCommentsVideo = null
                    scheduleCommentsLoad(vId, url)
                }
                pendingRelatedVideoId?.let { vId ->
                    pendingRelatedVideoId = null
                    scheduleRelatedLoad(vId)
                }
                schedulePrefetchTimer()
            } else if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                prefetchJob?.cancel()
            }

            if (playbackState != Player.STATE_ENDED && _autoplayCountdown.value != null) {
                cancelAutoplayCountdown()
            }

            _uiState.update { state ->
                state.copy(
                    isBuffering = buffering,
                    durationMs = duration
                )
            }
            syncProgressSnapshot()
            syncProgressPolling()
            syncPositionTracker()

            if (playbackState == Player.STATE_ENDED && ctrl != null && !_uiState.value.isLoadingStreams) {
                if (tryRescuePrematureEnded(ctrl, duration)) {
                    return
                }
                handlePlaybackEnded(ctrl)
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            val snapped = SUPPORTED_SPEEDS.minByOrNull { kotlin.math.abs(it - playbackParameters.speed) }
            if (snapped != null && kotlin.math.abs(snapped - playbackParameters.speed) < 0.05f) {
                _uiState.update { it.copy(playbackSpeed = snapped) }
            }
            schedulePrefetchTimer()
        }

        override fun onPlayerError(error: PlaybackException) {
            recordLastValidPosition()
            val data = currentStreamData
            val activeId = data?.videoId ?: _uiState.value.videoId
            val resumePositionMs = resolveResumePositionMs(activeId, mediaController?.currentPosition ?: 0L)
            val httpCode = extractHttpResponseCode(error)
            val isBadHttp = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                httpCode in listOf(403, 404, 410)
            val isNetworkError = isBadHttp ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            val sourceClient = data?.sourceClientName
            val clientTag = currentSourceDiagTag()
            val httpDiag = if (httpCode != null) "HTTP_$httpCode" else error.errorCodeName

            Log.w(PERF_TAG, "onPlayerError videoId=$activeId client=$clientTag code=$httpDiag")
            Log.w(
                PLAYBACK_DIAG_TAG,
                "onPlayerError videoId=$activeId source=$clientTag code=$httpDiag resumePos=${resumePositionMs}ms lastValid=${lastValidPositionMs}ms"
            )

            val selected = _uiState.value.selectedQuality
            val muxedFallback = data?.muxedFallbackOption

            // 1. If DASH video-only fails, try muxed fallback stream once; if HLS fails, try defaultOption once
            if (data != null &&
                selected?.isVideoOnly == true &&
                muxedFallback != null &&
                !hasAttemptedMuxedFallback
            ) {
                hasAttemptedMuxedFallback = true
                val wasPlaying = mediaController?.playWhenReady ?: true
                prepareOptionOnController(
                    data = data,
                    option = muxedFallback,
                    useHls = false,
                    startPositionMs = resumePositionMs,
                    playWhenReady = wasPlaying,
                    resetFirstFrame = false,
                    reason = "onPlayerError($httpDiag)->muxed"
                )
                return
            } else if (data != null &&
                selected == null &&
                data.defaultOption != null &&
                !hasAttemptedMuxedFallback
            ) {
                hasAttemptedMuxedFallback = true
                val wasPlaying = mediaController?.playWhenReady ?: true
                prepareOptionOnController(
                    data = data,
                    option = data.defaultOption,
                    useHls = false,
                    startPositionMs = resumePositionMs,
                    playWhenReady = wasPlaying,
                    resetFirstFrame = false,
                    reason = "onPlayerError($httpDiag)->defaultOption"
                )
                return
            }

            // 2. If HLS manifest is available and untried, try it once (preserving resumePositionMs!)
            val hlsUrl = data?.hlsUrl
            if (data != null && !hlsUrl.isNullOrBlank() && selected != null && !hasAttemptedHlsFallback) {
                hasAttemptedHlsFallback = true
                val wasPlaying = mediaController?.playWhenReady ?: true
                prepareHlsOnController(
                    data = data,
                    hlsUrl = hlsUrl,
                    startPositionMs = resumePositionMs,
                    playWhenReady = wasPlaying,
                    resetFirstFrame = false,
                    reason = "onPlayerError($httpDiag)->hls"
                )
                return
            }

            // 3. On HTTP 403/410/BAD_HTTP_STATUS or network IO drop, invalidate cache and retry once through alternate Native clients
            if (isNetworkError && !hasRetriedBadHttpAlternateClient && activeId.isNotBlank()) {
                hasRetriedBadHttpAlternateClient = true
                val wasPlaying = mediaController?.playWhenReady ?: true
                val excluded = if (isBadHttp && !sourceClient.isNullOrBlank()) {
                    setOf(sourceClient)
                } else if (isBadHttp) {
                    setOf("NEWPIPE")
                } else {
                    emptySet()
                }
                activeLoadedFromCache = false
                hasRetriedExpiredCache = true
                streamRepository.invalidate(activeId)
                Log.w(
                    PERF_TAG,
                    "Retrying alternate stream client for $activeId after $httpDiag at ${resumePositionMs}ms (excluded=$excluded)"
                )
                retryAfterBadHttpStatus(
                    videoIdOrUrl = lastRequestedInput.ifBlank { activeId },
                    resumePositionMs = resumePositionMs,
                    playWhenReady = wasPlaying,
                    excludedClients = excluded,
                    previousDiag = "PLAYER: $httpDiag (client=$clientTag)",
                    reason = "onPlayerError($httpDiag)"
                )
                return
            }

            // 4. Tier 3: auto-switch straight into ad-free WebView fallback only after all Native tiers fail
            val autoCallback = onAutoWebViewFallback
            if (isBadHttp && autoWebViewOnIpBlockProvider() && autoCallback != null) {
                val targetWatchUrl = data?.watchUrl ?: _uiState.value.watchUrl
                val fallbackSummary = streamRepository.lastSourceDiagnostic.value
                    .takeIf { it.startsWith("Native lỗi:") }
                    ?: "Native lỗi: $clientTag=$httpDiag"
                Log.w(PERF_TAG, "Auto-switching to ad-free WebView after $fallbackSummary")
                autoCallback(activeId, targetWatchUrl, fallbackSummary)
                return
            }

            isTransitioningQueueTrack = false
            syncQueueCapabilities()
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "Không thể phát luồng video ($httpDiag). Bạn có thể thử lại hoặc dùng Chế độ dự phòng (WebView).",
                    canFallbackToWebView = it.watchUrl.isNotBlank(),
                    diagnosticDetail = "PLAYER: $httpDiag | client=$clientTag"
                )
            }
        }
    }

    fun connect() {
        if (mediaController != null || controllerFuture != null) return

        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future

        future.addListener(
            {
                if (controllerFuture !== future) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                runCatching { future.get() }
                    .onSuccess { controller ->
                        mediaController = controller
                        controller.addListener(playerListener)
                        _player.value = controller
                        sendBackgroundAudioCommand(controller, _isBackgroundAudioMode.value, null)
                        syncQueueCapabilities()
                        syncSnapshotFromController(controller)
                    }
                    .onFailure {
                        controllerFuture = null
                    }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    fun setAutoplayEnabled(enabled: Boolean) {
        _isAutoplayEnabled.value = enabled
        if (!enabled && !_queueState.value.isActive) {
            cancelAutoplayCountdown()
        }
        syncQueueCapabilities()
    }

    fun updateImmediateAdvanceAllowed(allowed: Boolean) {
        immediateAdvanceAllowed = allowed
        if (allowed) {
            val activeCountdown = _autoplayCountdown.value
            if (activeCountdown != null) {
                cancelAutoplayCountdown()
                advanceToCandidateImmediately(activeCountdown.nextVideo, fromAutoEnd = true)
            }
        }
    }

    fun cancelAutoplayCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _autoplayCountdown.value = null
    }

    fun playAutoplayNextNow() {
        val pending = _autoplayCountdown.value ?: return
        cancelAutoplayCountdown()
        advanceToCandidateImmediately(pending.nextVideo, fromAutoEnd = false)
    }

    fun playQueue(
        playlistId: String?,
        playlistName: String,
        items: List<PlaylistVideoItem>,
        startIndex: Int = 0,
        shuffle: Boolean = false,
        isLocalPlaylist: Boolean = true
    ) {
        val cleanItems = items.distinctBy { it.videoId }
        if (cleanItems.isEmpty()) return

        cancelAutoplayCountdown()
        lastHandledEndedKey = ""
        standaloneBackStack.clear()

        val safeStartIndex = startIndex.coerceIn(0, cleanItems.lastIndex)
        val startItem = cleanItems[safeStartIndex]
        val orderedQueue = if (shuffle && cleanItems.size > 1) {
            val remaining = cleanItems.filterIndexed { index, _ -> index != safeStartIndex }.shuffled()
            listOf(startItem) + remaining
        } else {
            cleanItems
        }
        val activeIndex = if (shuffle) 0 else safeStartIndex

        _queueState.value = PlaybackQueueState(
            playlistId = playlistId,
            playlistName = playlistName.ifBlank { "Danh sách phát" },
            isLocalPlaylist = isLocalPlaylist,
            originalItems = cleanItems,
            queueItems = orderedQueue,
            currentIndex = activeIndex,
            isShuffleEnabled = shuffle,
            repeatMode = _queueState.value.repeatMode
        )
        syncQueueCapabilities()
        loadVideoInternal(
            preview = startItem.toPreview(),
            keepQueue = true,
            isTransitioning = false,
            pushStandaloneHistory = false,
            forceRefresh = false
        )
    }

    fun jumpToQueueIndex(index: Int) {
        val queue = _queueState.value
        if (!queue.isActive || index !in queue.queueItems.indices) return
        val target = queue.queueItems[index]
        cancelAutoplayCountdown()
        lastHandledEndedKey = ""
        _queueState.value = queue.copy(currentIndex = index)
        isTransitioningQueueTrack = _isBackgroundAudioMode.value
        syncQueueCapabilities()
        loadVideoInternal(
            preview = target.toPreview(),
            keepQueue = true,
            isTransitioning = _isBackgroundAudioMode.value,
            pushStandaloneHistory = false,
            forceRefresh = false
        )
    }

    fun toggleShuffle() {
        val queue = _queueState.value
        if (!queue.isActive) return
        val currentItem = queue.currentItem ?: return
        val enableShuffle = !queue.isShuffleEnabled
        val nextItems: List<PlaylistVideoItem>
        val nextIndex: Int
        if (enableShuffle) {
            val rest = queue.originalItems.filterNot { it.videoId == currentItem.videoId }.shuffled()
            nextItems = listOf(currentItem) + rest
            nextIndex = 0
        } else {
            nextItems = queue.originalItems
            nextIndex = nextItems.indexOfFirst { it.videoId == currentItem.videoId }.coerceAtLeast(0)
        }
        _queueState.value = queue.copy(
            queueItems = nextItems,
            currentIndex = nextIndex,
            isShuffleEnabled = enableShuffle
        )
        syncQueueCapabilities()
    }

    fun cycleRepeatMode() {
        val queue = _queueState.value
        val nextMode = when (queue.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _queueState.value = queue.copy(repeatMode = nextMode)
        syncQueueCapabilities()
    }

    fun skipToNext(fromAutoEnd: Boolean = false) {
        cancelAutoplayCountdown()
        val queue = _queueState.value
        if (queue.isActive) {
            val nextIndex = when {
                queue.currentIndex < queue.queueItems.lastIndex -> queue.currentIndex + 1
                queue.repeatMode == RepeatMode.ALL && queue.queueItems.isNotEmpty() -> 0
                !fromAutoEnd && queue.queueItems.size > 1 -> 0
                else -> -1
            }
            if (nextIndex in queue.queueItems.indices) {
                val target = queue.queueItems[nextIndex]
                lastHandledEndedKey = ""
                _queueState.value = queue.copy(currentIndex = nextIndex)
                isTransitioningQueueTrack = _isBackgroundAudioMode.value
                syncQueueCapabilities()
                loadVideoInternal(
                    preview = target.toPreview(),
                    keepQueue = true,
                    isTransitioning = _isBackgroundAudioMode.value,
                    pushStandaloneHistory = false,
                    forceRefresh = false
                )
            }
            return
        }

        val related = _uiState.value.relatedVideos
        val candidate = related.firstOrNull { it.videoId !in sessionPlayedIds }
            ?: if (!fromAutoEnd) related.firstOrNull() else null
        if (candidate != null) {
            advanceToCandidateImmediately(candidate.toPlaylistVideoItem(), fromAutoEnd = fromAutoEnd)
        }
    }

    fun skipToPrevious() {
        cancelAutoplayCountdown()
        val queue = _queueState.value
        if (queue.isActive) {
            val prevIndex = when {
                queue.currentIndex > 0 -> queue.currentIndex - 1
                queue.repeatMode == RepeatMode.ALL && queue.queueItems.isNotEmpty() ->
                    queue.queueItems.lastIndex
                else -> -1
            }
            if (prevIndex in queue.queueItems.indices) {
                val target = queue.queueItems[prevIndex]
                lastHandledEndedKey = ""
                _queueState.value = queue.copy(currentIndex = prevIndex)
                isTransitioningQueueTrack = _isBackgroundAudioMode.value
                syncQueueCapabilities()
                loadVideoInternal(
                    preview = target.toPreview(),
                    keepQueue = true,
                    isTransitioning = _isBackgroundAudioMode.value,
                    pushStandaloneHistory = false,
                    forceRefresh = false
                )
            }
            return
        }

        val previousVideoId = standaloneBackStack.removeLastOrNull() ?: return
        lastHandledEndedKey = ""
        isTransitioningQueueTrack = _isBackgroundAudioMode.value
        syncQueueCapabilities()
        loadVideoInternal(
            preview = InitialVideoPreview(
                videoId = previousVideoId,
                watchUrl = "https://www.youtube.com/watch?v=$previousVideoId",
                thumbnailUrl = "https://i.ytimg.com/vi/$previousVideoId/hqdefault.jpg",
                clickedAtElapsedMs = SystemClock.elapsedRealtime()
            ),
            keepQueue = false,
            isTransitioning = _isBackgroundAudioMode.value,
            pushStandaloneHistory = false,
            forceRefresh = false
        )
    }

    /**
     * Enables or pauses periodic progress polling. Called with `true` only while
     * the player controls overlay is visible so hidden overlays incur zero polling overhead.
     */
    fun setProgressUpdatesEnabled(enabled: Boolean) {
        if (progressUpdatesEnabled == enabled) return
        progressUpdatesEnabled = enabled
        if (enabled) {
            syncProgressSnapshot()
        }
        syncProgressPolling()
    }

    fun playVideo(videoIdOrUrl: String) {
        val trimmed = videoIdOrUrl.trim()
        if (trimmed.isEmpty()) return
        val parsedId = StreamRepository.extractVideoId(trimmed) ?: trimmed
        playVideo(
            InitialVideoPreview(
                videoId = parsedId,
                watchUrl = if (trimmed.startsWith("http")) trimmed else "https://www.youtube.com/watch?v=$parsedId",
                thumbnailUrl = "https://i.ytimg.com/vi/$parsedId/hqdefault.jpg",
                clickedAtElapsedMs = SystemClock.elapsedRealtime()
            )
        )
    }

    fun playVideo(preview: InitialVideoPreview) {
        loadVideoInternal(
            preview = preview,
            keepQueue = false,
            isTransitioning = false,
            pushStandaloneHistory = true,
            forceRefresh = false
        )
    }

    private fun retryAfterBadHttpStatus(
        videoIdOrUrl: String,
        resumePositionMs: Long,
        playWhenReady: Boolean,
        excludedClients: Set<String>,
        previousDiag: String,
        reason: String
    ) {
        loadJob?.cancel()
        val expectedToken = loadSequenceToken
        loadJob = scope.launch {
            val outcome = streamRepository.loadStreamsWithMeta(
                videoIdOrUrl = videoIdOrUrl,
                forceRefresh = true,
                excludedClients = excludedClients
            )
            if (loadSequenceToken != expectedToken) return@launch
            when (val extraction = outcome.state) {
                is StreamExtractionState.Success -> {
                    val data = extraction.data
                    val targetResumeMs = resolveResumePositionMs(data.videoId, resumePositionMs)
                    currentStreamData = data
                    activeLoadedFromCache = false
                    hasAttemptedMuxedFallback = false
                    hasAttemptedHlsFallback = false
                    val controller = awaitController() ?: return@launch
                    val option = data.defaultOption
                    if (data.preferHlsPlayback && !data.hlsUrl.isNullOrBlank()) {
                        if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            pendingRelatedVideoId = data.videoId
                        }
                        prepareHlsOnController(
                            data = data,
                            hlsUrl = data.hlsUrl,
                            startPositionMs = targetResumeMs,
                            playWhenReady = playWhenReady,
                            resetFirstFrame = false,
                            reason = reason
                        )
                    } else if (option != null) {
                        if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            pendingRelatedVideoId = data.videoId
                        }
                        prepareOptionOnController(
                            data = data,
                            option = option,
                            useHls = false,
                            startPositionMs = targetResumeMs,
                            playWhenReady = playWhenReady,
                            resetFirstFrame = false,
                            reason = reason
                        )
                    } else if (!data.hlsUrl.isNullOrBlank()) {
                        if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            pendingRelatedVideoId = data.videoId
                        }
                        prepareHlsOnController(
                            data = data,
                            hlsUrl = data.hlsUrl,
                            startPositionMs = targetResumeMs,
                            playWhenReady = playWhenReady,
                            resetFirstFrame = false,
                            reason = reason
                        )
                    }
                }
                is StreamExtractionState.Error -> {
                    val combinedDiag = extraction.diagnosticDetail?.takeIf { it.startsWith("Native lỗi:") }
                        ?: "$previousDiag | RETRY(${extraction.diagnosticDetail.orEmpty()})"
                    val autoCallback = onAutoWebViewFallback
                    if (autoWebViewOnIpBlockProvider() && autoCallback != null) {
                        Log.w(PERF_TAG, "Alternate client retry failed; auto-switching to WebView ($combinedDiag)")
                        autoCallback(extraction.videoId, extraction.watchUrl, combinedDiag)
                        return@launch
                    }
                    val showSignIn = extraction.isLoginRequired && !YouTubeAuthHelper.isGoogleLoggedIn()
                    _uiState.update {
                        it.copy(
                            isLoadingStreams = false,
                            isBuffering = false,
                            isPlaying = false,
                            errorMessage = extraction.message,
                            canFallbackToWebView = extraction.watchUrl.isNotBlank(),
                            isLoginRequiredError = extraction.isLoginRequired,
                            showGoogleSignInHint = showSignIn,
                            diagnosticDetail = combinedDiag
                        )
                    }
                }
                StreamExtractionState.Idle,
                is StreamExtractionState.Loading -> Unit
            }
        }
    }

    private fun loadVideoInternal(
        preview: InitialVideoPreview,
        keepQueue: Boolean,
        isTransitioning: Boolean,
        pushStandaloneHistory: Boolean,
        forceRefresh: Boolean
    ) {
        val rawInput = preview.watchUrl.ifBlank { preview.videoId }.trim()
        if (rawInput.isEmpty()) return

        val parsedId = StreamRepository.extractVideoId(preview.videoId)
            ?: StreamRepository.extractVideoId(rawInput)
            ?: preview.videoId.trim()

        // Guard against duplicate load triggers on the exact same active videoId
        if (!forceRefresh && !keepQueue && parsedId.isNotBlank() && parsedId == _uiState.value.videoId) {
            val ctrlState = mediaController?.playbackState
            val isActivelyLoaded = _uiState.value.isLoadingStreams ||
                ctrlState == Player.STATE_READY ||
                ctrlState == Player.STATE_BUFFERING
            if (isActivelyLoaded) {
                Log.d(
                    PLAYBACK_DIAG_TAG,
                    "Ignoring duplicate loadVideo for active videoId=$parsedId (source=${currentSourceDiagTag()}, pos=${lastValidPositionMs}ms)"
                )
                return
            }
        }

        val isSameVideoReload = parsedId.isNotBlank() && parsedId == lastValidVideoId
        val activeDurationMs = resolveDurationMs(mediaController, currentStreamData)
        val resumeOnReloadMs = if (isSameVideoReload &&
            forceRefresh &&
            lastValidPositionMs > 0L &&
            (activeDurationMs <= 0L || lastValidPositionMs < activeDurationMs - END_OF_VIDEO_RESET_MARGIN_MS)
        ) {
            lastValidPositionMs
        } else {
            0L
        }
        if (!isSameVideoReload || (resumeOnReloadMs == 0L && !forceRefresh)) {
            if (!isSameVideoReload) {
                watchHistoryTracker?.onSessionEnding(lastValidPositionMs)
            }
            lastValidVideoId = parsedId
            lastValidPositionMs = 0L
            prematureEndRescueAnchorMs = -1L
        } else if (resumeOnReloadMs == 0L) {
            lastValidPositionMs = 0L
            prematureEndRescueAnchorMs = -1L
        }

        cancelAutoplayCountdown()
        prefetchJob?.cancel()
        firstFrameFallbackJob?.cancel()
        commentsDelayJob?.cancel()
        relatedFetchJob?.cancel()
        pendingCommentsVideo = null
        pendingRelatedVideoId = null
        lastHandledEndedKey = ""
        if (!keepQueue) {
            val prevVideoId = _uiState.value.videoId
            if (pushStandaloneHistory &&
                prevVideoId.isNotBlank() &&
                prevVideoId != parsedId &&
                !_uiState.value.isLoadingStreams
            ) {
                if (standaloneBackStack.lastOrNull() != prevVideoId) {
                    standaloneBackStack.addLast(prevVideoId)
                    while (standaloneBackStack.size > MAX_STANDALONE_HISTORY) {
                        standaloneBackStack.removeFirst()
                    }
                }
            }
            if (_queueState.value.isActive) {
                _queueState.value = PlaybackQueueState(repeatMode = _queueState.value.repeatMode)
            }
        }

        val clickTimestampMs = if (preview.clickedAtElapsedMs > 0L) {
            preview.clickedAtElapsedMs
        } else {
            SystemClock.elapsedRealtime()
        }
        activeClickAtMs = clickTimestampMs
        activePrepareAtMs = 0L
        loadSequenceToken++
        val activeToken = loadSequenceToken
        loggedStateReadyToken = -1L
        loggedFirstFrameToken = -1L

        lastRequestedInput = rawInput
        hasAttemptedMuxedFallback = false
        hasAttemptedHlsFallback = false
        hasRetriedExpiredCache = false
        hasRetriedBadHttpAlternateClient = false
        activeLoadedFromCache = false
        isTransitioningQueueTrack = isTransitioning
        syncQueueCapabilities()
        connect()

        loadJob?.cancel()
        loadJob = scope.launch {
            val fallbackWatchUrl = if (rawInput.startsWith("http")) {
                rawInput
            } else {
                "https://www.youtube.com/watch?v=$parsedId"
            }
            val initialThumb = preview.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: "https://i.ytimg.com/vi/$parsedId/hqdefault.jpg"
            val initialTitle = preview.title.trim().ifBlank { "Đang tải video..." }

            // Stop previous track cleanly so stale frames never bleed behind the new thumbnail cover
            if (!isSameVideoReload) {
                currentStreamData = null
            }
            mediaController?.pause()
            _progress.value = PlaybackProgress(
                positionMs = resumeOnReloadMs,
                bufferedPositionMs = resumeOnReloadMs,
                durationMs = if (isSameVideoReload) activeDurationMs else 0L
            )
            if (!isSameVideoReload) {
                commentsRepository.clear()
            }
            _uiState.update {
                it.copy(
                    videoId = parsedId,
                    watchUrl = fallbackWatchUrl,
                    title = initialTitle,
                    uploaderName = preview.uploaderName.trim(),
                    uploaderAvatarUrl = null,
                    uploaderSubscriberCount = -1L,
                    thumbnailUrl = initialThumb,
                    viewCount = -1L,
                    uploadDateText = "",
                    description = "",
                    isLoadingStreams = true,
                    isBuffering = false,
                    isPlaying = false,
                    hasRenderedFirstFrame = false,
                    durationMs = 0L,
                    qualityOptions = emptyList(),
                    selectedQuality = null,
                    relatedVideos = emptyList(),
                    errorMessage = null,
                    canFallbackToWebView = true,
                    isLoginRequiredError = false,
                    showGoogleSignInHint = false,
                    diagnosticDetail = null
                )
            }

            val outcome = streamRepository.loadStreamsWithMeta(rawInput, forceRefresh = forceRefresh)
            when (val extraction = outcome.state) {
                is StreamExtractionState.Success -> {
                    val data = extraction.data
                    currentStreamData = data
                    activeLoadedFromCache = outcome.fromCache
                    sessionPlayedIds.add(data.videoId)

                    val streamReadyElapsedMs = SystemClock.elapsedRealtime() - activeClickAtMs
                    Log.d(
                        PERF_TAG,
                        "(A) Click -> StreamInfo ready: ${streamReadyElapsedMs}ms | cacheHit=${outcome.fromCache} | videoId=${data.videoId}"
                    )

                    val controller = awaitController()
                    if (controller == null) {
                        isTransitioningQueueTrack = false
                        syncQueueCapabilities()
                        _uiState.update {
                            it.copy(
                                isLoadingStreams = false,
                                errorMessage = "Không thể kết nối trình phát nền Media3.",
                                canFallbackToWebView = data.watchUrl.isNotBlank()
                            )
                        }
                        return@launch
                    }

                    val initialOption = data.defaultOption
                    val reloadReason = if (resumeOnReloadMs > 0L) "reload_resume" else "initial_load"
                    if (data.preferHlsPlayback && !data.hlsUrl.isNullOrBlank()) {
                        pendingCommentsVideo = data.videoId to data.watchUrl
                        pendingRelatedVideoId = if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            data.videoId
                        } else {
                            null
                        }
                        prepareHlsOnController(
                            data = data,
                            hlsUrl = data.hlsUrl,
                            startPositionMs = resumeOnReloadMs,
                            playWhenReady = true,
                            resetFirstFrame = resumeOnReloadMs == 0L,
                            reason = reloadReason
                        )
                    } else if (initialOption != null) {
                        pendingCommentsVideo = data.videoId to data.watchUrl
                        pendingRelatedVideoId = if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            data.videoId
                        } else {
                            null
                        }
                        prepareOptionOnController(
                            data = data,
                            option = initialOption,
                            useHls = false,
                            startPositionMs = resumeOnReloadMs,
                            playWhenReady = true,
                            resetFirstFrame = resumeOnReloadMs == 0L,
                            reason = reloadReason
                        )
                    } else if (!data.hlsUrl.isNullOrBlank()) {
                        pendingCommentsVideo = data.videoId to data.watchUrl
                        pendingRelatedVideoId = if (data.fromAuthenticatedFallback && data.relatedVideos.isEmpty()) {
                            data.videoId
                        } else {
                            null
                        }
                        prepareHlsOnController(
                            data = data,
                            hlsUrl = data.hlsUrl,
                            startPositionMs = resumeOnReloadMs,
                            playWhenReady = true,
                            resetFirstFrame = resumeOnReloadMs == 0L,
                            reason = reloadReason
                        )
                    } else {
                        isTransitioningQueueTrack = false
                        syncQueueCapabilities()
                        _uiState.update {
                            it.copy(
                                isLoadingStreams = false,
                                errorMessage = "Không tìm thấy luồng phát phù hợp.",
                                canFallbackToWebView = true
                            )
                        }
                    }
                    if (loadSequenceToken == activeToken) {
                        syncQueueCapabilities()
                    }
                }

                is StreamExtractionState.Error -> {
                    isTransitioningQueueTrack = false
                    syncQueueCapabilities()
                    val blocked = extraction.isLoginRequired || extraction.isCaptchaOrBlocked
                    val autoCallback = onAutoWebViewFallback
                    if (blocked && autoWebViewOnIpBlockProvider() && autoCallback != null && loadSequenceToken == activeToken) {
                        Log.w(
                            PERF_TAG,
                            "Auto-switching to ad-free WebView for ${extraction.videoId} (${extraction.diagnosticDetail.orEmpty()})"
                        )
                        autoCallback(
                            extraction.videoId,
                            extraction.watchUrl,
                            extraction.diagnosticDetail.orEmpty()
                        )
                        return@launch
                    }
                    val showSignIn = extraction.isLoginRequired && !YouTubeAuthHelper.isGoogleLoggedIn()
                    _uiState.update {
                        it.copy(
                            videoId = extraction.videoId,
                            watchUrl = extraction.watchUrl,
                            title = preview.title.ifBlank { "Không thể trích xuất video" },
                            isLoadingStreams = false,
                            isBuffering = false,
                            errorMessage = extraction.message,
                            canFallbackToWebView = extraction.watchUrl.isNotBlank(),
                            isLoginRequiredError = extraction.isLoginRequired,
                            showGoogleSignInHint = showSignIn,
                            diagnosticDetail = extraction.diagnosticDetail
                        )
                    }
                }

                StreamExtractionState.Idle,
                is StreamExtractionState.Loading -> Unit
            }
        }
    }

    fun retryCurrentVideo() {
        if (lastRequestedInput.isNotBlank()) {
            val state = _uiState.value
            loadVideoInternal(
                preview = InitialVideoPreview(
                    videoId = state.videoId.ifBlank { lastRequestedInput },
                    watchUrl = state.watchUrl.ifBlank { lastRequestedInput },
                    title = state.title.takeUnless { it == "Đang tải video..." || it == "Không thể trích xuất video" }.orEmpty(),
                    uploaderName = state.uploaderName,
                    thumbnailUrl = state.thumbnailUrl,
                    clickedAtElapsedMs = SystemClock.elapsedRealtime()
                ),
                keepQueue = _queueState.value.isActive,
                isTransitioning = false,
                pushStandaloneHistory = false,
                forceRefresh = true
            )
        }
    }

    fun selectQuality(option: VideoQualityOption) {
        val data = currentStreamData ?: return
        val controller = mediaController ?: return
        if (_uiState.value.selectedQuality?.id == option.id) return

        hasAttemptedMuxedFallback = false
        hasAttemptedHlsFallback = false
        val savedPositionMs = resolveResumePositionMs(data.videoId, controller.currentPosition)
        val wasPlaying = controller.playWhenReady

        prepareOptionOnController(
            data = data,
            option = option,
            useHls = false,
            startPositionMs = savedPositionMs,
            playWhenReady = wasPlaying,
            resetFirstFrame = false,
            reason = "selectQuality"
        )
    }

    fun setSpeed(speed: Float) {
        val validSpeed = SUPPORTED_SPEEDS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
        _uiState.update { it.copy(playbackSpeed = validSpeed) }
        mediaController?.playbackParameters = PlaybackParameters(validSpeed, NORMAL_PITCH)
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.playbackState == Player.STATE_ENDED) {
            val activeId = _uiState.value.videoId
            val duration = resolveDurationMs(controller, currentStreamData)
            if (isPrematureEnd(activeId, duration)) {
                tryRescuePrematureEnded(controller, duration)
                return
            }
            cancelAutoplayCountdown()
            lastHandledEndedKey = ""
            if (activeId == lastValidVideoId) {
                lastValidPositionMs = 0L
                prematureEndRescueAnchorMs = -1L
            }
            controller.seekTo(0L)
            controller.playWhenReady = true
            controller.play()
        } else if (controller.isPlaying) {
            recordLastValidPosition()
            controller.pause()
        } else {
            controller.play()
        }
    }

    fun pause() {
        recordLastValidPosition()
        mediaController?.pause()
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        cancelAutoplayCountdown()
        lastHandledEndedKey = ""
        val duration = resolveDurationMs(controller, currentStreamData)
        val clamped = if (duration > 0L) {
            positionMs.coerceIn(0L, duration)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        val activeId = _uiState.value.videoId
        val oldPosMs = controller.currentPosition.coerceAtLeast(0L)
        if (activeId.isNotBlank()) {
            watchHistoryTracker?.onSeek(activeId, oldPosMs, clamped, controller.isPlaying)
            lastValidVideoId = activeId
            lastValidPositionMs = clamped
            prematureEndRescueAnchorMs = -1L
        }
        controller.seekTo(clamped)
        _progress.update {
            it.copy(positionMs = clamped, durationMs = duration)
        }
        schedulePrefetchTimer()
    }

    fun seekBack10s() {
        val current = mediaController?.currentPosition ?: _progress.value.positionMs
        seekTo(current - SEEK_STEP_MS)
    }

    fun seekForward10s() {
        val current = mediaController?.currentPosition ?: _progress.value.positionMs
        seekTo(current + SEEK_STEP_MS)
    }

    fun setBackgroundAudioMode(
        enabled: Boolean,
        onApplied: (() -> Unit)? = null
    ) {
        _isBackgroundAudioMode.value = enabled
        val controller = mediaController
        if (controller == null) {
            if (!enabled) {
                onApplied?.invoke()
            } else {
                scope.launch {
                    val awaited = awaitController()
                    if (awaited != null) {
                        sendBackgroundAudioCommand(awaited, true, onApplied)
                    } else {
                        _isBackgroundAudioMode.value = false
                    }
                }
            }
            return
        }
        sendBackgroundAudioCommand(controller, enabled, onApplied)
    }

    private fun sendBackgroundAudioCommand(
        controller: MediaController,
        enabled: Boolean,
        onApplied: (() -> Unit)?
    ) {
        if (enabled) {
            if (controller.playbackState == Player.STATE_ENDED) {
                controller.seekTo(0L)
            }
            controller.playWhenReady = true
            if (controller.playbackState == Player.STATE_READY ||
                controller.playbackState == Player.STATE_BUFFERING
            ) {
                controller.play()
            }
        }
        val args = Bundle().apply {
            putBoolean(PlaybackService.EXTRA_BACKGROUND_AUDIO_ENABLED, enabled)
        }
        val future = controller.sendCustomCommand(
            PlaybackService.COMMAND_SET_BACKGROUND_AUDIO_MODE,
            args
        )
        if (onApplied != null) {
            future.addListener(
                { onApplied() },
                ContextCompat.getMainExecutor(appContext)
            )
        }
    }

    fun stopPlayback() {
        watchHistoryTracker?.onSessionEnding(lastValidPositionMs)
        cancelAutoplayCountdown()
        loadJob?.cancel()
        commentsDelayJob?.cancel()
        relatedFetchJob?.cancel()
        progressJob?.cancel()
        positionTrackerJob?.cancel()
        positionTrackerJob = null
        prefetchJob?.cancel()
        firstFrameFallbackJob?.cancel()
        pendingCommentsVideo = null
        pendingRelatedVideoId = null
        progressUpdatesEnabled = false
        isTransitioningQueueTrack = false
        lastHandledEndedKey = ""
        activeClickAtMs = 0L
        activePrepareAtMs = 0L
        lastValidVideoId = ""
        lastValidPositionMs = 0L
        prematureEndRescueAnchorMs = -1L
        activeIsHlsPlayback = false
        activeLoadedFromCache = false
        hasRetriedExpiredCache = false
        hasRetriedBadHttpAlternateClient = false
        standaloneBackStack.clear()
        sessionPlayedIds.clear()
        currentStreamData = null
        _queueState.value = PlaybackQueueState(repeatMode = _queueState.value.repeatMode)
        if (_isBackgroundAudioMode.value) {
            _isBackgroundAudioMode.value = false
        }
        syncQueueCapabilities()
        mediaController?.run {
            sendBackgroundAudioCommand(this, false, null)
            stop()
            clearMediaItems()
        }
        streamRepository.reset()
        commentsRepository.clear()
        _progress.value = PlaybackProgress()
        _uiState.update {
            PlayerUiState(playbackSpeed = it.playbackSpeed)
        }
    }

    fun retryComments() {
        commentsRepository.retryInitial()
    }

    fun loadMoreComments() {
        commentsRepository.loadMoreComments()
    }

    fun toggleCommentReplies(commentId: String) {
        commentsRepository.toggleReplies(commentId)
    }

    fun loadMoreCommentReplies(commentId: String) {
        commentsRepository.loadMoreReplies(commentId)
    }

    fun release() {
        watchHistoryTracker?.onSessionEnding(lastValidPositionMs)
        cancelAutoplayCountdown()
        loadJob?.cancel()
        commentsDelayJob?.cancel()
        relatedFetchJob?.cancel()
        progressJob?.cancel()
        positionTrackerJob?.cancel()
        positionTrackerJob = null
        prefetchJob?.cancel()
        firstFrameFallbackJob?.cancel()
        pendingCommentsVideo = null
        pendingRelatedVideoId = null
        mediaController?.removeListener(playerListener)
        mediaController = null
        _player.value = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        scope.cancel()
    }

    private fun prepareOptionOnController(
        data: ExtractedStreamData,
        option: VideoQualityOption,
        useHls: Boolean,
        startPositionMs: Long,
        playWhenReady: Boolean,
        resetFirstFrame: Boolean,
        reason: String
    ) {
        val controller = mediaController ?: return
        val savedSpeed = _uiState.value.playbackSpeed
        val resolvedDurationMs = if (data.durationSeconds > 0L) {
            data.durationSeconds * 1000L
        } else {
            _uiState.value.durationMs
        }
        val effectiveStartMs = if (resetFirstFrame && startPositionMs <= 0L) {
            0L
        } else {
            resolveResumePositionMs(data.videoId, startPositionMs)
        }
        if (effectiveStartMs != startPositionMs) {
            Log.w(
                PLAYBACK_DIAG_TAG,
                "Preserved position ${effectiveStartMs}ms (requested=${startPositionMs}ms) | videoId=${data.videoId} | reason=$reason"
            )
        }
        if (reason != "initial_load") {
            checkAndLogUnexpectedRewind(data.videoId, effectiveStartMs, reason)
        }
        activeIsHlsPlayback = useHls
        lastValidVideoId = data.videoId
        if (effectiveStartMs > 0L) {
            lastValidPositionMs = effectiveStartMs
        }

        val profile = data.authProfile
        val extras = Bundle().apply {
            putString(PlaybackService.EXTRA_VIDEO_URL, option.videoUrl)
            if (!option.audioUrl.isNullOrBlank()) {
                putString(PlaybackService.EXTRA_AUDIO_URL, option.audioUrl)
            }
            putBoolean(PlaybackService.EXTRA_IS_HLS, useHls)
            option.videoMimeType?.let { putString(PlaybackService.EXTRA_VIDEO_MIME, it) }
            option.audioMimeType?.let { putString(PlaybackService.EXTRA_AUDIO_MIME, it) }
            val ua = profile?.userAgent ?: data.preferredUserAgent
            ua?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_USER_AGENT, it)
            }
            profile?.origin?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_ORIGIN, it)
            }
            profile?.referer?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_REFERER, it)
            }
            val sendCookies = profile?.sendCookies ?: (data.preferredCookieHeader != null)
            putBoolean(PlaybackService.EXTRA_SEND_COOKIES, sendCookies)
            val cookie = if (sendCookies) (profile?.cookieHeader ?: data.preferredCookieHeader) else null
            cookie?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_COOKIE_HEADER, it)
            }
            val disableRange = profile?.disableQueryRange ?: data.fromAuthenticatedFallback
            if (disableRange) {
                putBoolean(PlaybackService.EXTRA_DISABLE_QUERY_RANGE, true)
            }
        }
        val sourceLabel = data.sourceClientName?.takeIf { it.isNotBlank() }?.let { "Nguồn: $it" }

        val mediaItem = buildMediaItem(
            videoId = data.videoId,
            uri = option.videoUrl,
            title = data.title,
            uploaderName = data.uploaderName,
            thumbnailUrl = data.thumbnailUrl,
            extras = extras
        )

        _progress.value = PlaybackProgress(
            positionMs = effectiveStartMs,
            bufferedPositionMs = effectiveStartMs,
            durationMs = resolvedDurationMs
        )
        _uiState.update {
            it.copy(
                videoId = data.videoId,
                watchUrl = data.watchUrl,
                title = data.title,
                uploaderName = data.uploaderName,
                uploaderAvatarUrl = data.uploaderAvatarUrl,
                uploaderSubscriberCount = data.uploaderSubscriberCount,
                thumbnailUrl = data.thumbnailUrl,
                viewCount = data.viewCount,
                uploadDateText = data.uploadDateText,
                description = data.description,
                isLoadingStreams = false,
                isBuffering = true,
                hasRenderedFirstFrame = if (resetFirstFrame) false else it.hasRenderedFirstFrame,
                isLiveStream = data.isLiveStream,
                durationMs = resolvedDurationMs,
                qualityOptions = data.qualityOptions,
                selectedQuality = option,
                relatedVideos = data.relatedVideos,
                errorMessage = null,
                canFallbackToWebView = data.watchUrl.isNotBlank(),
                streamSourceLabel = sourceLabel
            )
        }

        activePrepareAtMs = SystemClock.elapsedRealtime()
        loggedStateReadyToken = -1L
        loggedFirstFrameToken = -1L
        controller.setMediaItem(mediaItem, effectiveStartMs)
        controller.playbackParameters = PlaybackParameters(savedSpeed, NORMAL_PITCH)
        controller.playWhenReady = playWhenReady
        controller.prepare()
        syncProgressPolling()
        syncPositionTracker()
    }

    private fun prepareHlsOnController(
        data: ExtractedStreamData,
        hlsUrl: String,
        startPositionMs: Long,
        playWhenReady: Boolean,
        resetFirstFrame: Boolean,
        reason: String
    ) {
        val controller = mediaController ?: return
        val savedSpeed = _uiState.value.playbackSpeed
        val resolvedDurationMs = if (data.durationSeconds > 0L) {
            data.durationSeconds * 1000L
        } else {
            _uiState.value.durationMs
        }
        val effectiveStartMs = if (resetFirstFrame && startPositionMs <= 0L) {
            0L
        } else {
            resolveResumePositionMs(data.videoId, startPositionMs)
        }
        if (effectiveStartMs != startPositionMs) {
            Log.w(
                PLAYBACK_DIAG_TAG,
                "Preserved HLS position ${effectiveStartMs}ms (requested=${startPositionMs}ms) | videoId=${data.videoId} | reason=$reason"
            )
        }
        if (reason != "initial_load") {
            checkAndLogUnexpectedRewind(data.videoId, effectiveStartMs, reason)
        }
        activeIsHlsPlayback = true
        lastValidVideoId = data.videoId
        if (effectiveStartMs > 0L) {
            lastValidPositionMs = effectiveStartMs
        }

        val profile = data.authProfile
        val extras = Bundle().apply {
            putString(PlaybackService.EXTRA_VIDEO_URL, hlsUrl)
            putBoolean(PlaybackService.EXTRA_IS_HLS, true)
            val ua = profile?.userAgent ?: data.preferredUserAgent
            ua?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_USER_AGENT, it)
            }
            profile?.origin?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_ORIGIN, it)
            }
            profile?.referer?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_REFERER, it)
            }
            val sendCookies = profile?.sendCookies ?: (data.preferredCookieHeader != null)
            putBoolean(PlaybackService.EXTRA_SEND_COOKIES, sendCookies)
            val cookie = if (sendCookies) (profile?.cookieHeader ?: data.preferredCookieHeader) else null
            cookie?.takeIf { it.isNotBlank() }?.let {
                putString(PlaybackService.EXTRA_COOKIE_HEADER, it)
            }
            putBoolean(PlaybackService.EXTRA_DISABLE_QUERY_RANGE, true)
        }
        val sourceLabel = data.sourceClientName?.takeIf { it.isNotBlank() }?.let { "Nguồn: $it (HLS)" }

        val mediaItem = buildMediaItem(
            videoId = data.videoId,
            uri = hlsUrl,
            title = data.title,
            uploaderName = data.uploaderName,
            thumbnailUrl = data.thumbnailUrl,
            extras = extras
        )

        _progress.value = PlaybackProgress(
            positionMs = effectiveStartMs,
            bufferedPositionMs = effectiveStartMs,
            durationMs = resolvedDurationMs
        )
        _uiState.update {
            it.copy(
                videoId = data.videoId,
                watchUrl = data.watchUrl,
                title = data.title,
                uploaderName = data.uploaderName,
                uploaderAvatarUrl = data.uploaderAvatarUrl,
                uploaderSubscriberCount = data.uploaderSubscriberCount,
                thumbnailUrl = data.thumbnailUrl,
                viewCount = data.viewCount,
                uploadDateText = data.uploadDateText,
                description = data.description,
                isLoadingStreams = false,
                isBuffering = true,
                hasRenderedFirstFrame = if (resetFirstFrame) false else it.hasRenderedFirstFrame,
                isLiveStream = data.isLiveStream,
                durationMs = resolvedDurationMs,
                qualityOptions = emptyList(),
                selectedQuality = null,
                relatedVideos = data.relatedVideos,
                errorMessage = null,
                canFallbackToWebView = data.watchUrl.isNotBlank(),
                streamSourceLabel = sourceLabel
            )
        }

        activePrepareAtMs = SystemClock.elapsedRealtime()
        loggedStateReadyToken = -1L
        loggedFirstFrameToken = -1L
        controller.setMediaItem(mediaItem, effectiveStartMs)
        controller.playbackParameters = PlaybackParameters(savedSpeed, NORMAL_PITCH)
        controller.playWhenReady = playWhenReady
        controller.prepare()
        syncProgressPolling()
        syncPositionTracker()
    }

    private fun buildMediaItem(
        videoId: String,
        uri: String,
        title: String,
        uploaderName: String,
        thumbnailUrl: String?,
        extras: Bundle
    ): MediaItem {
        val artworkUri = thumbnailUrl?.takeIf { it.isNotBlank() }?.toUri()
        return MediaItem.Builder()
            .setMediaId(videoId)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title.ifBlank { "Neyako YT" })
                    .setArtist(uploaderName)
                    .setArtworkUri(artworkUri)
                    .setExtras(extras)
                    .build()
            )
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(uri.toUri())
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    private suspend fun awaitController(): MediaController? {
        mediaController?.let { return it }
        connect()
        val future = controllerFuture ?: return null
        return try {
            future.awaitResult(appContext)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private fun syncSnapshotFromController(controller: MediaController) {
        recordLastValidPosition()
        _uiState.update { state ->
            state.copy(
                isPlaying = controller.isPlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                durationMs = resolveDurationMs(controller, currentStreamData)
            )
        }
        syncProgressSnapshot()
        syncProgressPolling()
        syncPositionTracker()
    }

    private fun recordLastValidPosition() {
        val ctrl = mediaController ?: return
        if (_uiState.value.isLoadingStreams) return
        val activeId = currentStreamData?.videoId ?: _uiState.value.videoId
        val mediaId = ctrl.currentMediaItem?.mediaId
        if (activeId.isBlank() || mediaId != activeId || activeId != _uiState.value.videoId) return
        val posMs = ctrl.currentPosition
        if (posMs > 0L) {
            if (activeId == lastValidVideoId &&
                lastValidPositionMs > REWIND_DETECT_MIN_PREV_MS &&
                posMs < REWIND_DETECT_THRESHOLD_MS
            ) {
                Log.w(
                    PLAYBACK_DIAG_TAG,
                    "Unexpected rewind to ${posMs}ms from ${lastValidPositionMs}ms | videoId=$activeId | source=${currentSourceDiagTag()} | reason=position_drop"
                )
            }
            lastValidVideoId = activeId
            lastValidPositionMs = posMs
            watchHistoryTracker?.onPositionTick(activeId, posMs)
        }
    }

    private fun resolveResumePositionMs(videoId: String, candidatePosMs: Long): Long {
        val safeCandidate = candidatePosMs.coerceAtLeast(0L)
        if (videoId.isBlank() || videoId != lastValidVideoId) return safeCandidate
        return maxOf(safeCandidate, lastValidPositionMs.coerceAtLeast(0L))
    }

    private fun currentSourceDiagTag(): String {
        val client = currentStreamData?.sourceClientName ?: "unknown"
        return if (activeIsHlsPlayback) "$client(HLS)" else client
    }

    private fun checkAndLogUnexpectedRewind(videoId: String, targetPosMs: Long, reason: String) {
        if (videoId == lastValidVideoId &&
            lastValidPositionMs > REWIND_DETECT_MIN_PREV_MS &&
            targetPosMs < REWIND_DETECT_THRESHOLD_MS
        ) {
            Log.w(
                PLAYBACK_DIAG_TAG,
                "Unexpected rewind to ${targetPosMs}ms from ${lastValidPositionMs}ms | videoId=$videoId | source=${currentSourceDiagTag()} | reason=$reason"
            )
        }
    }

    private fun isPrematureEnd(activeId: String, durationMs: Long): Boolean {
        if (activeId.isBlank() || activeId != lastValidVideoId || _uiState.value.isLiveStream) {
            return false
        }
        return durationMs > 0L &&
            lastValidPositionMs > REWIND_DETECT_MIN_PREV_MS &&
            lastValidPositionMs < (durationMs - PREMATURE_END_MARGIN_MS)
    }

    private fun tryRescuePrematureEnded(controller: MediaController, durationMs: Long): Boolean {
        val activeId = currentStreamData?.videoId ?: _uiState.value.videoId
        if (!isPrematureEnd(activeId, durationMs)) return false
        val anchorMs = lastValidPositionMs
        if (prematureEndRescueAnchorMs in (anchorMs - 5_000L)..(anchorMs + 5_000L)) {
            return false
        }
        prematureEndRescueAnchorMs = anchorMs
        val sourceTag = currentSourceDiagTag()
        Log.w(
            PLAYBACK_DIAG_TAG,
            "premature STATE_ENDED rescued | videoId=$activeId | source=$sourceTag | resumePos=${anchorMs}ms | duration=${durationMs}ms"
        )
        cancelAutoplayCountdown()
        lastHandledEndedKey = ""
        activeLoadedFromCache = false
        hasRetriedExpiredCache = true
        streamRepository.invalidate(activeId)
        val wasPlaying = controller.playWhenReady || _uiState.value.isPlaying
        retryAfterBadHttpStatus(
            videoIdOrUrl = lastRequestedInput.ifBlank { activeId },
            resumePositionMs = anchorMs,
            playWhenReady = wasPlaying,
            excludedClients = emptySet(),
            previousDiag = "PREMATURE_END(source=$sourceTag,pos=${anchorMs}ms)",
            reason = "premature STATE_ENDED"
        )
        return true
    }

    /**
     * Lightweight 1-second position anchor tracker running independently of Compose overlay visibility
     * so `lastValidPositionMs` stays fresh without triggering any UI recomposition.
     */
    private fun syncPositionTracker() {
        val controller = mediaController
        val shouldTrack = controller != null &&
            (controller.isPlaying || controller.playbackState == Player.STATE_BUFFERING)
        if (!shouldTrack) {
            positionTrackerJob?.cancel()
            positionTrackerJob = null
            return
        }
        if (positionTrackerJob?.isActive == true) return
        positionTrackerJob = scope.launch {
            while (isActive) {
                recordLastValidPosition()
                delay(POSITION_TRACK_INTERVAL_MS)
            }
        }
    }

    private fun syncProgressSnapshot() {
        val ctrl = mediaController ?: return
        val duration = resolveDurationMs(ctrl, currentStreamData)
        val rawPos = ctrl.currentPosition.coerceAtLeast(0L)
        val rawBuf = ctrl.bufferedPosition.coerceAtLeast(0L)
        val clampedPos = if (duration > 0L) rawPos.coerceIn(0L, duration) else rawPos
        val clampedBuf = if (duration > 0L) rawBuf.coerceIn(0L, duration) else rawBuf
        _progress.value = PlaybackProgress(
            positionMs = clampedPos,
            bufferedPositionMs = clampedBuf,
            durationMs = duration
        )
    }

    private fun syncProgressPolling() {
        val controller = mediaController
        val shouldPoll = progressUpdatesEnabled &&
            controller != null &&
            (controller.isPlaying || controller.playbackState == Player.STATE_BUFFERING)

        if (!shouldPoll) {
            progressJob?.cancel()
            progressJob = null
            return
        }

        if (progressJob?.isActive == true) return
        progressJob = scope.launch {
            while (isActive) {
                syncProgressSnapshot()
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun markFirstFrameRendered(source: String) {
        firstFrameFallbackJob?.cancel()
        firstFrameFallbackJob = null
        if (!_uiState.value.hasRenderedFirstFrame) {
            _uiState.update { it.copy(hasRenderedFirstFrame = true) }
        }
        if (loggedFirstFrameToken != loadSequenceToken && activePrepareAtMs > 0L) {
            loggedFirstFrameToken = loadSequenceToken
            val now = SystemClock.elapsedRealtime()
            val prepareToFrameMs = now - activePrepareAtMs
            val clickToFrameMs = if (activeClickAtMs > 0L) now - activeClickAtMs else -1L
            val selected = _uiState.value.selectedQuality
            Log.d(
                PERF_TAG,
                "(B) prepare() -> FirstFrame rendered: ${prepareToFrameMs}ms (via=$source) | total Click -> FirstFrame: ${clickToFrameMs}ms | videoId=${_uiState.value.videoId} | quality=${selected?.label ?: "HLS"} | codec=${selected?.codec ?: "hls"} | videoOnly=${selected?.isVideoOnly ?: false}"
            )
        }
    }

    private fun scheduleCommentsLoad(videoId: String, watchUrl: String) {
        commentsDelayJob?.cancel()
        commentsDelayJob = scope.launch {
            delay(COMMENTS_AFTER_READY_DELAY_MS)
            commentsRepository.loadComments(videoId, watchUrl)
        }
    }

    private fun scheduleRelatedLoad(videoId: String) {
        relatedFetchJob?.cancel()
        relatedFetchJob = scope.launch {
            delay(RELATED_AFTER_READY_DELAY_MS)
            val items = streamRepository.fetchRelatedVideosViaWebView(videoId)
            if (items.isNotEmpty() && _uiState.value.videoId == videoId && _uiState.value.relatedVideos.isEmpty()) {
                _uiState.update { it.copy(relatedVideos = items) }
                syncQueueCapabilities()
            }
        }
    }

    /**
     * Schedules a single zero-polling timer to prefetch at most 1 upcoming track ONLY while
     * playing an active Playlist queue. Disabled for standalone videos and halted immediately
     * if [StreamRepository.isPrefetchCircuitBroken] trips after `LOGIN_REQUIRED` / HTTP `429`.
     */
    private fun schedulePrefetchTimer() {
        prefetchJob?.cancel()
        if (streamRepository.isPrefetchCircuitBroken()) return
        if (!_queueState.value.isActive) return
        val controller = mediaController ?: return
        if (!controller.isPlaying || _uiState.value.isLiveStream) return
        val nextCandidate = resolveNextAutoplayCandidate() ?: return
        val durationMs = resolveDurationMs(controller, currentStreamData)
        if (durationMs <= 0L) return

        val remainingContentMs = (durationMs - controller.currentPosition.coerceAtLeast(0L))
            .coerceAtLeast(0L)
        val delayContentMs = (remainingContentMs - PREFETCH_LEAD_MS).coerceAtLeast(0L)
        val speed = controller.playbackParameters.speed.coerceAtLeast(0.25f)
        val wallDelayMs = (delayContentMs / speed).toLong()

        prefetchJob = scope.launch {
            if (wallDelayMs > 0L) {
                delay(wallDelayMs)
            }
            if (streamRepository.isPrefetchCircuitBroken() || !_queueState.value.isActive) {
                return@launch
            }
            Log.d(PERF_TAG, "Prefetching next playlist videoId=${nextCandidate.videoId}")
            streamRepository.prefetch(nextCandidate.videoId)
        }
    }

    @OptIn(UnstableApi::class)
    private fun extractHttpResponseCode(error: PlaybackException): Int? {
        var cursor: Throwable? = error.cause
        var depth = 0
        while (cursor != null && depth < 6) {
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return cursor.responseCode
            }
            cursor = cursor.cause
            depth++
        }
        return null
    }

    private fun handlePlaybackEnded(controller: MediaController) {
        val currentVideoId = _uiState.value.videoId
        if (currentVideoId.isBlank() || _uiState.value.isLiveStream) return
        val queue = _queueState.value
        val endedKey = "$currentVideoId:${queue.currentIndex}"
        if (endedKey == lastHandledEndedKey) return
        lastHandledEndedKey = endedKey

        if (queue.isActive && queue.repeatMode == RepeatMode.ONE) {
            lastHandledEndedKey = ""
            controller.seekTo(0L)
            controller.playWhenReady = true
            controller.play()
            return
        }

        val nextCandidate = resolveNextAutoplayCandidate() ?: return
        if (_isBackgroundAudioMode.value || immediateAdvanceAllowed) {
            advanceToCandidateImmediately(nextCandidate, fromAutoEnd = true)
            return
        }

        countdownJob?.cancel()
        countdownJob = scope.launch {
            for (remaining in AUTOPLAY_COUNTDOWN_SECONDS downTo 1) {
                _autoplayCountdown.value = AutoplayCountdownState(
                    nextVideo = nextCandidate,
                    remainingSeconds = remaining
                )
                delay(1_000L)
            }
            _autoplayCountdown.value = null
            advanceToCandidateImmediately(nextCandidate, fromAutoEnd = true)
        }
    }

    private fun resolveNextAutoplayCandidate(): PlaylistVideoItem? {
        val queue = _queueState.value
        if (queue.isActive) {
            val nextIndex = when {
                queue.currentIndex < queue.queueItems.lastIndex -> queue.currentIndex + 1
                queue.repeatMode == RepeatMode.ALL && queue.queueItems.isNotEmpty() -> 0
                else -> -1
            }
            return queue.queueItems.getOrNull(nextIndex)
        }
        if (!_isAutoplayEnabled.value) return null
        val relatedCandidate = _uiState.value.relatedVideos
            .firstOrNull { it.videoId !in sessionPlayedIds }
            ?: return null
        return relatedCandidate.toPlaylistVideoItem()
    }

    private fun advanceToCandidateImmediately(
        target: PlaylistVideoItem,
        fromAutoEnd: Boolean
    ) {
        val queue = _queueState.value
        if (queue.isActive) {
            val matchedIndex = queue.queueItems.indexOfFirst { it.videoId == target.videoId }
            val nextIndex = if (matchedIndex >= 0) {
                matchedIndex
            } else if (queue.currentIndex < queue.queueItems.lastIndex) {
                queue.currentIndex + 1
            } else if (queue.repeatMode == RepeatMode.ALL || !fromAutoEnd) {
                0
            } else {
                -1
            }
            if (nextIndex in queue.queueItems.indices) {
                val resolved = queue.queueItems[nextIndex]
                _queueState.value = queue.copy(currentIndex = nextIndex)
                isTransitioningQueueTrack = _isBackgroundAudioMode.value
                syncQueueCapabilities()
                loadVideoInternal(
                    preview = resolved.toPreview(),
                    keepQueue = true,
                    isTransitioning = _isBackgroundAudioMode.value,
                    pushStandaloneHistory = false,
                    forceRefresh = false
                )
            }
            return
        }

        isTransitioningQueueTrack = _isBackgroundAudioMode.value
        syncQueueCapabilities()
        loadVideoInternal(
            preview = target.toPreview(),
            keepQueue = false,
            isTransitioning = _isBackgroundAudioMode.value,
            pushStandaloneHistory = true,
            forceRefresh = false
        )
    }

    private fun syncQueueCapabilities() {
        val queue = _queueState.value
        val canPrev = if (queue.isActive) {
            queue.hasPrevious
        } else {
            standaloneBackStack.isNotEmpty()
        }
        val canNext = if (queue.isActive) {
            queue.hasNext || queue.queueItems.size > 1
        } else {
            _uiState.value.relatedVideos.isNotEmpty()
        }
        _canSkipPrevious.value = canPrev
        _canSkipNext.value = canNext

        val controller = mediaController ?: return
        val args = Bundle().apply {
            putBoolean(PlaybackService.EXTRA_CAN_SKIP_PREVIOUS, canPrev)
            putBoolean(PlaybackService.EXTRA_CAN_SKIP_NEXT, canNext)
            putBoolean(PlaybackService.EXTRA_IS_TRANSITIONING_QUEUE, isTransitioningQueueTrack)
        }
        controller.sendCustomCommand(PlaybackService.COMMAND_SYNC_QUEUE_STATE, args)
    }

    private fun PlaylistVideoItem.toPreview(): InitialVideoPreview = InitialVideoPreview(
        videoId = videoId,
        watchUrl = "https://www.youtube.com/watch?v=$videoId",
        title = title,
        uploaderName = channelName,
        thumbnailUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
        clickedAtElapsedMs = SystemClock.elapsedRealtime()
    )

    private fun RelatedVideoItem.toPlaylistVideoItem(): PlaylistVideoItem = PlaylistVideoItem(
        videoId = videoId,
        title = title,
        channelName = uploaderName,
        thumbnailUrl = thumbnailUrl,
        durationSeconds = durationSeconds
    )

    private fun resolveDurationMs(
        controller: Player?,
        data: ExtractedStreamData?
    ): Long {
        val playerDuration = controller?.duration ?: C.TIME_UNSET
        if (playerDuration != C.TIME_UNSET && playerDuration > 0L) {
            return playerDuration
        }
        val repoSeconds = data?.durationSeconds ?: 0L
        return if (repoSeconds > 0L) repoSeconds * 1000L else 0L
    }

    companion object {
        val SUPPORTED_SPEEDS: List<Float> = listOf(
            1.0f, 1.5f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f
        )
        private const val PERF_TAG = "PureTubePerf"
        private const val PLAYBACK_DIAG_TAG = "NeyakoPlayback"
        private const val NORMAL_PITCH = 1.0f
        private const val SEEK_STEP_MS = 10_000L
        private const val AUTOPLAY_COUNTDOWN_SECONDS = 5
        private const val MAX_STANDALONE_HISTORY = 20
        private const val COMMENTS_AFTER_READY_DELAY_MS = 600L
        private const val RELATED_AFTER_READY_DELAY_MS = 450L
        private const val FIRST_FRAME_READY_FALLBACK_MS = 350L
        private const val PREFETCH_LEAD_MS = 25_000L
        private const val PROGRESS_POLL_INTERVAL_MS = 250L
        private const val POSITION_TRACK_INTERVAL_MS = 1_000L
        private const val REWIND_DETECT_MIN_PREV_MS = 30_000L
        private const val REWIND_DETECT_THRESHOLD_MS = 3_000L
        private const val PREMATURE_END_MARGIN_MS = 15_000L
        private const val END_OF_VIDEO_RESET_MARGIN_MS = 3_000L
    }
}

private suspend fun <T> ListenableFuture<T>.awaitResult(context: Context): T =
    suspendCancellableCoroutine { continuation ->
        addListener(
            {
                if (isCancelled) {
                    continuation.cancel()
                    return@addListener
                }
                try {
                    continuation.resume(get())
                } catch (t: Throwable) {
                    continuation.resumeWithException(t.cause ?: t)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        continuation.invokeOnCancellation {
            cancel(false)
        }
    }
