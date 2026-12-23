package com.puretube.app.data.extractor

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import androidx.core.text.HtmlCompat
import com.puretube.app.data.playlist.PlaylistVideoItem
import com.puretube.app.data.playlist.RemotePlaylistData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Lightweight preview metadata captured immediately at click time so the player displays
 * the real thumbnail, title, and channel before stream extraction completes.
 */
data class InitialVideoPreview(
    val videoId: String,
    val watchUrl: String = "",
    val title: String = "",
    val uploaderName: String = "",
    val thumbnailUrl: String? = null,
    val clickedAtElapsedMs: Long = 0L
)

/**
 * Result of [StreamRepository.loadStreamsWithMeta] indicating whether data came from RAM LRU cache.
 */
data class StreamLoadOutcome(
    val state: StreamExtractionState,
    val fromCache: Boolean
)

private data class CachedStreamEntry(
    val data: ExtractedStreamData,
    val cachedAtMs: Long,
    val ttlMs: Long
)

/**
 * Represents a playable quality choice extracted for a YouTube video.
 *
 * When [isVideoOnly] is true, [audioUrl] holds the paired audio stream URL for `MergingMediaSource`.
 * When [isVideoOnly] is false, [videoUrl] is a muxed stream containing both video and audio.
 */
data class VideoQualityOption(
    val id: String,
    val label: String,
    val resolution: String,
    val height: Int,
    val fps: Int,
    val bitrate: Int,
    val codec: String?,
    val videoUrl: String,
    val audioUrl: String?,
    val isVideoOnly: Boolean,
    val videoMimeType: String?,
    val audioMimeType: String?
)

/**
 * Related video suggestion shown underneath the portrait player.
 */
data class RelatedVideoItem(
    val videoId: String,
    val title: String,
    val uploaderName: String,
    val durationSeconds: Long,
    val viewCount: Long,
    val thumbnailUrl: String?,
    val watchUrl: String
)

/**
 * Clean extracted stream payload and rich metadata for a YouTube video.
 */
data class ExtractedStreamData(
    val videoId: String,
    val watchUrl: String,
    val title: String,
    val uploaderName: String,
    val uploaderAvatarUrl: String?,
    val uploaderSubscriberCount: Long,
    val thumbnailUrl: String?,
    val viewCount: Long,
    val uploadDateText: String,
    val description: String,
    val durationSeconds: Long,
    val isLiveStream: Boolean,
    val hlsUrl: String?,
    val qualityOptions: List<VideoQualityOption>,
    val defaultOption: VideoQualityOption?,
    val muxedFallbackOption: VideoQualityOption?,
    val relatedVideos: List<RelatedVideoItem>,
    val preferredUserAgent: String? = null,
    val preferredCookieHeader: String? = null,
    val fromAuthenticatedFallback: Boolean = false,
    val sourceClientName: String? = null,
    val authProfile: StreamAuthProfile? = null,
    val preferHlsPlayback: Boolean = false,
    val playbackTracking: PlaybackTrackingUrls? = null
)

/**
 * Represents the lifecycle of stream extraction for UI and player observation.
 */
sealed interface StreamExtractionState {
    data object Idle : StreamExtractionState
    data class Loading(val videoId: String, val watchUrl: String) : StreamExtractionState
    data class Success(val data: ExtractedStreamData) : StreamExtractionState
    data class Error(
        val videoId: String,
        val watchUrl: String,
        val message: String,
        val isCaptchaOrBlocked: Boolean = false,
        val isLoginRequired: Boolean = false,
        val diagnosticDetail: String? = null,
        val cause: Throwable? = null
    ) : StreamExtractionState
}

private class ExtractionDiagnosticException(
    val t1Diag: String,
    val t2Diag: String,
    cause: Throwable
) : RuntimeException(cause.message, cause)

/**
 * Extracts clean video and audio streams from YouTube using NewPipeExtractor on [Dispatchers.IO].
 *
 * Uses a 2-tier strategy:
 * - Tier 1: standard anonymous extraction via [StreamInfo.getInfo].
 * - Tier 2: when YouTube returns `LOGIN_REQUIRED` / bot block and a Google session exists in
 *   WebView `CookieManager` (and the setting is enabled), retries once with host-scoped
 *   `Cookie` + `SAPISIDHASH` and falls back to parsing `m.youtube.com` `ytInitialPlayerResponse`.
 */
