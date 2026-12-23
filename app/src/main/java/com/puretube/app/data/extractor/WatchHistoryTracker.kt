package com.puretube.app.data.extractor

import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.abs

/**
 * Verified YouTube playback tracking endpoints extracted from `/youtubei/v1/player`.
 */
data class PlaybackTrackingUrls(
    val playbackUrl: String,
    val watchtimeUrl: String
)

/**
 * Synchronizes Native Media3 playback back to the signed-in Google account's YouTube Watch
 * History via `OkHttpClient` on [Dispatchers.IO].
 *
 * Because pings go through `OkHttpClient` (never `YouTubeWebView`), Watch History and the red
 * progress bar continue updating accurately during PiP and screen-off background audio mode.
 * Cookies are strictly restricted to `*.youtube.com` hosts.
 */
class WatchHistoryTracker(
    private val streamRepository: StreamRepository,
    private val isEnabledProvider: () -> Boolean,
    private val userAgentProvider: () -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()
    private var tickerJob: Job? = null
    private var trackingFetchJob: Job? = null

    private var session: WatchSession? = null

    private data class WatchSession(
        val videoId: String,
        val cpn: String,
        val sessionStartElapsedMs: Long,
        var durationSeconds: Long,
        var trackingUrls: PlaybackTrackingUrls?,
        var hasSentPlayback: Boolean = false,
        var isPlaying: Boolean = false,
        var playStartElapsedMs: Long = 0L,
        var accumulatedPlayMs: Long = 0L,
        var lastWatchtimePingElapsedMs: Long = 0L,
        var segmentStartSec: Double? = null,
        var lastPositionSec: Double = 0.0
    )

    fun onVideoReady(
        videoId: String,
        durationMs: Long,
        preloadedTracking: PlaybackTrackingUrls?,
        currentPositionMs: Long,
        isPlaying: Boolean
    ) {
        if (videoId.isBlank()) return
        if (!isEnabledProvider() || !hasSignedInGoogleSession()) return

        val nowMs = SystemClock.elapsedRealtime()
        val posSec = (currentPositionMs.coerceAtLeast(0L) / 1000.0)
        val durSec = (durationMs.coerceAtLeast(0L) / 1000L)

        var previousToFlush: Pair<WatchSession, Double>? = null
        var needFetchTrackingFor: String? = null
        var startTicker = false

        synchronized(lock) {
            val active = session
            if (active != null && active.videoId == videoId) {
                // Same video recovering from quality change or HTTP 403 retry: keep same `cpn`.
                if (durSec > 0L) active.durationSeconds = durSec
                if (active.trackingUrls == null && preloadedTracking != null) {
                    active.trackingUrls = preloadedTracking
                }
                active.lastPositionSec = posSec
                if (isPlaying && !active.isPlaying) {
                    active.isPlaying = true
                    active.playStartElapsedMs = nowMs
                    if (active.segmentStartSec == null) {
                        active.segmentStartSec = posSec
                    }
                    startTicker = true
                }
                if (active.trackingUrls == null) {
                    needFetchTrackingFor = videoId
                }
            } else {
                if (active != null && active.hasSentPlayback) {
                    previousToFlush = active.copy() to active.lastPositionSec
                }
                val next = WatchSession(
                    videoId = videoId,
                    cpn = generateCpn(),
                    sessionStartElapsedMs = nowMs,
                    durationSeconds = durSec,
                    trackingUrls = preloadedTracking,
                    isPlaying = isPlaying,
                    playStartElapsedMs = if (isPlaying) nowMs else 0L,
                    lastWatchtimePingElapsedMs = nowMs,
                    segmentStartSec = if (isPlaying) posSec else null,
                    lastPositionSec = posSec
                )
                session = next
                if (isPlaying) {
                    startTicker = true
                }
                if (preloadedTracking == null) {
                    needFetchTrackingFor = videoId
                }
            }
        }

        previousToFlush?.let { (prev, endPosSec) ->
            dispatchWatchtimePing(prev, endPosSec, isFinal = true, state = "paused")
        }

        needFetchTrackingFor?.let { targetId ->
            fetchTrackingInBackground(targetId)
        }

        if (startTicker) {
            ensureTickerRunning()
        }
    }

    fun onIsPlayingChanged(
        videoId: String,
        isPlaying: Boolean,
        positionMs: Long
    ) {
        if (videoId.isBlank()) return
        val nowMs = SystemClock.elapsedRealtime()
        val posSec = (positionMs.coerceAtLeast(0L) / 1000.0)

        var watchtimeSnapshot: Pair<WatchSession, Double>? = null
        var shouldStartTicker = false
        var shouldStopTicker = false

        synchronized(lock) {
            val active = session ?: return
            if (active.videoId != videoId) return

            if (isPlaying) {
                active.lastPositionSec = posSec
                if (!active.isPlaying) {
                    active.isPlaying = true
                    active.playStartElapsedMs = nowMs
                    if (active.segmentStartSec == null) {
                        active.segmentStartSec = posSec
                    }
                }
                shouldStartTicker = true
            } else {
                if (active.isPlaying && active.playStartElapsedMs > 0L) {
                    active.accumulatedPlayMs += (nowMs - active.playStartElapsedMs).coerceAtLeast(0L)
                }
                active.isPlaying = false
                active.playStartElapsedMs = 0L
                active.lastPositionSec = posSec
                if (active.hasSentPlayback && active.segmentStartSec != null) {
                    watchtimeSnapshot = active.copy() to posSec
                    active.segmentStartSec = null
                    active.lastWatchtimePingElapsedMs = nowMs
                }
                shouldStopTicker = true
            }
        }

        if (shouldStopTicker) {
            tickerJob?.cancel()
            tickerJob = null
        }
        watchtimeSnapshot?.let { (snap, endPosSec) ->
            if (isEnabledProvider()) {
                dispatchWatchtimePing(snap, endPosSec, isFinal = true, state = "paused")
            }
        }
        if (shouldStartTicker && isEnabledProvider()) {
            ensureTickerRunning()
        }
    }

    fun onSeek(
        videoId: String,
        oldPositionMs: Long,
        newPositionMs: Long,
        isPlaying: Boolean
    ) {
        if (videoId.isBlank()) return
        val nowMs = SystemClock.elapsedRealtime()
        val oldSec = (oldPositionMs.coerceAtLeast(0L) / 1000.0)
        val newSec = (newPositionMs.coerceAtLeast(0L) / 1000.0)

        var flushSnap: Pair<WatchSession, Double>? = null
        var flushState = "paused"

        synchronized(lock) {
            val active = session ?: return
            if (active.videoId != videoId) return
            if (abs(newPositionMs - oldPositionMs) >= SEEK_FLUSH_THRESHOLD_MS) {
                if (active.hasSentPlayback && active.segmentStartSec != null) {
                    flushSnap = active.copy() to oldSec
                    flushState = if (active.isPlaying) "playing" else "paused"
                    active.lastWatchtimePingElapsedMs = nowMs
                }
                active.segmentStartSec = if (isPlaying || active.isPlaying) newSec else null
            }
            active.lastPositionSec = newSec
        }

        flushSnap?.let { (snap, endPosSec) ->
            if (isEnabledProvider()) {
                dispatchWatchtimePing(snap, endPosSec, isFinal = true, state = flushState)
            }
        }
    }

    fun onPositionTick(videoId: String, positionMs: Long) {
        if (videoId.isBlank() || positionMs <= 0L) return
        synchronized(lock) {
            val active = session ?: return
            if (active.videoId == videoId) {
                active.lastPositionSec = positionMs / 1000.0
            }
        }
    }

    fun onSessionEnding(positionMs: Long) {
        tickerJob?.cancel()
        tickerJob = null
        trackingFetchJob?.cancel()
        trackingFetchJob = null

        val snap: WatchSession?
        val endSec: Double
        synchronized(lock) {
            val active = session
            session = null
            if (active != null && active.hasSentPlayback && active.segmentStartSec != null) {
                endSec = if (positionMs > 0L) positionMs / 1000.0 else active.lastPositionSec
                snap = active.copy()
            } else {
                endSec = 0.0
                snap = null
            }
        }

        if (snap != null && isEnabledProvider()) {
            dispatchWatchtimePing(snap, endSec, isFinal = true, state = "paused")
        }
    }

    private fun fetchTrackingInBackground(videoId: String) {
        trackingFetchJob?.cancel()
        trackingFetchJob = scope.launch {
            val urls = try {
                streamRepository.fetchPlaybackTrackingAuthenticated(videoId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } ?: return@launch

            var shouldSendImmediatePlayback: WatchSession? = null
            synchronized(lock) {
                val active = session ?: return@launch
                if (active.videoId != videoId) return@launch
                active.trackingUrls = urls
                val playedMs = currentPlayedMsLocked(active, SystemClock.elapsedRealtime())
                if (!active.hasSentPlayback && active.isPlaying && playedMs >= PLAYBACK_PING_MIN_MS) {
                    active.hasSentPlayback = true
                    active.lastWatchtimePingElapsedMs = SystemClock.elapsedRealtime()
                    shouldSendImmediatePlayback = active.copy()
                }
            }

            shouldSendImmediatePlayback?.let { snap ->
                if (isEnabledProvider()) {
                    dispatchPlaybackPing(snap)
                }
            }
        }
    }

    private fun ensureTickerRunning() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(TICK_INTERVAL_MS)
                if (!isEnabledProvider()) continue
                val nowMs = SystemClock.elapsedRealtime()

                var playbackSnap: WatchSession? = null
                var watchtimeSnap: Pair<WatchSession, Double>? = null

                synchronized(lock) {
                    val active = session ?: break
                    if (!active.isPlaying) break
                    val urls = active.trackingUrls ?: continue
                    val playedMs = currentPlayedMsLocked(active, nowMs)
                    if (!active.hasSentPlayback && playedMs >= PLAYBACK_PING_MIN_MS) {
                        active.hasSentPlayback = true
                        active.lastWatchtimePingElapsedMs = nowMs
                        playbackSnap = active.copy(trackingUrls = urls)
                    } else if (active.hasSentPlayback &&
                        (nowMs - active.lastWatchtimePingElapsedMs) >= WATCHTIME_PING_INTERVAL_MS
                    ) {
                        val endSec = active.lastPositionSec
                        if (active.segmentStartSec == null) {
                            active.segmentStartSec = endSec
                        }
                        watchtimeSnap = active.copy(trackingUrls = urls) to endSec
                        active.segmentStartSec = endSec
                        active.lastWatchtimePingElapsedMs = nowMs
                    }
                }

                playbackSnap?.let { dispatchPlaybackPing(it) }
                watchtimeSnap?.let { (snap, endPosSec) ->
                    dispatchWatchtimePing(snap, endPosSec, isFinal = false, state = "playing")
                }
            }
        }
    }

    private fun currentPlayedMsLocked(active: WatchSession, nowMs: Long): Long {
        val ongoing = if (active.isPlaying && active.playStartElapsedMs > 0L) {
            (nowMs - active.playStartElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        return active.accumulatedPlayMs + ongoing
    }

    private fun dispatchPlaybackPing(snapshot: WatchSession) {
        val baseUrl = snapshot.trackingUrls?.playbackUrl ?: return
        scope.launch {
            runCatching {
                val cookies = readTrackingCookies() ?: return@runCatching
                val rtSec = ((SystemClock.elapsedRealtime() - snapshot.sessionStartElapsedMs)
                    .coerceAtLeast(0L)) / 1000.0
                val cmtSec = snapshot.lastPositionSec.coerceAtLeast(0.0)
                val fullUrl = buildTrackingUrl(
                    baseUrl = baseUrl,
                    params = linkedMapOf(
                        "cpn" to snapshot.cpn,
                        "ver" to "2",
                        "ns" to "yt",
                        "el" to "detailpage",
                        "len" to snapshot.durationSeconds.toString(),
                        "rt" to formatDecimal(rtSec),
                        "cmt" to formatDecimal(cmtSec),
                        "state" to "playing"
                    )
                ) ?: return@runCatching

                sendAuthorizedTrackingGet(fullUrl, cookies)
                Log.d(TAG, "Sent playback ping for videoId=${snapshot.videoId}")
            }
        }
    }

    private fun dispatchWatchtimePing(
        snapshot: WatchSession,
        endPosSecRaw: Double,
        isFinal: Boolean,
        state: String
    ) {
        val baseUrl = snapshot.trackingUrls?.watchtimeUrl ?: return
        val rawStart = snapshot.segmentStartSec ?: endPosSecRaw
        val startSec = rawStart.coerceAtLeast(0.0)
        val endSec = endPosSecRaw.coerceAtLeast(startSec)

        scope.launch {
            runCatching {
                val cookies = readTrackingCookies() ?: return@runCatching
                val rtSec = ((SystemClock.elapsedRealtime() - snapshot.sessionStartElapsedMs)
                    .coerceAtLeast(0L)) / 1000.0
                val params = linkedMapOf(
                    "cpn" to snapshot.cpn,
                    "ver" to "2",
                    "ns" to "yt",
                    "el" to "detailpage",
                    "len" to snapshot.durationSeconds.toString(),
                    "rt" to formatDecimal(rtSec),
                    "cmt" to formatDecimal(endSec),
                    "st" to formatDecimal(startSec),
                    "et" to formatDecimal(endSec),
                    "state" to state
                )
                if (isFinal) {
                    params["final"] = "1"
                }
                val fullUrl = buildTrackingUrl(baseUrl, params) ?: return@runCatching

                sendAuthorizedTrackingGet(fullUrl, cookies)
                Log.d(
                    TAG,
                    "Sent watchtime ping videoId=${snapshot.videoId} st=${formatDecimal(startSec)} et=${formatDecimal(endSec)} final=$isFinal"
                )
            }
        }
    }

    private fun sendAuthorizedTrackingGet(url: String, cookieHeader: String) {
        if (!isAllowedYouTubeTrackingUrl(url)) return
        val ua = userAgentProvider()?.takeIf { it.isNotBlank() } ?: FALLBACK_USER_AGENT
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Cookie", cookieHeader)
            .header("Referer", "https://m.youtube.com/")
            .header("Origin", "https://m.youtube.com")
            .header("User-Agent", ua)
            .build()
        PureTubeHttpClient.instance.newCall(request).execute().use { /* Consume/close cleanly */ }
    }

    private fun readTrackingCookies(): String? {
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return null
        val candidate = manager.getCookie("https://s.youtube.com")
            ?.takeIf { YouTubeAuthHelper.extractSapisid(it) != null }
            ?: manager.getCookie("https://www.youtube.com")
                ?.takeIf { YouTubeAuthHelper.extractSapisid(it) != null }
            ?: YouTubeAuthHelper.readYouTubeCookies()
        return candidate?.takeIf { YouTubeAuthHelper.extractSapisid(it) != null }
    }

    private fun hasSignedInGoogleSession(): Boolean = readTrackingCookies() != null

    companion object {
        private const val TAG = "NeyakoHistory"
        private const val TICK_INTERVAL_MS = 1_000L
        private const val PLAYBACK_PING_MIN_MS = 3_000L
        private const val WATCHTIME_PING_INTERVAL_MS = 30_000L
        private const val SEEK_FLUSH_THRESHOLD_MS = 5_000L
        private const val CPN_LENGTH = 16
        private const val CPN_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val secureRandom = SecureRandom()

        fun generateCpn(): String = buildString(CPN_LENGTH) {
            repeat(CPN_LENGTH) {
                append(CPN_ALPHABET[secureRandom.nextInt(CPN_ALPHABET.length)])
            }
        }

        fun isAllowedYouTubeTrackingUrl(rawUrl: String): Boolean {
            val httpUrl = rawUrl.toHttpUrlOrNull() ?: return false
            if (!httpUrl.scheme.equals("https", ignoreCase = true)) return false
            val host = httpUrl.host.lowercase()
            return host == "youtube.com" || host.endsWith(".youtube.com")
        }

        fun parsePlaybackTracking(playerJsonStr: String): PlaybackTrackingUrls? {
            return runCatching {
                val root = JSONObject(playerJsonStr)
                val tracking = root.optJSONObject("playbackTracking") ?: return null
                val playbackUrl = tracking.optJSONObject("videostatsPlaybackUrl")
                    ?.optString("baseUrl")
                    ?.trim()
                    .orEmpty()
                val watchtimeUrl = tracking.optJSONObject("videostatsWatchtimeUrl")
                    ?.optString("baseUrl")
                    ?.trim()
                    .orEmpty()
                if (!isAllowedYouTubeTrackingUrl(playbackUrl) ||
                    !isAllowedYouTubeTrackingUrl(watchtimeUrl)
                ) {
                    return null
                }
                PlaybackTrackingUrls(
                    playbackUrl = playbackUrl,
                    watchtimeUrl = watchtimeUrl
                )
            }.getOrNull()
        }

        private fun buildTrackingUrl(
            baseUrl: String,
            params: Map<String, String>
        ): String? {
            val parsed = baseUrl.toHttpUrlOrNull() ?: return null
            if (!parsed.scheme.equals("https", ignoreCase = true)) return null
            val host = parsed.host.lowercase()
            if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
            val builder = parsed.newBuilder()
            params.forEach { (key, value) ->
                builder.removeAllQueryParameters(key)
                builder.addQueryParameter(key, value)
            }
            return builder.build().toString()
        }

        private fun formatDecimal(value: Double): String {
            return String.format(Locale.US, "%.2f", value.coerceAtLeast(0.0))
        }
    }
}
