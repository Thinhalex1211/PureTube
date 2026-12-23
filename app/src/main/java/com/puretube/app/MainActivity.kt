package com.puretube.app

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.puretube.app.data.adblock.PureTubePreferences
import com.puretube.app.data.extractor.InitialVideoPreview
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.playlist.PlaylistVideoItem
import com.puretube.app.player.PlayerManager
import com.puretube.app.ui.browser.YouTubeBrowserScreen
import com.puretube.app.ui.browser.YouTubeWebViewController
import com.puretube.app.ui.player.NativePlayerScreen
import com.puretube.app.ui.player.PlayerDisplayMode
import com.puretube.app.ui.playlist.PlaylistsScreen
import com.puretube.app.ui.playlist.RemotePlaylistUiState
import com.puretube.app.ui.splash.PureTubeSplashOverlay
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Single-activity host uniting PureTube's ad-filtered [YouTubeBrowserScreen],
 * Media3 [NativePlayerScreen] (`HIDDEN / EXPANDED / MINI` overlaid above YouTube's bottom bar),
 * and seamless 2-layer launch splash screen, PiP, orientation, and smart Back navigation.
 */
class MainActivity : ComponentActivity() {

    private lateinit var preferences: PureTubePreferences
    private lateinit var playerManager: PlayerManager
    private lateinit var webViewController: YouTubeWebViewController

    private val playerMode = MutableStateFlow(PlayerDisplayMode.HIDDEN)
    private val isClosingPlayer = MutableStateFlow(false)
    private val isInPipMode = MutableStateFlow(false)
    private val isLandscape = MutableStateFlow(false)
    private val isPlaylistsVisible = MutableStateFlow(false)
    private val selectedLocalPlaylistId = MutableStateFlow<String?>(null)
    private val remotePlaylistState = MutableStateFlow<RemotePlaylistUiState>(RemotePlaylistUiState.Idle)
    private var skipAutoPipOnce: Boolean = false
    private var closePlayerJob: Job? = null
    private var remotePlaylistJob: Job? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Playback proceeds regardless; permission only controls notification visibility */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            splashScreenView.remove()
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as PureTubeApp
        preferences = app.preferences
        playerManager = PlayerManager(
            context = applicationContext,
            streamRepository = app.streamRepository,
            commentsRepository = app.commentsRepository,
            watchHistoryTracker = app.watchHistoryTracker,
            initialAutoplayEnabled = preferences.autoplayEnabled.value,
            autoWebViewOnIpBlockProvider = { preferences.autoWebViewOnIpBlock.value },
            onAutoWebViewFallback = { videoId, watchUrl, diagnostic ->
                switchToAutoIpBlockWebView(videoId, watchUrl, diagnostic)
            }
        )
        playerManager.connect()

        webViewController = YouTubeWebViewController(
            onOpenNativePlayer = { preview ->
                handleWebViewVideoSelected(preview)
            },
            onOpenPlaylist = { playlistId, playlistUrl ->
                openRemoteYouTubePlaylist(playlistId, playlistUrl, fallbackVideoId = null)
            },
            onWebViewPlaybackActivated = {
                stopNativePlayerForWebView()
            }
        )
        app.streamRepository.webViewPlayerFetcher = webViewController::fetchPlayerViaWebView
        app.streamRepository.webViewNextFetcher = webViewController::fetchNextJsonViaWebView

        isLandscape.value =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        requestNotificationPermissionIfNeeded()

        setContent {
            val mode by playerMode.collectAsStateWithLifecycle()
            val closingMini by isClosingPlayer.collectAsStateWithLifecycle()
            val pipMode by isInPipMode.collectAsStateWithLifecycle()
            val landscape by isLandscape.collectAsStateWithLifecycle()
            val hideShorts by preferences.hideShorts.collectAsStateWithLifecycle()
            val defaultWebViewPlayback by preferences.defaultWebViewPlayback.collectAsStateWithLifecycle()
            val autoplayEnabled by preferences.autoplayEnabled.collectAsStateWithLifecycle()
            val useAuthForIpBlock by preferences.useAuthForIpBlock.collectAsStateWithLifecycle()
            val autoWebViewOnIpBlock by preferences.autoWebViewOnIpBlock.collectAsStateWithLifecycle()
            val saveWatchHistory by preferences.saveWatchHistory.collectAsStateWithLifecycle()
            val playlistsVisible by isPlaylistsVisible.collectAsStateWithLifecycle()
            val activeLocalPlaylistId by selectedLocalPlaylistId.collectAsStateWithLifecycle()
            val remotePlState by remotePlaylistState.collectAsStateWithLifecycle()
            val bottomBarHeightCssPx by webViewController.bottomBarHeightDp.collectAsStateWithLifecycle()

            var showColdSplash by rememberSaveable {
                mutableStateOf(!app.hasCompletedColdSplash)
            }

            val isExpandedActive = mode == PlayerDisplayMode.EXPANDED

            LaunchedEffect(isExpandedActive, landscape, pipMode) {
                updateSystemBarsVisibility(
                    immersive = isExpandedActive && landscape && !pipMode
                )
            }

            LaunchedEffect(mode, pipMode, closingMini, playlistsVisible) {
                webViewController.syncMiniPlayerPadding(
                    isMiniMode = mode == PlayerDisplayMode.MINI &&
                        !pipMode &&
                        !closingMini &&
                        !playlistsVisible
                )
                playerManager.updateImmediateAdvanceAllowed(
                    pipMode || mode == PlayerDisplayMode.MINI
                )
            }

            BackHandler(enabled = true) {
                handleSystemBack()
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFF1E42),
                    background = Color(0xFF090A0F),
                    surface = Color(0xFF121216)
                )
            ) {
                Surface(
                    color = Color(0xFF090A0F),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        YouTubeBrowserScreen(
                            controller = webViewController,
                            streamRepository = app.streamRepository,
                            updateChecker = app.updateChecker,
                            hideShorts = hideShorts,
                            defaultWebViewPlayback = defaultWebViewPlayback,
                            autoplayEnabled = autoplayEnabled,
                            useAuthForIpBlock = useAuthForIpBlock,
                            autoWebViewOnIpBlock = autoWebViewOnIpBlock,
                            saveWatchHistory = saveWatchHistory,
                            isObscuredByPlayer = isExpandedActive || pipMode || playlistsVisible,
                            onToggleHideShorts = preferences::setHideShorts,
                            onToggleDefaultWebViewPlayback = preferences::setDefaultWebViewPlayback,
                            onToggleAutoplay = ::toggleAutoplayPreference,
                            onToggleUseAuthForIpBlock = preferences::setUseAuthForIpBlock,
                            onToggleAutoWebViewOnIpBlock = preferences::setAutoWebViewOnIpBlock,
                            onToggleSaveWatchHistory = preferences::setSaveWatchHistory,
                            onOpenPlaylists = ::openLocalPlaylistsLibrary,
                            onReturnToNativePlayer = { videoId ->
                                openNativePlayer(
                                    InitialVideoPreview(
                                        videoId = videoId,
                                        watchUrl = "https://www.youtube.com/watch?v=$videoId",
                                        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                                        clickedAtElapsedMs = SystemClock.elapsedRealtime()
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        if (mode != PlayerDisplayMode.HIDDEN) {
                            NativePlayerScreen(
                                playerManager = playerManager,
                                playlistRepository = app.playlistRepository,
                                displayMode = mode,
                                isClosingMini = closingMini,
                                isInPipMode = pipMode,
                                isLandscape = landscape,
                                isAutoplayEnabled = autoplayEnabled,
                                youtubeBottomBarHeightDp = bottomBarHeightCssPx.dp,
                                onToggleAutoplay = ::toggleAutoplayPreference,
                                onMinimizeToMini = ::minimizeToMiniPlayer,
                                onExpandFromMini = ::expandMiniPlayer,
                                onClosePlayer = ::closeNativePlayer,
                                onEnterPip = ::enterPictureInPicture,
                                onEnterBackgroundAudioMode = ::enterBackgroundAudioMode,
                                onToggleOrientation = ::togglePlayerOrientation,
                                onOpenWebViewFallback = ::switchToWebViewFallback,
                                onOpenGoogleSignIn = ::openGoogleSignIn
                            )
                        }

                        AnimatedVisibility(
                            visible = playlistsVisible && !isExpandedActive && !pipMode,
                            enter = slideInVertically(
                                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                            ) { it / 4 } + fadeIn(tween(durationMillis = 180)),
                            exit = slideOutVertically(
                                animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing)
                            ) { it / 4 } + fadeOut(tween(durationMillis = 140))
                        ) {
                            PlaylistsScreen(
                                playlistRepository = app.playlistRepository,
                                selectedLocalPlaylistId = activeLocalPlaylistId,
                                remotePlaylistState = remotePlState,
                                onSelectLocalPlaylist = { selectedLocalPlaylistId.value = it },
                                onRetryRemotePlaylist = { url ->
                                    val listId = StreamRepository.extractPlaylistId(url).orEmpty()
                                    if (listId.isNotBlank()) {
                                        openRemoteYouTubePlaylist(listId, url, fallbackVideoId = null)
                                    }
                                },
                                onPlayQueue = ::playQueueFromLibrary,
                                onClose = ::closePlaylistsLibrary
                            )
                        }

                        if (showColdSplash && !app.hasCompletedColdSplash) {
                            PureTubeSplashOverlay(
                                isWebViewFirstFrameReady = webViewController.isFirstFrameReady,
                                onSplashFinished = {
                                    app.hasCompletedColdSplash = true
                                    showColdSplash = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        skipAutoPipOnce = false
        if (playerManager.isBackgroundAudioMode.value) {
            playerManager.setBackgroundAudioMode(false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isLandscape.value = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (skipAutoPipOnce || playerManager.isBackgroundAudioMode.value || isClosingPlayer.value) {
            return
        }
        val state = playerManager.uiState.value
        if (playerMode.value != PlayerDisplayMode.HIDDEN && (state.isPlaying || state.isBuffering)) {
            enterPictureInPicture()
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations &&
            !isInPictureInPictureMode &&
            !isInPipMode.value &&
            !playerManager.isBackgroundAudioMode.value &&
            !isClosingPlayer.value &&
            playerMode.value != PlayerDisplayMode.HIDDEN
        ) {
            playerManager.pause()
        }
        super.onStop()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode.value = isInPictureInPictureMode
        isLandscape.value = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    override fun onDestroy() {
        closePlayerJob?.cancel()
        remotePlaylistJob?.cancel()
        if (!isChangingConfigurations) {
            val repo = (application as PureTubeApp).streamRepository
            repo.webViewPlayerFetcher = null
            repo.webViewNextFetcher = null
            playerManager.release()
            webViewController.destroy()
        }
        super.onDestroy()
    }

    private fun toggleAutoplayPreference(enabled: Boolean) {
        preferences.setAutoplayEnabled(enabled)
        playerManager.setAutoplayEnabled(enabled)
    }

    private fun handleWebViewVideoSelected(preview: InitialVideoPreview) {
        val listId = StreamRepository.extractPlaylistId(preview.watchUrl)
        if (!listId.isNullOrBlank() && !StreamRepository.isMixPlaylistId(listId)) {
            openRemoteYouTubePlaylist(
                playlistId = listId,
                playlistUrl = "https://www.youtube.com/playlist?list=$listId",
                fallbackVideoId = preview.videoId
            )
            return
        }
        openNativePlayer(preview)
    }

    private fun openLocalPlaylistsLibrary() {
        remotePlaylistJob?.cancel()
        remotePlaylistState.value = RemotePlaylistUiState.Idle
        selectedLocalPlaylistId.value = null
        isPlaylistsVisible.value = true
    }

    private fun closePlaylistsLibrary() {
        remotePlaylistJob?.cancel()
        remotePlaylistState.value = RemotePlaylistUiState.Idle
        selectedLocalPlaylistId.value = null
        isPlaylistsVisible.value = false
        if (playerMode.value != PlayerDisplayMode.EXPANDED) {
            webViewController.syncNativePlayerActive(false)
        }
    }

    private fun openRemoteYouTubePlaylist(
        playlistId: String,
        playlistUrl: String,
        fallbackVideoId: String?
    ) {
        remotePlaylistJob?.cancel()
        selectedLocalPlaylistId.value = null
        remotePlaylistState.value = RemotePlaylistUiState.Loading(playlistId)
        isPlaylistsVisible.value = true
        val app = application as PureTubeApp
        remotePlaylistJob = lifecycleScope.launch {
            val result = app.streamRepository.extractPlaylist(playlistUrl)
            result.fold(
                onSuccess = { data ->
                    remotePlaylistState.value = RemotePlaylistUiState.Success(data)
                },
                onFailure = { error ->
                    if (!fallbackVideoId.isNullOrBlank()) {
                        remotePlaylistState.value = RemotePlaylistUiState.Idle
                        isPlaylistsVisible.value = false
                        openNativePlayer(
                            InitialVideoPreview(
                                videoId = fallbackVideoId,
                                watchUrl = "https://www.youtube.com/watch?v=$fallbackVideoId",
                                thumbnailUrl = "https://i.ytimg.com/vi/$fallbackVideoId/hqdefault.jpg",
                                clickedAtElapsedMs = SystemClock.elapsedRealtime()
                            )
                        )
                    } else {
                        remotePlaylistState.value = RemotePlaylistUiState.Error(
                            playlistId = playlistId,
                            sourceUrl = playlistUrl,
                            message = error.message ?: "Không thể tải danh sách phát YouTube."
                        )
                    }
                }
            )
        }
    }

    private fun playQueueFromLibrary(
        playlistId: String?,
        playlistName: String,
        items: List<PlaylistVideoItem>,
        startIndex: Int,
        shuffle: Boolean,
        isLocal: Boolean
    ) {
        closePlayerJob?.cancel()
        remotePlaylistJob?.cancel()
        isClosingPlayer.value = false
        remotePlaylistState.value = RemotePlaylistUiState.Idle
        selectedLocalPlaylistId.value = null
        isPlaylistsVisible.value = false
        webViewController.clearFallbackMode()
        webViewController.pauseWebVideos()
        webViewController.syncNativePlayerActive(true)
        playerMode.value = PlayerDisplayMode.EXPANDED
        playerManager.playQueue(
            playlistId = playlistId,
            playlistName = playlistName,
            items = items,
            startIndex = startIndex,
            shuffle = shuffle,
            isLocalPlaylist = isLocal
        )
    }

    private fun openNativePlayer(preview: InitialVideoPreview) {
        closePlayerJob?.cancel()
        remotePlaylistJob?.cancel()
        isClosingPlayer.value = false
        remotePlaylistState.value = RemotePlaylistUiState.Idle
        isPlaylistsVisible.value = false
        webViewController.clearFallbackMode()
        webViewController.pauseWebVideos()
        webViewController.syncNativePlayerActive(true)
        playerMode.value = PlayerDisplayMode.EXPANDED
        playerManager.playVideo(preview)
    }

    private fun minimizeToMiniPlayer() {
        if (playerMode.value != PlayerDisplayMode.EXPANDED) return
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        playerMode.value = PlayerDisplayMode.MINI
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        webViewController.syncNativePlayerActive(false)
    }

    private fun expandMiniPlayer() {
        if (playerMode.value != PlayerDisplayMode.MINI) return
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        webViewController.clearFallbackMode()
        webViewController.pauseWebVideos()
        webViewController.syncNativePlayerActive(true)
        playerMode.value = PlayerDisplayMode.EXPANDED
    }

    private fun closeNativePlayer() {
        if (playerMode.value == PlayerDisplayMode.HIDDEN || isClosingPlayer.value) return
        closePlayerJob?.cancel()
        if (playerMode.value != PlayerDisplayMode.MINI) {
            playerManager.stopPlayback()
            playerMode.value = PlayerDisplayMode.HIDDEN
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            updateSystemBarsVisibility(immersive = false)
            webViewController.syncNativePlayerActive(false)
            return
        }

        // Pause audio immediately while MiniPlayer slides smoothly out off-screen
        playerManager.pause()
        isClosingPlayer.value = true
        closePlayerJob = lifecycleScope.launch {
            delay(MINI_CLOSE_ANIM_MS)
            playerManager.stopPlayback()
            playerMode.value = PlayerDisplayMode.HIDDEN
            isClosingPlayer.value = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            updateSystemBarsVisibility(immersive = false)
            webViewController.syncNativePlayerActive(false)
        }
    }

    private fun stopNativePlayerForWebView() {
        if (playerMode.value == PlayerDisplayMode.HIDDEN) return
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
    }

    private fun switchToAutoIpBlockWebView(
        videoId: String,
        watchUrl: String,
        diagnostic: String? = null
    ) {
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        webViewController.loadFallbackVideo(
            videoId = videoId,
            watchUrl = watchUrl,
            isAutoIpBlock = true,
            diagnostic = diagnostic
        )
    }

    private fun switchToWebViewFallback(watchUrl: String) {
        val currentId = playerManager.uiState.value.videoId.ifBlank {
            StreamRepository.extractVideoId(watchUrl).orEmpty()
        }
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        if (currentId.isNotBlank()) {
            webViewController.loadFallbackVideo(currentId, watchUrl, isAutoIpBlock = false)
        } else {
            webViewController.syncNativePlayerActive(false)
        }
    }

    private fun openGoogleSignIn() {
        closePlayerJob?.cancel()
        isClosingPlayer.value = false
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        webViewController.openGoogleSignIn()
    }

    companion object {
        private const val MINI_CLOSE_ANIM_MS = 210L
    }

    private fun togglePlayerOrientation() {
        val currentlyLandscape = isLandscape.value ||
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (currentlyLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun handleSystemBack() {
        if (playerMode.value == PlayerDisplayMode.EXPANDED) {
            if (isLandscape.value) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                return
            }
            minimizeToMiniPlayer()
            return
        }
        if (isPlaylistsVisible.value) {
            if (remotePlaylistState.value !is RemotePlaylistUiState.Idle) {
                closePlaylistsLibrary()
                return
            }
            if (selectedLocalPlaylistId.value != null) {
                selectedLocalPlaylistId.value = null
                return
            }
            closePlaylistsLibrary()
            return
        }
        if (webViewController.isSearchActive.value) {
            webViewController.closeSearch()
            return
        }
        if (webViewController.fallbackVideoId.value != null) {
            webViewController.closeFallbackToPreviousPage()
            return
        }
        if (webViewController.isWebViewScrolledDown()) {
            webViewController.scrollToTopSmooth()
            return
        }
        if (webViewController.goBack()) {
            return
        }
        finish()
    }

    private fun enterBackgroundAudioMode() {
        skipAutoPipOnce = true
        playerManager.setBackgroundAudioMode(enabled = true) {
            if (!isDestroyed && !isFinishing) {
                moveTaskToBack(true)
            }
        }
    }

    private fun enterPictureInPicture() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        runCatching {
            enterPictureInPictureMode(params)
        }
    }

    private fun updateSystemBarsVisibility(immersive: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
