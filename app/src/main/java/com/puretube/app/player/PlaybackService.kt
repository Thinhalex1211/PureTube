package com.puretube.app.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.puretube.app.MainActivity
import com.puretube.app.R
import com.puretube.app.data.extractor.PureTubeHttpClient
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Foreground [MediaSessionService] hosting PureTube's [ExoPlayer] instance.
 *
 * Uses a connection-pooled [OkHttpDataSource.Factory] and tuned [DefaultLoadControl]
 * so separated HD/4K [MergingMediaSource] streams play smoothly from `1x` to `8x`.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var forwardingPlayer: PureTubeForwardingPlayer? = null

    @Volatile
    private var isBackgroundAudioMode: Boolean = false

    @Volatile
    private var isTransitioningQueueTrack: Boolean = false

    override fun onCreate() {
        super.onCreate()

        // Reuse the process-wide HTTP/2 singleton so extraction and video/audio streaming share
        // DNS cache, TLS sessions, and pooled connections.
        val okHttpDataSourceFactory = OkHttpDataSource.Factory(PureTubeHttpClient.instance)
        val chunkedDataSourceFactory = ChunkedHttpDataSource.Factory(okHttpDataSourceFactory)
        val defaultMediaSourceFactory = DefaultMediaSourceFactory(chunkedDataSourceFactory)
        val pureTubeMediaSourceFactory = PureTubeMediaSourceFactory(
            delegate = defaultMediaSourceFactory,
            chunkedDataSourceFactory = chunkedDataSourceFactory,
            directOkHttpDataSourceFactory = okHttpDataSourceFactory
        )

        val renderersFactory = DefaultRenderersFactory(this).apply {
            setEnableDecoderFallback(true)
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_REBUFFER_MS
            )
            .setTargetBufferBytes(TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(pureTubeMediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .setSeekBackIncrementMs(SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(SEEK_INCREMENT_MS)
            .build()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val wrappedPlayer = PureTubeForwardingPlayer(
            wrapped = player,
            onSkipNext = {
                mediaSession?.broadcastCustomCommand(COMMAND_ON_SKIP_NEXT, Bundle.EMPTY)
            },
            onSkipPrevious = {
                mediaSession?.broadcastCustomCommand(COMMAND_ON_SKIP_PREVIOUS, Bundle.EMPTY)
            }
        )
        forwardingPlayer = wrappedPlayer

        mediaSession = MediaSession.Builder(this, wrappedPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(PureTubeSessionCallback())
            .build()

        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                val args = Bundle().apply {
                    putString(EXTRA_MEDIA_ID, player.currentMediaItem?.mediaId)
                }
                mediaSession?.broadcastCustomCommand(COMMAND_ON_FIRST_FRAME, args)
            }
        })

        val defaultProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelName(R.string.media_notification_channel_name)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_stat_neyako)
            }
        setMediaNotificationProvider(
            GatedMediaNotificationProvider(
                delegate = defaultProvider,
                isBackgroundAudioEnabled = { isBackgroundAudioMode }
            )
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean
    ) {
        if (!isBackgroundAudioMode) {
            clearForegroundAndNotifications()
            return
        }
        super.onUpdateNotification(session, /* startInForegroundRequired = */ true)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepAliveInBackground = isBackgroundAudioMode && (
            isTransitioningQueueTrack ||
                (player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED)
            )
        if (!keepAliveInBackground) {
            isBackgroundAudioMode = false
            isTransitioningQueueTrack = false
            clearForegroundAndNotifications()
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        isBackgroundAudioMode = false
        isTransitioningQueueTrack = false
        clearForegroundAndNotifications()
        forwardingPlayer = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun clearForegroundAndNotifications() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        NotificationManagerCompat.from(this).cancelAll()
    }

    private inner class PureTubeSessionCallback : MediaSession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val availableSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(COMMAND_SET_BACKGROUND_AUDIO_MODE)
                .add(COMMAND_SYNC_QUEUE_STATE)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(availableSessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_SET_BACKGROUND_AUDIO_MODE -> {
                    val enabled = args.getBoolean(EXTRA_BACKGROUND_AUDIO_ENABLED, false)
                    isBackgroundAudioMode = enabled
                    if (enabled) {
                        val player = session.player
                        if (player.playbackState == Player.STATE_ENDED && !isTransitioningQueueTrack) {
                            player.seekTo(0L)
                        }
                        player.playWhenReady = true
                        if (player.playbackState == Player.STATE_READY ||
                            player.playbackState == Player.STATE_BUFFERING
                        ) {
                            player.play()
                        }
                        onUpdateNotification(session, /* startInForegroundRequired = */ true)
                    } else {
                        isTransitioningQueueTrack = false
                        clearForegroundAndNotifications()
                        triggerNotificationUpdate()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                ACTION_SYNC_QUEUE_STATE -> {
                    val canPrev = args.getBoolean(EXTRA_CAN_SKIP_PREVIOUS, false)
                    val canNext = args.getBoolean(EXTRA_CAN_SKIP_NEXT, false)
                    val transitioning = args.getBoolean(EXTRA_IS_TRANSITIONING_QUEUE, false)
                    isTransitioningQueueTrack = transitioning
                    forwardingPlayer?.setQueueCapabilities(
                        canSkipPrevious = canPrev,
                        canSkipNext = canNext
                    )
                    if (isBackgroundAudioMode && transitioning) {
                        onUpdateNotification(session, /* startInForegroundRequired = */ true)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.mapTo(mutableListOf(), ::resolveIncomingMediaItem)
            return Futures.immediateFuture(resolved)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val resolved = mediaItems.map(::resolveIncomingMediaItem)
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(resolved, startIndex, startPositionMs)
            )
        }

        private fun resolveIncomingMediaItem(item: MediaItem): MediaItem {
            val extras = item.requestMetadata.extras ?: item.mediaMetadata.extras ?: Bundle.EMPTY
            val resolvedUri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
            val updatedMetadata = item.mediaMetadata.buildUpon()
                .setExtras(extras)
                .build()
            return item.buildUpon()
                .setUri(resolvedUri)
                .setMediaMetadata(updatedMetadata)
                .build()
        }
    }

    private class PureTubeMediaSourceFactory(
        private val delegate: DefaultMediaSourceFactory,
        private val chunkedDataSourceFactory: HttpDataSource.Factory,
        private val directOkHttpDataSourceFactory: HttpDataSource.Factory
    ) : MediaSource.Factory {

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            val extras = mediaItem.mediaMetadata.extras ?: mediaItem.requestMetadata.extras
            val videoUrl = extras?.getString(EXTRA_VIDEO_URL)
                ?: mediaItem.localConfiguration?.uri?.toString()
            val audioUrl = extras?.getString(EXTRA_AUDIO_URL)
            val isHls = extras?.getBoolean(EXTRA_IS_HLS, false) == true
            val isMuxed = !isHls && audioUrl.isNullOrBlank()
            val customUserAgent = extras?.getString(EXTRA_USER_AGENT)?.takeIf { it.isNotBlank() }
            val customOrigin = extras?.getString(EXTRA_ORIGIN)?.takeIf { it.isNotBlank() }
            val customReferer = extras?.getString(EXTRA_REFERER)?.takeIf { it.isNotBlank() }
            val customCookie = extras?.getString(EXTRA_COOKIE_HEADER)?.takeIf { it.isNotBlank() }
            val sendCookies = extras?.getBoolean(EXTRA_SEND_COOKIES, customCookie != null) == true
            val disableQueryRange = extras?.getBoolean(EXTRA_DISABLE_QUERY_RANGE, false) == true
            val hasCustomHeaders = sendCookies ||
                customUserAgent != null ||
                customOrigin != null ||
                customReferer != null
            // Never wrap HLS (.m3u8), muxed streams, or alternate-client URLs (ANDROID_VR / TVHTML5 / MWEB)
            // in ChunkedHttpDataSource so signed URLs keep standard HTTP Range headers untouched.
            val bypassChunking = isHls || isMuxed || disableQueryRange || hasCustomHeaders
            val activeDataSourceFactory: HttpDataSource.Factory = if (bypassChunking) {
                if (hasCustomHeaders) {
                    OkHttpDataSource.Factory(PureTubeHttpClient.instance).apply {
                        if (customUserAgent != null) {
                            setUserAgent(customUserAgent)
                        }
                        val headers = LinkedHashMap<String, String>()
                        if (sendCookies && customCookie != null) {
                            headers["Cookie"] = customCookie
                        }
                        if (customOrigin != null) {
                            headers["Origin"] = customOrigin
                        }
                        if (customReferer != null) {
                            headers["Referer"] = customReferer
                        }
                        if (headers.isNotEmpty()) {
                            setDefaultRequestProperties(headers)
                        }
                    }
                } else {
                    directOkHttpDataSourceFactory
                }
            } else {
                chunkedDataSourceFactory
            }

            if (isHls && !videoUrl.isNullOrBlank()) {
                val hlsItem = MediaItem.Builder()
                    .setUri(videoUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
                return HlsMediaSource.Factory(activeDataSourceFactory).createMediaSource(hlsItem)
            }

            if (!videoUrl.isNullOrBlank() && !audioUrl.isNullOrBlank()) {
                val progressiveFactory = ProgressiveMediaSource.Factory(activeDataSourceFactory)
                val videoItem = MediaItem.Builder()
                    .setUri(videoUrl)
                    .setMimeType(extras?.getString(EXTRA_VIDEO_MIME))
                    .build()
                val audioItem = MediaItem.Builder()
                    .setUri(audioUrl)
                    .setMimeType(extras?.getString(EXTRA_AUDIO_MIME))
                    .build()

                val videoSource = progressiveFactory.createMediaSource(videoItem)
                val audioSource = progressiveFactory.createMediaSource(audioItem)
                return MergingMediaSource(
                    /* adjustPeriodTimeOffsets = */ true,
                    /* clipDurations = */ true,
                    videoSource,
                    audioSource
                )
            }

            return if (bypassChunking) {
                DefaultMediaSourceFactory(activeDataSourceFactory).createMediaSource(mediaItem)
            } else {
                delegate.createMediaSource(mediaItem)
            }
        }

        override fun setDrmSessionManagerProvider(
            drmSessionManagerProvider: DrmSessionManagerProvider
        ): MediaSource.Factory {
            delegate.setDrmSessionManagerProvider(drmSessionManagerProvider)
            return this
        }

        override fun setLoadErrorHandlingPolicy(
            loadErrorHandlingPolicy: LoadErrorHandlingPolicy
        ): MediaSource.Factory {
            delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            return this
        }

        override fun getSupportedTypes(): IntArray = delegate.supportedTypes
    }

    private class PureTubeForwardingPlayer(
        wrapped: Player,
        private val onSkipNext: () -> Unit,
        private val onSkipPrevious: () -> Unit
    ) : ForwardingPlayer(wrapped) {

        private val listeners = CopyOnWriteArraySet<Player.Listener>()

        @Volatile
        private var canSkipPrevious: Boolean = false

        @Volatile
        private var canSkipNext: Boolean = false

        fun setQueueCapabilities(canSkipPrevious: Boolean, canSkipNext: Boolean) {
            if (this.canSkipPrevious == canSkipPrevious && this.canSkipNext == canSkipNext) return
            this.canSkipPrevious = canSkipPrevious
            this.canSkipNext = canSkipNext
            val updated = availableCommands
            listeners.forEach { listener ->
                listener.onAvailableCommandsChanged(updated)
            }
        }

        override fun addListener(listener: Player.Listener) {
            listeners.add(listener)
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            listeners.remove(listener)
            super.removeListener(listener)
        }

        override fun getAvailableCommands(): Player.Commands {
            val builder = super.getAvailableCommands().buildUpon()
            if (canSkipPrevious) {
                builder.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                builder.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            } else {
                builder.remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                builder.remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            if (canSkipNext) {
                builder.add(Player.COMMAND_SEEK_TO_NEXT)
                builder.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            } else {
                builder.remove(Player.COMMAND_SEEK_TO_NEXT)
                builder.remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            return builder.build()
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return when (command) {
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> canSkipPrevious
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> canSkipNext
                else -> super.isCommandAvailable(command)
            }
        }

        override fun hasPreviousMediaItem(): Boolean = canSkipPrevious

        override fun hasNextMediaItem(): Boolean = canSkipNext

        override fun seekToPrevious() {
            if (canSkipPrevious) {
                onSkipPrevious()
            } else {
                super.seekTo(0L)
            }
        }

        override fun seekToPreviousMediaItem() {
            if (canSkipPrevious) {
                onSkipPrevious()
            } else {
                super.seekTo(0L)
            }
        }

        override fun seekToNext() {
            if (canSkipNext) {
                onSkipNext()
            }
        }

        override fun seekToNextMediaItem() {
            if (canSkipNext) {
                onSkipNext()
            }
        }
    }

    private class GatedMediaNotificationProvider(
        private val delegate: MediaNotification.Provider,
        private val isBackgroundAudioEnabled: () -> Boolean
    ) : MediaNotification.Provider {

        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback
        ): MediaNotification {
            val gatedCallback = MediaNotification.Provider.Callback { updatedNotification ->
                if (isBackgroundAudioEnabled()) {
                    onNotificationChangedCallback.onNotificationChanged(updatedNotification)
                }
            }
            return delegate.createNotification(
                mediaSession,
                customLayout,
                actionFactory,
                gatedCallback
            )
        }

        override fun handleCustomCommand(
            session: MediaSession,
            action: String,
            extras: Bundle
        ): Boolean = delegate.handleCustomCommand(session, action, extras)
    }

    companion object {
        private const val SEEK_INCREMENT_MS = 10_000L

        // Fast-start initial playback (500ms) with generous background buffer for 1080p at 1x-8x speed
        private const val MIN_BUFFER_MS = 20_000
        private const val MAX_BUFFER_MS = 50_000
        private const val BUFFER_FOR_PLAYBACK_MS = 500
        private const val BUFFER_FOR_REBUFFER_MS = 1_500
        private const val TARGET_BUFFER_BYTES = 64 * 1024 * 1024

        const val ACTION_SET_BACKGROUND_AUDIO_MODE = "com.puretube.app.action.SET_BACKGROUND_AUDIO_MODE"
        const val EXTRA_BACKGROUND_AUDIO_ENABLED = "puretube_background_audio_enabled"
        val COMMAND_SET_BACKGROUND_AUDIO_MODE = SessionCommand(ACTION_SET_BACKGROUND_AUDIO_MODE, Bundle.EMPTY)

        const val ACTION_SYNC_QUEUE_STATE = "com.puretube.app.action.SYNC_QUEUE_STATE"
        const val EXTRA_CAN_SKIP_PREVIOUS = "puretube_can_skip_prev"
        const val EXTRA_CAN_SKIP_NEXT = "puretube_can_skip_next"
        const val EXTRA_IS_TRANSITIONING_QUEUE = "puretube_is_transitioning_queue"
        val COMMAND_SYNC_QUEUE_STATE = SessionCommand(ACTION_SYNC_QUEUE_STATE, Bundle.EMPTY)

        const val ACTION_ON_SKIP_NEXT = "com.puretube.app.event.SKIP_NEXT"
        const val ACTION_ON_SKIP_PREVIOUS = "com.puretube.app.event.SKIP_PREVIOUS"
        const val ACTION_ON_FIRST_FRAME = "com.puretube.app.event.FIRST_FRAME"
        const val EXTRA_MEDIA_ID = "puretube_media_id"
        val COMMAND_ON_SKIP_NEXT = SessionCommand(ACTION_ON_SKIP_NEXT, Bundle.EMPTY)
        val COMMAND_ON_SKIP_PREVIOUS = SessionCommand(ACTION_ON_SKIP_PREVIOUS, Bundle.EMPTY)
        val COMMAND_ON_FIRST_FRAME = SessionCommand(ACTION_ON_FIRST_FRAME, Bundle.EMPTY)

        const val EXTRA_VIDEO_URL = "puretube_video_url"
        const val EXTRA_AUDIO_URL = "puretube_audio_url"
        const val EXTRA_IS_HLS = "puretube_is_hls"
        const val EXTRA_VIDEO_MIME = "puretube_video_mime"
        const val EXTRA_AUDIO_MIME = "puretube_audio_mime"
        const val EXTRA_USER_AGENT = "puretube_user_agent"
        const val EXTRA_ORIGIN = "puretube_origin"
        const val EXTRA_REFERER = "puretube_referer"
        const val EXTRA_COOKIE_HEADER = "puretube_cookie_header"
        const val EXTRA_SEND_COOKIES = "puretube_send_cookies"
        const val EXTRA_DISABLE_QUERY_RANGE = "puretube_disable_query_range"
    }
}
