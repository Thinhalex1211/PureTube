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
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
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
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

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
    val cachedAtMs: Long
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
    val relatedVideos: List<RelatedVideoItem>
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
        val cause: Throwable? = null
    ) : StreamExtractionState
}

/**
 * Extracts clean video and audio streams from YouTube using NewPipeExtractor on [Dispatchers.IO].
 *
 * Prioritizes hardware-friendly H.264/AVC (`<= 1080p`) and VP9 (`1440p/4K`) `videoOnlyStreams`
 * paired with the best original-track `audioStream`, while keeping muxed `videoStreams` as fallback.
 */
class StreamRepository(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val repoScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _extractionState = MutableStateFlow<StreamExtractionState>(StreamExtractionState.Idle)
    val extractionState: StateFlow<StreamExtractionState> = _extractionState.asStateFlow()

    private val latestRequestToken = AtomicLong(0L)
    private val hasHardwareAv1Decoder: Boolean by lazy { detectHardwareAv1Support() }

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
        forceRefresh: Boolean = false
    ): StreamLoadOutcome {
        val videoId = extractVideoId(videoIdOrUrl) ?: videoIdOrUrl.trim()
        val watchUrl = buildWatchUrl(videoIdOrUrl, videoId)
        val requestToken = latestRequestToken.incrementAndGet()

        if (!forceRefresh) {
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

        val result = extractStreams(videoIdOrUrl, forceRefresh = forceRefresh)
        val nextState = result.fold(
            onSuccess = { StreamExtractionState.Success(it) },
            onFailure = { error ->
                StreamExtractionState.Error(
                    videoId = videoId,
                    watchUrl = watchUrl,
                    message = mapErrorMessage(error),
                    isCaptchaOrBlocked = error is ReCaptchaException,
                    cause = error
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
        forceRefresh: Boolean = false
    ): Result<ExtractedStreamData> = withContext(ioDispatcher) {
        val parsedId = extractVideoId(videoIdOrUrl) ?: videoIdOrUrl.trim()
        val watchUrl = buildWatchUrl(videoIdOrUrl, parsedId)

        if (!forceRefresh) {
            getCachedStream(parsedId)?.let { return@withContext Result.success(it) }
        } else {
            invalidate(parsedId)
        }

        val deferred = obtainOrStartExtraction(
            videoId = parsedId,
            watchUrl = watchUrl,
            forceRefresh = forceRefresh
        )
        deferred.await()
    }

    /**
     * Warms the RAM LRU cache in the background for [videoIdOrUrl] if not already cached
     * or currently being extracted. Failures are ignored silently.
     */
    fun prefetch(videoIdOrUrl: String) {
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
            if (nowMs - entry.cachedAtMs > CACHE_TTL_MS) {
                streamCache.remove(videoId)
                return null
            }
            return entry.data
        }
    }

    private fun putCachedStream(videoId: String, data: ExtractedStreamData) {
        val nowMs = nowMsProvider()
        synchronized(cacheLock) {
            val entry = CachedStreamEntry(data = data, cachedAtMs = nowMs)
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
        forceRefresh: Boolean
    ): Deferred<Result<ExtractedStreamData>> {
        if (!forceRefresh) {
            inFlightExtractions[videoId]?.takeIf { it.isActive }?.let { return it }
        }
        val created = repoScope.async {
            try {
                val streamInfo = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
                val data = buildExtractedStreamData(
                    fallbackVideoId = videoId,
                    watchUrl = watchUrl,
                    info = streamInfo
                )

                val hasPlayableSource = data.qualityOptions.isNotEmpty() ||
                    !data.hlsUrl.isNullOrBlank()
                if (!hasPlayableSource) {
                    Result.failure(
                        IllegalStateException("Không tìm thấy luồng phát khả dụng cho video này.")
                    )
                } else {
                    putCachedStream(videoId, data)
                    Result.success(data)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Result.failure(t)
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
        val textual = info.textualUploadDate?.trim().orEmpty()
        if (textual.isEmpty()) return ""

        // YouTube often places raw ISO-8601 timestamps into textualUploadDate
        runCatching { OffsetDateTime.parse(textual).toLocalDate() }
            .getOrNull()
            ?.let { return it.format(VI_DATE_FORMATTER) }
        runCatching { LocalDate.parse(textual) }
            .getOrNull()
            ?.let { return it.format(VI_DATE_FORMATTER) }

        return textual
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

    private fun mapErrorMessage(error: Throwable): String = when (error) {
        is ReCaptchaException ->
            "YouTube tạm thời yêu cầu xác minh (HTTP 429). Hãy thử lại hoặc chuyển sang Chế độ dự phòng (WebView)."
        is IOException ->
            "Không thể kết nối tới YouTube để lấy luồng video. Kiểm tra mạng rồi thử lại."
        is ExtractionException ->
            "Không thể tách luồng phát từ video này (${error.message ?: "lỗi trích xuất"}). Bạn có thể dùng Chế độ dự phòng (WebView)."
        else ->
            error.message ?: "Đã xảy ra lỗi khi trích xuất luồng video."
    }

    companion object {
        private const val PERF_TAG = "PureTubePerf"
        private const val MAX_CACHE_ENTRIES = 15
        private const val CACHE_TTL_MS = 20L * 60L * 1_000L
        private const val UPFRONT_INDEX_MAX_OFFSET = 65_536
        private const val MAX_RELATED_VIDEOS = 25
        private const val MAX_SEARCH_SUGGESTIONS = 8
        private const val MAX_PLAYLIST_ITEMS = 120
        private const val MAX_PLAYLIST_PAGES = 4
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
