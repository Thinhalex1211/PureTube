package com.puretube.app.ui.browser

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.selection.toggleable
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.puretube.app.BuildConfig
import com.puretube.app.data.adblock.AdBlockFilter
import com.puretube.app.data.adblock.CosmeticCss
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.updater.AppUpdateChecker
import com.puretube.app.data.updater.UpdateCheckResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Main-thread controller managing PureTube's embedded YouTube [WebView],
 * SPA navigation interception, WebView Fallback mode, and cookie persistence.
 */
class YouTubeWebViewController(
    private val onOpenNativePlayer: (videoId: String, watchUrl: String) -> Unit,
    private val onWebViewPlaybackActivated: () -> Unit = {}
) {
    private var webView: WebView? = null
    private var latestHideShorts: Boolean = false
    private var latestIsMiniMode: Boolean = false
    private var latestDefaultWebViewPlayback: Boolean = false
    private var isNativePlayerActive: Boolean = false
    private var isWebViewPaused: Boolean = false

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    private val _currentUrl = MutableStateFlow(HOME_URL)
    val currentUrl: StateFlow<String> = _currentUrl.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadingProgress = MutableStateFlow(0)
    val loadingProgress: StateFlow<Int> = _loadingProgress.asStateFlow()

    private val _fallbackVideoId = MutableStateFlow<String?>(null)
    val fallbackVideoId: StateFlow<String?> = _fallbackVideoId.asStateFlow()

    private val _bottomBarHeightDp = MutableStateFlow(DEFAULT_BOTTOM_BAR_DP)
    val bottomBarHeightDp: StateFlow<Int> = _bottomBarHeightDp.asStateFlow()

    private val _isFirstFrameReady = MutableStateFlow(false)
    val isFirstFrameReady: StateFlow<Boolean> = _isFirstFrameReady.asStateFlow()

    val bridge = VideoClickBridge(
        onVideoSelected = { videoId, watchUrl ->
            isNativePlayerActive = true
            onOpenNativePlayer(videoId, watchUrl)
        },
        onBottomBarHeightChanged = { heightDp ->
            _bottomBarHeightDp.value = heightDp
        }
    )

    internal fun attachWebView(instance: WebView) {
        webView = instance
        syncNavigationState(instance)
    }

    internal fun detachWebView(instance: WebView) {
        if (webView === instance) {
            webView = null
        }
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

    fun goHome() {
        clearFallbackMode()
        webView?.loadUrl(HOME_URL)
    }

    fun reload() {
        webView?.reload()
    }

    /**
     * Switches to WebView Fallback for [videoId], bypassing SPA capture only for that video ID
     * while keeping network & cosmetic ad-blocking fully active.
     */
    fun loadFallbackVideo(videoId: String, watchUrl: String) {
        val resolvedId = StreamRepository.extractVideoId(watchUrl) ?: videoId
        isNativePlayerActive = false
        _fallbackVideoId.value = resolvedId
        bridge.bypassVideoId = resolvedId

        val targetUrl = watchUrl.ifBlank { "https://m.youtube.com/watch?v=$resolvedId" }
        webView?.let { wv ->
            resumeWebViewIfPaused(wv)
            wv.evaluateJavascript(
                VideoClickBridge.buildInterceptorScript(resolvedId, latestDefaultWebViewPlayback),
                null
            )
            wv.loadUrl(targetUrl)
        }
    }

    fun clearFallbackMode() {
        _fallbackVideoId.value = null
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
        CookieManager.getInstance().flush()
        webView?.let { wv ->
            wv.stopLoading()
            wv.removeJavascriptInterface(VideoClickBridge.BRIDGE_NAME)
            wv.destroy()
        }
        webView = null
    }

    internal fun onPageStarted(view: WebView, url: String?) {
        _isLoading.value = true
        if (!url.isNullOrBlank()) {
            _currentUrl.value = url
            val host = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
            if (host.isNotBlank() && !host.contains("youtube.com")) {
                _bottomBarHeightDp.value = 0
            }
        }
        syncNavigationState(view)
    }

    internal fun onPageCommitVisible(view: WebView) {
        _isFirstFrameReady.value = true
        injectScripts(view)
    }

    internal fun onPageFinished(view: WebView, url: String?) {
        _isLoading.value = false
        _isFirstFrameReady.value = true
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
            onOpenNativePlayer(videoId, "https://m.youtube.com/watch?v=$videoId")
        }
    }

    internal fun onProgressChanged(progress: Int) {
        _loadingProgress.value = progress.coerceIn(0, 100)
        if (progress >= 100) {
            _isLoading.value = false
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
    }

    private fun syncNavigationState(view: WebView) {
        _canGoBack.value = view.canGoBack()
    }

    companion object {
        const val HOME_URL = "https://m.youtube.com"
        private const val DEFAULT_BOTTOM_BAR_DP = 48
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
    updateChecker: AppUpdateChecker,
    hideShorts: Boolean,
    defaultWebViewPlayback: Boolean,
    isObscuredByPlayer: Boolean,
    onToggleHideShorts: (Boolean) -> Unit,
    onToggleDefaultWebViewPlayback: (Boolean) -> Unit,
    onReturnToNativePlayer: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isLoading by controller.isLoading.collectAsStateWithLifecycle()
    val loadingProgress by controller.loadingProgress.collectAsStateWithLifecycle()
    val fallbackVideoId by controller.fallbackVideoId.collectAsStateWithLifecycle()

    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(hideShorts) {
        controller.syncCosmeticPreferences(hideShorts)
    }

    LaunchedEffect(defaultWebViewPlayback) {
        controller.syncDefaultWebViewPlayback(defaultWebViewPlayback)
    }

    LaunchedEffect(isObscuredByPlayer) {
        controller.setWebViewFrozen(isObscuredByPlayer)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (!isObscuredByPlayer) {
            BrowserTopBar(
                isFallbackMode = fallbackVideoId != null,
                isDefaultWebViewMode = defaultWebViewPlayback,
                onGoHome = controller::goHome,
                onReload = controller::reload,
                onOpenSettings = { showSettingsSheet = true }
            )

            if (isLoading && loadingProgress in 1..99) {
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
                    onReturnToNative = {
                        controller.pauseWebVideos()
                        controller.clearFallbackMode()
                        onReturnToNativePlayer(videoId)
                    },
                    onDismiss = controller::clearFallbackMode
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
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
                },
                update = { wv ->
                    controller.attachWebView(wv)
                    val targetVisibility = if (isObscuredByPlayer) View.GONE else View.VISIBLE
                    if (wv.visibility != targetVisibility) {
                        wv.visibility = targetVisibility
                    }
                },
                onRelease = { wv ->
                    controller.detachWebView(wv)
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (showSettingsSheet) {
        PureTubeSettingsSheet(
            updateChecker = updateChecker,
            hideShorts = hideShorts,
            defaultWebViewPlayback = defaultWebViewPlayback,
            onToggleHideShorts = onToggleHideShorts,
            onToggleDefaultWebViewPlayback = onToggleDefaultWebViewPlayback,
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

    webView.setBackgroundColor(AndroidColor.parseColor("#0B0A10"))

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

    webView.addJavascriptInterface(controller.bridge, VideoClickBridge.BRIDGE_NAME)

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

            val videoId = StreamRepository.extractVideoId(uri.toString())
            if (videoId != null) {
                if (controller.isDefaultWebViewPlaybackEnabled()) {
                    controller.notifyWebViewWatchNavigated()
                    return false
                }
                if (videoId != controller.fallbackVideoId.value) {
                    controller.pauseWebVideos()
                    controller.bridge.onVideoSelected(uri.toString())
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
private fun BrowserTopBar(
    isFallbackMode: Boolean,
    isDefaultWebViewMode: Boolean,
    onGoHome: () -> Unit,
    onReload: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        color = BrowserSurfaceDark,
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayCircle,
                contentDescription = null,
                tint = BrowserAccentRed,
                modifier = Modifier.size(24.dp)
            )
            Text(
                text = "PureTube",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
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
                onClick = onGoHome,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Home,
                    contentDescription = "Trang chủ YouTube",
                    tint = Color.White
                )
            }
            IconButton(
                onClick = onReload,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Tải lại trang",
                    tint = Color.White
                )
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Cài đặt PureTube",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun FallbackBanner(
    onReturnToNative: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = Color(0xFF20202A),
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Đang phát qua WebView (đã lọc quảng cáo)",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = onReturnToNative,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = BrowserAccentRed.copy(alpha = 0.22f),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Trình phát Native",
                    style = MaterialTheme.typography.labelMedium
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Tắt chế độ dự phòng",
                    tint = Color.White.copy(alpha = 0.80f)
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
    onToggleHideShorts: (Boolean) -> Unit,
    onToggleDefaultWebViewPlayback: (Boolean) -> Unit,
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
                    text = "Cài đặt PureTube",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }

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
                    text = "Có bản cập nhật mới (${availableRelease.tagName})",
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
private val BrowserAccentRed = Color(0xFFFF3B30)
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
