package com.puretube.app.data.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.puretube.app.data.adblock.AdBlockFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages real Chromium BotGuard `poToken` and `visitorData` values captured passively from
 * `YouTubeWebView` or minted on demand via an ephemeral muted `1x1px` hidden `WebView`.
 *
 * All tokens live strictly in RAM for the current process session.
 */
object PoTokenManager {
    const val BRIDGE_NAME = "PureTubePoToken"
    private const val TAG = "PureTubePerf"
    private const val TOKEN_TTL_MS = 20L * 60L * 1_000L
    private const val MAX_VIDEO_TOKENS = 25
    private const val DEFAULT_MINT_TIMEOUT_MS = 4_000L

    private data class PoTokenEntry(
        val token: String,
        val capturedAtMs: Long
    )

    @Volatile
    private var sessionPoToken: PoTokenEntry? = null

    @Volatile
    private var sessionVisitorData: String? = null

    private val perVideoTokens = ConcurrentHashMap<String, PoTokenEntry>()
    private val mintInProgress = AtomicBoolean(false)

    @Volatile
    private var activeMintSignal: CompletableDeferred<Boolean>? = null

    @Volatile
    private var activeMintVideoId: String? = null

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    fun updateVisitorData(visitorData: String?) {
        val cleaned = visitorData?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 } ?: return
        sessionVisitorData = cleaned
    }

    fun updateFromPlayerRequest(videoId: String?, poToken: String?, visitorData: String?) {
        updateVisitorData(visitorData)
        val cleanToken = sanitizeToken(poToken) ?: return
        storeToken(videoId = videoId?.trim().orEmpty(), token = cleanToken, source = "player_body")
    }

    /**
     * Fast non-blocking inspection called from `WebViewClient.shouldInterceptRequest`.
     * Extracts `pot=` from `googlevideo.com/videoplayback` requests without modifying traffic.
     */
    fun updateFromPlaybackUrl(rawUrl: String?) {
        if (rawUrl.isNullOrBlank()) return
        if (!rawUrl.contains("googlevideo.com/videoplayback", ignoreCase = true)) return
        if (!rawUrl.contains("pot=", ignoreCase = true) && !rawUrl.contains("pot%3D", ignoreCase = true)) {
            return
        }
        val pot = extractPotParam(rawUrl) ?: return
        storeToken(videoId = activeMintVideoId.orEmpty(), token = pot, source = "videoplayback_pot")
    }

    private fun storeToken(videoId: String, token: String, source: String) {
        val entry = PoTokenEntry(token = token, capturedAtMs = nowMs())
        sessionPoToken = entry
        if (videoId.isNotBlank() && YOUTUBE_ID_REGEX.matches(videoId)) {
            if (perVideoTokens.size >= MAX_VIDEO_TOKENS && !perVideoTokens.containsKey(videoId)) {
                val oldestKey = perVideoTokens.entries.minByOrNull { it.value.capturedAtMs }?.key
                if (oldestKey != null) {
                    perVideoTokens.remove(oldestKey)
                }
            }
            perVideoTokens[videoId] = entry
        }
        Log.d(TAG, "PoToken captured via $source (len=${token.length})")
        activeMintSignal?.complete(true)
    }

    fun getPoToken(videoId: String? = null): String? {
        val now = nowMs()
        if (!videoId.isNullOrBlank()) {
            val specific = perVideoTokens[videoId]
            if (specific != null) {
                if (now - specific.capturedAtMs <= TOKEN_TTL_MS) {
                    return specific.token
                }
                perVideoTokens.remove(videoId, specific)
            }
        }
        val global = sessionPoToken ?: return null
        if (now - global.capturedAtMs <= TOKEN_TTL_MS) {
            return global.token
        }
        sessionPoToken = null
        return null
    }

    fun getVisitorData(): String? = sessionVisitorData

    fun hasFreshPoToken(videoId: String? = null): Boolean = getPoToken(videoId) != null

    /**
     * Appends `&pot=<encoded>` to `googlevideo.com` URLs when a valid `poToken` exists and the
     * URL does not already carry a `pot=` parameter. Never alters `.m3u8` manifests.
     */
    fun appendPotIfMissing(rawUrl: String, poToken: String?): String {
        val cleanToken = sanitizeToken(poToken) ?: return rawUrl
        val lower = rawUrl.lowercase()
        if (!lower.contains("googlevideo.com")) return rawUrl
        if (lower.contains(".m3u8") || lower.contains("/hls_")) return rawUrl
        if (POT_PARAM_REGEX.containsMatchIn(lower)) return rawUrl
        val encoded = URLEncoder.encode(cleanToken, Charsets.UTF_8.name())
        val sep = if (rawUrl.contains('?')) '&' else '?'
        return "$rawUrl${sep}pot=$encoded"
    }

    /**
     * Builds a passive JS bridge object attached to `YouTubeWebView` to receive read-only
     * BotGuard `poToken` and `visitorData` signals.
     */
    fun createCaptureBridge(): Any = PoTokenJsBridge()

    /**
     * Returns a `PoTokenProvider` adapter for `YoutubeStreamExtractor.setPoTokenProvider(...)`.
     * Reads strictly from RAM cache so NewPipe extraction never blocks on a WebView spawn.
     *
     * Note: In `NewPipeExtractor v0.27.1` / `v0.27.2`, `setPoTokenProvider` is currently a no-op
     * in library bytecode (`return;`); registering it preserves forward compatibility while the
     * real `poToken` flow runs directly inside our Step 2B/2C InnerTube calls.
     */
    fun createNewPipePoTokenProvider(): PoTokenProvider = PoTokenProvider { videoId ->
        val token = getPoToken(videoId) ?: return@PoTokenProvider null
        val visitor = getVisitorData().orEmpty()
        PoTokenResult(visitor, token, token)
    }

    /**
     * Mints a fresh `poToken` and `visitorData` on demand using an ephemeral muted `1x1px`
     * hidden `WebView` sharing `CookieManager`. Stops immediately when a token arrives or
     * when [timeoutMs] elapses, and always calls `destroy()` cleanly.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun mintPoTokenIfNeeded(
        context: Context,
        videoId: String,
        timeoutMs: Long = DEFAULT_MINT_TIMEOUT_MS
    ): Boolean {
        if (hasFreshPoToken(videoId)) return true
        val safeId = videoId.trim().takeIf { YOUTUBE_ID_REGEX.matches(it) } ?: return false

        if (!mintInProgress.compareAndSet(false, true)) {
            val existing = activeMintSignal ?: return hasFreshPoToken(safeId)
            return withTimeoutOrNull(timeoutMs) { existing.await() } ?: hasFreshPoToken(safeId)
        }

        val appContext = context.applicationContext
        val signal = CompletableDeferred<Boolean>()
        activeMintSignal = signal
        activeMintVideoId = safeId
        var hiddenWebView: WebView? = null

        try {
            val created = withContext(Dispatchers.Main.immediate) {
                runCatching {
                    val wv = WebView(appContext)
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(wv, true)

                    wv.visibility = View.INVISIBLE
                    wv.measure(
                        View.MeasureSpec.makeMeasureSpec(1, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1, View.MeasureSpec.EXACTLY)
                    )
                    wv.layout(0, 0, 1, 1)

                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }
                    wv.addJavascriptInterface(PoTokenJsBridge(), BRIDGE_NAME)
                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val uri = request?.url
                            if (AdBlockFilter.shouldBlock(uri)) {
                                return AdBlockFilter.emptyResponse()
                            }
                            updateFromPlaybackUrl(uri?.toString())
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(
                            view: WebView?,
                            url: String?,
                            favicon: android.graphics.Bitmap?
                        ) {
                            view?.evaluateJavascript(buildHiddenMuteScript(), null)
                            view?.evaluateJavascript(buildPassiveCaptureScript(), null)
                        }

                        override fun onPageCommitVisible(view: WebView?, url: String?) {
                            view?.evaluateJavascript(buildHiddenMuteScript(), null)
                            view?.evaluateJavascript(buildPassiveCaptureScript(), null)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            view?.evaluateJavascript(buildHiddenMuteScript(), null)
                            view?.evaluateJavascript(buildPassiveCaptureScript(), null)
                        }
                    }

                    wv.loadUrl("https://www.youtube.com/embed/$safeId?autoplay=1&mute=1&playsinline=1&controls=0")
                    wv
                }.getOrNull()
            }
            hiddenWebView = created ?: return false

            val captured = withTimeoutOrNull(timeoutMs) {
                signal.await()
            } ?: false
            return captured || hasFreshPoToken(safeId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "Hidden PoToken mint failed: ${t.javaClass.simpleName}")
            return hasFreshPoToken(safeId)
        } finally {
            activeMintSignal = null
            activeMintVideoId = null
            mintInProgress.set(false)
            val toDestroy = hiddenWebView
            if (toDestroy != null) {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    runCatching {
                        toDestroy.stopLoading()
                        toDestroy.evaluateJavascript(
                            "document.querySelectorAll('video,audio').forEach(function(m){try{m.muted=true;m.pause();}catch(e){}});",
                            null
                        )
                        toDestroy.loadUrl("about:blank")
                        toDestroy.removeJavascriptInterface(BRIDGE_NAME)
                        toDestroy.clearHistory()
                        toDestroy.destroy()
                    }
                }
            }
        }
    }

    private class PoTokenJsBridge {
        @JavascriptInterface
        fun onCaptured(videoId: String?, poToken: String?, visitorData: String?) {
            updateFromPlayerRequest(videoId, poToken, visitorData)
        }

        @JavascriptInterface
        fun onPlaybackUrl(url: String?) {
            updateFromPlaybackUrl(url)
        }
    }

    private fun extractPotParam(rawUrl: String): String? {
        val fromUri = runCatching { Uri.parse(rawUrl).getQueryParameter("pot") }.getOrNull()
        sanitizeToken(fromUri)?.let { return it }
        val match = POT_CAPTURE_REGEX.find(rawUrl) ?: return null
        val rawValue = match.groupValues.getOrNull(1) ?: return null
        val decoded = runCatching { URLDecoder.decode(rawValue, Charsets.UTF_8.name()) }
            .getOrDefault(rawValue)
        return sanitizeToken(decoded)
    }

    private fun sanitizeToken(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.length < 16 || trimmed.length > 2_048) return null
        return trimmed
    }

    /**
     * Read-only JS hook injected into `YouTubeWebView` to observe BotGuard `poToken` and
     * `VISITOR_DATA` from `window.fetch` and `XMLHttpRequest.prototype.send` without altering
     * any request headers, URLs, or payloads.
     */
    fun buildPassiveCaptureScript(): String = """
        (function() {
            function reportVisitor() {
                try {
                    var cfg = (window.ytcfg && window.ytcfg.get) ? window.ytcfg : null;
                    var vd = cfg ? cfg.get('VISITOR_DATA') : '';
                    if (vd && window.$BRIDGE_NAME && window.$BRIDGE_NAME.onCaptured) {
                        window.$BRIDGE_NAME.onCaptured('', '', String(vd));
                    }
                } catch (e) {}
            }

            function inspectUrl(rawUrl) {
                try {
                    if (!rawUrl) return;
                    var s = String(rawUrl);
                    if (s.indexOf('googlevideo.com/videoplayback') !== -1 && (s.indexOf('pot=') !== -1 || s.indexOf('pot%3D') !== -1 || s.indexOf('pot%3d') !== -1)) {
                        if (window.$BRIDGE_NAME && window.$BRIDGE_NAME.onPlaybackUrl) {
                            window.$BRIDGE_NAME.onPlaybackUrl(s);
                        }
                    }
                } catch (e) {}
            }

            function inspectPlayerBody(rawUrl, rawBody) {
                try {
                    if (!rawUrl || !rawBody || typeof rawBody !== 'string') return;
                    if (String(rawUrl).indexOf('/youtubei/v1/player') === -1) return;
                    if (rawBody.indexOf('poToken') === -1 && rawBody.indexOf('visitorData') === -1) return;
                    var obj = JSON.parse(rawBody);
                    var sid = obj && obj.serviceIntegrityDimensions;
                    var pot = sid && sid.poToken ? String(sid.poToken) : '';
                    var vid = obj && obj.videoId ? String(obj.videoId) : '';
                    var vd = obj && obj.context && obj.context.client && obj.context.client.visitorData
                        ? String(obj.context.client.visitorData)
                        : '';
                    if ((pot || vd) && window.$BRIDGE_NAME && window.$BRIDGE_NAME.onCaptured) {
                        window.$BRIDGE_NAME.onCaptured(vid, pot, vd);
                    }
                } catch (e) {}
            }

            reportVisitor();
            if (window.__puretubePoTokenHooked) return;
            window.__puretubePoTokenHooked = true;

            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function(input, init) {
                    try {
                        var url = (typeof input === 'string') ? input : (input && input.url);
                        inspectUrl(url);
                        if (init && init.body) {
                            inspectPlayerBody(url, init.body);
                        }
                    } catch (e) {}
                    return origFetch.apply(this, arguments);
                };
            }

            if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    try {
                        this.__ptReqUrl = url ? String(url) : '';
                        inspectUrl(this.__ptReqUrl);
                    } catch (e) {}
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function(body) {
                    try {
                        inspectPlayerBody(this.__ptReqUrl, body);
                    } catch (e) {}
                    return origSend.apply(this, arguments);
                };
            }

            document.addEventListener('DOMContentLoaded', reportVisitor, { once: true });
        })();
    """.trimIndent()

    private fun buildHiddenMuteScript(): String = """
        (function() {
            function muteMedia(el) {
                if (!el) return;
                try {
                    el.muted = true;
                    el.defaultMuted = true;
                    el.volume = 0;
                } catch (e) {}
            }
            try {
                document.querySelectorAll('video,audio').forEach(muteMedia);
                if (!window.__puretubeHiddenMuteHooked) {
                    window.__puretubeHiddenMuteHooked = true;
                    document.addEventListener('play', function(e) { muteMedia(e.target); }, true);
                    document.addEventListener('volumechange', function(e) {
                        var t = e.target;
                        if (t && (!t.muted || t.volume > 0)) muteMedia(t);
                    }, true);
                }
            } catch (e) {}
        })();
    """.trimIndent()

    private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val POT_PARAM_REGEX = Regex("(?:[?&]|%3f|%26)pot(?:=|%3d)")
    private val POT_CAPTURE_REGEX = Regex("(?:[?&]|%3f|%26)pot(?:=|%3d)([^&#]+)", RegexOption.IGNORE_CASE)
}
