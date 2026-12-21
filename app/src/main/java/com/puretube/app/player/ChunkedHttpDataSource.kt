package com.puretube.app.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * Wraps an upstream [HttpDataSource] to split `googlevideo.com` progressive reads into
 * adaptive `&range=start-end` query requests:
 * - Respects small `dataSpec.length` probes (`moov`/`sidx`/`cues`) verbatim (never widens them).
 * - Uses a fast first chunk (`512 KB`) immediately on open/seek for instant first-frame delivery.
 * - Ramps subsequent contiguous chunks up (`4 MB` -> `9.5 MB`) to avoid server throttling.
 */
@OptIn(UnstableApi::class)
class ChunkedHttpDataSource(
    private val upstream: HttpDataSource
) : HttpDataSource {

    private var baseDataSpec: DataSpec? = null
    private var isChunkingActive: Boolean = false
    private var isOpen: Boolean = false
    private var nextChunkPosition: Long = 0L
    private var remainingTotalBytes: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRequestedLen: Long = 0L
    private var currentChunkBytesRead: Long = 0L
    private var chunkIndex: Int = 0
    private var knownTotalResourceLength: Long = C.LENGTH_UNSET.toLong()
    private var consecutiveEarlyEofCount: Int = 0

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        if (isOpen) {
            close()
        }

        if (!isGoogleVideoProgressive(dataSpec)) {
            isChunkingActive = false
            baseDataSpec = dataSpec
            val openedLength = upstream.open(dataSpec)
            isOpen = true
            return openedLength
        }

        isChunkingActive = true
        baseDataSpec = dataSpec
        chunkIndex = 0
        consecutiveEarlyEofCount = 0
        val startPos = dataSpec.position.coerceAtLeast(0L)
        val originalLength = dataSpec.length
        knownTotalResourceLength = parseClenQueryParam(dataSpec.uri)

        if (knownTotalResourceLength > 0L && startPos >= knownTotalResourceLength) {
            remainingTotalBytes = 0L
            currentChunkRequestedLen = 0L
            currentChunkBytesRead = 0L
            nextChunkPosition = startPos
            return 0L
        }

        val effectiveRemaining = computeRemainingLength(
            startPos = startPos,
            requestedLength = originalLength,
            totalLength = knownTotalResourceLength
        )

        val desiredChunkSize = chunkSizeForIndex(chunkIndex)
        val firstChunkLen = if (effectiveRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(effectiveRemaining, desiredChunkSize)
        } else {
            desiredChunkSize
        }

        if (firstChunkLen <= 0L) {
            remainingTotalBytes = 0L
            currentChunkRequestedLen = 0L
            currentChunkBytesRead = 0L
            nextChunkPosition = startPos
            return 0L
        }

        val chunkSpec = buildRangedDataSpec(dataSpec, startPos, firstChunkLen)
        val upstreamLen = openUpstreamWithRetry(chunkSpec)
        isOpen = true
        currentChunkRequestedLen = firstChunkLen
        currentChunkBytesRead = 0L
        nextChunkPosition = startPos

        updateKnownTotalFromHeaders(upstream.responseHeaders)

        // Only trust upstreamLen as the entire resource length when the server responded with
        // HTTP 200 (meaning it ignored range chunking and returned the full stream). Never return
        // a single chunk's length on HTTP 206, which would cause Media3 extractors to emit a
        // premature EOF around minute 3-4.
        remainingTotalBytes = when {
            originalLength != C.LENGTH_UNSET.toLong() -> {
                if (knownTotalResourceLength > 0L) {
                    minOf(originalLength, (knownTotalResourceLength - startPos).coerceAtLeast(0L))
                } else {
                    originalLength
                }
            }
            knownTotalResourceLength > 0L -> (knownTotalResourceLength - startPos).coerceAtLeast(0L)
            upstream.responseCode == HTTP_OK && upstreamLen != C.LENGTH_UNSET.toLong() -> upstreamLen
            else -> C.LENGTH_UNSET.toLong()
        }
        return remainingTotalBytes
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!isChunkingActive) {
            return upstream.read(buffer, offset, length)
        }
        if (remainingTotalBytes == 0L || !isOpen) {
            return C.RESULT_END_OF_INPUT
        }

        while (true) {
            val cappedLength = if (remainingTotalBytes != C.LENGTH_UNSET.toLong()) {
                minOf(length.toLong(), remainingTotalBytes).toInt()
            } else {
                length
            }
            if (cappedLength <= 0) {
                return C.RESULT_END_OF_INPUT
            }

            val bytesRead = upstream.read(buffer, offset, cappedLength)
            if (bytesRead != C.RESULT_END_OF_INPUT) {
                consecutiveEarlyEofCount = 0
                currentChunkBytesRead += bytesRead
                nextChunkPosition += bytesRead
                if (remainingTotalBytes != C.LENGTH_UNSET.toLong()) {
                    remainingTotalBytes = (remainingTotalBytes - bytesRead).coerceAtLeast(0L)
                }
                return bytesRead
            }

            if (remainingTotalBytes == 0L) {
                return C.RESULT_END_OF_INPUT
            }
            if (knownTotalResourceLength > 0L && nextChunkPosition >= knownTotalResourceLength) {
                remainingTotalBytes = 0L
                return C.RESULT_END_OF_INPUT
            }

            // If the server closed the current chunk early before delivering `currentChunkRequestedLen`
            // (and we have NOT reached totalLength), seamlessly reopen the next chunk from
            // `nextChunkPosition` instead of returning a premature EOF to ExoPlayer.
            if (currentChunkBytesRead < currentChunkRequestedLen) {
                if (currentChunkBytesRead == 0L) {
                    consecutiveEarlyEofCount++
                    if (consecutiveEarlyEofCount > MAX_EARLY_EOF_RETRIES) {
                        remainingTotalBytes = 0L
                        return C.RESULT_END_OF_INPUT
                    }
                } else {
                    consecutiveEarlyEofCount = 0
                }
            } else {
                consecutiveEarlyEofCount = 0
            }

            if (!openNextChunk()) {
                return C.RESULT_END_OF_INPUT
            }
        }
    }

    private fun openNextChunk(): Boolean {
        val template = baseDataSpec ?: return false
        chunkIndex++
        val targetChunkSize = chunkSizeForIndex(chunkIndex)

        val remainingByTotal = if (knownTotalResourceLength > 0L) {
            (knownTotalResourceLength - nextChunkPosition).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }

        val effectiveRemaining = when {
            remainingTotalBytes != C.LENGTH_UNSET.toLong() && remainingByTotal != C.LENGTH_UNSET.toLong() ->
                minOf(remainingTotalBytes, remainingByTotal)
            remainingTotalBytes != C.LENGTH_UNSET.toLong() -> remainingTotalBytes
            remainingByTotal != C.LENGTH_UNSET.toLong() -> remainingByTotal
            else -> C.LENGTH_UNSET.toLong()
        }

        val nextLen = if (effectiveRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(effectiveRemaining, targetChunkSize)
        } else {
            targetChunkSize
        }
        if (nextLen <= 0L) {
            remainingTotalBytes = 0L
            return false
        }

        closeUpstreamSafely()
        val nextSpec = buildRangedDataSpec(template, nextChunkPosition, nextLen)

        return try {
            val upstreamLen = openUpstreamWithRetry(nextSpec)
            isOpen = true
            currentChunkRequestedLen = nextLen
            currentChunkBytesRead = 0L
            val learnedNewTotal = updateKnownTotalFromHeaders(upstream.responseHeaders)
            if (learnedNewTotal && template.length == C.LENGTH_UNSET.toLong() && knownTotalResourceLength > 0L) {
                remainingTotalBytes = (knownTotalResourceLength - nextChunkPosition).coerceAtLeast(0L)
            }
            if (upstreamLen == 0L) {
                remainingTotalBytes = 0L
                false
            } else {
                true
            }
        } catch (invalidCode: HttpDataSource.InvalidResponseCodeException) {
            if (invalidCode.responseCode == HTTP_RANGE_NOT_SATISFIABLE) {
                remainingTotalBytes = 0L
                false
            } else {
                throw invalidCode
            }
        }
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    private fun openUpstreamWithRetry(spec: DataSpec): Long {
        var attempt = 0
        while (true) {
            try {
                return upstream.open(spec)
            } catch (invalidCode: HttpDataSource.InvalidResponseCodeException) {
                // HTTP status errors (403/410/416) must surface immediately so PlayerManager can
                // refresh the stream URL or treat 416 as EOF cleanly.
                throw invalidCode
            } catch (error: HttpDataSource.HttpDataSourceException) {
                val isTransient = isTransientChunkError(error)
                if (!isTransient || attempt >= CHUNK_RETRY_DELAYS_MS.size || Thread.currentThread().isInterrupted) {
                    throw error
                }
                closeUpstreamSafely()
                val delayMs = CHUNK_RETRY_DELAYS_MS[attempt]
                attempt++
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw error
                }
            }
        }
    }

    private fun isTransientChunkError(error: Throwable): Boolean {
        var cursor: Throwable? = error
        var depth = 0
        while (cursor != null && depth < 5) {
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return false
            }
            if (cursor is SocketTimeoutException ||
                cursor is java.io.EOFException ||
                (cursor is IOException && cursor !is InterruptedIOException)
            ) {
                return true
            }
            cursor = cursor.cause
            depth++
        }
        return false
    }

    private fun updateKnownTotalFromHeaders(headers: Map<String, List<String>>): Boolean {
        if (knownTotalResourceLength > 0L) return false
        val contentRangeTotal = parseContentRangeTotal(headers)
        if (contentRangeTotal > 0L) {
            knownTotalResourceLength = contentRangeTotal
            return true
        }
        return false
    }

    private fun buildRangedDataSpec(
        template: DataSpec,
        startPos: Long,
        chunkLen: Long
    ): DataSpec {
        val endInclusive = startPos + chunkLen - 1L
        val rangedUri = withRangeQueryParam(template.uri, startPos, endInclusive)
        val filteredHeaders = if (template.httpRequestHeaders.keys.any {
                it.equals("Range", ignoreCase = true)
            }
        ) {
            template.httpRequestHeaders.filterKeys { !it.equals("Range", ignoreCase = true) }
        } else {
            template.httpRequestHeaders
        }

        // Setting position=0 and length=UNSET prevents OkHttpDataSource from sending a duplicate
        // HTTP Range header alongside YouTube's faster `&range=start-end` query parameter.
        return template.buildUpon()
            .setUri(rangedUri)
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .setHttpRequestHeaders(filteredHeaders)
            .build()
    }

    private fun closeUpstreamSafely() {
        if (isOpen) {
            isOpen = false
            try {
                upstream.close()
            } catch (_: IOException) {
                // Ignored when cycling seamlessly to the next chunk
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseDataSpec?.uri

    override fun getResponseCode(): Int = upstream.responseCode

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun setRequestProperty(name: String, value: String) {
        upstream.setRequestProperty(name, value)
    }

    override fun clearRequestProperty(name: String) {
        upstream.clearRequestProperty(name)
    }

    override fun clearAllRequestProperties() {
        upstream.clearAllRequestProperties()
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun close() {
        baseDataSpec = null
        isChunkingActive = false
        remainingTotalBytes = C.LENGTH_UNSET.toLong()
        knownTotalResourceLength = C.LENGTH_UNSET.toLong()
        currentChunkRequestedLen = 0L
        currentChunkBytesRead = 0L
        nextChunkPosition = 0L
        chunkIndex = 0
        consecutiveEarlyEofCount = 0
        if (isOpen) {
            isOpen = false
            upstream.close()
        }
    }

    class Factory(
        private val upstreamFactory: HttpDataSource.Factory
    ) : HttpDataSource.Factory {
        override fun createDataSource(): HttpDataSource {
            return ChunkedHttpDataSource(upstreamFactory.createDataSource())
        }

        override fun setDefaultRequestProperties(
            defaultRequestProperties: Map<String, String>
        ): HttpDataSource.Factory {
            upstreamFactory.setDefaultRequestProperties(defaultRequestProperties)
            return this
        }
    }

    companion object {
        const val FIRST_CHUNK_BYTES = 512L * 1024L
        const val SECOND_CHUNK_BYTES = 4L * 1024L * 1024L
        const val CHUNK_SIZE_BYTES = 9_500_000L
        private const val HTTP_OK = 200
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val MAX_EARLY_EOF_RETRIES = 2
        private val CHUNK_RETRY_DELAYS_MS = longArrayOf(250L, 600L)

        private fun chunkSizeForIndex(index: Int): Long = when (index) {
            0 -> FIRST_CHUNK_BYTES
            1 -> SECOND_CHUNK_BYTES
            else -> CHUNK_SIZE_BYTES
        }

        private fun isGoogleVideoProgressive(dataSpec: DataSpec): Boolean {
            if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) return false
            val uri = dataSpec.uri
            val host = uri.host?.lowercase().orEmpty()
            if (!host.contains("googlevideo.com")) return false
            val uriText = uri.toString().lowercase()
            if (uriText.contains(".m3u8") || uriText.contains("/hls_")) return false
            // Never rewrite URLs that already carry a signed query `range=` or `pot=` parameter
            if (EXISTING_RANGE_PARAM_REGEX.containsMatchIn(uriText)) return false
            if (EXISTING_POT_PARAM_REGEX.containsMatchIn(uriText)) return false
            return true
        }

        private val EXISTING_RANGE_PARAM_REGEX = Regex("(?:[?&]|%3f|%26)range(?:=|%3d)")
        private val EXISTING_POT_PARAM_REGEX = Regex("(?:[?&]|%3f|%26)pot(?:=|%3d)")

        private fun computeRemainingLength(
            startPos: Long,
            requestedLength: Long,
            totalLength: Long
        ): Long = when {
            requestedLength != C.LENGTH_UNSET.toLong() && totalLength > 0L ->
                minOf(requestedLength, (totalLength - startPos).coerceAtLeast(0L))
            requestedLength != C.LENGTH_UNSET.toLong() -> requestedLength
            totalLength > 0L -> (totalLength - startPos).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        private fun parseClenQueryParam(uri: Uri): Long {
            val clen = runCatching { uri.getQueryParameter("clen") }.getOrNull()
            return clen?.toLongOrNull()?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
        }

        /**
         * Replaces or appends `range=start-end` using raw string manipulation so signed
         * YouTube query parameters (`sig`, `lsig`, `sparams`, etc.) are never re-encoded.
         */
        private fun withRangeQueryParam(
            uri: Uri,
            startInclusive: Long,
            endInclusive: Long
        ): Uri {
            val raw = uri.toString()
            val fragmentIdx = raw.indexOf('#')
            val withoutFragment = if (fragmentIdx >= 0) raw.substring(0, fragmentIdx) else raw
            val fragment = if (fragmentIdx >= 0) raw.substring(fragmentIdx) else ""

            val queryIdx = withoutFragment.indexOf('?')
            val rangePair = "range=$startInclusive-$endInclusive"
            if (queryIdx < 0) {
                return "$withoutFragment?$rangePair$fragment".toUri()
            }

            val basePart = withoutFragment.substring(0, queryIdx)
            val queryPart = withoutFragment.substring(queryIdx + 1)
            val preservedParams = queryPart
                .split('&')
                .filter { it.isNotEmpty() && !it.startsWith("range=") }
            val nextQuery = if (preservedParams.isEmpty()) {
                rangePair
            } else {
                preservedParams.joinToString("&") + "&$rangePair"
            }
            return "$basePart?$nextQuery$fragment".toUri()
        }

        private fun parseContentRangeTotal(headers: Map<String, List<String>>): Long {
            val headerValue = headers.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?.trim()
                ?: return C.LENGTH_UNSET.toLong()

            val slashIdx = headerValue.lastIndexOf('/')
            if (slashIdx <= 0 || slashIdx >= headerValue.length - 1) {
                return C.LENGTH_UNSET.toLong()
            }
            val totalPart = headerValue.substring(slashIdx + 1).trim()
            if (totalPart == "*") return C.LENGTH_UNSET.toLong()
            return totalPart.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
        }
    }
}
