package com.puretube.app

import android.app.Application
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.puretube.app.data.extractor.CommentsRepository
import com.puretube.app.data.extractor.OkHttpDownloader
import com.puretube.app.data.extractor.PureTubeHttpClient
import com.puretube.app.data.extractor.StreamRepository
import com.puretube.app.data.playlist.PlaylistRepository
import com.puretube.app.data.updater.AppUpdateChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager

/**
 * Application entry point responsible for initializing NewPipeExtractor once per process,
 * providing shared repository instances, and running low-priority post-launch warm-up.
 */
class PureTubeApp : Application() {

    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val streamRepository: StreamRepository by lazy { StreamRepository() }
    val commentsRepository: CommentsRepository by lazy { CommentsRepository() }
    val playlistRepository: PlaylistRepository by lazy { PlaylistRepository(this) }
    val updateChecker: AppUpdateChecker by lazy { AppUpdateChecker() }

    @Volatile
    var hasCompletedColdSplash: Boolean = false

    override fun onCreate() {
        super.onCreate()
        NewPipe.init(OkHttpDownloader(PureTubeHttpClient.instance))
        scheduleStartupWarmup()
    }

    private fun scheduleStartupWarmup() {
        warmupScope.launch {
            delay(WARMUP_START_DELAY_MS)
            runCatching {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            }
            val startedAtMs = SystemClock.elapsedRealtime()
            coroutineScope {
                val httpJobs = WARMUP_URLS.map { url ->
                    async { warmConnection(url) }
                }
                val jsJob = async { warmJsPlayerDecoder() }
                httpJobs.awaitAll()
                jsJob.await()
            }
            Log.d(
                PERF_TAG,
                "Startup warm-up finished in ${SystemClock.elapsedRealtime() - startedAtMs}ms"
            )
        }
    }

    private fun warmConnection(url: String) {
        try {
            val req = Request.Builder()
                .url(url)
                .head()
                .build()
            PureTubeHttpClient.instance.newCall(req).execute().use { /* DNS + TLS + HTTP/2 warm-up */ }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Best-effort warm-up only; failures are ignored silently
        }
    }

    private fun warmJsPlayerDecoder() {
        try {
            YoutubeJavaScriptPlayerManager.getSignatureTimestamp(WARMUP_VIDEO_ID)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Best-effort warm-up only; extraction handles cold initialization if offline
        }
    }

    companion object {
        private const val PERF_TAG = "PureTubePerf"
        private const val WARMUP_START_DELAY_MS = 1_200L
        private const val WARMUP_VIDEO_ID = "jNQXAC9IVRw"
        private val WARMUP_URLS = listOf(
            "https://www.youtube.com",
            "https://youtubei.googleapis.com"
        )
    }
}
