package com.puretube.app

import android.app.Application
import com.puretube.app.data.adblock.PureTubePreferences
import com.puretube.app.data.extractor.CommentsRepository
import com.puretube.app.data.extractor.OkHttpDownloader
import com.puretube.app.data.extractor.PoTokenManager
import com.puretube.app.data.extractor.PureTubeHttpClient
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.extractor.WatchHistoryTracker
import com.puretube.app.data.playlist.PlaylistRepository
import com.puretube.app.data.updater.AppUpdateChecker
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import java.util.Locale

/**
 * Application entry point responsible for initializing NewPipeExtractor once per process
 * and providing shared repository instances without firing anonymous background probes.
 */
class PureTubeApp : Application() {

    val preferences: PureTubePreferences by lazy { PureTubePreferences(this) }
    val okHttpDownloader: OkHttpDownloader by lazy { OkHttpDownloader(PureTubeHttpClient.instance) }
    val streamRepository: StreamRepository by lazy {
        StreamRepository(
            downloader = okHttpDownloader,
            useAuthForIpBlockProvider = { preferences.useAuthForIpBlock.value },
            userAgentProvider = { webViewUserAgent },
            poTokenMinter = { videoId ->
                PoTokenManager.mintPoTokenIfNeeded(applicationContext, videoId)
            }
        )
    }
    val commentsRepository: CommentsRepository by lazy { CommentsRepository() }
    val watchHistoryTracker: WatchHistoryTracker by lazy {
        WatchHistoryTracker(
            streamRepository = streamRepository,
            isEnabledProvider = { preferences.saveWatchHistory.value },
            userAgentProvider = { webViewUserAgent }
        )
    }
    val playlistRepository: PlaylistRepository by lazy { PlaylistRepository(this) }
    val updateChecker: AppUpdateChecker by lazy { AppUpdateChecker() }

    @Volatile
    var hasCompletedColdSplash: Boolean = false

    @Volatile
    var webViewUserAgent: String? = null

    override fun onCreate() {
        super.onCreate()
        val systemLocale = Locale.getDefault()
        val countryCode = systemLocale.country.takeIf { it.length == 2 } ?: DEFAULT_COUNTRY_CODE
        val localization = Localization.fromLocale(systemLocale)
        NewPipe.init(
            okHttpDownloader,
            localization,
            ContentCountry(countryCode)
        )
        // Register read-only RAM PoTokenProvider for forward compatibility with NewPipeExtractor.
        YoutubeStreamExtractor.setPoTokenProvider(PoTokenManager.createNewPipePoTokenProvider())
    }

    companion object {
        private const val DEFAULT_COUNTRY_CODE = "VN"
    }
}