class StreamRepository(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = { System.nanoTime() / 1_000_000L },
    private val downloader: OkHttpDownloader? = null,
    private val useAuthForIpBlockProvider: () -> Boolean = { true },
    private val userAgentProvider: () -> String? = { null },
    private val poTokenMinter: (suspend (videoId: String) -> Boolean)? = null
) {
    private val repoScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _extractionState = MutableStateFlow<StreamExtractionState>(StreamExtractionState.Idle)
    val extractionState: StateFlow<StreamExtractionState> = _extractionState.asStateFlow()

    private val _lastSourceDiagnostic = MutableStateFlow("")
    val lastSourceDiagnostic: StateFlow<String> = _lastSourceDiagnostic.asStateFlow()

    private val probeClient by lazy {
        PureTubeHttpClient.instance.newBuilder()
            .connectTimeout(FAST_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(FAST_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(FAST_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(FAST_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private val latestRequestToken = AtomicLong(0L)
    private val hasHardwareAv1Decoder: Boolean by lazy { detectHardwareAv1Support() }

    @Volatile
    private var prefetchCircuitBroken: Boolean = false

    @Volatile
    var webViewPlayerFetcher: (
        suspend (
            videoId: String,
            mobileAuth: YouTubeAuthContext?,
            wwwAuth: YouTubeAuthContext?,
            useAuth: Boolean,
            poToken: String?,
            visitorData: String?,
            excludedClients: Set<String>
        ) -> WebViewInnerTubeResult
    )? = null

    @Volatile
    var webViewNextFetcher: (
        suspend (
            videoId: String,
            mobileAuth: YouTubeAuthContext?,
            wwwAuth: YouTubeAuthContext?
        ) -> String?
    )? = null

    fun isPrefetchCircuitBroken(): Boolean = prefetchCircuitBroken

    private val cacheLock = Any()
    private val streamCache = object : LinkedHashMap<String, CachedStreamEntry>(
        MAX_CACHE_ENTRIES,
        0.75f,
        /* accessOrder = */ true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedStreamEntry>?
        ): Boolean = size > MAX_CACHE_ENTRIES
    }
    private val inFlightExtractions = ConcurrentHashMap<String, Deferred<Result<ExtractedStreamData>>>()

    suspend fun loadStreams(videoIdOrUrl: String): StreamExtractionState {
        return loadStreamsWithMeta(videoIdOrUrl, forceRefresh = false).state
    }

    suspend fun loadStreamsWithMeta(
        videoIdOrUrl: String,
        forceRefresh: Boolean = false,
        excludedClients: Set<String> = emptySet()
    ): StreamLoadOutcome {
        val videoId = extractVideoId(videoIdOrUrl) ?: videoIdOrUrl.trim()
        val watchUrl = buildWatchUrl(videoIdOrUrl, videoId)
        val requestToken = latestRequestToken.incrementAndGet()

        if (!forceRefresh && excludedClients.isEmpty()) {
            getCachedStream(videoId)?.let { cached ->
                val hitState = StreamExtractionState.Success(cached)
                if (latestRequestToken.get() == requestToken) {
                    _extractionState.value = hitState
                }
                return StreamLoadOutcome(state = hitState, fromCache = true)
            }
        } else {
            invalidate(videoId)
        }

        _extractionState.value = StreamExtractionState.Loading(
            videoId = videoId,
            watchUrl = watchUrl
        )

        val result = extractStreams(
            videoIdOrUrl = videoIdOrUrl,
            forceRefresh = forceRefresh || excludedClients.isNotEmpty(),
            excludedClients = excludedClients
        )
        val nextState = result.fold(
            onSuccess = { StreamExtractionState.Success(it) },
            onFailure = { error ->
                val rootError = (error as? ExtractionDiagnosticException)?.cause ?: error
                val loginRequired = isLoginRequiredError(rootError)
                val diagDetail = when (error) {
                    is ExtractionDiagnosticException -> "Native lỗi: T1=${error.t1Diag} | ${error.t2Diag}"
                    else -> "T1=${conciseErrorTag(rootError)}"
                }
                StreamExtractionState.Error(
                    videoId = videoId,
                    watchUrl = watchUrl,
                    message = mapErrorMessage(rootError),
                    isCaptchaOrBlocked = rootError is ReCaptchaException || loginRequired,
                    isLoginRequired = loginRequired,
                    diagnosticDetail = diagDetail,
                    cause = rootError
                )
            }
        )

        if (latestRequestToken.get() == requestToken) {
            _extractionState.value = nextState
        }
        return StreamLoadOutcome(state = nextState, fromCache = false)
    }

    suspend fun extractStreams(
        videoIdOrUrl: String,
        forceRefresh: Boolean = false,
        excludedClients: Set<String> = emptySet()
    ): Result<ExtractedStreamData> = withContext(ioDispatcher) {
        val parsedId = extractVideoId(videoIdOrUrl) ?: videoIdOrUrl.trim()
        val watchUrl = buildWatchUrl(videoIdOrUrl, parsedId)

        if (!forceRefresh && excludedClients.isEmpty()) {
            getCachedStream(parsedId)?.let { return@withContext Result.success(it) }
        } else {
            invalidate(parsedId)
        }

        val deferred = obtainOrStartExtraction(
            videoId = parsedId,
            watchUrl = watchUrl,
            forceRefresh = forceRefresh || excludedClients.isNotEmpty(),
            excludedClients = excludedClients
        )
        deferred.await()
    }

    /**
     * Warms the RAM LRU cache in the background for [videoIdOrUrl] if not already cached
     * or currently being extracted. Failures are ignored silently.
     */
    fun prefetch(videoIdOrUrl: String) {
        if (prefetchCircuitBroken) return
        val parsedId = extractVideoId(videoIdOrUrl) ?: videoIdOrUrl.trim()
        if (parsedId.isBlank()) return
        if (getCachedStream(parsedId) != null) return
        val watchUrl = buildWatchUrl(videoIdOrUrl, parsedId)
        repoScope.launch {
            try {
                obtainOrStartExtraction(
                    videoId = parsedId,
                    watchUrl = watchUrl,
                    forceRefresh = false
                ).await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Best-effort prefetch
            }
        }
    }

    fun invalidate(videoId: String) {
        val cleaned = extractVideoId(videoId) ?: videoId.trim()
        if (cleaned.isBlank()) return
        synchronized(cacheLock) {
            streamCache.remove(cleaned)
        }
    }

    private fun getCachedStream(videoId: String): ExtractedStreamData? {
        if (videoId.isBlank()) return null
        val nowMs = nowMsProvider()
        synchronized(cacheLock) {
            val entry = streamCache[videoId] ?: return null
            if (nowMs - entry.cachedAtMs > entry.ttlMs) {
                streamCache.remove(videoId)
                return null
            }
            return entry.data
        }
    }

    private fun putCachedStream(videoId: String, data: ExtractedStreamData) {
        val nowMs = nowMsProvider()
        val ttlMs = if (data.fromAuthenticatedFallback) AUTH_CACHE_TTL_MS else CACHE_TTL_MS
        synchronized(cacheLock) {
            val entry = CachedStreamEntry(data = data, cachedAtMs = nowMs, ttlMs = ttlMs)
            if (videoId.isNotBlank()) {
                streamCache[videoId] = entry
            }
            if (data.videoId.isNotBlank() && data.videoId != videoId) {
                streamCache[data.videoId] = entry
            }
        }
    }

    private fun obtainOrStartExtraction(
        videoId: String,
        watchUrl: String,
        forceRefresh: Boolean,
        excludedClients: Set<String> = emptySet()
    ): Deferred<Result<ExtractedStreamData>> {
        if (!forceRefresh && excludedClients.isEmpty()) {
            inFlightExtractions[videoId]?.takeIf { it.isActive }?.let { return it }
        }
        val created = repoScope.async {
            try {
                // Skip anonymous Tier-1 call when retrying specifically for an alternate Native client
                if (excludedClients.isNotEmpty()) {
                    throw IllegalStateException("SKIP_TIER1_FOR_CLIENT_RETRY (LOGIN_REQUIRED)")
                }
                val streamInfo = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
                val data = buildExtractedStreamData(
                    fallbackVideoId = videoId,
                    watchUrl = watchUrl,
                    info = streamInfo
                ).copy(
                    sourceClientName = "NEWPIPE",
                    authProfile = StreamAuthProfile(
                        clientName = "NEWPIPE",
                        sendCookies = false,
                        disableQueryRange = false
                    )
                )

                val hasPlayableSource = data.qualityOptions.isNotEmpty() ||
                    !data.hlsUrl.isNullOrBlank()
                if (!hasPlayableSource) {
                    Result.failure(
                        IllegalStateException("Không tìm thấy luồng phát khả dụng cho video này.")
                    )
                } else {
                    _lastSourceDiagnostic.value = "Nguồn: NEWPIPE"
                    putCachedStream(videoId, data)
                    Result.success(data)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (tier1Error: Throwable) {
                if (isLoginRequiredOrBlocked(tier1Error) || excludedClients.isNotEmpty()) {
                    if (isLoginRequiredOrBlocked(tier1Error)) {
                        prefetchCircuitBroken = true
                    }
                    val t1Diag = if (excludedClients.isNotEmpty() &&
                        tier1Error.message?.contains("SKIP_TIER1") == true
                    ) {
                        "403"
                    } else {
                        conciseErrorTag(tier1Error)
                    }
                    Log.w(
                        PERF_TAG,
                        "Tier-1 blocked for $videoId ($t1Diag); running Native fallback chain"
                    )
                    attemptNativeFallbackChain(
                        videoId = videoId,
                        watchUrl = watchUrl,
                        tier1Error = tier1Error,
                        t1Diag = t1Diag,
                        excludedClients = excludedClients
                    )
                } else {
                    Result.failure(tier1Error)
                }
            }
        }
        val previous = if (forceRefresh) {
            inFlightExtractions.put(videoId, created)
            null
        } else {
            inFlightExtractions.putIfAbsent(videoId, created)
        }
        if (previous != null && previous.isActive) {
            created.cancel()
            return previous
        }
        created.invokeOnCompletion {
            inFlightExtractions.remove(videoId, created)
        }
        return created
    }

    fun reset() {
        latestRequestToken.incrementAndGet()
        _extractionState.value = StreamExtractionState.Idle
    }

    private fun buildExtractedStreamData(
        fallbackVideoId: String,
        watchUrl: String,
        info: StreamInfo
    ): ExtractedStreamData {
        val streamType = info.streamType
        val isLive = streamType == StreamType.LIVE_STREAM ||
            streamType == StreamType.AUDIO_LIVE_STREAM

        val progressiveAudioStreams = info.audioStreams
            .asSequence()
            .filter { it.isUrl && it.content.isNotBlank() }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .toList()

        val videoOnlyOptions = if (progressiveAudioStreams.isNotEmpty()) {
            buildVideoOnlyOptions(
                videoOnlyStreams = info.videoOnlyStreams,
                audioStreams = progressiveAudioStreams
            )
        } else {
            emptyList()
        }

        val muxedOptions = buildMuxedOptions(info.videoStreams)
        val muxedFallback = muxedOptions.firstOrNull()

        val combinedOptions = if (videoOnlyOptions.isNotEmpty()) {
            val existingHeights = videoOnlyOptions.map { it.height }.toSet()
            val extraMuxed = muxedOptions.filter { it.height !in existingHeights }
            (videoOnlyOptions + extraMuxed)
                .sortedWith(
                    compareByDescending<VideoQualityOption> { it.height }
                        .thenByDescending { it.fps }
                        .thenByDescending { it.isVideoOnly }
                        .thenByDescending { it.bitrate }
                )
        } else {
            muxedOptions
        }

        val defaultOption = selectDefaultOption(
            videoOnlyOptions = videoOnlyOptions,
            muxedOptions = muxedOptions
        )

        val hlsUrl = info.hlsUrl.takeIf { !it.isNullOrBlank() }
        val resolvedVideoId = info.id.takeIf { !it.isNullOrBlank() } ?: fallbackVideoId
        Log.d(
            PERF_TAG,
            "Selected stream videoId=$resolvedVideoId opt=${defaultOption?.id ?: "HLS"} codec=${defaultOption?.codec ?: "hls"} mime=${defaultOption?.videoMimeType ?: "m3u8"} videoOnly=${defaultOption?.isVideoOnly ?: false}"
        )
        val videoThumbnailUrl = pickBestImageUrl(info.thumbnails)
            ?: if (resolvedVideoId.isNotBlank()) {
                "https://i.ytimg.com/vi/$resolvedVideoId/hqdefault.jpg"
            } else {
                null
            }

        return ExtractedStreamData(
            videoId = resolvedVideoId,
            watchUrl = info.url.takeIf { !it.isNullOrBlank() } ?: watchUrl,
            title = info.name.orEmpty().ifBlank { "Video YouTube" },
            uploaderName = info.uploaderName.orEmpty(),
            uploaderAvatarUrl = pickBestImageUrl(info.uploaderAvatars),
            uploaderSubscriberCount = info.uploaderSubscriberCount,
            thumbnailUrl = videoThumbnailUrl,
            viewCount = info.viewCount,
            uploadDateText = resolveUploadDateText(info),
            description = resolveDescriptionText(info.description),
            durationSeconds = info.duration.coerceAtLeast(0L),
            isLiveStream = isLive,
            hlsUrl = hlsUrl,
            qualityOptions = combinedOptions,
            defaultOption = defaultOption,
            muxedFallbackOption = muxedFallback,
            relatedVideos = extractRelatedVideos(info, resolvedVideoId)
        )
    }

    private fun buildVideoOnlyOptions(
        videoOnlyStreams: List<VideoStream>,
        audioStreams: List<AudioStream>
    ): List<VideoQualityOption> {
        val validStreams = videoOnlyStreams
            .asSequence()
            .filter { it.isUrl && it.content.isNotBlank() }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .toList()

        if (validStreams.isEmpty()) return emptyList()

        return validStreams
            .groupBy { stream -> resolveHeight(stream) to stream.fps }
            .mapNotNull { (key, candidates) ->
                val (height, fps) = key
                if (height <= 0) return@mapNotNull null

                val chosenVideo = candidates.maxWithOrNull(
                    compareBy<VideoStream> { codecPreferenceScore(it, height) }
                        .thenBy { hasUpfrontIndex(it) }
                        .thenBy { it.bitrate }
                ) ?: return@mapNotNull null

                val pairedAudio = pickBestAudioFor(chosenVideo.format, audioStreams)
                    ?: return@mapNotNull null

                val resolutionText = chosenVideo.getResolution().orEmpty().ifBlank { "${height}p" }
                VideoQualityOption(
                    id = "vo_${height}_${fps}_${chosenVideo.itag}",
                    label = formatQualityLabel(
                        height = height,
                        fps = fps,
                        resolution = resolutionText,
                        isVideoOnly = true
                    ),
                    resolution = resolutionText,
                    height = height,
                    fps = fps,
                    bitrate = chosenVideo.bitrate,
                    codec = chosenVideo.codec,
                    videoUrl = chosenVideo.content,
                    audioUrl = pairedAudio.content,
                    isVideoOnly = true,
                    videoMimeType = chosenVideo.format?.mimeType,
                    audioMimeType = pairedAudio.format?.mimeType
                )
            }
            .sortedWith(
                compareByDescending<VideoQualityOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bitrate }
            )
    }

    private fun buildMuxedOptions(videoStreams: List<VideoStream>): List<VideoQualityOption> {
        return videoStreams
            .asSequence()
            .filter { it.isUrl && it.content.isNotBlank() }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .groupBy { stream -> resolveHeight(stream) to stream.fps }
            .mapNotNull { (key, candidates) ->
                val (height, fps) = key
                val chosen = candidates.maxWithOrNull(
                    compareBy<VideoStream> { codecPreferenceScore(it, height) }
                        .thenBy { hasUpfrontIndex(it) }
                        .thenBy { it.bitrate }
                ) ?: return@mapNotNull null

                val resolutionText = chosen.getResolution().orEmpty().ifBlank {
                    if (height > 0) "${height}p" else "Mặc định"
                }

                VideoQualityOption(
                    id = "mux_${height}_${fps}_${chosen.itag}",
                    label = formatQualityLabel(
                        height = height,
                        fps = fps,
                        resolution = resolutionText,
                        isVideoOnly = false
                    ),
                    resolution = resolutionText,
                    height = height,
                    fps = fps,
                    bitrate = chosen.bitrate,
                    codec = chosen.codec,
                    videoUrl = chosen.content,
                    audioUrl = null,
                    isVideoOnly = false,
                    videoMimeType = chosen.format?.mimeType,
                    audioMimeType = null
                )
            }
            .sortedWith(
                compareByDescending<VideoQualityOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bitrate }
            )
    }

    private fun pickBestAudioFor(
        videoFormat: MediaFormat?,
        audioStreams: List<AudioStream>
    ): AudioStream? {
        if (audioStreams.isEmpty()) return null

        val originalTracks = audioStreams.filter { it.audioTrackType == AudioTrackType.ORIGINAL }
        val trackPool = when {
            originalTracks.isNotEmpty() -> originalTracks
            audioStreams.any { it.audioTrackType == null } ->
                audioStreams.filter { it.audioTrackType == null }
            else -> audioStreams
        }

        val preferredFormats = when (videoFormat) {
            MediaFormat.MPEG_4 -> setOf(MediaFormat.M4A)
            MediaFormat.WEBM -> setOf(MediaFormat.WEBMA_OPUS, MediaFormat.WEBMA, MediaFormat.OPUS)
            else -> emptySet()
        }

        val containerMatched = trackPool.filter { it.format in preferredFormats }
        val candidatePool = containerMatched.ifEmpty { trackPool }

        return candidatePool.maxWithOrNull(
            compareBy<AudioStream> { it.averageBitrate.coerceAtLeast(0) }
                .thenBy { it.bitrate.coerceAtLeast(0) }
        )
    }

    private fun selectDefaultOption(
        videoOnlyOptions: List<VideoQualityOption>,
        muxedOptions: List<VideoQualityOption>
    ): VideoQualityOption? {
        if (videoOnlyOptions.isNotEmpty()) {
            return videoOnlyOptions.firstOrNull { it.height == 1080 }
                ?: videoOnlyOptions.firstOrNull { it.height in 720..1080 }
                ?: videoOnlyOptions.firstOrNull { it.height <= 1080 }
                ?: videoOnlyOptions.firstOrNull()
        }
        return muxedOptions.firstOrNull()
    }

    /**
     * Scores hardware decoding compatibility per resolution tier.
     *
     * Note: YouTube serves AV1 (`av01`) inside `MPEG_4` containers, so `av01` is checked
     * explicitly first and ranked lowest (only above software fallback when `MediaCodecList`
     * confirms a hardware AV1 decoder) so H.264/AVC (`<= 1080p`) and VP9 (`> 1080p`) win.
     */
    private fun codecPreferenceScore(stream: VideoStream, height: Int): Int {
        val codec = stream.codec.orEmpty().lowercase()
        val format = stream.format

        if (codec.startsWith("av01") || codec.contains("av1")) {
            return if (hasHardwareAv1Decoder) 2 else 0
        }

        return if (height <= 1080) {
            when {
                format == MediaFormat.MPEG_4 && codec.startsWith("avc") -> 5
                format == MediaFormat.WEBM && codec.startsWith("vp") -> 4
                format == MediaFormat.MPEG_4 -> 3
                else -> 1
            }
        } else {
            when {
                format == MediaFormat.WEBM && codec.startsWith("vp") -> 5
                format == MediaFormat.MPEG_4 && codec.startsWith("avc") -> 4
                format == MediaFormat.MPEG_4 -> 3
                else -> 1
            }
        }
    }

    private fun hasUpfrontIndex(stream: VideoStream): Int {
        // Fragmented DASH/WebM streams expose small header/sidx/cues ranges near byte 0
        // so ExoPlayer never has to scan the end of a multi-hour file before frame 1.
        val hasValidRange = stream.indexEnd > 0 && stream.indexStart in 0..UPFRONT_INDEX_MAX_OFFSET
        return if (hasValidRange) 1 else 0
    }

    private fun detectHardwareAv1Support(): Boolean {
        return runCatching {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            codecList.codecInfos.any { info ->
                !info.isEncoder &&
                    info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) } &&
                    isHardwareAcceleratedCodec(info)
            }
        }.getOrDefault(false)
    }

    private fun isHardwareAcceleratedCodec(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return info.isHardwareAccelerated
        }
        val name = info.name.lowercase()
        return !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
    }

    private fun resolveHeight(stream: VideoStream): Int {
        if (stream.height > 0) return stream.height
        val match = RESOLUTION_DIGITS_REGEX.find(stream.getResolution().orEmpty())
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun formatQualityLabel(
        height: Int,
        fps: Int,
        resolution: String,
        isVideoOnly: Boolean
    ): String {
        val fpsSuffix = if (fps > 30) "$fps" else ""
        val base = when {
            height >= 2160 -> "4K (${height}p$fpsSuffix)"
            height > 0 -> "${height}p$fpsSuffix"
            else -> if (fps > 30) "$resolution ($fps fps)" else resolution
        }
        return if (isVideoOnly) base else "$base (Gộp sẵn)"
    }

    private fun extractRelatedVideos(
        info: StreamInfo,
        currentVideoId: String
    ): List<RelatedVideoItem> {
        return info.relatedItems
            .asSequence()
            .filterIsInstance<StreamInfoItem>()
            .filter { !it.isShortFormContent }
            .mapNotNull { item ->
                val url = item.url.orEmpty()
                val relatedId = extractVideoId(url) ?: return@mapNotNull null
                if (relatedId == currentVideoId) return@mapNotNull null
                val title = item.name.orEmpty().trim()
                if (title.isEmpty()) return@mapNotNull null

                RelatedVideoItem(
                    videoId = relatedId,
                    title = title,
                    uploaderName = item.uploaderName.orEmpty().ifBlank { "YouTube" },
                    durationSeconds = item.duration.coerceAtLeast(0L),
                    viewCount = item.viewCount,
                    thumbnailUrl = pickBestImageUrl(item.thumbnails)
                        ?: "https://i.ytimg.com/vi/$relatedId/hqdefault.jpg",
                    watchUrl = "https://www.youtube.com/watch?v=$relatedId"
                )
            }
            .distinctBy { it.videoId }
            .take(MAX_RELATED_VIDEOS)
            .toList()
    }

    private fun pickBestImageUrl(images: List<Image>?): String? {
        if (images.isNullOrEmpty()) return null
        return images
            .asSequence()
            .filter { !it.url.isNullOrBlank() }
            .sortedByDescending { it.width }
            .firstOrNull()
            ?.url
    }

    private fun resolveUploadDateText(info: StreamInfo): String {
        val offsetDateTime = info.uploadDate?.offsetDateTime()
        if (offsetDateTime != null) {
            return offsetDateTime.toLocalDate().format(VI_DATE_FORMATTER)
        }
        return formatUploadDateVietnamese(info.textualUploadDate.orEmpty())
    }

    /**
     * Normalizes ISO-8601 timestamps (such as `2026-12-15T21:43:15-08:00`) and plain
     * `YYYY-MM-DD` strings into concise Vietnamese dates (`15 thg 12, 2026`).
     */
    private fun formatUploadDateVietnamese(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        runCatching { OffsetDateTime.parse(trimmed).toLocalDate() }
            .getOrNull()
            ?.let { return it.format(VI_DATE_FORMATTER) }
        runCatching { ZonedDateTime.parse(trimmed).toLocalDate() }
            .getOrNull()
            ?.let { return it.format(VI_DATE_FORMATTER) }
        runCatching { LocalDate.parse(trimmed) }
            .getOrNull()
            ?.let { return it.format(VI_DATE_FORMATTER) }
        ISO_DATE_PREFIX_REGEX.find(trimmed)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            val m = match.groupValues[2].toIntOrNull()
            val d = match.groupValues[3].toIntOrNull()
            if (y != null && m != null && d != null) {
                runCatching { LocalDate.of(y, m, d).format(VI_DATE_FORMATTER) }
                    .getOrNull()
                    ?.let { return it }
            }
        }
        return trimmed
    }

    /**
     * Lightweight background call to `/youtubei/v1/next` inside the live Chromium session
     * to populate Related Videos when Tier-2 `/player` fallback started with an empty list.
     */
    suspend fun fetchRelatedVideosViaWebView(videoId: String): List<RelatedVideoItem> =
        withContext(ioDispatcher) {
            val fetcher = webViewNextFetcher ?: return@withContext emptyList()
            val cookieHeader = YouTubeAuthHelper.readYouTubeCookies()
            val sapisid = YouTubeAuthHelper.extractSapisid(cookieHeader)
            val mobileAuth = sapisid?.let {
                YouTubeAuthContext(
                    cookieHeader = cookieHeader.orEmpty(),
                    sapisid = it,
                    origin = YouTubeAuthHelper.MOBILE_YOUTUBE_URL,
                    authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                        it,
                        YouTubeAuthHelper.MOBILE_YOUTUBE_URL
                    )
                )
            }
            val wwwAuth = sapisid?.let {
                YouTubeAuthContext(
                    cookieHeader = cookieHeader.orEmpty(),
                    sapisid = it,
                    origin = YouTubeAuthHelper.YOUTUBE_ORIGIN,
                    authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                        it,
                        YouTubeAuthHelper.YOUTUBE_ORIGIN
                    )
                )
            }
            val rawJson = try {
                fetcher(videoId, mobileAuth, wwwAuth)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } ?: return@withContext emptyList()

            runCatching { parseRelatedFromNextJson(rawJson, videoId) }
                .getOrDefault(emptyList())
        }

    private fun parseRelatedFromNextJson(rawJson: String, currentVideoId: String): List<RelatedVideoItem> {
        val root = JSONObject(rawJson)
        val collected = linkedMapOf<String, RelatedVideoItem>()

        fun collectNode(node: Any?) {
            if (collected.size >= MAX_RELATED_VIDEOS || node == null) return
            when (node) {
                is JSONObject -> {
                    val videoRenderer = node.optJSONObject("compactVideoRenderer")
                        ?: node.optJSONObject("videoWithContextRenderer")
                    if (videoRenderer != null) {
                        val vid = videoRenderer.optString("videoId")
                        if (YOUTUBE_ID_REGEX.matches(vid) && vid != currentVideoId && !collected.containsKey(vid)) {
                            val title = extractRunsOrSimpleText(videoRenderer.optJSONObject("title"))
                                .ifBlank { extractRunsOrSimpleText(videoRenderer.optJSONObject("headline")) }
                            if (title.isNotBlank()) {
                                val uploader = extractRunsOrSimpleText(videoRenderer.optJSONObject("shortBylineText"))
                                    .ifBlank { extractRunsOrSimpleText(videoRenderer.optJSONObject("longBylineText")) }
                                    .substringBefore(" • ")
                                    .ifBlank { "YouTube" }
                                val thumb = pickBestJsonThumbnail(
                                    videoRenderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                                ) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                                val durationSec = parseDurationTextSeconds(
                                    extractRunsOrSimpleText(videoRenderer.optJSONObject("lengthText"))
                                )
                                collected[vid] = RelatedVideoItem(
                                    videoId = vid,
                                    title = title,
                                    uploaderName = uploader,
                                    durationSeconds = durationSec,
                                    viewCount = -1L,
                                    thumbnailUrl = thumb,
                                    watchUrl = "https://www.youtube.com/watch?v=$vid"
                                )
                            }
                        }
                    }

                    val lockup = node.optJSONObject("lockupViewModel")
                    if (lockup != null) {
                        val vid = lockup.optString("contentId")
                        if (YOUTUBE_ID_REGEX.matches(vid) && vid != currentVideoId && !collected.containsKey(vid)) {
                            val title = lockup.optJSONObject("metadata")
                                ?.optJSONObject("lockupMetadataViewModel")
                                ?.optJSONObject("title")
                                ?.optString("content")
                                .orEmpty()
                                .trim()
                            if (title.isNotBlank()) {
                                val uploader = lockup.optJSONObject("metadata")
                                    ?.optJSONObject("lockupMetadataViewModel")
                                    ?.optJSONObject("metadata")
                                    ?.optJSONObject("contentMetadataViewModel")
                                    ?.optJSONArray("metadataRows")
                                    ?.optJSONObject(0)
                                    ?.optJSONArray("metadataParts")
                                    ?.optJSONObject(0)
                                    ?.optJSONObject("text")
                                    ?.optString("content")
                                    .orEmpty()
                                    .ifBlank { "YouTube" }
                                val thumb = pickBestJsonThumbnail(
                                    lockup.optJSONObject("contentImage")
                                        ?.optJSONObject("thumbnailViewModel")
                                        ?.optJSONObject("image")
                                        ?.optJSONArray("sources")
                                ) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                                collected[vid] = RelatedVideoItem(
                                    videoId = vid,
                                    title = title,
                                    uploaderName = uploader,
                                    durationSeconds = 0L,
                                    viewCount = -1L,
                                    thumbnailUrl = thumb,
                                    watchUrl = "https://www.youtube.com/watch?v=$vid"
                                )
                            }
                        }
                    }

                    val keys = node.keys()
                    while (keys.hasNext() && collected.size < MAX_RELATED_VIDEOS) {
                        collectNode(node.opt(keys.next()))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        if (collected.size >= MAX_RELATED_VIDEOS) break
                        collectNode(node.opt(i))
                    }
                }
            }
        }

        collectNode(root)
        return collected.values.toList()
    }

    private fun extractRunsOrSimpleText(obj: JSONObject?): String {
        if (obj == null) return ""
        obj.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }.trim()
    }

    private fun parseDurationTextSeconds(text: String): Long {
        if (text.isBlank() || !text.contains(':')) return 0L
        val parts = text.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    private fun resolveDescriptionText(description: Description?): String {
        val raw = description?.content()?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return if (description?.type() == Description.Type.HTML) {
            HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_COMPACT)
                .toString()
                .trim()
        } else {
            raw
        }
    }

    /**
     * Extracts a YouTube playlist and paginates up to [maxItems] items on [Dispatchers.IO].
     */
    suspend fun extractPlaylist(
        playlistUrlOrId: String,
        maxItems: Int = MAX_PLAYLIST_ITEMS
    ): Result<RemotePlaylistData> = withContext(ioDispatcher) {
        val playlistId = extractPlaylistId(playlistUrlOrId) ?: playlistUrlOrId.trim()
        val canonicalUrl = buildPlaylistUrl(playlistUrlOrId, playlistId)
        try {
            val info = PlaylistInfo.getInfo(ServiceList.YouTube, canonicalUrl)
            val collected = linkedMapOf<String, PlaylistVideoItem>()

            fun appendItems(rawItems: List<StreamInfoItem>?) {
                if (rawItems.isNullOrEmpty()) return
                for (item in rawItems) {
                    if (collected.size >= maxItems) break
                    val videoId = extractVideoId(item.url.orEmpty()) ?: continue
                    if (collected.containsKey(videoId)) continue
                    val title = item.name.orEmpty().trim()
                    if (title.isEmpty()) continue
                    collected[videoId] = PlaylistVideoItem(
                        videoId = videoId,
                        title = title,
                        channelName = item.uploaderName.orEmpty().ifBlank { "YouTube" },
                        thumbnailUrl = pickBestImageUrl(item.thumbnails)
                            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                        durationSeconds = item.duration.coerceAtLeast(0L)
                    )
                }
            }

            appendItems(info.relatedItems)
            var nextPage: Page? = info.nextPage
            var pagesLoaded = 1
            while (Page.isValid(nextPage) &&
                collected.size < maxItems &&
                pagesLoaded < MAX_PLAYLIST_PAGES
            ) {
                val pageData = PlaylistInfo.getMoreItems(
                    ServiceList.YouTube,
                    canonicalUrl,
                    nextPage
                )
                appendItems(pageData.items)
                nextPage = pageData.nextPage
                pagesLoaded++
            }

            val itemsList = collected.values.toList()
            if (itemsList.isEmpty()) {
                return@withContext Result.failure(
                    ExtractionException("Danh sách phát không có video khả dụng.")
                )
            }

            val resolvedThumb = pickBestImageUrl(info.thumbnails)
                ?: itemsList.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
            val resolvedCount = if (info.streamCount > 0L) info.streamCount else itemsList.size.toLong()

            Result.success(
                RemotePlaylistData(
                    playlistId = playlistId,
                    title = info.name.orEmpty().ifBlank { "Danh sách phát YouTube" },
                    uploaderName = info.uploaderName.orEmpty().ifBlank { "YouTube" },
                    thumbnailUrl = resolvedThumb,
                    streamCount = resolvedCount,
                    items = itemsList,
                    sourceUrl = canonicalUrl
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    /**
     * Fetches YouTube autocomplete search suggestions on [Dispatchers.IO].
     * Fails gracefully with an empty list when offline or rate-limited.
     */
    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(ioDispatcher) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        try {
            ServiceList.YouTube.suggestionExtractor
                .suggestionList(trimmed)
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_SEARCH_SUGGESTIONS)
                .toList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun attemptNativeFallbackChain(
        videoId: String,
        watchUrl: String,
        tier1Error: Throwable,
        t1Diag: String,
        excludedClients: Set<String>
    ): Result<ExtractedStreamData> {
        val cookieHeader = YouTubeAuthHelper.readYouTubeCookies()
        val sapisid = YouTubeAuthHelper.extractSapisid(cookieHeader)
        val canUseAuth = useAuthForIpBlockProvider() &&
            !cookieHeader.isNullOrBlank() &&
            !sapisid.isNullOrBlank()

        val mobileAuth = if (canUseAuth) {
            YouTubeAuthContext(
                cookieHeader = cookieHeader,
                sapisid = sapisid,
                origin = YouTubeAuthHelper.MOBILE_YOUTUBE_URL,
                authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                    sapisid,
                    YouTubeAuthHelper.MOBILE_YOUTUBE_URL
                )
            )
        } else {
            null
        }
        val wwwAuth = if (canUseAuth) {
            YouTubeAuthContext(
                cookieHeader = cookieHeader,
                sapisid = sapisid,
                origin = YouTubeAuthHelper.YOUTUBE_ORIGIN,
                authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                    sapisid,
                    YouTubeAuthHelper.YOUTUBE_ORIGIN
                )
            )
        } else {
            null
        }

        val locale = Locale.getDefault()
        val hl = locale.language.takeIf { it.isNotBlank() } ?: "vi"
        val gl = locale.country.takeIf { it.length == 2 } ?: "VN"

        var vrStatus = "SKIP"
        var tvStatus = "SKIP"
        var mwebStatus = "SKIP"
        var webStatus: String? = null

        // Step 2A: ANDROID_VR via direct OkHttp (no Web cookies, no Web Origin/Referer)
        if (!excludedClients.contains("ANDROID_VR")) {
            val (vrData, diag) = tryAndroidVrDirect(
                videoId = videoId,
                watchUrl = watchUrl,
                hl = hl,
                gl = gl,
                visitorData = PoTokenManager.getVisitorData()
            )
            if (vrData != null) {
                val label = if (vrData.preferHlsPlayback) "Nguồn: ANDROID_VR (HLS)" else "Nguồn: ANDROID_VR"
                _lastSourceDiagnostic.value = label
                putCachedStream(videoId, vrData)
                Log.d(PERF_TAG, "Step 2A ANDROID_VR succeeded for $videoId ($label)")
                return Result.success(vrData)
            }
            vrStatus = diag
        }

        // Step 2B: TVHTML5 via direct OkHttp with Google cookies + Origin: https://www.youtube.com
        if (!excludedClients.contains("TVHTML5")) {
            if (wwwAuth != null) {
                val (tvData, diag) = tryTvHtml5Direct(
                    videoId = videoId,
                    watchUrl = watchUrl,
                    hl = hl,
                    gl = gl,
                    wwwAuth = wwwAuth,
                    visitorData = PoTokenManager.getVisitorData(),
                    poToken = PoTokenManager.getPoToken(videoId)
                )
                if (tvData != null) {
                    val label = if (tvData.preferHlsPlayback) "Nguồn: TVHTML5 (HLS)" else "Nguồn: TVHTML5"
                    _lastSourceDiagnostic.value = label
                    putCachedStream(videoId, tvData)
                    Log.d(PERF_TAG, "Step 2B TVHTML5 succeeded for $videoId ($label)")
                    return Result.success(tvData)
                }
                tvStatus = diag
            } else {
                tvStatus = if (useAuthForIpBlockProvider()) "NO_COOKIE" else "AUTH_OFF"
            }
        }

        // Step 2C: MWEB / WEB inside Chromium YouTubeWebView with real BotGuard poToken & HLS preference
        val wvFetcher = webViewPlayerFetcher
        if (wvFetcher != null) {
            if (!PoTokenManager.hasFreshPoToken(videoId)) {
                runCatching {
                    poTokenMinter?.invoke(videoId)
                }
            }
            val activePoToken = PoTokenManager.getPoToken(videoId)
            val activeVisitorData = PoTokenManager.getVisitorData()
            val localExcluded = excludedClients.toMutableSet()

            for (attempt in 0 until 2) {
                if (localExcluded.contains("MWEB") && localExcluded.contains("WEB")) break
                val wvResult = try {
                    wvFetcher(
                        videoId,
                        mobileAuth,
                        wwwAuth,
                        canUseAuth,
                        activePoToken,
                        activeVisitorData,
                        localExcluded
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    WebViewInnerTubeResult(ok = false, diagnostic = "ERR_${t.javaClass.simpleName}")
                }
                if (!wvResult.ok || wvResult.playerJson.isNullOrBlank()) {
                    val concise = wvResult.diagnostic.ifBlank { "FAIL" }
                    if (!localExcluded.contains("MWEB") && mwebStatus == "SKIP") {
                        mwebStatus = concise
                    } else if (webStatus == null) {
                        webStatus = concise
                    }
                    break
                }

                val clientName = wvResult.clientName.ifBlank { "MWEB" }
                val origin = wvResult.origin?.takeIf { it.isNotBlank() }
                    ?: if (clientName == "MWEB") YouTubeAuthHelper.MOBILE_YOUTUBE_URL else YouTubeAuthHelper.YOUTUBE_ORIGIN
                val ua = wvResult.userAgent?.takeIf { it.isNotBlank() }
                    ?: userAgentProvider()?.takeIf { it.isNotBlank() }
                    ?: FALLBACK_MOBILE_USER_AGENT
                val profile = StreamAuthProfile(
                    clientName = clientName,
                    userAgent = ua,
                    origin = origin,
                    referer = "$origin/",
                    cookieHeader = if (canUseAuth) cookieHeader else null,
                    sendCookies = canUseAuth,
                    disableQueryRange = true
                )
                val parsed = runCatching {
                    parsePlayerResponseJson(
                        videoId = videoId,
                        watchUrl = watchUrl,
                        playerJsonStr = wvResult.playerJson,
                        authProfile = profile,
                        preferHls = true,
                        poToken = activePoToken
                    )
                }.getOrNull()

                if (parsed == null) {
                    if (clientName == "MWEB") mwebStatus = "NO_STREAM" else webStatus = "NO_STREAM"
                    localExcluded.add(clientName)
                    continue
                }

                val (winner, probeDiag) = selectPlayableCandidateWithProbe(parsed, profile)
                if (winner != null) {
                    val label = if (winner.preferHlsPlayback) {
                        "Nguồn: $clientName (HLS)"
                    } else {
                        "Nguồn: $clientName"
                    }
                    _lastSourceDiagnostic.value = label
                    putCachedStream(videoId, winner)
                    Log.d(PERF_TAG, "Step 2C WebView ($label) succeeded for $videoId")
                    return Result.success(winner)
                }
                if (clientName == "MWEB") mwebStatus = probeDiag else webStatus = probeDiag
                localExcluded.add(clientName)
            }
        } else {
            mwebStatus = "NO_WV"
        }

        val parts = mutableListOf(
            "VR=$vrStatus",
            "TV=$tvStatus",
            "MWEB=$mwebStatus"
        )
        if (!webStatus.isNullOrBlank()) {
            parts.add("WEB=$webStatus")
        }
        val t2Compact = parts.joinToString(" | ")
        val fullSummary = "Native lỗi: T1=$t1Diag | $t2Compact"
        _lastSourceDiagnostic.value = fullSummary
        Log.w(PERF_TAG, "All Native tiers failed for $videoId -> $fullSummary")
        return Result.failure(
            ExtractionDiagnosticException(
                t1Diag = t1Diag,
                t2Diag = t2Compact,
                cause = tier1Error
            )
        )
    }

    private fun tryAndroidVrDirect(
        videoId: String,
        watchUrl: String,
        hl: String,
        gl: String,
        visitorData: String?
    ): Pair<ExtractedStreamData?, String> {
        if (!YOUTUBE_ID_REGEX.matches(videoId)) return null to "BAD_ID"
        return try {
            val clientJson = JSONObject().apply {
                put("clientName", "ANDROID_VR")
                put("clientVersion", ANDROID_VR_CLIENT_VERSION)
                put("deviceMake", "Oculus")
                put("deviceModel", "Quest 3")
                put("osName", "Android")
                put("osVersion", "12L")
                put("androidSdkVersion", 32)
                put("hl", hl)
                put("gl", gl)
                if (!visitorData.isNullOrBlank()) {
                    put("visitorData", visitorData)
                }
            }
            val payload = JSONObject().apply {
                put("context", JSONObject().put("client", clientJson))
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val reqBuilder = okhttp3.Request.Builder()
                .url(INNERTUBE_PLAYER_URL)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", "application/json")
                .header("User-Agent", ANDROID_VR_USER_AGENT)
                .header("X-YouTube-Client-Name", ANDROID_VR_CLIENT_ID)
                .header("X-YouTube-Client-Version", ANDROID_VR_CLIENT_VERSION)
                .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en;q=0.8")
            if (!visitorData.isNullOrBlank()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorData)
            }

            val (httpCode, body) = PureTubeHttpClient.instance.newCall(reqBuilder.build()).execute().use { resp ->
                resp.code to resp.body.string()
            }
            if (httpCode !in 200..299 || body.isBlank()) {
                return null to "$httpCode"
            }
            val status = extractPlayabilityStatus(body)
            if (!status.equals("OK", ignoreCase = true)) {
                return null to status
            }

            val profile = StreamAuthProfile(
                clientName = "ANDROID_VR",
                userAgent = ANDROID_VR_USER_AGENT,
                origin = null,
                referer = null,
                cookieHeader = null,
                sendCookies = false,
                disableQueryRange = true
            )
            val parsed = parsePlayerResponseJson(
                videoId = videoId,
                watchUrl = watchUrl,
                playerJsonStr = body,
                authProfile = profile,
                preferHls = false,
                poToken = null
            ) ?: return null to "NO_STREAM"
            selectPlayableCandidateWithProbe(parsed, profile)
        } catch (t: Throwable) {
            null to t.javaClass.simpleName
        }
    }

    private fun tryTvHtml5Direct(
        videoId: String,
        watchUrl: String,
        hl: String,
        gl: String,
        wwwAuth: YouTubeAuthContext,
        visitorData: String?,
        poToken: String?
    ): Pair<ExtractedStreamData?, String> {
        if (!YOUTUBE_ID_REGEX.matches(videoId)) return null to "BAD_ID"
        return try {
            val clientJson = JSONObject().apply {
                put("clientName", "TVHTML5")
                put("clientVersion", TVHTML5_CLIENT_VERSION)
                put("hl", hl)
                put("gl", gl)
                if (!visitorData.isNullOrBlank()) {
                    put("visitorData", visitorData)
                }
            }
            val contentPlayback = JSONObject().apply {
                put("html5Preference", "HTML5_PREF_WANTS")
                runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId) }
                    .getOrNull()
                    ?.let { put("signatureTimestamp", it) }
            }
            val payload = JSONObject().apply {
                put("context", JSONObject().put("client", clientJson))
                put("videoId", videoId)
                put("playbackContext", JSONObject().put("contentPlaybackContext", contentPlayback))
                if (!poToken.isNullOrBlank()) {
                    put(
                        "serviceIntegrityDimensions",
                        JSONObject().put("poToken", poToken)
                    )
                }
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val reqBuilder = okhttp3.Request.Builder()
                .url(INNERTUBE_PLAYER_URL)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", "application/json")
                .header("User-Agent", TVHTML5_USER_AGENT)
                .header("Origin", YouTubeAuthHelper.YOUTUBE_ORIGIN)
                .header("Referer", "${YouTubeAuthHelper.YOUTUBE_ORIGIN}/tv")
                .header("X-Origin", YouTubeAuthHelper.YOUTUBE_ORIGIN)
                .header("X-YouTube-Client-Name", TVHTML5_CLIENT_ID)
                .header("X-YouTube-Client-Version", TVHTML5_CLIENT_VERSION)
                .header("X-Goog-AuthUser", "0")
                .header("Cookie", wwwAuth.cookieHeader)
                .header("Authorization", wwwAuth.authorizationHeader)
                .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en;q=0.8")
            if (!visitorData.isNullOrBlank()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorData)
            }

            val (httpCode, body) = PureTubeHttpClient.instance.newCall(reqBuilder.build()).execute().use { resp ->
                resp.code to resp.body.string()
            }
            if (httpCode !in 200..299 || body.isBlank()) {
                return null to "$httpCode"
            }
            val status = extractPlayabilityStatus(body)
            if (!status.equals("OK", ignoreCase = true)) {
                return null to status
            }

            val profile = StreamAuthProfile(
                clientName = "TVHTML5",
                userAgent = TVHTML5_USER_AGENT,
                origin = YouTubeAuthHelper.YOUTUBE_ORIGIN,
                referer = "${YouTubeAuthHelper.YOUTUBE_ORIGIN}/tv",
                cookieHeader = wwwAuth.cookieHeader,
                sendCookies = true,
                disableQueryRange = true
            )
            val parsed = parsePlayerResponseJson(
                videoId = videoId,
                watchUrl = watchUrl,
                playerJsonStr = body,
                authProfile = profile,
                preferHls = false,
                poToken = poToken
            ) ?: return null to "NO_STREAM"
            selectPlayableCandidateWithProbe(parsed, profile)
        } catch (t: Throwable) {
            null to t.javaClass.simpleName
        }
    }

    private fun extractPlayabilityStatus(rawJson: String): String {
        return runCatching {
            val ps = JSONObject(rawJson).optJSONObject("playabilityStatus")
            ps?.optString("status").orEmpty().ifBlank { "UNKNOWN" }
        }.getOrDefault("BAD_JSON")
    }

    /**
     * Fetches authenticated `playbackTracking` URLs (`videostatsPlaybackUrl` +
     * `videostatsWatchtimeUrl`) on [Dispatchers.IO] without delaying video startup.
     *
     * Tries direct `OkHttp` (`TVHTML5` with `Cookie` + `SAPISIDHASH` over `www.youtube.com`)
     * first, then falls back to `YouTubeWebView` (`MWEB` / `WEB`).
     */
    suspend fun fetchPlaybackTrackingAuthenticated(videoId: String): PlaybackTrackingUrls? =
        withContext(ioDispatcher) {
            if (!YOUTUBE_ID_REGEX.matches(videoId)) return@withContext null
            val cookieHeader = YouTubeAuthHelper.readYouTubeCookies() ?: return@withContext null
            val sapisid = YouTubeAuthHelper.extractSapisid(cookieHeader) ?: return@withContext null
            val locale = Locale.getDefault()
            val hl = locale.language.takeIf { it.isNotBlank() } ?: "vi"
            val gl = locale.country.takeIf { it.length == 2 } ?: "VN"
            val visitorData = PoTokenManager.getVisitorData()
            val poToken = PoTokenManager.getPoToken(videoId)

            val wwwAuth = YouTubeAuthContext(
                cookieHeader = cookieHeader,
                sapisid = sapisid,
                origin = YouTubeAuthHelper.YOUTUBE_ORIGIN,
                authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                    sapisid,
                    YouTubeAuthHelper.YOUTUBE_ORIGIN
                )
            )
            val mobileAuth = YouTubeAuthContext(
                cookieHeader = cookieHeader,
                sapisid = sapisid,
                origin = YouTubeAuthHelper.MOBILE_YOUTUBE_URL,
                authorizationHeader = YouTubeAuthHelper.buildSapisidHash(
                    sapisid,
                    YouTubeAuthHelper.MOBILE_YOUTUBE_URL
                )
            )

            // 1. Direct authenticated OkHttp TVHTML5 call (works even while WebView is paused in PiP / audio mode)
            val directTracking = runCatching {
                val clientJson = JSONObject().apply {
                    put("clientName", "TVHTML5")
                    put("clientVersion", TVHTML5_CLIENT_VERSION)
                    put("hl", hl)
                    put("gl", gl)
                    if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                }
                val payload = JSONObject().apply {
                    put("context", JSONObject().put("client", clientJson))
                    put("videoId", videoId)
                    if (!poToken.isNullOrBlank()) {
                        put("serviceIntegrityDimensions", JSONObject().put("poToken", poToken))
                    }
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
                val reqBuilder = okhttp3.Request.Builder()
                    .url(INNERTUBE_PLAYER_URL)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", TVHTML5_USER_AGENT)
                    .header("Origin", YouTubeAuthHelper.YOUTUBE_ORIGIN)
                    .header("Referer", "${YouTubeAuthHelper.YOUTUBE_ORIGIN}/tv")
                    .header("X-Origin", YouTubeAuthHelper.YOUTUBE_ORIGIN)
                    .header("X-YouTube-Client-Name", TVHTML5_CLIENT_ID)
                    .header("X-YouTube-Client-Version", TVHTML5_CLIENT_VERSION)
                    .header("X-Goog-AuthUser", "0")
                    .header("Cookie", wwwAuth.cookieHeader)
                    .header("Authorization", wwwAuth.authorizationHeader)
                if (!visitorData.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Visitor-Id", visitorData)
                }
                PureTubeHttpClient.instance.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else WatchHistoryTracker.parsePlaybackTracking(resp.body.string())
                }
            }.getOrNull()
            if (directTracking != null) return@withContext directTracking

            // 2. Fallback via live Chromium YouTubeWebView (MWEB / WEB)
            val wvFetcher = webViewPlayerFetcher ?: return@withContext null
            val wvResult = try {
                wvFetcher(
                    videoId,
                    mobileAuth,
                    wwwAuth,
                    true,
                    poToken,
                    visitorData,
                    emptySet()
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return@withContext null
            }
            wvResult.playerJson?.let { WatchHistoryTracker.parsePlaybackTracking(it) }
        }

    /**
     * Performs a lightweight fast probe (`Range: bytes=0-0`, `2.5s` timeout) with the exact
     * client headers before handing any fallback candidate to Media3.
     */
    private fun selectPlayableCandidateWithProbe(
        data: ExtractedStreamData,
        profile: StreamAuthProfile
    ): Pair<ExtractedStreamData?, String> {
        var lastCode = "NO_STREAM"

        if (data.preferHlsPlayback && !data.hlsUrl.isNullOrBlank()) {
            val code = probeStreamUrl(data.hlsUrl, profile, isHls = true)
            if (code in 200..299) {
                return data.copy(preferHlsPlayback = true) to "OK"
            }
            lastCode = code.toString()
        }

        val defaultOpt = data.defaultOption
        if (defaultOpt != null) {
            val videoCode = probeStreamUrl(defaultOpt.videoUrl, profile, isHls = false)
            if (videoCode in 200..299) {
                if (!defaultOpt.isVideoOnly || defaultOpt.audioUrl.isNullOrBlank()) {
                    return data.copy(preferHlsPlayback = false) to "OK"
                }
                val audioCode = probeStreamUrl(defaultOpt.audioUrl, profile, isHls = false)
                if (audioCode in 200..299) {
                    return data.copy(preferHlsPlayback = false) to "OK"
                }
                lastCode = audioCode.toString()
            } else {
                lastCode = videoCode.toString()
            }
        }

        val muxedOpt = data.muxedFallbackOption
        if (muxedOpt != null && muxedOpt.id != defaultOpt?.id) {
            val muxCode = probeStreamUrl(muxedOpt.videoUrl, profile, isHls = false)
            if (muxCode in 200..299) {
                return data.copy(
                    defaultOption = muxedOpt,
                    preferHlsPlayback = false
                ) to "OK"
            }
            lastCode = muxCode.toString()
        }

        if (!data.preferHlsPlayback && !data.hlsUrl.isNullOrBlank()) {
            val hlsCode = probeStreamUrl(data.hlsUrl, profile, isHls = true)
            if (hlsCode in 200..299) {
                return data.copy(
                    defaultOption = null,
                    preferHlsPlayback = true
                ) to "OK"
            }
            lastCode = hlsCode.toString()
        }

        return null to lastCode
    }

    private fun probeStreamUrl(
        url: String,
        profile: StreamAuthProfile,
        isHls: Boolean
    ): Int {
        return try {
            val reqBuilder = okhttp3.Request.Builder()
                .url(url)
                .get()
            if (!isHls) {
                reqBuilder.header("Range", "bytes=0-0")
            }
            if (!profile.userAgent.isNullOrBlank()) {
                reqBuilder.header("User-Agent", profile.userAgent)
            }
            if (profile.sendCookies && !profile.cookieHeader.isNullOrBlank()) {
                reqBuilder.header("Cookie", profile.cookieHeader)
            }
            if (!profile.origin.isNullOrBlank()) {
                reqBuilder.header("Origin", profile.origin)
            }
            if (!profile.referer.isNullOrBlank()) {
                reqBuilder.header("Referer", profile.referer)
            }
            probeClient.newCall(reqBuilder.build()).execute().use { response ->
                response.code
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun parsePlayerResponseJson(
        videoId: String,
        watchUrl: String,
        playerJsonStr: String,
        authProfile: StreamAuthProfile,
        preferHls: Boolean,
        poToken: String?
    ): ExtractedStreamData? {
        val playerJson = JSONObject(playerJsonStr)
        val playabilityStatus = playerJson.optJSONObject("playabilityStatus")
        val status = playabilityStatus?.optString("status").orEmpty()
        if (!status.equals("OK", ignoreCase = true)) {
            return null
        }

        val streamingData = playerJson.optJSONObject("streamingData") ?: return null
        val hlsUrl = streamingData.optString("hlsManifestUrl")
            .takeIf { it.isNotBlank() && !isUmpSabrUrl(it) }

        val videoDetails = playerJson.optJSONObject("videoDetails")
        val microformat = playerJson.optJSONObject("microformat")
            ?.optJSONObject("playerMicroformatRenderer")

        val title = videoDetails?.optString("title").orEmpty().ifBlank { "Video YouTube" }
        val uploaderName = videoDetails?.optString("author").orEmpty()
        val durationSeconds = videoDetails?.optString("lengthSeconds")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val viewCount = videoDetails?.optString("viewCount")?.toLongOrNull() ?: -1L
        val description = videoDetails?.optString("shortDescription").orEmpty()
        val isLive = videoDetails?.optBoolean("isLiveContent", false) == true && durationSeconds == 0L
        val rawDate = microformat?.optString("publishDate")
            ?.takeIf { it.isNotBlank() }
            ?: microformat?.optString("uploadDate").orEmpty()
        val formattedDate = formatUploadDateVietnamese(rawDate)
        val thumbUrl = pickBestJsonThumbnail(videoDetails?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val parsedAdaptive = parseAdaptiveFormats(videoId, streamingData.optJSONArray("adaptiveFormats"), poToken)
        val videoOnlyOptions = parsedAdaptive.first
        val muxedOptions = parseMuxedFormats(videoId, streamingData.optJSONArray("formats"), poToken)
        val muxedFallback = muxedOptions.firstOrNull()

        val combinedOptions = if (videoOnlyOptions.isNotEmpty()) {
            val existingHeights = videoOnlyOptions.map { it.height }.toSet()
            val extraMuxed = muxedOptions.filter { it.height !in existingHeights }
            (videoOnlyOptions + extraMuxed).sortedWith(
                compareByDescending<VideoQualityOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.isVideoOnly }
                    .thenByDescending { it.bitrate }
            )
        } else {
            muxedOptions
        }

        val defaultOption = selectDefaultOption(videoOnlyOptions, muxedOptions)
        val shouldPreferHls = preferHls && !hlsUrl.isNullOrBlank()
        if (!shouldPreferHls && defaultOption == null && hlsUrl.isNullOrBlank()) {
            return null
        }

        return ExtractedStreamData(
            videoId = videoId,
            watchUrl = watchUrl.ifBlank { "https://www.youtube.com/watch?v=$videoId" },
            title = title,
            uploaderName = uploaderName,
            uploaderAvatarUrl = null,
            uploaderSubscriberCount = -1L,
            thumbnailUrl = thumbUrl,
            viewCount = viewCount,
            uploadDateText = formattedDate,
            description = description,
            durationSeconds = durationSeconds,
            isLiveStream = isLive,
            hlsUrl = hlsUrl,
            qualityOptions = combinedOptions,
            defaultOption = defaultOption,
            muxedFallbackOption = muxedFallback,
            relatedVideos = emptyList(),
            preferredUserAgent = authProfile.userAgent,
            preferredCookieHeader = if (authProfile.sendCookies) authProfile.cookieHeader else null,
            fromAuthenticatedFallback = true,
            sourceClientName = authProfile.clientName,
            authProfile = authProfile,
            preferHlsPlayback = shouldPreferHls,
            playbackTracking = WatchHistoryTracker.parsePlaybackTracking(playerJsonStr)
        )
    }

    private fun parseAdaptiveFormats(
        videoId: String,
        adaptiveFormats: JSONArray?,
        poToken: String?
    ): Pair<List<VideoQualityOption>, List<RawAudioCandidate>> {
        if (adaptiveFormats == null || adaptiveFormats.length() == 0) {
            return emptyList<VideoQualityOption>() to emptyList()
        }

        val videoCandidates = mutableListOf<RawVideoCandidate>()
        val audioCandidates = mutableListOf<RawAudioCandidate>()

        for (i in 0 until adaptiveFormats.length()) {
            val item = adaptiveFormats.optJSONObject(i) ?: continue
            val resolvedUrl = resolveFormatUrl(videoId, item, poToken) ?: continue
            val rawMime = item.optString("mimeType")
            val mimeType = rawMime.substringBefore(';').trim().lowercase()
            val codec = extractCodecFromMime(rawMime)
            val bitrate = item.optInt("bitrate", 0).coerceAtLeast(0)
            val avgBitrate = item.optInt("averageBitrate", bitrate).coerceAtLeast(0)
            val itag = item.optInt("itag", -1)

            if (mimeType.startsWith("video/")) {
                val height = item.optInt("height", 0).takeIf { it > 0 }
                    ?: RESOLUTION_DIGITS_REGEX.find(item.optString("qualityLabel"))
                        ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                if (height <= 0) continue
                val fps = item.optInt("fps", 30).coerceAtLeast(1)
                val qualityLabel = item.optString("qualityLabel").ifBlank { "${height}p" }
                val indexRange = item.optJSONObject("indexRange")
                val indexStart = indexRange?.optString("start")?.toIntOrNull() ?: -1
                val indexEnd = indexRange?.optString("end")?.toIntOrNull() ?: -1
                videoCandidates.add(
                    RawVideoCandidate(
                        itag = itag,
                        height = height,
                        fps = fps,
                        bitrate = bitrate,
                        resolution = qualityLabel,
                        codec = codec,
                        mimeType = mimeType,
                        url = resolvedUrl,
                        hasUpfrontIndex = indexEnd > 0 && indexStart in 0..UPFRONT_INDEX_MAX_OFFSET
                    )
                )
            } else if (mimeType.startsWith("audio/")) {
                val audioTrack = item.optJSONObject("audioTrack")
                val isDefault = audioTrack?.optBoolean("audioIsDefault", false) == true
                val isOriginal = audioTrack == null || isDefault
                audioCandidates.add(
                    RawAudioCandidate(
                        bitrate = bitrate,
                        averageBitrate = avgBitrate,
                        mimeType = mimeType,
                        url = resolvedUrl,
                        isOriginal = isOriginal
                    )
                )
            }
        }

        if (videoCandidates.isEmpty() || audioCandidates.isEmpty()) {
            return emptyList<VideoQualityOption>() to audioCandidates
        }

        val options = videoCandidates
            .groupBy { it.height to it.fps }
            .mapNotNull { (key, candidates) ->
                val (height, fps) = key
                val chosenVideo = candidates.maxWithOrNull(
                    compareBy<RawVideoCandidate> { codecPreferenceScore(it.codec, it.mimeType, height) }
                        .thenBy { if (it.hasUpfrontIndex) 1 else 0 }
                        .thenBy { it.bitrate }
                ) ?: return@mapNotNull null

                val pairedAudio = pickBestAudioCandidate(chosenVideo.mimeType, audioCandidates)
                    ?: return@mapNotNull null

                VideoQualityOption(
                    id = "vo_auth_${height}_${fps}_${chosenVideo.itag}",
                    label = formatQualityLabel(height, fps, chosenVideo.resolution, isVideoOnly = true),
                    resolution = chosenVideo.resolution,
                    height = height,
                    fps = fps,
                    bitrate = chosenVideo.bitrate,
                    codec = chosenVideo.codec,
                    videoUrl = chosenVideo.url,
                    audioUrl = pairedAudio.url,
                    isVideoOnly = true,
                    videoMimeType = chosenVideo.mimeType,
                    audioMimeType = pairedAudio.mimeType
                )
            }
            .sortedWith(
                compareByDescending<VideoQualityOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bitrate }
            )

        return options to audioCandidates
    }

    private fun parseMuxedFormats(
        videoId: String,
        formats: JSONArray?,
        poToken: String?
    ): List<VideoQualityOption> {
        if (formats == null || formats.length() == 0) return emptyList()
        val candidates = mutableListOf<RawVideoCandidate>()
        for (i in 0 until formats.length()) {
            val item = formats.optJSONObject(i) ?: continue
            val resolvedUrl = resolveFormatUrl(videoId, item, poToken) ?: continue
            val rawMime = item.optString("mimeType")
            val mimeType = rawMime.substringBefore(';').trim().lowercase()
            if (!mimeType.startsWith("video/")) continue
            val codec = extractCodecFromMime(rawMime)
            val height = item.optInt("height", 0).takeIf { it > 0 }
                ?: RESOLUTION_DIGITS_REGEX.find(item.optString("qualityLabel"))
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val fps = item.optInt("fps", 30).coerceAtLeast(1)
            val qualityLabel = item.optString("qualityLabel").ifBlank {
                if (height > 0) "${height}p" else "Mặc định"
            }
            candidates.add(
                RawVideoCandidate(
                    itag = item.optInt("itag", -1),
                    height = height,
                    fps = fps,
                    bitrate = item.optInt("bitrate", 0).coerceAtLeast(0),
                    resolution = qualityLabel,
                    codec = codec,
                    mimeType = mimeType,
                    url = resolvedUrl,
                    hasUpfrontIndex = true
                )
            )
        }
        return candidates
            .groupBy { it.height to it.fps }
            .mapNotNull { (key, list) ->
                val (height, fps) = key
                val chosen = list.maxWithOrNull(
                    compareBy<RawVideoCandidate> { codecPreferenceScore(it.codec, it.mimeType, height) }
                        .thenBy { it.bitrate }
                ) ?: return@mapNotNull null
                VideoQualityOption(
                    id = "mux_auth_${height}_${fps}_${chosen.itag}",
                    label = formatQualityLabel(height, fps, chosen.resolution, isVideoOnly = false),
                    resolution = chosen.resolution,
                    height = height,
                    fps = fps,
                    bitrate = chosen.bitrate,
                    codec = chosen.codec,
                    videoUrl = chosen.url,
                    audioUrl = null,
                    isVideoOnly = false,
                    videoMimeType = chosen.mimeType,
                    audioMimeType = null
                )
            }
            .sortedWith(
                compareByDescending<VideoQualityOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.bitrate }
            )
    }

    private fun pickBestAudioCandidate(
        videoMimeType: String,
        audioCandidates: List<RawAudioCandidate>
    ): RawAudioCandidate? {
        if (audioCandidates.isEmpty()) return null
        val originals = audioCandidates.filter { it.isOriginal }
        val pool = originals.ifEmpty { audioCandidates }
        val targetMime = when {
            videoMimeType.contains("webm") -> "audio/webm"
            videoMimeType.contains("mp4") -> "audio/mp4"
            else -> ""
        }
        val matched = if (targetMime.isNotEmpty()) pool.filter { it.mimeType == targetMime } else emptyList()
        return matched.ifEmpty { pool }.maxWithOrNull(
            compareBy<RawAudioCandidate> { it.averageBitrate }
                .thenBy { it.bitrate }
        )
    }

    private fun resolveFormatUrl(
        videoId: String,
        formatJson: JSONObject,
        poToken: String?
    ): String? {
        val directUrl = formatJson.optString("url").takeIf { it.isNotBlank() }
        val baseResolved = if (directUrl != null) {
            directUrl
        } else {
            val cipher = formatJson.optString("signatureCipher")
                .ifBlank { formatJson.optString("cipher") }
            if (cipher.isBlank()) return null
            val params = parseFormEncodedParams(cipher)
            val rawUrl = params["url"]?.takeIf { it.isNotBlank() } ?: return null
            val obfuscatedSig = params["s"]?.takeIf { it.isNotBlank() } ?: return rawUrl
            val sigParam = params["sp"]?.takeIf { it.isNotBlank() } ?: "signature"
            val decodedSig = runCatching {
                YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, obfuscatedSig)
            }.getOrNull() ?: return null
            val sep = if (rawUrl.contains('?')) '&' else '?'
            "$rawUrl$sep$sigParam=${URLEncoder.encode(decodedSig, Charsets.UTF_8.name())}"
        }

        val deobfuscated = runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
                videoId,
                baseResolved
            )
        }.getOrDefault(baseResolved)
        if (deobfuscated.isBlank() || isUmpSabrUrl(deobfuscated)) return null
        return PoTokenManager.appendPotIfMissing(deobfuscated, poToken)
    }

    private fun isUmpSabrUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true
        return UMP_OR_SABR_REGEX.containsMatchIn(lower)
    }

    private fun parseFormEncodedParams(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        raw.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8.name())
                val value = URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8.name())
                map[key] = value
            }
        }
        return map
    }

    private fun extractCodecFromMime(rawMime: String): String? {
        val match = CODECS_PARAM_REGEX.find(rawMime) ?: return null
        return match.groupValues.getOrNull(1)?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun pickBestJsonThumbnail(thumbnails: JSONArray?): String? {
        if (thumbnails == null || thumbnails.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until thumbnails.length()) {
            val obj = thumbnails.optJSONObject(i) ?: continue
            val url = obj.optString("url").takeIf { it.startsWith("http") } ?: continue
            val width = obj.optInt("width", 0)
            if (width >= bestWidth) {
                bestWidth = width
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun codecPreferenceScore(codecRaw: String?, mimeType: String, height: Int): Int {
        val codec = codecRaw.orEmpty().lowercase()
        val isMp4 = mimeType.contains("mp4")
        val isWebm = mimeType.contains("webm")

        if (codec.startsWith("av01") || codec.contains("av1")) {
            return if (hasHardwareAv1Decoder) 2 else 0
        }

        return if (height <= 1080) {
            when {
                isMp4 && codec.startsWith("avc") -> 5
                isWebm && codec.startsWith("vp") -> 4
                isMp4 -> 3
                else -> 1
            }
        } else {
            when {
                isWebm && codec.startsWith("vp") -> 5
                isMp4 && codec.startsWith("avc") -> 4
                isMp4 -> 3
                else -> 1
            }
        }
    }

    private fun isLoginRequiredError(error: Throwable): Boolean {
        var cursor: Throwable? = error
        var depth = 0
        while (cursor != null && depth < 6) {
            val msg = cursor.message.orEmpty().lowercase()
            if (msg.contains("login_required") ||
                msg.contains("sign in to confirm") ||
                msg.contains("blocked anonymous")
            ) {
                return true
            }
            cursor = cursor.cause
            depth++
        }
        return false
    }

    private fun isLoginRequiredOrBlocked(error: Throwable): Boolean {
        if (error is ReCaptchaException || isLoginRequiredError(error)) return true
        var cursor: Throwable? = error
        var depth = 0
        while (cursor != null && depth < 6) {
            val msg = cursor.message.orEmpty().lowercase()
            if (msg.contains("recaptcha") ||
                msg.contains("http 429") ||
                msg.contains("http 403") ||
                msg.contains("status code 403")
            ) {
                return true
            }
            cursor = cursor.cause
            depth++
        }
        return false
    }

    private data class RawVideoCandidate(
        val itag: Int,
        val height: Int,
        val fps: Int,
        val bitrate: Int,
        val resolution: String,
        val codec: String?,
        val mimeType: String,
        val url: String,
        val hasUpfrontIndex: Boolean
    )

    private data class RawAudioCandidate(
        val bitrate: Int,
        val averageBitrate: Int,
        val mimeType: String,
        val url: String,
        val isOriginal: Boolean
    )

    private fun conciseErrorTag(error: Throwable): String {
        val msg = error.message.orEmpty()
        val lower = msg.lowercase()
        return when {
            lower.contains("login_required") -> "LOGIN_REQUIRED"
            lower.contains("sign in to confirm") -> "SIGN_IN_CONFIRM"
            lower.contains("blocked anonymous") -> "BLOCKED_ANON"
            error is ReCaptchaException || lower.contains("429") -> "HTTP_429"
            error is IOException -> "IO_ERR(${error.javaClass.simpleName})"
            else -> error.javaClass.simpleName
        }
    }

    private fun mapErrorMessage(error: Throwable): String = when {
        isLoginRequiredError(error) ->
            "YouTube đang tạm chặn tải ẩn danh từ IP mạng này (LOGIN_REQUIRED)."
        error is ReCaptchaException ->
            "YouTube tạm thời yêu cầu xác minh (HTTP 429). Hãy thử lại hoặc chuyển sang Chế độ dự phòng (WebView)."
        error is IOException ->
            "Không thể kết nối tới YouTube để lấy luồng video. Kiểm tra mạng rồi thử lại."
        error is ExtractionException ->
            "Không thể tách luồng phát từ video này. Bạn có thể thử lại hoặc dùng Chế độ dự phòng (WebView)."
        else ->
            error.message ?: "Đã xảy ra lỗi khi trích xuất luồng video."
    }

    companion object {
        private const val PERF_TAG = "PureTubePerf"
        private const val FAST_PROBE_TIMEOUT_MS = 2_500L
        private const val INNERTUBE_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        private const val ANDROID_VR_CLIENT_ID = "28"
        private const val ANDROID_VR_CLIENT_VERSION = "1.65.10"
        private const val ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        private const val TVHTML5_CLIENT_ID = "7"
        private const val TVHTML5_CLIENT_VERSION = "7.20250312.16.00"
        private const val TVHTML5_USER_AGENT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_CACHE_ENTRIES = 15
        private const val CACHE_TTL_MS = 20L * 60L * 1_000L
        private const val AUTH_CACHE_TTL_MS = 10L * 60L * 1_000L
        private const val UPFRONT_INDEX_MAX_OFFSET = 65_536
        private const val MAX_RELATED_VIDEOS = 25
        private const val MAX_SEARCH_SUGGESTIONS = 8
        private const val MAX_PLAYLIST_ITEMS = 120
        private const val MAX_PLAYLIST_PAGES = 4
        private const val FALLBACK_MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val ISO_DATE_PREFIX_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")
        private val UMP_OR_SABR_REGEX = Regex("(?:[?&]|%3f|%26)(?:ump|sabr)(?:=|%3d)1(?:[&#]|%26|$)")
        private val CODECS_PARAM_REGEX = Regex("codecs=\"([^\"]+)\"")
        private val VI_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d 'thg' M, yyyy", Locale.forLanguageTag("vi-VN"))
        private val RESOLUTION_DIGITS_REGEX = Regex("(\\d+)p")
        private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        fun extractPlaylistId(playlistIdOrUrl: String): String? {
            val trimmed = playlistIdOrUrl.trim()
            if (trimmed.isEmpty()) return null
            if (!trimmed.contains('/') && !trimmed.contains('?') && !trimmed.contains(':')) {
                return trimmed
            }
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            return extractQueryParam(uri.rawQuery, "list")?.takeIf { it.isNotBlank() }
        }

        fun isMixPlaylistId(playlistId: String): Boolean {
            return playlistId.startsWith("RD")
        }

        fun isStandalonePlaylistUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            val host = uri.host.orEmpty().lowercase()
            if (!host.contains("youtube.com")) return false
            val path = uri.path.orEmpty()
            return path.startsWith("/playlist") &&
                !extractQueryParam(uri.rawQuery, "list").isNullOrBlank()
        }

        private fun buildPlaylistUrl(rawInput: String, playlistId: String): String {
            if (playlistId.isNotBlank()) {
                return "https://www.youtube.com/playlist?list=$playlistId"
            }
            return rawInput.trim()
        }

        fun extractVideoId(videoIdOrUrl: String): String? {
            val trimmed = videoIdOrUrl.trim()
            if (trimmed.isEmpty()) return null
            if (YOUTUBE_ID_REGEX.matches(trimmed)) return trimmed

            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            extractQueryParam(uri.rawQuery, "v")?.takeIf { it.isNotBlank() }?.let { return it }

            val host = uri.host.orEmpty().lowercase()
            val segments = uri.path.orEmpty()
                .split('/')
                .filter { it.isNotBlank() }
            return when {
                host.endsWith("youtu.be") && segments.isNotEmpty() -> segments.first()
                segments.size >= 2 && segments[0] in setOf("shorts", "live", "embed", "v") ->
                    segments[1]
                else -> null
            }?.takeIf { it.isNotBlank() }
        }

        private fun extractQueryParam(rawQuery: String?, key: String): String? {
            if (rawQuery.isNullOrBlank()) return null
            return rawQuery.split('&')
                .asSequence()
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val paramKey = URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8.name())
                    if (paramKey == key) {
                        URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8.name())
                    } else {
                        null
                    }
                }
                .firstOrNull()
        }

        private fun buildWatchUrl(rawInput: String, extractedId: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                return if (extractedId.isNotBlank() && YOUTUBE_ID_REGEX.matches(extractedId)) {
                    "https://www.youtube.com/watch?v=$extractedId"
                } else {
                    trimmed
                }
            }
            return "https://www.youtube.com/watch?v=$extractedId"
        }
    }
}
