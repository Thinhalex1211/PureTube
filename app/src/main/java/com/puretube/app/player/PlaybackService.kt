package com.puretube.app.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.puretube.app.MainActivity
import com.puretube.app.R
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Foreground [MediaSessionService] hosting PureTube's [ExoPlayer] instance.
 *
 * Uses a connection-pooled [OkHttpDataSource.Factory] and tuned [DefaultLoadControl]
 * so separated HD/4K [MergingMediaSource] streams play smoothly from `1x` to `8x`.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var streamingHttpClient: OkHttpClient? = null

    override fun onCreate() {
        super.onCreate()

        val okHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
            .connectTimeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        streamingHttpClient = okHttpClient

        val okHttpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val chunkedDataSourceFactory = ChunkedHttpDataSource.Factory(okHttpDataSourceFactory)
        val defaultMediaSourceFactory = DefaultMediaSourceFactory(chunkedDataSourceFactory)
        val pureTubeMediaSourceFactory = PureTubeMediaSourceFactory(
            delegate = defaultMediaSourceFactory,
            httpDataSourceFactory = chunkedDataSourceFactory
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

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .setCallback(PureTubeSessionCallback())
            .build()

        val notificationProvider = DefaultMediaNotificationProvider(this).apply {
            setSmallIcon(R.drawable.ic_stat_puretube)
        }
        setMediaNotificationProvider(notificationProvider)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.playbackState == Player.STATE_ENDED) {
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        streamingHttpClient?.dispatcher?.executorService?.shutdown()
        streamingHttpClient?.connectionPool?.evictAll()
        streamingHttpClient = null
        super.onDestroy()
    }

    private class PureTubeSessionCallback : MediaSession.Callback {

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
        private val httpDataSourceFactory: HttpDataSource.Factory
    ) : MediaSource.Factory {

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            val extras = mediaItem.mediaMetadata.extras ?: mediaItem.requestMetadata.extras
            val videoUrl = extras?.getString(EXTRA_VIDEO_URL)
                ?: mediaItem.localConfiguration?.uri?.toString()
            val audioUrl = extras?.getString(EXTRA_AUDIO_URL)
            val isHls = extras?.getBoolean(EXTRA_IS_HLS, false) == true

            if (!videoUrl.isNullOrBlank() && !audioUrl.isNullOrBlank()) {
                val progressiveFactory = ProgressiveMediaSource.Factory(httpDataSourceFactory)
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

            if (isHls && !videoUrl.isNullOrBlank()) {
                val hlsItem = MediaItem.Builder()
                    .setUri(videoUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
                return delegate.createMediaSource(hlsItem)
            }

            return delegate.createMediaSource(mediaItem)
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

    companion object {
        private const val MAX_IDLE_CONNECTIONS = 8
        private const val KEEP_ALIVE_MINUTES = 5L
        private const val HTTP_TIMEOUT_SECONDS = 20L
        private const val SEEK_INCREMENT_MS = 10_000L

        // Tuned for fast initial start (~1.5s) and ample ahead buffer for 1080p at 1x-8x speed
        private const val MIN_BUFFER_MS = 20_000
        private const val MAX_BUFFER_MS = 50_000
        private const val BUFFER_FOR_PLAYBACK_MS = 1_500
        private const val BUFFER_FOR_REBUFFER_MS = 2_500
        private const val TARGET_BUFFER_BYTES = 64 * 1024 * 1024

        const val EXTRA_VIDEO_URL = "puretube_video_url"
        const val EXTRA_AUDIO_URL = "puretube_audio_url"
        const val EXTRA_IS_HLS = "puretube_is_hls"
        const val EXTRA_VIDEO_MIME = "puretube_video_mime"
        const val EXTRA_AUDIO_MIME = "puretube_audio_mime"
    }
}
