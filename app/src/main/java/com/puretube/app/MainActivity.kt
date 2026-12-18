package com.puretube.app

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.puretube.app.data.adblock.PureTubePreferences
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.player.PlayerManager
import com.puretube.app.ui.browser.YouTubeBrowserScreen
import com.puretube.app.ui.browser.YouTubeWebViewController
import com.puretube.app.ui.player.MINI_PLAYER_TOTAL_HEIGHT
import com.puretube.app.ui.player.NativePlayerScreen
import com.puretube.app.ui.player.PlayerDisplayMode
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Single-activity host uniting PureTube's ad-filtered [YouTubeBrowserScreen]
 * and Media3 [NativePlayerScreen], managing `HIDDEN / EXPANDED / MINI` player states,
 * PiP, orientation, immersive mode, and smart Back navigation.
 */
class MainActivity : ComponentActivity() {

    private lateinit var preferences: PureTubePreferences
    private lateinit var playerManager: PlayerManager
    private lateinit var webViewController: YouTubeWebViewController

    private val playerMode = MutableStateFlow(PlayerDisplayMode.HIDDEN)
    private val isInPipMode = MutableStateFlow(false)
    private val isLandscape = MutableStateFlow(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Playback proceeds regardless; permission only controls notification visibility */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as PureTubeApp
        preferences = PureTubePreferences(applicationContext)
        playerManager = PlayerManager(
            context = applicationContext,
            streamRepository = app.streamRepository,
            commentsRepository = app.commentsRepository
        )
        playerManager.connect()

        webViewController = YouTubeWebViewController(
            onOpenNativePlayer = { videoId, _ ->
                openNativePlayer(videoId)
            },
            onWebViewPlaybackActivated = {
                stopNativePlayerForWebView()
            }
        )

        isLandscape.value =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        requestNotificationPermissionIfNeeded()

        setContent {
            val mode by playerMode.collectAsStateWithLifecycle()
            val pipMode by isInPipMode.collectAsStateWithLifecycle()
            val landscape by isLandscape.collectAsStateWithLifecycle()
            val hideShorts by preferences.hideShorts.collectAsStateWithLifecycle()
            val defaultWebViewPlayback by preferences.defaultWebViewPlayback.collectAsStateWithLifecycle()

            val isExpandedActive = mode == PlayerDisplayMode.EXPANDED
            val isMiniDocked = mode == PlayerDisplayMode.MINI && !pipMode

            LaunchedEffect(isExpandedActive, landscape, pipMode) {
                updateSystemBarsVisibility(
                    immersive = isExpandedActive && landscape && !pipMode
                )
            }

            BackHandler(enabled = true) {
                handleSystemBack()
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFF3B30),
                    background = Color(0xFF0F0F13),
                    surface = Color(0xFF121216)
                )
            ) {
                Surface(
                    color = Color(0xFF0F0F13),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            YouTubeBrowserScreen(
                                controller = webViewController,
                                hideShorts = hideShorts,
                                defaultWebViewPlayback = defaultWebViewPlayback,
                                isObscuredByPlayer = isExpandedActive || pipMode,
                                hasMiniPlayerDocked = isMiniDocked,
                                onToggleHideShorts = preferences::setHideShorts,
                                onToggleDefaultWebViewPlayback = preferences::setDefaultWebViewPlayback,
                                onReturnToNativePlayer = { videoId ->
                                    openNativePlayer(videoId)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            )

                            if (isMiniDocked) {
                                Spacer(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .navigationBarsPadding()
                                        .height(MINI_PLAYER_TOTAL_HEIGHT)
                                )
                            }
                        }

                        if (mode != PlayerDisplayMode.HIDDEN) {
                            NativePlayerScreen(
                                playerManager = playerManager,
                                displayMode = mode,
                                isInPipMode = pipMode,
                                isLandscape = landscape,
                                onMinimizeToMini = ::minimizeToMiniPlayer,
                                onExpandFromMini = ::expandMiniPlayer,
                                onClosePlayer = ::closeNativePlayer,
                                onEnterPip = ::enterPictureInPicture,
                                onToggleOrientation = ::togglePlayerOrientation,
                                onOpenWebViewFallback = ::switchToWebViewFallback
                            )
                        }
                    }
                }
            }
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
        val state = playerManager.uiState.value
        if (playerMode.value != PlayerDisplayMode.HIDDEN && (state.isPlaying || state.isBuffering)) {
            enterPictureInPicture()
        }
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
        if (!isChangingConfigurations) {
            playerManager.release()
            webViewController.destroy()
        }
        super.onDestroy()
    }

    private fun openNativePlayer(videoIdOrUrl: String) {
        webViewController.clearFallbackMode()
        webViewController.pauseWebVideos()
        webViewController.syncNativePlayerActive(true)
        playerMode.value = PlayerDisplayMode.EXPANDED
        playerManager.playVideo(videoIdOrUrl)
    }

    private fun minimizeToMiniPlayer() {
        if (playerMode.value != PlayerDisplayMode.EXPANDED) return
        playerMode.value = PlayerDisplayMode.MINI
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        webViewController.syncNativePlayerActive(false)
    }

    private fun expandMiniPlayer() {
        if (playerMode.value != PlayerDisplayMode.MINI) return
        webViewController.clearFallbackMode()
        webViewController.pauseWebVideos()
        webViewController.syncNativePlayerActive(true)
        playerMode.value = PlayerDisplayMode.EXPANDED
    }

    private fun closeNativePlayer() {
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        webViewController.syncNativePlayerActive(false)
    }

    private fun stopNativePlayerForWebView() {
        if (playerMode.value == PlayerDisplayMode.HIDDEN) return
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
    }

    private fun switchToWebViewFallback(watchUrl: String) {
        val currentId = playerManager.uiState.value.videoId.ifBlank {
            StreamRepository.extractVideoId(watchUrl).orEmpty()
        }
        playerManager.stopPlayback()
        playerMode.value = PlayerDisplayMode.HIDDEN
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBarsVisibility(immersive = false)
        if (currentId.isNotBlank()) {
            webViewController.loadFallbackVideo(currentId, watchUrl)
        } else {
            webViewController.syncNativePlayerActive(false)
        }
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
        if (webViewController.goBack()) {
            return
        }
        finish()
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
