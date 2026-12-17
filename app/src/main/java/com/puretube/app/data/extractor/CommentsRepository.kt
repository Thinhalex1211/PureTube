package com.puretube.app.data.extractor

import androidx.core.text.HtmlCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * UI-ready YouTube comment item, including optional nested reply pagination state.
 */
data class CommentItem(
    val id: String,
    val authorName: String,
    val authorAvatarUrl: String?,
    val publishedText: String,
    val content: String,
    val likeCountText: String,
    val isPinned: Boolean,
    val isHeartedByCreator: Boolean,
    val isChannelOwner: Boolean,
    val isVerified: Boolean,
    val replyCount: Int,
    val repliesPage: Page?,
    val replies: List<CommentItem> = emptyList(),
    val repliesNextPage: Page? = null,
    val isRepliesExpanded: Boolean = false,
    val isLoadingReplies: Boolean = false,
    val repliesError: String? = null
)

/**
 * Observable state for video comments and incremental pagination.
 */
data class CommentsUiState(
    val videoId: String = "",
    val watchUrl: String = "",
    val commentsCount: Int = -1,
    val isCommentsDisabled: Boolean = false,
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
    val comments: List<CommentItem> = emptyList(),
    val nextPage: Page? = null,
    val errorMessage: String? = null
)

/**
 * Loads YouTube video comments and comment replies asynchronously on [Dispatchers.IO]
 * using NewPipeExtractor's [CommentsInfo], isolated from video stream loading.
 */
