package com.puretube.app.data.extractor

import android.util.Log
import android.webkit.CookieManager
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide HTTP/2 [OkHttpClient] singleton used by both NewPipe extraction
 * and Media3 streaming so DNS, TLS sessions, and pooled connections are reused immediately.
 */
object PureTubeHttpClient {
    private const val MAX_IDLE_CONNECTIONS = 12
    private const val KEEP_ALIVE_MINUTES = 5L
    private const val CONNECT_TIMEOUT_SECONDS = 15L
    private const val READ_TIMEOUT_SECONDS = 20L
    private const val WRITE_TIMEOUT_SECONDS = 20L

    val instance: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(
                ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES)
            )
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/**
 * Scoped Google/YouTube authentication headers applied strictly inside a `ThreadLocal`
 * block during Tier-2 `LOGIN_REQUIRED` fallback calls.
 */
data class YouTubeAuthContext(
    val cookieHeader: String,
    val sapisid: String,
    val origin: String = YouTubeAuthHelper.YOUTUBE_ORIGIN,
    val authorizationHeader: String
)

/**
 * Response returned from Chromium `fetch('/youtubei/v1/player')` inside `YouTubeWebView`.
 */
data class WebViewInnerTubeResult(
    val ok: Boolean,
    val clientName: String = "",
    val origin: String? = null,
    val playerJson: String? = null,
    val diagnostic: String = "",
    val userAgent: String? = null
)

/**
 * HTTP header profile matched strictly to the InnerTube client that issued a stream URL.
 */
data class StreamAuthProfile(
    val clientName: String,
    val userAgent: String? = null,
    val origin: String? = null,
    val referer: String? = null,
    val cookieHeader: String? = null,
    val sendCookies: Boolean = false,
    val disableQueryRange: Boolean = false
)

/**
 * Reads the WebView Google session from [CookieManager] without logging or leaking cookies
 * outside YouTube domains (`*.youtube.com` and `youtubei.googleapis.com`).
 */
object YouTubeAuthHelper {
    const val YOUTUBE_ORIGIN = "https://www.youtube.com"
    const val MOBILE_YOUTUBE_URL = "https://m.youtube.com"
    const val GOOGLE_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"

    private val SAPISID_COOKIE_NAMES = listOf(
        "SAPISID",
        "__Secure-3PAPISID",
        "__Secure-1PAPISID"
    )

    fun readYouTubeCookies(): String? {
        return runCatching {
            val manager = CookieManager.getInstance()
            val merged = LinkedHashMap<String, String>()
            fun mergeFrom(raw: String?) {
                if (raw.isNullOrBlank()) return
                raw.split(';').forEach { segment ->
                    val idx = segment.indexOf('=')
                    if (idx > 0) {
                        val key = segment.substring(0, idx).trim()
                        val value = segment.substring(idx + 1).trim()
                        if (key.isNotEmpty() && value.isNotEmpty()) {
                            merged[key] = value
                        }
                    }
                }
            }
            mergeFrom(manager.getCookie(YOUTUBE_ORIGIN))
            mergeFrom(manager.getCookie(MOBILE_YOUTUBE_URL))
            if (merged.isEmpty()) {
                null
            } else {
                merged.entries.joinToString("; ") { (k, v) -> "$k=$v" }
            }
        }.getOrNull()
    }

    fun extractSapisid(cookieHeader: String?): String? {
        if (cookieHeader.isNullOrBlank()) return null
        val cookieMap = HashMap<String, String>()
        cookieHeader.split(';').forEach { segment ->
            val idx = segment.indexOf('=')
            if (idx > 0) {
                val key = segment.substring(0, idx).trim()
                val value = segment.substring(idx + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    cookieMap[key] = value
                }
            }
        }
        return SAPISID_COOKIE_NAMES.firstNotNullOfOrNull { cookieMap[it] }
    }

    fun isGoogleLoggedIn(): Boolean {
        return extractSapisid(readYouTubeCookies()) != null
    }

    fun createAuthContext(origin: String = YOUTUBE_ORIGIN): YouTubeAuthContext? {
        val cookieHeader = readYouTubeCookies() ?: return null
        val sapisid = extractSapisid(cookieHeader) ?: return null
        return YouTubeAuthContext(
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            origin = origin,
            authorizationHeader = buildSapisidHash(sapisid, origin)
        )
    }

