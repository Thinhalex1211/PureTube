package com.puretube.app

import android.app.Application
import com.puretube.app.data.extractor.CommentsRepository
import com.puretube.app.data.extractor.OkHttpDownloader
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.playlist.PlaylistRepository
import com.puretube.app.data.updater.AppUpdateChecker
import org.schabi.newpipe.extractor.NewPipe

/**
 * Application entry point responsible for initializing NewPipeExtractor once per process
 * and providing shared repository instances.
 */
class PureTubeApp : Application() {

    val streamRepository: StreamRepository by lazy { StreamRepository() }
    val commentsRepository: CommentsRepository by lazy { CommentsRepository() }
    val playlistRepository: PlaylistRepository by lazy { PlaylistRepository(this) }
    val updateChecker: AppUpdateChecker by lazy { AppUpdateChecker() }

    @Volatile
    var hasCompletedColdSplash: Boolean = false

    override fun onCreate() {
        super.onCreate()
        NewPipe.init(OkHttpDownloader())
    }
}
