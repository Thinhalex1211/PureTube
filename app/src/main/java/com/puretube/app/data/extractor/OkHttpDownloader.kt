package com.puretube.app.data.extractor

import okhttp3.ConnectionPool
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
 * OkHttp3-backed [Downloader] implementation for NewPipeExtractor.
 *
 * Handles headers, request bodies, redirects, HTTP 429 ReCaptcha detection, and timeouts
 * cleanly without introducing third-party logging or tracking libraries.
 */
class OkHttpDownloader(
    private val client: OkHttpClient = PureTubeHttpClient.instance
) : Downloader() {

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

        val okRequestBuilder = okhttp3.Request.Builder()
            .url(url)
            .method(method, requestBody)
            .header("User-Agent", DEFAULT_USER_AGENT)

        headers.forEach { (headerName, headerValues) ->
            okRequestBuilder.removeHeader(headerName)
            headerValues.forEach { value ->
                okRequestBuilder.addHeader(headerName, value)
            }
        }

        client.newCall(okRequestBuilder.build()).execute().use { response ->
            if (response.code == HTTP_TOO_MANY_REQUESTS) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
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