class CommentsRepository(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(CommentsUiState())
    val uiState: StateFlow<CommentsUiState> = _uiState.asStateFlow()

    private val requestToken = AtomicLong(0L)
    private var initialJob: Job? = null
    private var loadMoreJob: Job? = null
    private val replyJobs = mutableMapOf<String, Job>()

    fun loadComments(videoId: String, watchUrl: String) {
        val normalizedUrl = watchUrl.ifBlank { "https://www.youtube.com/watch?v=$videoId" }
        val token = requestToken.incrementAndGet()

        cancelActiveJobs()
        _uiState.value = CommentsUiState(
            videoId = videoId,
            watchUrl = normalizedUrl,
            isLoadingInitial = true
        )

        initialJob = scope.launch {
            val result = withContext(ioDispatcher) {
                try {
                    val info = CommentsInfo.getInfo(ServiceList.YouTube, normalizedUrl)
                    Result.success(info)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }

            if (requestToken.get() != token) return@launch

            result.fold(
                onSuccess = { info ->
                    val mapped = info.relatedItems
                        .mapIndexedNotNull { idx, item -> mapComment(item, "c_$idx") }
                        .distinctBy { it.id }

                    _uiState.value = CommentsUiState(
                        videoId = videoId,
                        watchUrl = normalizedUrl,
                        commentsCount = info.commentsCount,
                        isCommentsDisabled = info.isCommentsDisabled,
                        isLoadingInitial = false,
                        comments = mapped,
                        nextPage = info.nextPage.takeIf { Page.isValid(it) }
                    )
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingInitial = false,
                            errorMessage = err.message ?: "Không thể tải bình luận."
                        )
                    }
                }
            )
        }
    }

    fun retryInitial() {
        val current = _uiState.value
        if (current.videoId.isNotBlank()) {
            loadComments(current.videoId, current.watchUrl)
        }
    }

    fun loadMoreComments() {
        val current = _uiState.value
        val page = current.nextPage
        if (current.isLoadingInitial ||
            current.isLoadingMore ||
            current.isCommentsDisabled ||
            !Page.isValid(page)
        ) {
            return
        }

        val token = requestToken.get()
        _uiState.update { it.copy(isLoadingMore = true, errorMessage = null) }

        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
            val result = withContext(ioDispatcher) {
                try {
                    val next = CommentsInfo.getMoreItems(ServiceList.YouTube, current.watchUrl, page)
                    Result.success(next)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }

            if (requestToken.get() != token) return@launch

            result.fold(
                onSuccess = { pageResult ->
                    val existingIds = _uiState.value.comments.mapTo(HashSet()) { it.id }
                    val newItems = pageResult.items
                        .mapIndexedNotNull { idx, item -> mapComment(item, "p_${token}_$idx") }
                        .filter { existingIds.add(it.id) }

                    _uiState.update { state ->
                        state.copy(
                            isLoadingMore = false,
                            comments = state.comments + newItems,
                            nextPage = pageResult.nextPage.takeIf { Page.isValid(it) }
                        )
                    }
                },
                onFailure = {
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
            )
        }
    }

    fun toggleReplies(commentId: String) {
        val current = _uiState.value
        val target = current.comments.firstOrNull { it.id == commentId } ?: return

        if (target.isRepliesExpanded) {
            updateComment(commentId) { it.copy(isRepliesExpanded = false) }
            return
        }

        if (target.replies.isNotEmpty()) {
            updateComment(commentId) { it.copy(isRepliesExpanded = true, repliesError = null) }
            return
        }

        val repliesPage = target.repliesPage
        if (!Page.isValid(repliesPage)) return

        fetchRepliesPage(
            commentId = commentId,
            watchUrl = current.watchUrl,
            page = repliesPage,
            append = false
        )
    }

    fun loadMoreReplies(commentId: String) {
        val current = _uiState.value
        val target = current.comments.firstOrNull { it.id == commentId } ?: return
        val nextPage = target.repliesNextPage
        if (target.isLoadingReplies || !Page.isValid(nextPage)) return

        fetchRepliesPage(
            commentId = commentId,
            watchUrl = current.watchUrl,
            page = nextPage,
            append = true
        )
    }

    fun clear() {
        requestToken.incrementAndGet()
        cancelActiveJobs()
        _uiState.value = CommentsUiState()
    }

    private fun fetchRepliesPage(
        commentId: String,
        watchUrl: String,
        page: Page?,
        append: Boolean
    ) {
        if (!Page.isValid(page)) return
        val token = requestToken.get()

        updateComment(commentId) {
            it.copy(
                isRepliesExpanded = true,
                isLoadingReplies = true,
                repliesError = null
            )
        }

        replyJobs[commentId]?.cancel()
        replyJobs[commentId] = scope.launch {
            val result = withContext(ioDispatcher) {
                try {
                    val pageResult = CommentsInfo.getMoreItems(ServiceList.YouTube, watchUrl, page)
                    Result.success(pageResult)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }

            if (requestToken.get() != token) return@launch

            result.fold(
                onSuccess = { pageResult ->
                    updateComment(commentId) { comment ->
                        val existingIds = if (append) {
                            comment.replies.mapTo(HashSet()) { it.id }
                        } else {
                            HashSet()
                        }
                        val mappedReplies = pageResult.items
                            .mapIndexedNotNull { idx, item ->
                                mapComment(item, "r_${commentId}_$idx")
                            }
                            .filter { existingIds.add(it.id) }

                        comment.copy(
                            isRepliesExpanded = true,
                            isLoadingReplies = false,
                            repliesError = null,
                            replies = if (append) comment.replies + mappedReplies else mappedReplies,
                            repliesNextPage = pageResult.nextPage.takeIf { Page.isValid(it) }
                        )
                    }
                },
                onFailure = {
                    updateComment(commentId) {
                        it.copy(
                            isLoadingReplies = false,
                            repliesError = "Không thể tải phản hồi."
                        )
                    }
                }
            )
        }
    }

    private fun updateComment(commentId: String, transform: (CommentItem) -> CommentItem) {
        _uiState.update { state ->
            state.copy(
                comments = state.comments.map { item ->
                    if (item.id == commentId) transform(item) else item
                }
            )
        }
    }

    private fun cancelActiveJobs() {
        initialJob?.cancel()
        initialJob = null
        loadMoreJob?.cancel()
        loadMoreJob = null
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
    }

    private fun mapComment(item: CommentsInfoItem, fallbackPrefix: String): CommentItem? {
        val rawHtml = item.commentText?.content().orEmpty()
        val cleanContent = HtmlCompat.fromHtml(rawHtml, HtmlCompat.FROM_HTML_MODE_COMPACT)
            .toString()
            .replace("\u00A0", " ")
            .trim()
        if (cleanContent.isEmpty()) return null

        val stableId = item.commentId?.takeIf { it.isNotBlank() }
            ?: "${fallbackPrefix}_${item.uploaderName}_${cleanContent.hashCode()}"

        val likesText = item.textualLikeCount?.trim().orEmpty().ifBlank {
            if (item.likeCount > 0) formatCompactCount(item.likeCount) else ""
        }

        return CommentItem(
            id = stableId,
            authorName = item.uploaderName.orEmpty().ifBlank { "Người dùng YouTube" },
            authorAvatarUrl = pickBestAvatar(item.uploaderAvatars),
            publishedText = formatCommentDate(item),
            content = cleanContent,
            likeCountText = likesText,
            isPinned = item.isPinned,
            isHeartedByCreator = item.isHeartedByUploader,
            isChannelOwner = item.isChannelOwner,
            isVerified = item.isUploaderVerified,
            replyCount = item.replyCount,
            repliesPage = item.replies.takeIf { Page.isValid(it) }
        )
    }

    private fun pickBestAvatar(images: List<Image>?): String? {
        if (images.isNullOrEmpty()) return null
        return images
            .asSequence()
            .filter { !it.url.isNullOrBlank() }
            .sortedByDescending { it.width }
            .firstOrNull()
            ?.url
    }

    private fun formatCommentDate(item: CommentsInfoItem): String {
        val textual = item.textualUploadDate?.trim().orEmpty()
        if (textual.isNotEmpty()) {
            runCatching { OffsetDateTime.parse(textual).toLocalDate() }
                .getOrNull()
                ?.let { return it.format(VI_DATE_FORMATTER) }
            runCatching { LocalDate.parse(textual) }
                .getOrNull()
                ?.let { return it.format(VI_DATE_FORMATTER) }
            return textual
        }
        return item.uploadDate?.offsetDateTime()?.toLocalDate()?.format(VI_DATE_FORMATTER).orEmpty()
    }

    private fun formatCompactCount(count: Int): String {
        return when {
            count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            else -> count.toString()
        }
    }

    companion object {
        private val VI_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d 'thg' M, yyyy", Locale.forLanguageTag("vi-VN"))
    }
}
