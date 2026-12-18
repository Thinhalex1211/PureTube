package com.puretube.app.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.puretube.app.data.extractor.CommentsRepository
import com.puretube.app.data.extractor.CommentsUiState
import com.puretube.app.data.extractor.ExtractedStreamData
import com.puretube.app.data.extractor.RelatedVideoItem
import com.puretube.app.data.extractor.StreamExtractionState
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.extractor.VideoQualityOption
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
    val viewCount: Long = -1L,
    val uploadDateText: String = "",
    val description: String = "",
    val isLoadingStreams: Boolean = false,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val isLiveStream: Boolean = false,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val qualityOptions: List<VideoQualityOption> = emptyList(),
    val selectedQuality: VideoQualityOption? = null,
    val relatedVideos: List<RelatedVideoItem> = emptyList(),
    val errorMessage: String? = null,
    val canFallbackToWebView: Boolean = false
)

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
    private val commentsRepository: CommentsRepository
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

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var loadJob: Job? = null
    private var commentsDelayJob: Job? = null
    private var progressJob: Job? = null

    private var currentStreamData: ExtractedStreamData? = null
    private var lastRequestedInput: String = ""
    private var hasAttemptedMuxedFallback: Boolean = false
    private var hasAttemptedHlsFallback: Boolean = false
    private var progressUpdatesEnabled: Boolean = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            syncProgressSnapshot()
            syncProgressPolling()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = mediaController
            val buffering = playbackState == Player.STATE_BUFFERING
            val duration = resolveDurationMs(ctrl, currentStreamData)

            if (playbackState == Player.STATE_READY && ctrl != null) {
                val targetSpeed = _uiState.value.playbackSpeed
                if (ctrl.playbackParameters.speed != targetSpeed) {
                    ctrl.playbackParameters = PlaybackParameters(targetSpeed, NORMAL_PITCH)
                }
            }

            _uiState.update { state ->
                state.copy(
                    isBuffering = buffering,
                    durationMs = duration
                )
            }
            syncProgressSnapshot()
            syncProgressPolling()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            val snapped = SUPPORTED_SPEEDS.minByOrNull { kotlin.math.abs(it - playbackParameters.speed) }
            if (snapped != null && kotlin.math.abs(snapped - playbackParameters.speed) < 0.05f) {
                _uiState.update { it.copy(playbackSpeed = snapped) }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val data = currentStreamData
            val selected = _uiState.value.selectedQuality
            val muxedFallback = data?.muxedFallbackOption

            if (data != null &&
                selected?.isVideoOnly == true &&
                muxedFallback != null &&
                !hasAttemptedMuxedFallback
            ) {
                hasAttemptedMuxedFallback = true
                val savedPosition = mediaController?.currentPosition?.coerceAtLeast(0L) ?: 0L
                val wasPlaying = mediaController?.playWhenReady ?: true
                prepareOptionOnController(
                    data = data,
                    option = muxedFallback,
                    useHls = false,
                    startPositionMs = savedPosition,
                    playWhenReady = wasPlaying
                )
                return
            }

            val hlsUrl = data?.hlsUrl
            if (data != null && !hlsUrl.isNullOrBlank() && selected != null && !hasAttemptedHlsFallback) {
                hasAttemptedHlsFallback = true
                prepareHlsOnController(data = data, hlsUrl = hlsUrl, playWhenReady = true)
                return
            }

            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "Không thể phát luồng video (${error.errorCodeName}). Bạn có thể thử lại hoặc dùng Chế độ dự phòng (WebView).",
                    canFallbackToWebView = it.watchUrl.isNotBlank()
                )
            }
        }
    }

    fun connect() {
        if (mediaController != null || controllerFuture != null) return

        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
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
                        syncSnapshotFromController(controller)
                    }
                    .onFailure {
                        controllerFuture = null
                    }
            },
            ContextCompat.getMainExecutor(appContext)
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

        lastRequestedInput = trimmed
        hasAttemptedMuxedFallback = false
        hasAttemptedHlsFallback = false
        connect()

        loadJob?.cancel()
        commentsDelayJob?.cancel()
        loadJob = scope.launch {
            val parsedId = StreamRepository.extractVideoId(trimmed) ?: trimmed
            val fallbackWatchUrl = if (trimmed.startsWith("http")) {
                trimmed
            } else {
                "https://www.youtube.com/watch?v=$parsedId"
            }

            _progress.value = PlaybackProgress()
            commentsRepository.clear()
            _uiState.update {
                it.copy(
                    videoId = parsedId,
                    watchUrl = fallbackWatchUrl,
                    title = "Đang tải video...",
                    uploaderName = "",
                    uploaderAvatarUrl = null,
                    uploaderSubscriberCount = -1L,
                    viewCount = -1L,
                    uploadDateText = "",
                    description = "",
                    isLoadingStreams = true,
                    isBuffering = false,
                    isPlaying = false,
                    durationMs = 0L,
                    qualityOptions = emptyList(),
                    selectedQuality = null,
                    relatedVideos = emptyList(),
                    errorMessage = null,
                    canFallbackToWebView = true
                )
            }

            when (val extraction = streamRepository.loadStreams(trimmed)) {
                is StreamExtractionState.Success -> {
                    val data = extraction.data
                    currentStreamData = data

                    val controller = awaitController()
                    if (controller == null) {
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
                    if (initialOption != null) {
                        prepareOptionOnController(
                            data = data,
                            option = initialOption,
                            useHls = false,
                            startPositionMs = 0L,
                            playWhenReady = true
                        )
                        scheduleCommentsLoad(data.videoId, data.watchUrl)
                    } else if (!data.hlsUrl.isNullOrBlank()) {
                        prepareHlsOnController(
                            data = data,
                            hlsUrl = data.hlsUrl,
                            playWhenReady = true
                        )
                        scheduleCommentsLoad(data.videoId, data.watchUrl)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoadingStreams = false,
                                errorMessage = "Không tìm thấy luồng phát phù hợp.",
                                canFallbackToWebView = true
                            )
                        }
                    }
                }

                is StreamExtractionState.Error -> {
                    _uiState.update {
                        it.copy(
                            videoId = extraction.videoId,
                            watchUrl = extraction.watchUrl,
                            title = "Không thể trích xuất video",
                            isLoadingStreams = false,
                            isBuffering = false,
                            errorMessage = extraction.message,
                            canFallbackToWebView = extraction.watchUrl.isNotBlank()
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
            playVideo(lastRequestedInput)
        }
    }

    fun selectQuality(option: VideoQualityOption) {
        val data = currentStreamData ?: return
        val controller = mediaController ?: return
        if (_uiState.value.selectedQuality?.id == option.id) return

        hasAttemptedMuxedFallback = false
        hasAttemptedHlsFallback = false
        val savedPositionMs = controller.currentPosition.coerceAtLeast(0L)
        val wasPlaying = controller.playWhenReady

        prepareOptionOnController(
            data = data,
            option = option,
            useHls = false,
            startPositionMs = savedPositionMs,
            playWhenReady = wasPlaying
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
            controller.seekTo(0L)
            controller.playWhenReady = true
            controller.play()
        } else if (controller.isPlaying) {
            controller.pause()
        } else {
            controller.play()
        }
    }

    fun pause() {
        mediaController?.pause()
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val duration = resolveDurationMs(controller, currentStreamData)
        val clamped = if (duration > 0L) {
            positionMs.coerceIn(0L, duration)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        controller.seekTo(clamped)
        _progress.update {
            it.copy(positionMs = clamped, durationMs = duration)
        }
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
        loadJob?.cancel()
        commentsDelayJob?.cancel()
        progressJob?.cancel()
        progressUpdatesEnabled = false
        currentStreamData = null
        if (_isBackgroundAudioMode.value) {
            _isBackgroundAudioMode.value = false
        }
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
        loadJob?.cancel()
        commentsDelayJob?.cancel()
        progressJob?.cancel()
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
        playWhenReady: Boolean
    ) {
        val controller = mediaController ?: return
        val savedSpeed = _uiState.value.playbackSpeed
        val resolvedDurationMs = if (data.durationSeconds > 0L) {
            data.durationSeconds * 1000L
        } else {
            _uiState.value.durationMs
        }

        val extras = Bundle().apply {
            putString(PlaybackService.EXTRA_VIDEO_URL, option.videoUrl)
            if (!option.audioUrl.isNullOrBlank()) {
                putString(PlaybackService.EXTRA_AUDIO_URL, option.audioUrl)
            }
            putBoolean(PlaybackService.EXTRA_IS_HLS, useHls)
            option.videoMimeType?.let { putString(PlaybackService.EXTRA_VIDEO_MIME, it) }
            option.audioMimeType?.let { putString(PlaybackService.EXTRA_AUDIO_MIME, it) }
        }

        val mediaItem = buildMediaItem(
            videoId = data.videoId,
            uri = option.videoUrl,
            title = data.title,
            uploaderName = data.uploaderName,
            thumbnailUrl = data.thumbnailUrl,
            extras = extras
        )

        _progress.value = PlaybackProgress(
            positionMs = startPositionMs,
            bufferedPositionMs = startPositionMs,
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
                viewCount = data.viewCount,
                uploadDateText = data.uploadDateText,
                description = data.description,
                isLoadingStreams = false,
                isBuffering = true,
                isLiveStream = data.isLiveStream,
                durationMs = resolvedDurationMs,
                qualityOptions = data.qualityOptions,
                selectedQuality = option,
                relatedVideos = data.relatedVideos,
                errorMessage = null,
                canFallbackToWebView = data.watchUrl.isNotBlank()
            )
        }

        controller.setMediaItem(mediaItem, startPositionMs)
        controller.playbackParameters = PlaybackParameters(savedSpeed, NORMAL_PITCH)
        controller.playWhenReady = playWhenReady
        controller.prepare()
        syncProgressPolling()
    }

    private fun prepareHlsOnController(
        data: ExtractedStreamData,
        hlsUrl: String,
        playWhenReady: Boolean
    ) {
        val controller = mediaController ?: return
        val savedSpeed = _uiState.value.playbackSpeed

        val extras = Bundle().apply {
            putString(PlaybackService.EXTRA_VIDEO_URL, hlsUrl)
            putBoolean(PlaybackService.EXTRA_IS_HLS, true)
        }

        val mediaItem = buildMediaItem(
            videoId = data.videoId,
            uri = hlsUrl,
            title = data.title,
            uploaderName = data.uploaderName,
            thumbnailUrl = data.thumbnailUrl,
            extras = extras
        )

        _progress.value = PlaybackProgress()
        _uiState.update {
            it.copy(
                videoId = data.videoId,
                watchUrl = data.watchUrl,
                title = data.title,
                uploaderName = data.uploaderName,
                uploaderAvatarUrl = data.uploaderAvatarUrl,
                uploaderSubscriberCount = data.uploaderSubscriberCount,
                viewCount = data.viewCount,
                uploadDateText = data.uploadDateText,
                description = data.description,
                isLoadingStreams = false,
                isBuffering = true,
                isLiveStream = data.isLiveStream,
                qualityOptions = emptyList(),
                selectedQuality = null,
                relatedVideos = data.relatedVideos,
                errorMessage = null,
                canFallbackToWebView = data.watchUrl.isNotBlank()
            )
        }

        controller.setMediaItem(mediaItem, 0L)
        controller.playbackParameters = PlaybackParameters(savedSpeed, NORMAL_PITCH)
        controller.playWhenReady = playWhenReady
        controller.prepare()
        syncProgressPolling()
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
                    .setTitle(title)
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
        _uiState.update { state ->
            state.copy(
                isPlaying = controller.isPlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                durationMs = resolveDurationMs(controller, currentStreamData)
            )
        }
        syncProgressSnapshot()
        syncProgressPolling()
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

    private fun scheduleCommentsLoad(videoId: String, watchUrl: String) {
        commentsDelayJob?.cancel()
        commentsDelayJob = scope.launch {
            delay(COMMENTS_LOAD_DELAY_MS)
            commentsRepository.loadComments(videoId, watchUrl)
        }
    }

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
        private const val NORMAL_PITCH = 1.0f
        private const val SEEK_STEP_MS = 10_000L
        private const val COMMENTS_LOAD_DELAY_MS = 350L
        private const val PROGRESS_POLL_INTERVAL_MS = 250L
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
