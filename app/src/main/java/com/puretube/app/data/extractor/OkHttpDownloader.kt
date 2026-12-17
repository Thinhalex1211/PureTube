package com.puretube.app.data.extractor

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * OkHttp3-backed [Downloader] implementation for NewPipeExtractor.
 *
 * Handles headers, request bodies, redirects, HTTP 429 ReCaptcha detection, and timeouts
 * cleanly without introducing third-party logging or tracking libraries.
 */
class OkHttpDownloader(
    private val client: OkHttpClient = defaultClient()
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
        private const val DEFAULT_TIMEOUT_SECONDS = 30L
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

        private val METHODS_REQUIRING_BODY = setOf(
            "POST",
            "PUT",
            "PATCH",
            "PROPPATCH",
            "REPORT"
        )

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
