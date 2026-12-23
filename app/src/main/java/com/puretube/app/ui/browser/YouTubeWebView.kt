package com.puretube.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.puretube.app.BuildConfig
import com.puretube.app.PureTubeApp
import com.puretube.app.R
import com.puretube.app.data.adblock.AdBlockFilter
import com.puretube.app.data.adblock.CosmeticCss
import com.puretube.app.data.extractor.InitialVideoPreview
import com.puretube.app.data.extractor.PoTokenManager
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.extractor.WebViewInnerTubeResult
import com.puretube.app.data.extractor.YouTubeAuthContext
import com.puretube.app.data.extractor.YouTubeAuthHelper
import com.puretube.app.data.updater.AppUpdateChecker
import com.puretube.app.data.updater.UpdateCheckResult
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Main-thread controller managing PureTube's embedded YouTube [WebView],
 * SPA navigation interception, WebView Fallback mode, and cookie persistence.
 */
class YouTubeWebViewController(
    private val onOpenNativePlayer: (InitialVideoPreview) -> Unit,
    private val onOpenPlaylist: (playlistId: String, playlistUrl: String) -> Unit = { _, _ -> },
    private val onWebViewPlaybackActivated: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var latestHideShorts: Boolean = false
    private var latestIsMiniMode: Boolean = false
    private var latestDefaultWebViewPlayback: Boolean = false
    private var isNativePlayerActive: Boolean = false
    private var isWebViewPaused: Boolean = false

    @Volatile
    private var jsAtTop: Boolean = true

    @Volatile
    private var jsScrolledDown: Boolean = false

    @Volatile
    private var nativeScrollY: Int = 0

    @Volatile
    private var isHorizontalTouch: Boolean = false

    @Volatile
    private var webViewScrolledDownFlag: Boolean = false

    private val refreshTimeoutRunnable = Runnable {
        _isPullRefreshing.value = false
    }

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    private val _currentUrl = MutableStateFlow(HOME_URL)
    val currentUrl: StateFlow<String> = _currentUrl.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isPullRefreshing = MutableStateFlow(false)
    val isPullRefreshing: StateFlow<Boolean> = _isPullRefreshing.asStateFlow()

    private val _loadingProgress = MutableStateFlow(0)
    val loadingProgress: StateFlow<Int> = _loadingProgress.asStateFlow()

    private val _fallbackVideoId = MutableStateFlow<String?>(null)
    val fallbackVideoId: StateFlow<String?> = _fallbackVideoId.asStateFlow()

    private val _isAutoIpBlockFallback = MutableStateFlow(false)
    val isAutoIpBlockFallback: StateFlow<Boolean> = _isAutoIpBlockFallback.asStateFlow()

    private val _fallbackDiagnostic = MutableStateFlow<String?>(null)
    val fallbackDiagnostic: StateFlow<String?> = _fallbackDiagnostic.asStateFlow()

    internal val poTokenBridge: Any = PoTokenManager.createCaptureBridge()

    private val pendingInnerTubeRequests =
        ConcurrentHashMap<String, CompletableDeferred<WebViewInnerTubeResult>>()

    internal val innerTubeBridge = object {
        @JavascriptInterface
        fun onResult(requestId: String?, payloadJson: String?) {
            if (requestId.isNullOrBlank()) return
            val deferred = pendingInnerTubeRequests.remove(requestId) ?: return
            val parsed = parseInnerTubeBridgePayload(payloadJson)
            deferred.complete(parsed)
        }
    }

    private fun parseInnerTubeBridgePayload(raw: String?): WebViewInnerTubeResult {
        if (raw.isNullOrBlank()) {
            return WebViewInnerTubeResult(ok = false, diagnostic = "empty_js_payload")
        }
        return runCatching {
            val obj = JSONObject(raw)
            WebViewInnerTubeResult(
                ok = obj.optBoolean("ok", false),
                clientName = obj.optString("clientName"),
                origin = obj.optString("origin").takeIf { it.isNotBlank() },
                playerJson = obj.optString("playerJson").takeIf { it.isNotBlank() },
                diagnostic = obj.optString("diagnostic"),
                userAgent = obj.optString("userAgent").takeIf { it.isNotBlank() }
            )
        }.getOrElse { err ->
            WebViewInnerTubeResult(ok = false, diagnostic = "bridge_parse:${err.javaClass.simpleName}")
        }
    }

    suspend fun fetchPlayerViaWebView(
        videoId: String,
        mobileAuth: YouTubeAuthContext?,
        wwwAuth: YouTubeAuthContext?,
        useAuth: Boolean,
        poToken: String?,
        visitorData: String?,
        excludedClients: Set<String> = emptySet()
    ): WebViewInnerTubeResult {
        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<WebViewInnerTubeResult>()
        pendingInnerTubeRequests[requestId] = deferred

        var temporarilyResumed = false
        try {
            val dispatchError = withContext(Dispatchers.Main.immediate) {
                val wv = webView ?: return@withContext "no_webview"
                if (!isYouTubeHost(wv.url)) {
                    return@withContext "webview_not_on_youtube"
                }
                if (isWebViewPaused) {
                    temporarilyResumed = true
                    resumeWebViewIfPaused(wv)
                }
                val script = buildWebViewInnerTubeFetchScript(
                    requestId = requestId,
                    videoId = videoId,
                    mobileAuthHeader = mobileAuth?.authorizationHeader.orEmpty(),
                    wwwAuthHeader = wwwAuth?.authorizationHeader.orEmpty(),
                    useAuth = useAuth,
                    poToken = poToken.orEmpty(),
                    visitorDataFallback = visitorData.orEmpty(),
                    excludedClients = excludedClients
                )
                wv.evaluateJavascript(script, null)
                null
            }
            if (dispatchError != null) {
                pendingInnerTubeRequests.remove(requestId)
                return WebViewInnerTubeResult(ok = false, diagnostic = dispatchError)
            }

            return withTimeoutOrNull(INNERTUBE_WEBVIEW_TIMEOUT_MS) {
                deferred.await()
            } ?: WebViewInnerTubeResult(ok = false, diagnostic = "webview_fetch_timeout")
        } finally {
            pendingInnerTubeRequests.remove(requestId)
            if (temporarilyResumed) {
                withContext(Dispatchers.Main.immediate) {
                    val wv = webView
                    if (wv != null && isNativePlayerActive && _fallbackVideoId.value == null) {
                        pauseWebViewIfActive(wv)
                    }
                }
            }
        }
    }

    /**
     * Fetches `/youtubei/v1/next` inside the live Chromium session to populate Related Videos
     * after Tier-2 `/player` fallback begins playing. Never blocks startup.
     */
    suspend fun fetchNextJsonViaWebView(
        videoId: String,
        mobileAuth: YouTubeAuthContext?,
        wwwAuth: YouTubeAuthContext?
    ): String? {
        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<WebViewInnerTubeResult>()
        pendingInnerTubeRequests[requestId] = deferred

        var temporarilyResumed = false
        try {
            val ok = withContext(Dispatchers.Main.immediate) {
                val wv = webView ?: return@withContext false
                if (!isYouTubeHost(wv.url)) return@withContext false
                if (isWebViewPaused) {
                    temporarilyResumed = true
                    resumeWebViewIfPaused(wv)
                }
                val script = buildWebViewNextFetchScript(
                    requestId = requestId,
                    videoId = videoId,
                    mobileAuthHeader = mobileAuth?.authorizationHeader.orEmpty(),
                    wwwAuthHeader = wwwAuth?.authorizationHeader.orEmpty()
                )
                wv.evaluateJavascript(script, null)
                true
            }
            if (!ok) {
                pendingInnerTubeRequests.remove(requestId)
                return null
            }
            val result = withTimeoutOrNull(INNERTUBE_WEBVIEW_TIMEOUT_MS) {
                deferred.await()
            }
            return result?.takeIf { it.ok }?.playerJson
        } finally {
            pendingInnerTubeRequests.remove(requestId)
            if (temporarilyResumed) {
                withContext(Dispatchers.Main.immediate) {
                    val wv = webView
                    if (wv != null && isNativePlayerActive && _fallbackVideoId.value == null) {
                        pauseWebViewIfActive(wv)
                    }
                }
            }
        }
    }

    private fun buildWebViewInnerTubeFetchScript(
        requestId: String,
        videoId: String,
        mobileAuthHeader: String,
        wwwAuthHeader: String,
        useAuth: Boolean,
        poToken: String,
        visitorDataFallback: String,
        excludedClients: Set<String>
    ): String {
        val qReq = JSONObject.quote(requestId)
        val qVid = JSONObject.quote(videoId)
        val qMobileAuth = JSONObject.quote(mobileAuthHeader)
        val qWwwAuth = JSONObject.quote(wwwAuthHeader)
        val useAuthLiteral = if (useAuth) "true" else "false"
        val qPoToken = JSONObject.quote(poToken)
        val qVisitorFallback = JSONObject.quote(visitorDataFallback)
        val excludedJson = org.json.JSONArray(excludedClients.toList()).toString()
        return """
            (function() {
                var reqId = $qReq;
                var vid = $qVid;
                var mAuth = $qMobileAuth;
                var wAuth = $qWwwAuth;
                var useAuth = $useAuthLiteral;
                var passedPoToken = $qPoToken;
                var visitorFallback = $qVisitorFallback;
                var excluded = $excludedJson;
                function finish(obj) {
                    try {
                        if (window.PureTubeInnerTube && window.PureTubeInnerTube.onResult) {
                            window.PureTubeInnerTube.onResult(reqId, JSON.stringify(obj));
                        }
                    } catch (e) {}
                }
                (async function() {
                    var diags = [];
                    var origin = window.location.origin || 'https://m.youtube.com';
                    var authHeader = origin.indexOf('m.youtube.com') !== -1 ? mAuth : wAuth;
                    var ua = navigator.userAgent || '';
                    try {
                        var cfg = (window.ytcfg && window.ytcfg.get) ? window.ytcfg : null;
                        var apiKey = (cfg && cfg.get('INNERTUBE_API_KEY')) || '';
                        var visitorData = (cfg && cfg.get('VISITOR_DATA')) || visitorFallback || '';
                        if (visitorData && window.${PoTokenManager.BRIDGE_NAME} && window.${PoTokenManager.BRIDGE_NAME}.onCaptured) {
                            try { window.${PoTokenManager.BRIDGE_NAME}.onCaptured(vid, passedPoToken, String(visitorData)); } catch (e) {}
                        }
                        var baseCtx = (cfg && cfg.get('INNERTUBE_CONTEXT')) || {};
                        var baseClient = (baseCtx && baseCtx.client) || {};
                        var hl = baseClient.hl || 'vi';
                        var gl = baseClient.gl || 'VN';
                        var sts = (cfg && cfg.get('STS')) || undefined;
                        var mwebVer = (cfg && cfg.get('INNERTUBE_CLIENT_VERSION')) || '2.20261201.00.00';

                        function hasPlayableNonUmp(json) {
                            var sd = json && json.streamingData;
                            if (!sd) return false;
                            if (sd.hlsManifestUrl) return true;
                            var lists = [sd.formats || [], sd.adaptiveFormats || []];
                            for (var l = 0; l < lists.length; l++) {
                                var arr = lists[l];
                                for (var i = 0; i < arr.length; i++) {
                                    var it = arr[i];
                                    var u = (it && it.url) || '';
                                    var c = (it && (it.signatureCipher || it.cipher)) || '';
                                    var check = u || c;
                                    if (!check) continue;
                                    if (check.indexOf('ump=1') === -1 && check.indexOf('ump%3D1') === -1 && check.indexOf('sabr=1') === -1) {
                                        return true;
                                    }
                                }
                            }
                            return false;
                        }

                        var endpoint = origin + '/youtubei/v1/player?prettyPrint=false' + (apiKey ? ('&key=' + encodeURIComponent(apiKey)) : '');
                        var playbackCtx = {
                            contentPlaybackContext: Object.assign({ html5Preference: 'HTML5_PREF_WANTS' }, sts ? { signatureTimestamp: sts } : {})
                        };

                        // Step 2C runs MWEB/WEB inside Chromium so cookies, Origin, and real BotGuard poToken align.
                        var clients = [
                            {
                                name: 'MWEB',
                                client: {
                                    clientName: 'MWEB',
                                    clientVersion: mwebVer,
                                    hl: hl,
                                    gl: gl,
                                    visitorData: visitorData || undefined
                                }
                            },
                            {
                                name: 'WEB',
                                client: {
                                    clientName: 'WEB',
                                    clientVersion: mwebVer,
                                    hl: hl,
                                    gl: gl,
                                    visitorData: visitorData || undefined
                                }
                            }
                        ];

                        for (var idx = 0; idx < clients.length; idx++) {
                            var entry = clients[idx];
                            if (excluded.indexOf(entry.name) !== -1) {
                                diags.push(entry.name + ':SKIP');
                                continue;
                            }
                            try {
                                var bodyObj = {
                                    context: { client: entry.client },
                                    videoId: vid,
                                    playbackContext: playbackCtx,
                                    contentCheckOk: true,
                                    racyCheckOk: true
                                };
                                if (passedPoToken) {
                                    bodyObj.serviceIntegrityDimensions = { poToken: passedPoToken };
                                }
                                var headers = {
                                    'Content-Type': 'application/json',
                                    'X-Origin': origin
                                };
                                if (useAuth) {
                                    headers['X-Goog-AuthUser'] = '0';
                                    if (authHeader) headers['Authorization'] = authHeader;
                                }
                                if (visitorData) headers['X-Goog-Visitor-Id'] = visitorData;

                                var resp = await fetch(endpoint, {
                                    method: 'POST',
                                    credentials: useAuth ? 'include' : 'omit',
                                    headers: headers,
                                    body: JSON.stringify(bodyObj)
                                });
                                if (!resp.ok) {
                                    diags.push(entry.name + ':' + resp.status);
                                    continue;
                                }
                                var data = await resp.json();
                                var ps = data && data.playabilityStatus;
                                var status = (ps && ps.status) || 'UNKNOWN';
                                if (status === 'OK' && hasPlayableNonUmp(data)) {
                                    finish({
                                        ok: true,
                                        clientName: entry.name,
                                        origin: origin,
                                        playerJson: JSON.stringify(data),
                                        diagnostic: diags.concat([entry.name + ':OK']).join(','),
                                        userAgent: ua
                                    });
                                    return;
                                }
                                if (status === 'OK') {
                                    diags.push(entry.name + ':UMP');
                                } else {
                                    diags.push(entry.name + ':' + status);
                                }
                            } catch (clientErr) {
                                diags.push(entry.name + ':ERR');
                            }
                        }
                        finish({
                            ok: false,
                            clientName: '',
                            origin: origin,
                            playerJson: null,
                            diagnostic: diags.join(',') || 'FAIL',
                            userAgent: ua
                        });
                    } catch (e) {
                        finish({
                            ok: false,
                            clientName: '',
                            origin: origin,
                            playerJson: null,
                            diagnostic: 'JS_ERR',
                            userAgent: ua
                        });
                    }
                })();
            })();
        """.trimIndent()
    }

    private fun buildWebViewNextFetchScript(
        requestId: String,
        videoId: String,
        mobileAuthHeader: String,
        wwwAuthHeader: String
    ): String {
        val qReq = JSONObject.quote(requestId)
        val qVid = JSONObject.quote(videoId)
        val qMobileAuth = JSONObject.quote(mobileAuthHeader)
        val qWwwAuth = JSONObject.quote(wwwAuthHeader)
        return """
            (function() {
                var reqId = $qReq;
                var vid = $qVid;
                var mAuth = $qMobileAuth;
                var wAuth = $qWwwAuth;
                function finish(obj) {
                    try {
                        if (window.PureTubeInnerTube && window.PureTubeInnerTube.onResult) {
                            window.PureTubeInnerTube.onResult(reqId, JSON.stringify(obj));
                        }
                    } catch (e) {}
                }
                (async function() {
                    try {
                        var origin = window.location.origin || 'https://m.youtube.com';
                        var authHeader = origin.indexOf('m.youtube.com') !== -1 ? mAuth : wAuth;
                        var cfg = (window.ytcfg && window.ytcfg.get) ? window.ytcfg : null;
                        var apiKey = (cfg && cfg.get('INNERTUBE_API_KEY')) || '';
                        var visitorData = (cfg && cfg.get('VISITOR_DATA')) || '';
                        var baseCtx = (cfg && cfg.get('INNERTUBE_CONTEXT')) || {};
                        var baseClient = (baseCtx && baseCtx.client) || {};
                        var hl = baseClient.hl || 'vi';
                        var gl = baseClient.gl || 'VN';
                        var ver = (cfg && cfg.get('INNERTUBE_CLIENT_VERSION')) || '2.20261201.00.00';

                        var endpoint = origin + '/youtubei/v1/next?prettyPrint=false' + (apiKey ? ('&key=' + encodeURIComponent(apiKey)) : '');
                        var headers = {
                            'Content-Type': 'application/json',
                            'X-Goog-AuthUser': '0',
                            'X-Origin': origin
                        };
                        if (authHeader) headers['Authorization'] = authHeader;
                        if (visitorData) headers['X-Goog-Visitor-Id'] = visitorData;

                        var bodyObj = {
                            context: {
                                client: {
                                    clientName: origin.indexOf('m.youtube.com') !== -1 ? 'MWEB' : 'WEB',
                                    clientVersion: ver,
                                    hl: hl,
                                    gl: gl,
                                    visitorData: visitorData || undefined
                                }
                            },
                            videoId: vid
                        };
                        var resp = await fetch(endpoint, {
                            method: 'POST',
                            credentials: 'include',
                            headers: headers,
                            body: JSON.stringify(bodyObj)
                        });
                        if (!resp.ok) {
                            finish({ ok: false, diagnostic: 'HTTP' + resp.status });
                            return;
                        }
                        var text = await resp.text();
                        finish({ ok: true, clientName: 'NEXT', playerJson: text, diagnostic: 'OK' });
                    } catch (e) {
                        finish({ ok: false, diagnostic: String(e && e.message || e).slice(0, 40) });
                    }
                })();
            })();
        """.trimIndent()
    }

    private val _bottomBarHeightDp = MutableStateFlow(DEFAULT_BOTTOM_BAR_DP)
    val bottomBarHeightDp: StateFlow<Int> = _bottomBarHeightDp.asStateFlow()

    private val _isFirstFrameReady = MutableStateFlow(false)
    val isFirstFrameReady: StateFlow<Boolean> = _isFirstFrameReady.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _lastSearchQuery = MutableStateFlow("")
    val lastSearchQuery: StateFlow<String> = _lastSearchQuery.asStateFlow()

    val bridge = VideoClickBridge(
        onVideoSelected = { preview ->
            isNativePlayerActive = true
            onOpenNativePlayer(preview)
        },
        onPlaylistSelected = { playlistId, playlistUrl ->
            onOpenPlaylist(playlistId, playlistUrl)
        },
        onBottomBarHeightChanged = { heightDp ->
            _bottomBarHeightDp.value = heightDp
        },
        onWebScrollChanged = { atTop, scrolledDown ->
            jsAtTop = atTop
            jsScrolledDown = scrolledDown
            updateCombinedScrollState()
        },
        onHorizontalTouchChanged = { active ->
            isHorizontalTouch = active
        }
    )

    internal fun attachWebView(instance: WebView) {
        webView = instance
        nativeScrollY = instance.scrollY
        updateCombinedScrollState()
        syncNavigationState(instance)
    }

    internal fun detachWebView(instance: WebView) {
        if (webView === instance) {
            webView = null
        }
    }

    internal fun onNativeWebViewScrollChanged(scrollY: Int) {
        nativeScrollY = scrollY
        updateCombinedScrollState()
    }

    private fun updateCombinedScrollState() {
        webViewScrolledDownFlag = jsScrolledDown || nativeScrollY > BACK_TO_TOP_THRESHOLD_PX
    }

    fun isWebViewScrolledDown(): Boolean = webViewScrolledDownFlag

    fun isPageAtTopForRefresh(): Boolean =
        nativeScrollY <= TOP_SLOP_PX && jsAtTop && !isHorizontalTouch

    internal fun clearHorizontalTouch() {
        isHorizontalTouch = false
    }

    fun startPullToRefresh(): Boolean {
        val wv = webView ?: run {
            _isPullRefreshing.value = false
            return false
        }
        mainHandler.removeCallbacks(refreshTimeoutRunnable)
        _isPullRefreshing.value = true
        mainHandler.postDelayed(refreshTimeoutRunnable, PULL_REFRESH_TIMEOUT_MS)
        // Explicitly invalidate home feed SPA cache & saved scroll before reloading
        wv.evaluateJavascript(
            """
            (function() {
                window.__neyakoHomeFeedCache = null;
                window.__neyakoHomeScrollY = 0;
                window.__neyakoPendingHomeRestore = false;
                window.__neyakoBypassHomeCacheOnce = true;
            })();
            """.trimIndent()
        ) {
            if (webView === wv) {
                wv.reload()
            }
        }
        return true
    }

    private fun finishPullToRefresh() {
        mainHandler.removeCallbacks(refreshTimeoutRunnable)
        _isPullRefreshing.value = false
    }

    fun scrollToTopSmooth() {
        val wv = webView ?: return
        jsAtTop = true
        jsScrolledDown = false
        nativeScrollY = 0
        webViewScrolledDownFlag = false
        if (wv.scrollY > 0) {
            wv.scrollTo(wv.scrollX, 0)
        }
        wv.evaluateJavascript(
            """
            (function() {
                try {
                    window.scrollTo({ top: 0, behavior: 'smooth' });
                } catch (e) {
                    window.scrollTo(0, 0);
                }
                var roots = [document.scrollingElement, document.documentElement, document.body];
                for (var i = 0; i < roots.length; i++) {
                    var r = roots[i];
                    if (r && r.scrollTop > 0) {
                        try {
                            r.scrollTo({ top: 0, behavior: 'smooth' });
                        } catch (e) {
                            r.scrollTop = 0;
                        }
                    }
                }
                var containers = document.querySelectorAll('ytm-app, ytm-browse, ytm-search, [role="main"]');
                for (var j = 0; j < containers.length; j++) {
                    var c = containers[j];
                    if (c && !c.closest('[hidden]') && c.scrollTop > 0) {
                        try {
                            c.scrollTo({ top: 0, behavior: 'smooth' });
                        } catch (e) {
                            c.scrollTop = 0;
                        }
                    }
                }
                var last = window.__puretubeLastScrollTarget;
                if (last && last.isConnected && last.scrollTop > 0) {
                    try {
                        last.scrollTo({ top: 0, behavior: 'smooth' });
                    } catch (e) {
                        last.scrollTop = 0;
                    }
                }
                window.__puretubeLastAtTop = true;
                window.__puretubeLastScrolledDown = false;
            })();
            """.trimIndent(),
            null
        )
    }

    fun goBack(): Boolean {
        val wv = webView ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    fun openSearch() {
        _isSearchActive.value = true
    }

    fun closeSearch() {
        _isSearchActive.value = false
    }

    fun submitSearch(rawQuery: String) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        _lastSearchQuery.value = trimmed
        _isSearchActive.value = false
        clearFallbackMode()
        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        webView?.let { wv ->
            resumeWebViewIfPaused(wv)
            wv.loadUrl("https://m.youtube.com/results?search_query=$encoded")
        }
    }

    fun handleBrandClick() {
        if (isHomeFeedUrl(_currentUrl.value) && isWebViewScrolledDown()) {
            scrollToTopSmooth()
            return
        }
        goHome()
    }

    private fun isHomeFeedUrl(rawUrl: String): Boolean {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return false
        val path = uri.path.orEmpty()
        val isRootPath = path.isEmpty() || path == "/"
        return isRootPath &&
            uri.getQueryParameter("search_query").isNullOrBlank() &&
            uri.getQueryParameter("v").isNullOrBlank() &&
            uri.getQueryParameter("list").isNullOrBlank()
    }

    private fun isYouTubeHost(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val host = runCatching { Uri.parse(rawUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    fun goHome() {
        clearFallbackMode()
        webView?.loadUrl(HOME_URL)
    }

    /**
     * Switches to WebView Fallback for [videoId], bypassing SPA capture only for that video ID
     * while keeping network & cosmetic ad-blocking fully active.
     *
     * Loads `m.youtube.com` directly to avoid `www.youtube.com -> m.youtube.com` redirects.
     */
    fun loadFallbackVideo(
        videoId: String,
        watchUrl: String,
        isAutoIpBlock: Boolean = false,
        diagnostic: String? = null
    ) {
        val resolvedId = StreamRepository.extractVideoId(watchUrl) ?: videoId
        isNativePlayerActive = false
        _fallbackVideoId.value = resolvedId
        _isAutoIpBlockFallback.value = isAutoIpBlock
        _fallbackDiagnostic.value = diagnostic?.takeIf { it.isNotBlank() }
        bridge.bypassVideoId = resolvedId

        val timestamp = runCatching { Uri.parse(watchUrl).getQueryParameter("t") }.getOrNull()
        val targetUrl = if (resolvedId.isNotBlank()) {
            val base = "https://m.youtube.com/watch?v=$resolvedId"
            if (!timestamp.isNullOrBlank()) "$base&t=$timestamp" else base
        } else {
            watchUrl.ifBlank { HOME_URL }
        }
        webView?.let { wv ->
            resumeWebViewIfPaused(wv)
            wv.evaluateJavascript(
                VideoClickBridge.buildInterceptorScript(resolvedId, latestDefaultWebViewPlayback),
                null
            )
            wv.loadUrl(targetUrl)
        }
    }

    fun closeFallbackToPreviousPage() {
        val wv = webView
        pauseWebVideos()
        clearFallbackMode()
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            wv?.loadUrl(HOME_URL)
        }
    }

    fun openGoogleSignIn() {
        isNativePlayerActive = false
        clearFallbackMode()
        webView?.let { wv ->
            resumeWebViewIfPaused(wv)
            wv.loadUrl(YouTubeAuthHelper.GOOGLE_SIGN_IN_URL)
        }
    }

    fun clearFallbackMode() {
        _fallbackVideoId.value = null
        _isAutoIpBlockFallback.value = false
        _fallbackDiagnostic.value = null
        bridge.bypassVideoId = null
        webView?.evaluateJavascript(
            VideoClickBridge.buildInterceptorScript(null, latestDefaultWebViewPlayback),
            null
        )
    }

    fun pauseWebVideos() {
        webView?.evaluateJavascript(
            "document.querySelectorAll('video').forEach(function(v){ try{ v.pause(); }catch(e){} });",
            null
        )
    }

    fun syncCosmeticPreferences(hideShorts: Boolean) {
        latestHideShorts = hideShorts
        webView?.evaluateJavascript(
            CosmeticCss.buildInjectionScript(hideShorts, latestIsMiniMode),
            null
        )
    }

    fun syncMiniPlayerPadding(isMiniMode: Boolean) {
        if (latestIsMiniMode == isMiniMode) return
        latestIsMiniMode = isMiniMode
        webView?.evaluateJavascript(
            CosmeticCss.buildInjectionScript(latestHideShorts, isMiniMode),
            null
        )
    }

    fun syncDefaultWebViewPlayback(enabled: Boolean) {
        latestDefaultWebViewPlayback = enabled
        bridge.bypassAll = enabled
        webView?.evaluateJavascript(
            VideoClickBridge.buildInterceptorScript(_fallbackVideoId.value, enabled),
            null
        )
    }

    internal fun isDefaultWebViewPlaybackEnabled(): Boolean = latestDefaultWebViewPlayback

    internal fun notifyWebViewWatchNavigated() {
        onWebViewPlaybackActivated()
    }

    fun syncNativePlayerActive(active: Boolean) {
        isNativePlayerActive = active
        val wv = webView ?: return
        if (active) {
            pauseWebVideos()
            pauseWebViewIfActive(wv)
            return
        }

        resumeWebViewIfPaused(wv)
        if (!latestDefaultWebViewPlayback) {
            pauseWebVideos()
            // If SPA pushState pushed /watch?v= while not in fallback mode, step back cleanly to feed
            val activeUrl = wv.url.orEmpty()
            val activeId = StreamRepository.extractVideoId(activeUrl)
            if (activeId != null && activeId != _fallbackVideoId.value && wv.canGoBack()) {
                wv.goBack()
            }
        }
    }

    fun setWebViewFrozen(frozen: Boolean) {
        val wv = webView ?: return
        if (frozen) {
            pauseWebVideos()
            pauseWebViewIfActive(wv)
        } else {
            resumeWebViewIfPaused(wv)
        }
    }

    private fun pauseWebViewIfActive(wv: WebView) {
        if (!isWebViewPaused) {
            wv.onPause()
            isWebViewPaused = true
        }
    }

    private fun resumeWebViewIfPaused(wv: WebView) {
        if (isWebViewPaused) {
            wv.onResume()
            isWebViewPaused = false
        }
    }

    fun destroy() {
        mainHandler.removeCallbacks(refreshTimeoutRunnable)
        pendingInnerTubeRequests.values.forEach {
            it.complete(WebViewInnerTubeResult(ok = false, diagnostic = "webview_destroyed"))
        }
        pendingInnerTubeRequests.clear()
        CookieManager.getInstance().flush()
        webView?.let { wv ->
            wv.stopLoading()
            wv.removeJavascriptInterface(VideoClickBridge.BRIDGE_NAME)
            wv.removeJavascriptInterface(INNERTUBE_BRIDGE_NAME)
            wv.removeJavascriptInterface(PoTokenManager.BRIDGE_NAME)
            wv.destroy()
        }
        webView = null
    }

    internal fun onPageStarted(view: WebView, url: String?) {
        _isLoading.value = true
        jsAtTop = true
        jsScrolledDown = false
        nativeScrollY = view.scrollY
        isHorizontalTouch = false
        updateCombinedScrollState()
        if (!url.isNullOrBlank()) {
            _currentUrl.value = url
            if (isYouTubeHost(url)) {
                // Early cosmetic injection suppresses YouTube mobile topbar before first paint
                view.evaluateJavascript(
                    CosmeticCss.buildInjectionScript(latestHideShorts, latestIsMiniMode),
                    null
                )
                view.evaluateJavascript(PoTokenManager.buildPassiveCaptureScript(), null)
                view.evaluateJavascript(buildHomeFeedCacheScript(), null)
            } else {
                _bottomBarHeightDp.value = 0
                view.evaluateJavascript(
                    CosmeticCss.buildInjectionScript(latestHideShorts, latestIsMiniMode),
                    null
                )
            }
        }
        syncNavigationState(view)
    }

    internal fun onPageCommitVisible(view: WebView) {
        _isFirstFrameReady.value = true
        finishPullToRefresh()
        injectScripts(view)
    }

    internal fun onPageFinished(view: WebView, url: String?) {
        _isLoading.value = false
        _isFirstFrameReady.value = true
        finishPullToRefresh()
        if (!url.isNullOrBlank()) {
            _currentUrl.value = url
        }
        syncNavigationState(view)
        injectScripts(view)
        CookieManager.getInstance().flush()
    }

    internal fun onVisitedHistoryUpdated(view: WebView, url: String?) {
        if (!url.isNullOrBlank()) {
            _currentUrl.value = url
        }
        syncNavigationState(view)
        injectScripts(view)

        if (url != null &&
            !latestDefaultWebViewPlayback &&
            StreamRepository.isStandalonePlaylistUrl(url)
        ) {
            val plId = StreamRepository.extractPlaylistId(url) ?: return
            pauseWebVideos()
            onOpenPlaylist(plId, "https://www.youtube.com/playlist?list=$plId")
            return
        }

        val videoId = url?.let { StreamRepository.extractVideoId(it) } ?: return
        if (latestDefaultWebViewPlayback) {
            onWebViewPlaybackActivated()
            return
        }
        val currentFallback = _fallbackVideoId.value
        if (videoId == currentFallback) return

        // If WebView SPA navigated to a different watch URL, clear fallback and open NativePlayer
        if (currentFallback != null) {
            clearFallbackMode()
        }
        if (!isNativePlayerActive) {
            pauseWebVideos()
            isNativePlayerActive = true
            onOpenNativePlayer(
                InitialVideoPreview(
                    videoId = videoId,
                    watchUrl = url,
                    thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                    clickedAtElapsedMs = SystemClock.elapsedRealtime()
                )
            )
        }
    }

    internal fun onProgressChanged(progress: Int) {
        _loadingProgress.value = progress.coerceIn(0, 100)
        if (progress >= 100) {
            _isLoading.value = false
            finishPullToRefresh()
        }
    }

    private fun injectScripts(view: WebView) {
        view.evaluateJavascript(
            CosmeticCss.buildInjectionScript(latestHideShorts, latestIsMiniMode),
            null
        )
        view.evaluateJavascript(
            VideoClickBridge.buildInterceptorScript(_fallbackVideoId.value, latestDefaultWebViewPlayback),
            null
        )
        if (isYouTubeHost(view.url)) {
            view.evaluateJavascript(PoTokenManager.buildPassiveCaptureScript(), null)
            view.evaluateJavascript(buildHomeFeedCacheScript(), null)
        }
    }

    private fun buildHomeFeedCacheScript(): String = """
        (function() {
            var CACHE_TTL_MS = 15 * 60 * 1000;
            function isHomePath() {
                var p = (window.location && window.location.pathname) || '';
                var s = (window.location && window.location.search) || '';
                return (p === '/' || p === '') && s.indexOf('search_query=') === -1 && s.indexOf('v=') === -1;
            }
            function getCurrentScrollY() {
                var maxTop = Math.max(
                    window.scrollY || window.pageYOffset || 0,
                    (document.scrollingElement && document.scrollingElement.scrollTop) || 0,
                    (document.documentElement && document.documentElement.scrollTop) || 0,
                    (document.body && document.body.scrollTop) || 0
                );
                var containers = document.querySelectorAll('ytm-app, ytm-browse, [role="main"]');
                for (var i = 0; i < containers.length; i++) {
                    var el = containers[i];
                    if (el && el.clientHeight > 0 && !el.closest('[hidden]') && (el.scrollTop || 0) > maxTop) {
                        maxTop = el.scrollTop || 0;
                    }
                }
                return maxTop;
            }
            function restoreHomeScrollOnce() {
                if (!window.__neyakoPendingHomeRestore || !isHomePath()) return;
                var targetY = Number(window.__neyakoHomeScrollY || 0);
                if (targetY <= 0) {
                    window.__neyakoPendingHomeRestore = false;
                    return;
                }
                var attempts = 0;
                function applyStep() {
                    if (!window.__neyakoPendingHomeRestore || !isHomePath()) return;
                    attempts++;
                    try { window.scrollTo(0, targetY); } catch (e) {}
                    try {
                        if (document.scrollingElement) document.scrollingElement.scrollTop = targetY;
                    } catch (e) {}
                    if (getCurrentScrollY() >= targetY - 24 || attempts >= 6) {
                        window.__neyakoPendingHomeRestore = false;
                        return;
                    }
                    setTimeout(applyStep, 120);
                }
                setTimeout(applyStep, 90);
            }
            function isDefaultHomeBrowse(rawUrl, rawBody) {
                if (!rawUrl || !rawBody || typeof rawBody !== 'string') return false;
                if (String(rawUrl).indexOf('/youtubei/v1/browse') === -1) return false;
                if (rawBody.indexOf('FEwhat_to_watch') === -1) return false;
                try {
                    var obj = JSON.parse(rawBody);
                    if (!obj || obj.browseId !== 'FEwhat_to_watch') return false;
                    if (obj.continuation) return false;
                    if (obj.params) return false;
                    return true;
                } catch (e) {
                    return false;
                }
            }
            function onRouteChanged() {
                var prev = window.__neyakoLastPath || '/';
                var next = (window.location && window.location.pathname) || '/';
                if (prev !== next) {
                    window.__neyakoLastPath = next;
                    if (isHomePath() && prev !== '/' && prev !== '' && window.__neyakoHomeFeedCache && (Date.now() - window.__neyakoHomeFeedCache.savedAt < CACHE_TTL_MS)) {
                        window.__neyakoPendingHomeRestore = Number(window.__neyakoHomeScrollY || 0) > 0;
                        restoreHomeScrollOnce();
                    }
                }
            }

            if (typeof window.__neyakoLastPath === 'undefined') {
                window.__neyakoLastPath = (window.location && window.location.pathname) || '/';
            }
            if (window.__neyakoHomeCacheHooked) return;
            window.__neyakoHomeCacheHooked = true;

            if (typeof window.fetch === 'function') {
                var prevFetch = window.fetch;
                window.fetch = function(input, init) {
                    try {
                        var url = (typeof input === 'string') ? input : (input && input.url);
                        var method = (init && init.method) ? String(init.method).toUpperCase() : ((input && input.method) ? String(input.method).toUpperCase() : 'GET');
                        if (method === 'POST' && init && isDefaultHomeBrowse(url, init.body)) {
                            var cached = window.__neyakoHomeFeedCache;
                            var bypass = !!window.__neyakoBypassHomeCacheOnce;
                            if (!bypass && cached && cached.text && (Date.now() - cached.savedAt < CACHE_TTL_MS)) {
                                if (window.__neyakoPendingHomeRestore) {
                                    restoreHomeScrollOnce();
                                }
                                return Promise.resolve(new Response(cached.text, {
                                    status: 200,
                                    headers: { 'Content-Type': 'application/json; charset=UTF-8' }
                                }));
                            }
                            window.__neyakoBypassHomeCacheOnce = false;
                            return prevFetch.apply(this, arguments).then(function(resp) {
                                try {
                                    if (resp && resp.ok) {
                                        resp.clone().text().then(function(text) {
                                            if (text && text.length > 200) {
                                                window.__neyakoHomeFeedCache = { text: text, savedAt: Date.now() };
                                            }
                                        }).catch(function() {});
                                    }
                                } catch (e) {}
                                return resp;
                            });
                        }
                    } catch (e) {}
                    return prevFetch.apply(this, arguments);
                };
            }

            var origPush = history.pushState;
            history.pushState = function() {
                if (isHomePath() && !window.__neyakoPendingHomeRestore) {
                    window.__neyakoHomeScrollY = getCurrentScrollY();
                }
                var res = origPush.apply(history, arguments);
                onRouteChanged();
                return res;
            };
            var origReplace = history.replaceState;
            history.replaceState = function() {
                var res = origReplace.apply(history, arguments);
                onRouteChanged();
                return res;
            };
            window.addEventListener('popstate', onRouteChanged);

            document.addEventListener('scroll', function() {
                if (isHomePath() && !window.__neyakoPendingHomeRestore) {
                    window.__neyakoHomeScrollY = getCurrentScrollY();
                }
            }, { capture: true, passive: true });
            function cancelRestore() {
                window.__neyakoPendingHomeRestore = false;
            }
            document.addEventListener('touchstart', cancelRestore, { capture: true, passive: true });
            document.addEventListener('wheel', cancelRestore, { capture: true, passive: true });
        })();
    """.trimIndent()

    private fun syncNavigationState(view: WebView) {
        _canGoBack.value = view.canGoBack()
    }

    companion object {
        const val HOME_URL = "https://m.youtube.com"
        private const val DEFAULT_BOTTOM_BAR_DP = 48
        private const val TOP_SLOP_PX = 2
        private const val BACK_TO_TOP_THRESHOLD_PX = 150
        private const val PULL_REFRESH_TIMEOUT_MS = 6_000L
        private const val INNERTUBE_WEBVIEW_TIMEOUT_MS = 6_500L
        const val INNERTUBE_BRIDGE_NAME = "PureTubeInnerTube"
    }
}

private class PureTubeSwipeRefreshLayout(
    context: Context,
    val webView: WebView
) : SwipeRefreshLayout(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var declinedForHorizontal = false
    var isObscured: Boolean = false
    var onTouchEnded: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            declinedForHorizontal = false
            onTouchEnded?.invoke()
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                declinedForHorizontal = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (declinedForHorizontal) return false
                val dx = abs(ev.x - startX)
                val dy = abs(ev.y - startY)
                if (dx > touchSlop && dx > dy) {
                    declinedForHorizontal = true
                    return false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                declinedForHorizontal = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }
}

/**
 * Embedded YouTube WebView screen with compact Material 3 top bar, fallback banner,
 * ad-blocking, SPA video interception, and Shorts toggle Settings sheet.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeBrowserScreen(
    controller: YouTubeWebViewController,
    streamRepository: StreamRepository,
    updateChecker: AppUpdateChecker,
    hideShorts: Boolean,
    defaultWebViewPlayback: Boolean,
    autoplayEnabled: Boolean,
    useAuthForIpBlock: Boolean,
    autoWebViewOnIpBlock: Boolean,
    saveWatchHistory: Boolean,
    isObscuredByPlayer: Boolean,
    onToggleHideShorts: (Boolean) -> Unit,
    onToggleDefaultWebViewPlayback: (Boolean) -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onToggleUseAuthForIpBlock: (Boolean) -> Unit,
    onToggleAutoWebViewOnIpBlock: (Boolean) -> Unit,
    onToggleSaveWatchHistory: (Boolean) -> Unit,
    onOpenPlaylists: () -> Unit,
    onReturnToNativePlayer: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isLoading by controller.isLoading.collectAsStateWithLifecycle()
    val isPullRefreshing by controller.isPullRefreshing.collectAsStateWithLifecycle()
    val loadingProgress by controller.loadingProgress.collectAsStateWithLifecycle()
    val fallbackVideoId by controller.fallbackVideoId.collectAsStateWithLifecycle()
    val isAutoIpBlockFallback by controller.isAutoIpBlockFallback.collectAsStateWithLifecycle()
    val fallbackDiagnostic by controller.fallbackDiagnostic.collectAsStateWithLifecycle()
    val lastSourceDiagnostic by streamRepository.lastSourceDiagnostic.collectAsStateWithLifecycle()
    val isSearchActive by controller.isSearchActive.collectAsStateWithLifecycle()
    val lastSearchQuery by controller.lastSearchQuery.collectAsStateWithLifecycle()

    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var searchFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }

    val dismissSearchBar: () -> Unit = {
        suggestions = emptyList()
        focusManager.clearFocus()
        keyboardController?.hide()
        controller.closeSearch()
    }

    val performSearch: (String) -> Unit = { rawQuery ->
        val trimmed = rawQuery.trim()
        if (trimmed.isNotEmpty()) {
            searchFieldValue = TextFieldValue(trimmed, TextRange(trimmed.length))
            suggestions = emptyList()
            focusManager.clearFocus()
            keyboardController?.hide()
            controller.submitSearch(trimmed)
        }
    }

    LaunchedEffect(hideShorts) {
        controller.syncCosmeticPreferences(hideShorts)
    }

    LaunchedEffect(defaultWebViewPlayback) {
        controller.syncDefaultWebViewPlayback(defaultWebViewPlayback)
    }

    LaunchedEffect(isObscuredByPlayer) {
        if (isObscuredByPlayer && isSearchActive) {
            dismissSearchBar()
        }
        controller.setWebViewFrozen(isObscuredByPlayer)
    }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFieldValue = TextFieldValue(
                text = searchFieldValue.text,
                selection = TextRange(searchFieldValue.text.length)
            )
            delay(60L)
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            suggestions = emptyList()
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    LaunchedEffect(searchFieldValue.text, isSearchActive) {
        if (!isSearchActive) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        val query = searchFieldValue.text.trim()
        if (query.isEmpty()) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250L)
        suggestions = streamRepository.fetchSearchSuggestions(query)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (!isObscuredByPlayer) {
            PureTubeTopBar(
                isSearchActive = isSearchActive,
                searchValue = searchFieldValue,
                focusRequester = searchFocusRequester,
                isFallbackMode = fallbackVideoId != null,
                isDefaultWebViewMode = defaultWebViewPlayback,
                onBrandClick = controller::handleBrandClick,
                onOpenSearch = controller::openSearch,
                onCloseSearch = dismissSearchBar,
                onSearchValueChange = { searchFieldValue = it },
                onClearSearch = { searchFieldValue = TextFieldValue("") },
                onSubmitSearch = { performSearch(searchFieldValue.text) },
                onOpenPlaylists = onOpenPlaylists,
                onOpenSettings = { showSettingsSheet = true }
            )

            if (isLoading && !isPullRefreshing && loadingProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadingProgress / 100f },
                    color = BrowserAccentRed,
                    trackColor = Color.White.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }

            fallbackVideoId?.let { videoId ->
                FallbackBanner(
                    isAutoIpBlock = isAutoIpBlockFallback,
                    diagnosticLine = fallbackDiagnostic ?: lastSourceDiagnostic.takeIf { it.isNotBlank() },
                    onReturnToNative = {
                        controller.pauseWebVideos()
                        controller.clearFallbackMode()
                        onReturnToNativePlayer(videoId)
                    },
                    onDismiss = controller::closeFallbackToPreviousPage
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { context ->
                    val wv = WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        configureYouTubeWebView(
                            webView = this,
                            controller = controller
                        )
                        controller.attachWebView(this)
                        loadUrl(YouTubeWebViewController.HOME_URL)
                    }
                    PureTubeSwipeRefreshLayout(context, wv).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setColorSchemeColors(
                            AndroidColor.parseColor("#FF2A4B"),
                            AndroidColor.parseColor("#7C3AED")
                        )
                        setProgressBackgroundColorSchemeColor(AndroidColor.parseColor("#1D1B27"))
                        onTouchEnded = { controller.clearHorizontalTouch() }
                        setOnChildScrollUpCallback { _, _ ->
                            isObscured || !controller.isPageAtTopForRefresh()
                        }
                        setOnRefreshListener {
                            if (!controller.startPullToRefresh()) {
                                isRefreshing = false
                            }
                        }
                        addView(wv)
                    }
                },
                update = { swipeLayout ->
                    swipeLayout.isObscured = isObscuredByPlayer
                    swipeLayout.isEnabled = !isObscuredByPlayer
                    if (swipeLayout.isRefreshing != isPullRefreshing) {
                        swipeLayout.isRefreshing = isPullRefreshing
                    }
                    val wv = swipeLayout.webView
                    controller.attachWebView(wv)
                    val targetVisibility = if (isObscuredByPlayer) View.GONE else View.VISIBLE
                    if (wv.visibility != targetVisibility) {
                        wv.visibility = targetVisibility
                    }
                },
                onRelease = { swipeLayout ->
                    controller.detachWebView(swipeLayout.webView)
                },
                modifier = Modifier.fillMaxSize()
            )

            val showRecentRow = isSearchActive &&
                searchFieldValue.text.isBlank() &&
                lastSearchQuery.isNotBlank()
            val showSuggestionOverlay = !isObscuredByPlayer &&
                isSearchActive &&
                (suggestions.isNotEmpty() || showRecentRow)

            androidx.compose.animation.AnimatedVisibility(
                visible = showSuggestionOverlay,
                enter = fadeIn(tween(durationMillis = 150)),
                exit = fadeOut(tween(durationMillis = 120)),
                modifier = Modifier.fillMaxWidth()
            ) {
                SearchSuggestionsDropdown(
                    suggestions = suggestions,
                    recentQuery = if (showRecentRow) lastSearchQuery else null,
                    onSelectSuggestion = performSearch,
                    onFillSuggestion = { text ->
                        searchFieldValue = TextFieldValue(
                            text = text,
                            selection = TextRange(text.length)
                        )
                        runCatching { searchFocusRequester.requestFocus() }
                    }
                )
            }
        }
    }

    if (showSettingsSheet) {
        PureTubeSettingsSheet(
            updateChecker = updateChecker,
            hideShorts = hideShorts,
            defaultWebViewPlayback = defaultWebViewPlayback,
            autoplayEnabled = autoplayEnabled,
            useAuthForIpBlock = useAuthForIpBlock,
            autoWebViewOnIpBlock = autoWebViewOnIpBlock,
            saveWatchHistory = saveWatchHistory,
            streamSourceDiagnostic = lastSourceDiagnostic,
            onToggleHideShorts = onToggleHideShorts,
            onToggleDefaultWebViewPlayback = onToggleDefaultWebViewPlayback,
            onToggleAutoplay = onToggleAutoplay,
            onToggleUseAuthForIpBlock = onToggleUseAuthForIpBlock,
            onToggleAutoWebViewOnIpBlock = onToggleAutoWebViewOnIpBlock,
            onToggleSaveWatchHistory = onToggleSaveWatchHistory,
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureYouTubeWebView(
    webView: WebView,
    controller: YouTubeWebViewController
) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    webView.setBackgroundColor(AndroidColor.parseColor("#090A0F"))

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = false
        displayZoomControls = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
    (webView.context.applicationContext as? PureTubeApp)?.webViewUserAgent =
        webView.settings.userAgentString

    webView.addJavascriptInterface(controller.bridge, VideoClickBridge.BRIDGE_NAME)
    webView.addJavascriptInterface(
        controller.innerTubeBridge,
        YouTubeWebViewController.INNERTUBE_BRIDGE_NAME
    )
    webView.addJavascriptInterface(
        controller.poTokenBridge,
        PoTokenManager.BRIDGE_NAME
    )
    webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
        controller.onNativeWebViewScrollChanged(scrollY)
    }

    webView.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            controller.onProgressChanged(newProgress)
        }
    }

    webView.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val uri = request?.url
            if (AdBlockFilter.shouldBlock(uri)) {
                return AdBlockFilter.emptyResponse()
            }
            PoTokenManager.updateFromPlaybackUrl(uri?.toString())
            return super.shouldInterceptRequest(view, request)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            val uri = request?.url ?: return false
            val scheme = uri.scheme?.lowercase().orEmpty()

            // Suppress "Open in YouTube app" external app links cleanly
            if (scheme == "intent" || scheme == "vnd.youtube") {
                return true
            }
            if (scheme != "http" && scheme != "https") {
                return false
            }

            val host = uri.host?.lowercase().orEmpty()
            // Always allow Google authentication / account flows unmodified
            if (host == "accounts.google.com" || host.endsWith(".accounts.google.com")) {
                return false
            }

            val urlStr = uri.toString()
            if (StreamRepository.isStandalonePlaylistUrl(urlStr) &&
                !controller.isDefaultWebViewPlaybackEnabled()
            ) {
                controller.pauseWebVideos()
                controller.bridge.onPlaylistSelected(urlStr)
                return true
            }

            val videoId = StreamRepository.extractVideoId(urlStr)
            if (videoId != null) {
                if (controller.isDefaultWebViewPlaybackEnabled()) {
                    controller.notifyWebViewWatchNavigated()
                    return false
                }
                if (videoId != controller.fallbackVideoId.value) {
                    controller.pauseWebVideos()
                    controller.bridge.onVideoSelected(urlStr)
                    return true
                }
            }
            return false
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (view != null) {
                controller.onPageStarted(view, url)
            }
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            if (view != null) {
                controller.onPageCommitVisible(view)
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (view != null) {
                controller.onPageFinished(view, url)
            }
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (view != null && !isReload) {
                controller.onVisitedHistoryUpdated(view, url)
            }
        }
    }
}

@Composable
private fun PureTubeTopBar(
    isSearchActive: Boolean,
    searchValue: TextFieldValue,
    focusRequester: FocusRequester,
    isFallbackMode: Boolean,
    isDefaultWebViewMode: Boolean,
    onBrandClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchValueChange: (TextFieldValue) -> Unit,
    onClearSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        color = BrowserSurfaceDark,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        AnimatedContent(
            targetState = isSearchActive,
            transitionSpec = {
                fadeIn(tween(durationMillis = 180))
                    .togetherWith(fadeOut(tween(durationMillis = 140)))
            },
            label = "puretube_topbar_mode"
        ) { searchMode ->
            if (searchMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onCloseSearch,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Đóng tìm kiếm",
                            tint = Color.White
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(start = 14.dp, end = if (searchValue.text.isNotEmpty()) 2.dp else 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchValue.text.isEmpty()) {
                                Text(
                                    text = "Tìm kiếm trên Neyako YT...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrowserMutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchValue,
                                onValueChange = onSearchValueChange,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal
                                ),
                                cursorBrush = SolidColor(BrowserAccentRed),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = { onSubmitSearch() }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                            )
                        }

                        if (searchValue.text.isNotEmpty()) {
                            IconButton(
                                onClick = onClearSearch,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Xóa từ khóa",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button, onClick = onBrandClick)
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_neyako_logo),
                                contentDescription = null,
                                modifier = Modifier.requiredSize(52.dp)
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "Neyako",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFF8FAFC)
                            )
                            Surface(
                                color = BrowserAccentRed,
                                shape = RoundedCornerShape(5.dp)
                            ) {
                                Text(
                                    text = "YT",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        letterSpacing = 0.4.sp
                                    ),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    if (isFallbackMode || isDefaultWebViewMode) {
                        Surface(
                            color = BrowserAccentRed.copy(alpha = 0.20f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (isFallbackMode) "Dự phòng" else "WebView",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrowserAccentRed,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    IconButton(
                        onClick = onOpenSearch,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Tìm kiếm",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = onOpenPlaylists,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = "Danh sách phát",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Cài đặt Neyako YT",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSuggestionsDropdown(
    suggestions: List<String>,
    recentQuery: String?,
    onSelectSuggestion: (String) -> Unit,
    onFillSuggestion: (String) -> Unit
) {
    Surface(
        color = Color(0xFF14141A),
        contentColor = Color.White,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
            ) {
                if (!recentQuery.isNullOrBlank()) {
                    item(key = "recent_search") {
                        SearchSuggestionRow(
                            text = recentQuery,
                            isRecent = true,
                            onSelect = { onSelectSuggestion(recentQuery) },
                            onFill = { onFillSuggestion(recentQuery) }
                        )
                    }
                }
                items(
                    items = suggestions,
                    key = { it }
                ) { suggestion ->
                    SearchSuggestionRow(
                        text = suggestion,
                        isRecent = false,
                        onSelect = { onSelectSuggestion(suggestion) },
                        onFill = { onFillSuggestion(suggestion) }
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        }
    }
}

@Composable
private fun SearchSuggestionRow(
    text: String,
    isRecent: Boolean,
    onSelect: () -> Unit,
    onFill: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = if (isRecent) Icons.Rounded.History else Icons.Rounded.Search,
            contentDescription = null,
            tint = BrowserMutedText,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onFill,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.NorthWest,
                contentDescription = "Điền từ khóa",
                tint = BrowserMutedText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun FallbackBanner(
    isAutoIpBlock: Boolean,
    diagnosticLine: String?,
    onReturnToNative: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = Color(0xFF1A1B24),
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isAutoIpBlock) {
                        "Đang phát qua chế độ vượt chặn IP"
                    } else {
                        "Đang phát qua WebView (đã lọc quảng cáo)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isAutoIpBlock && !diagnosticLine.isNullOrBlank()) {
                    Text(
                        text = diagnosticLine,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = BrowserMutedText.copy(alpha = 0.80f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FilledTonalButton(
                onClick = onReturnToNative,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = BrowserAccentRed.copy(alpha = 0.22f),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 34.dp)
            ) {
                Text(
                    text = "Thử lại Native",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Thu gọn và quay về trang trước",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PureTubeSettingsSheet(
    updateChecker: AppUpdateChecker,
    hideShorts: Boolean,
    defaultWebViewPlayback: Boolean,
    autoplayEnabled: Boolean,
    useAuthForIpBlock: Boolean,
    autoWebViewOnIpBlock: Boolean,
    saveWatchHistory: Boolean,
    streamSourceDiagnostic: String,
    onToggleHideShorts: (Boolean) -> Unit,
    onToggleDefaultWebViewPlayback: (Boolean) -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onToggleUseAuthForIpBlock: (Boolean) -> Unit,
    onToggleAutoWebViewOnIpBlock: (Boolean) -> Unit,
    onToggleSaveWatchHistory: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var updateState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Idle) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetDarkSurface,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = BrowserAccentRed,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Cài đặt Neyako YT",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }

            SettingsSwitchCard(
                title = "Lưu vào lịch sử YouTube (Video đã xem)",
                subtitle = "Đồng bộ video đã xem và thanh tiến độ đỏ lên tài khoản Google khi phát bằng trình phát Native",
                checked = saveWatchHistory,
                onCheckedChange = onToggleSaveWatchHistory
            )

            SettingsSwitchCard(
                title = "Tự động phát video kế tiếp",
                subtitle = "Tự chuyển sang video đề xuất hoặc bài tiếp theo khi kết thúc",
                checked = autoplayEnabled,
                onCheckedChange = onToggleAutoplay
            )

            SettingsSwitchCard(
                title = "Ẩn tab & mục Shorts",
                subtitle = "Ẩn tab Shorts và các kệ video ngắn trên trang chủ, kết quả tìm kiếm",
                checked = hideShorts,
                onCheckedChange = onToggleHideShorts
            )

            SettingsSwitchCard(
                title = "Mặc định phát bằng WebView (dự phòng)",
                subtitle = "Bỏ qua trình phát Native và phát video trực tiếp trên trình duyệt chặn quảng cáo",
                checked = defaultWebViewPlayback,
                onCheckedChange = onToggleDefaultWebViewPlayback
            )

            SettingsSwitchCard(
                title = "Dùng phiên đăng nhập để vượt lỗi chặn IP",
                subtitle = "Tự động thử lại bằng cookie Google sẵn có (chỉ gửi tới miền YouTube) khi gặp LOGIN_REQUIRED",
                checked = useAuthForIpBlock,
                onCheckedChange = onToggleUseAuthForIpBlock
            )

            SettingsSwitchCard(
                title = "Tự động chuyển sang WebView không quảng cáo khi bị chặn IP",
                subtitle = "Khi cả Tầng 1 và Tầng 2 đều bị YouTube chặn, mở thẳng chế độ phát vượt chặn IP không quảng cáo",
                checked = autoWebViewOnIpBlock,
                onCheckedChange = onToggleAutoWebViewOnIpBlock
            )

            Surface(
                color = Color.White.copy(alpha = 0.06f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        enabled = updateState !is UpdateCheckResult.Checking,
                        role = Role.Button
                    ) {
                        scope.launch {
                            updateState = UpdateCheckResult.Checking
                            updateState = updateChecker.checkForUpdate()
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = BrowserAccentRed,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Kiểm tra cập nhật",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                        val statusText = when (val state = updateState) {
                            UpdateCheckResult.Idle ->
                                "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME}"
                            UpdateCheckResult.Checking ->
                                "Đang kiểm tra trên GitHub Releases..."
                            is UpdateCheckResult.UpToDate ->
                                "Bạn đang sử dụng phiên bản mới nhất (${state.currentTag})"
                            is UpdateCheckResult.UpdateAvailable ->
                                "Có bản mới ${state.release.tagName} • Chạm để tải"
                            is UpdateCheckResult.Error ->
                                state.message
                        }
                        val statusColor = when (updateState) {
                            is UpdateCheckResult.UpToDate -> Color(0xFF4ADE80)
                            is UpdateCheckResult.UpdateAvailable -> BrowserAccentRed
                            else -> BrowserMutedText
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor
                        )
                    }
                    if (updateState is UpdateCheckResult.Checking) {
                        CircularProgressIndicator(
                            color = BrowserAccentRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = BrowserMutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Surface(
                color = Color.White.copy(alpha = 0.04f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = BrowserAccentRed,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Chặn quảng cáo & Đăng nhập trực tiếp",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                        Text(
                            text = "Lọc quảng cáo tầng mạng + CSS. Phiên Google dùng Cookie WebView trực tiếp (không cần MicroG).",
                            style = MaterialTheme.typography.bodySmall,
                            color = BrowserMutedText
                        )
                    }
                }
            }

            if (streamSourceDiagnostic.isNotBlank()) {
                Text(
                    text = streamSourceDiagnostic,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = BrowserMutedText.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 8.dp)
                )
            }

            Text(
                text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = BrowserMutedText.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 4.dp)
            )
        }
    }

    val availableRelease = (updateState as? UpdateCheckResult.UpdateAvailable)?.release
    if (availableRelease != null) {
        AlertDialog(
            onDismissRequest = { updateState = UpdateCheckResult.Idle },
            containerColor = SheetDarkSurface,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text = "Neyako YT có bản cập nhật mới (${availableRelease.tagName})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} → ${availableRelease.tagName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowserAccentRed
                    )
                    Text(
                        text = availableRelease.body.ifBlank {
                            "Phiên bản mới đã phát hành trên GitHub Releases. Nhấn \"Tải bản mới\" để tải tệp APK về cập nhật."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.88f)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, availableRelease.downloadUrl.toUri()).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(intent) }
                        updateState = UpdateCheckResult.Idle
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrowserAccentRed,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Tải bản mới")
                }
            },
            dismissButton = {
                TextButton(onClick = { updateState = UpdateCheckResult.Idle }) {
                    Text(
                        text = "Để sau",
                        color = BrowserMutedText
                    )
                }
            }
        )
    }
}

private val BrowserSurfaceDark = Color(0xFF121216)
private val SheetDarkSurface = Color(0xFF18181E)
private val BrowserAccentRed = Color(0xFFFF1E42)
private val BrowserMutedText = Color(0xFFB8B8C2)

@Composable
private fun SettingsSwitchCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .semantics {
                    stateDescription = if (checked) "Đang bật" else "Đang tắt"
                }
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = BrowserMutedText
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = BrowserAccentRed
                )
            )
        }
    }
}
