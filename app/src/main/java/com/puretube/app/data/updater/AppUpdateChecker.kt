package com.puretube.app.data.updater

import com.puretube.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Metadata parsed from GitHub Releases' `/releases/latest` endpoint.
 */
data class AppReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val body: String,
    val downloadUrl: String,
    val htmlUrl: String
)

/**
 * Result of checking GitHub Releases for a newer PureTube version.
 */
sealed interface UpdateCheckResult {
    data object Idle : UpdateCheckResult
    data object Checking : UpdateCheckResult
    data class UpToDate(val currentTag: String) : UpdateCheckResult
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Queries GitHub's public Releases API on [Dispatchers.IO] with short timeouts (~8s)
 * and compares semantic `major.minor.patch` versions against [BuildConfig.VERSION_NAME].
 */
class AppUpdateChecker(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val client: OkHttpClient = defaultClient()
) {
    suspend fun checkForUpdate(
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "NeyakoYT-Android/$currentVersionName")
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error(
                        "Không thể kiểm tra cập nhật (HTTP ${response.code})."
                    )
                }

                val payload = response.body.string()
                if (payload.isBlank()) {
                    return@withContext UpdateCheckResult.Error("Phản hồi cập nhật trống.")
                }

                val release = parseReleaseJson(payload)
                if (release.tagName.isBlank()) {
                    return@withContext UpdateCheckResult.Error("Không đọc được phiên bản phát hành.")
                }

                if (isRemoteVersionNewer(release.tagName, currentVersionName)) {
                    UpdateCheckResult.UpdateAvailable(release)
                } else {
                    UpdateCheckResult.UpToDate("v${normalizeVersion(currentVersionName)}")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            UpdateCheckResult.Error("Không thể kết nối GitHub. Vui lòng kiểm tra mạng.")
        } catch (_: Throwable) {
            UpdateCheckResult.Error("Đã xảy ra lỗi khi kiểm tra cập nhật.")
        }
    }

    private fun parseReleaseJson(rawJson: String): AppReleaseInfo {
        val json = JSONObject(rawJson)
        val tagName = json.optString("tag_name").trim()
        val releaseName = json.optString("name").trim().ifBlank { tagName }
        val body = json.optString("body").trim()
        val htmlUrl = json.optString("html_url").trim().ifBlank { RELEASES_FALLBACK_URL }

        var apkDownloadUrl = ""
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name").trim().lowercase()
                val url = asset.optString("browser_download_url").trim()
                if (url.isNotBlank() && (assetName.endsWith(".apk") || url.lowercase().endsWith(".apk"))) {
                    apkDownloadUrl = url
                    break
                }
            }
        }

        return AppReleaseInfo(
            tagName = tagName,
            releaseName = releaseName,
            body = body,
            downloadUrl = apkDownloadUrl.ifBlank { htmlUrl },
            htmlUrl = htmlUrl
        )
    }

    companion object {
        private const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/Thinhalex1211/PureTube/releases/latest"
        private const val RELEASES_FALLBACK_URL =
            "https://github.com/Thinhalex1211/PureTube/releases/latest"
        private const val REQUEST_TIMEOUT_SECONDS = 8L

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun normalizeVersion(raw: String): String {
            return raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
                .trim()
        }

        internal fun isRemoteVersionNewer(remoteTag: String, currentVersion: String): Boolean {
            val remoteParts = parseVersionParts(remoteTag)
            val currentParts = parseVersionParts(currentVersion)
            val count = maxOf(remoteParts.size, currentParts.size)
            for (i in 0 until count) {
                val r = remoteParts.getOrElse(i) { 0 }
                val c = currentParts.getOrElse(i) { 0 }
                if (r != c) return r > c
            }
            return false
        }

        private fun parseVersionParts(raw: String): List<Int> {
            return normalizeVersion(raw)
                .split('.')
                .map { segment -> segment.filter { it.isDigit() }.toIntOrNull() ?: 0 }
        }
    }
}