    fun buildSapisidHash(sapisid: String, origin: String = YOUTUBE_ORIGIN): String {
        val timestampSeconds = System.currentTimeMillis() / 1_000L
        val payload = "$timestampSeconds $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(payload.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
        return "SAPISIDHASH ${timestampSeconds}_$hex"
    }

    fun isAllowedAuthHost(rawUrl: String): Boolean {
        val host = rawUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtubei.googleapis.com"
    }

    private const val HEX_CHARS = "0123456789abcdef"
}

/**
 * OkHttp3-backed [Downloader] implementation for NewPipeExtractor.
 *
 * Anonymous by default with zero stray cookies. During Tier-2 fallback for `LOGIN_REQUIRED`,
 * [withAuthContext] attaches WebView session cookies and `SAPISIDHASH` exclusively to
 * YouTube domains on the calling thread, restoring the previous state in `finally`.
 */
class OkHttpDownloader(
    private val client: OkHttpClient = PureTubeHttpClient.instance
) : Downloader() {

    private val authContextHolder = ThreadLocal<YouTubeAuthContext?>()

    fun <T> withAuthContext(authContext: YouTubeAuthContext, block: () -> T): T {
        val previous = authContextHolder.get()
        authContextHolder.set(authContext)
        return try {
            block()
        } finally {
            if (previous != null) {
                authContextHolder.set(previous)
            } else {
                authContextHolder.remove()
            }
        }
    }

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val method = request.httpMethod().uppercase()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val contentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.toMediaTypeOrNull()

        val requestBody: RequestBody? = when {
            dataToSend != null -> dataToSend.toRequestBody(contentType)
            method in METHODS_REQUIRING_BODY -> RequestBody.EMPTY
            else -> null
        }

        val hasExplicitUserAgent = headers.keys.any { it.equals("User-Agent", ignoreCase = true) }
        val okRequestBuilder = okhttp3.Request.Builder()
            .url(url)
            .method(method, requestBody)

        if (!hasExplicitUserAgent) {
            okRequestBuilder.header("User-Agent", DEFAULT_USER_AGENT)
        }

        val authContext = authContextHolder.get()
        val attachAuth = authContext != null && YouTubeAuthHelper.isAllowedAuthHost(url)

        headers.forEach { (headerName, headerValues) ->
            // Drop stale anonymous cookie headers when authenticated Tier-2 supplies the real session
            if (attachAuth && (
                    headerName.equals("Cookie", ignoreCase = true) ||
                        headerName.equals("Authorization", ignoreCase = true) ||
                        headerName.equals("Origin", ignoreCase = true) ||
                        headerName.equals("X-Origin", ignoreCase = true)
                    )
            ) {
                return@forEach
            }
            okRequestBuilder.removeHeader(headerName)
            headerValues.forEach { value ->
                okRequestBuilder.addHeader(headerName, value)
            }
        }

        if (attachAuth) {
            okRequestBuilder
                .header("Cookie", authContext.cookieHeader)
                .header("Origin", authContext.origin)
                .header("X-Origin", authContext.origin)
                .header("Authorization", authContext.authorizationHeader)
        }

        client.newCall(okRequestBuilder.build()).execute().use { response ->
            if (response.code == HTTP_TOO_MANY_REQUESTS) {
                Log.w(TAG, "HTTP 429 received from ${response.request.url.host}")
                throw ReCaptchaException("reCaptcha Challenge requested (HTTP 429)", url)
            }
            if (response.code == HTTP_FORBIDDEN) {
                Log.w(TAG, "HTTP 403 received from ${response.request.url.host}")
            }

            val responseBody = response.body.string()
            val latestUrl = response.request.url.toString()

            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                responseBody,
                latestUrl
            )
        }
    }

    companion object {
        private const val TAG = "PureTubePerf"
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

        private val METHODS_REQUIRING_BODY = setOf(
            "POST",
            "PUT",
            "PATCH",
            "PROPPATCH",
            "REPORT"
        )
    }
}
