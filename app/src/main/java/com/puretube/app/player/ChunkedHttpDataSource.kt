package com.puretube.app.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Wraps an upstream [HttpDataSource] to split long progressive `googlevideo.com` requests
 * into `~9.5 MB` HTTP range chunks (`9_500_000L` bytes), bypassing server-side bandwidth
 * throttling while preserving instant seeking and seamless contiguous reads.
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

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        if (isOpen) {
            close()
        }

        if (!shouldChunk(dataSpec)) {
            isChunkingActive = false
            baseDataSpec = dataSpec
            val openedLength = upstream.open(dataSpec)
            isOpen = true
            return openedLength
        }

        isChunkingActive = true
        baseDataSpec = dataSpec
        val startPos = dataSpec.position.coerceAtLeast(0L)
        val originalLength = dataSpec.length
        val firstChunkLen = if (originalLength != C.LENGTH_UNSET.toLong()) {
            minOf(originalLength, CHUNK_SIZE_BYTES)
        } else {
            CHUNK_SIZE_BYTES
        }

        val chunkSpec = dataSpec.buildUpon()
            .setPosition(startPos)
            .setLength(firstChunkLen)
            .build()

        val upstreamLen = upstream.open(chunkSpec)
        isOpen = true
        currentChunkRequestedLen = firstChunkLen
        currentChunkBytesRead = 0L
        nextChunkPosition = startPos

        val totalResourceLength = parseContentRangeTotal(upstream.responseHeaders)
        remainingTotalBytes = when {
            originalLength != C.LENGTH_UNSET.toLong() -> {
                if (totalResourceLength > 0L) {
                    minOf(originalLength, (totalResourceLength - startPos).coerceAtLeast(0L))
                } else {
                    originalLength
                }
            }
            totalResourceLength > 0L -> (totalResourceLength - startPos).coerceAtLeast(0L)
            upstreamLen != C.LENGTH_UNSET.toLong() && upstreamLen < firstChunkLen -> upstreamLen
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
        if (remainingTotalBytes == 0L) {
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
            if (currentChunkBytesRead < currentChunkRequestedLen) {
                remainingTotalBytes = 0L
                return C.RESULT_END_OF_INPUT
            }

            if (!openNextChunk()) {
                return C.RESULT_END_OF_INPUT
            }
        }
    }

    private fun openNextChunk(): Boolean {
        val template = baseDataSpec ?: return false
        val nextLen = if (remainingTotalBytes != C.LENGTH_UNSET.toLong()) {
            minOf(remainingTotalBytes, CHUNK_SIZE_BYTES)
        } else {
            CHUNK_SIZE_BYTES
        }
        if (nextLen <= 0L) {
            remainingTotalBytes = 0L
            return false
        }

        closeUpstreamSafely()
        val nextSpec = template.buildUpon()
            .setPosition(nextChunkPosition)
            .setLength(nextLen)
            .build()

        return try {
            val upstreamLen = upstream.open(nextSpec)
            isOpen = true
            currentChunkRequestedLen = nextLen
            currentChunkBytesRead = 0L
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

    override fun getUri(): Uri? = upstream.uri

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
        currentChunkRequestedLen = 0L
        currentChunkBytesRead = 0L
        nextChunkPosition = 0L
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
        const val CHUNK_SIZE_BYTES = 9_500_000L
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        private fun shouldChunk(dataSpec: DataSpec): Boolean {
            if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) return false
            val uri = dataSpec.uri
            val host = uri.host?.lowercase().orEmpty()
            if (!host.contains("googlevideo.com")) return false
            val uriText = uri.toString().lowercase()
            if (uriText.contains(".m3u8")) return false
            if (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length <= CHUNK_SIZE_BYTES) {
                return false
            }
            return true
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
