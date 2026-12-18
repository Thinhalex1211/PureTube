package com.puretube.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.puretube.app.data.extractor.CommentItem
import com.puretube.app.data.extractor.CommentsUiState
import org.schabi.newpipe.extractor.Page
import java.util.Locale

/**
 * Material 3 bottom sheet displaying YouTube comments, replies, infinite pagination,
 * and a shortcut to WebView mode for writing comments.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsBottomSheet(
    state: CommentsUiState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleReplies: (String) -> Unit,
    onLoadMoreReplies: (String) -> Unit,
    onOpenWebViewToComment: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val listState = rememberLazyListState()

    val shouldLoadMore by remember(state.comments.size, state.nextPage) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            total > 0 && lastVisible >= total - 4 && Page.isValid(state.nextPage)
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && !state.isLoadingMore && !state.isLoadingInitial) {
            onLoadMore()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CommentsSheetSurface,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Bình luận",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        if (state.commentsCount >= 0) {
                            Text(
                                text = formatCommentsCount(state.commentsCount),
                                style = MaterialTheme.typography.bodyMedium,
                                color = CommentsMutedColor
                            )
                        }
                    }
                }

                FilledTonalButton(
                    onClick = onOpenWebViewToComment,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color.White.copy(alpha = 0.10f),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Viết bình luận (WebView)",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Đóng bình luận",
                        tint = Color.White
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            when {
                state.isCommentsDisabled -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Tính năng bình luận đã tắt đối với video này.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CommentsMutedColor
                        )
                    }
                }

                state.isLoadingInitial -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = CommentsAccentRed,
                                strokeWidth = 3.dp
                            )
                            Text(
                                text = "Đang tải bình luận...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CommentsMutedColor
                            )
                        }
                    }
                }

                state.errorMessage != null && state.comments.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = state.errorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = CommentsMutedColor
                            )
                            Button(
                                onClick = onRetry,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CommentsAccentRed,
                                    contentColor = Color.White
                                ),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "Thử lại")
                            }
                        }
                    }
                }

                state.comments.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Chưa có bình luận nào cho video này.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CommentsMutedColor
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(vertical = 8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(
                            items = state.comments,
                            key = { it.id }
                        ) { comment ->
                            CommentThreadItem(
                                comment = comment,
                                onToggleReplies = { onToggleReplies(comment.id) },
                                onLoadMoreReplies = { onLoadMoreReplies(comment.id) }
                            )
                        }

                        if (state.isLoadingMore) {
                            item(key = "comments_loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = CommentsAccentRed,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentThreadItem(
    comment: CommentItem,
    onToggleReplies: () -> Unit,
    onLoadMoreReplies: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        CommentRowContent(
            comment = comment,
            avatarSize = 36.dp
        )

        val hasReplies = comment.replyCount > 0 || Page.isValid(comment.repliesPage)
        if (hasReplies) {
            TextButton(
                onClick = onToggleReplies,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .padding(start = 40.dp, top = 2.dp)
                    .heightIn(min = 40.dp)
            ) {
                Icon(
                    imageVector = if (comment.isRepliesExpanded) {
                        Icons.Rounded.ExpandLess
                    } else {
                        Icons.Rounded.ExpandMore
                    },
                    contentDescription = null,
                    tint = ReplyLinkBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                val replyLabel = when {
                    comment.isRepliesExpanded -> "Ẩn phản hồi"
                    comment.replyCount > 0 -> "${comment.replyCount} phản hồi"
                    else -> "Xem phản hồi"
                }
                Text(
                    text = replyLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = ReplyLinkBlue
                )
            }
        }

        if (comment.isRepliesExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                comment.replies.forEach { reply ->
                    key(reply.id) {
                        CommentRowContent(
                            comment = reply,
                            avatarSize = 26.dp
                        )
                    }
                }

                if (comment.isLoadingReplies) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        CircularProgressIndicator(
                            color = CommentsAccentRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Đang tải phản hồi...",
                            style = MaterialTheme.typography.bodySmall,
                            color = CommentsMutedColor
                        )
                    }
                } else if (comment.repliesError != null) {
                    Text(
                        text = comment.repliesError,
                        style = MaterialTheme.typography.bodySmall,
                        color = CommentsAccentRed
                    )
                } else if (Page.isValid(comment.repliesNextPage)) {
                    TextButton(
                        onClick = onLoadMoreReplies,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(
                            text = "Xem thêm phản hồi",
                            style = MaterialTheme.typography.labelMedium,
                            color = ReplyLinkBlue
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRowContent(
    comment: CommentItem,
    avatarSize: Dp
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        CommentAvatar(
            avatarUrl = comment.authorAvatarUrl,
            authorName = comment.authorName,
            size = avatarSize
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (comment.isPinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = CommentsMutedColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Đã ghim",
                        style = MaterialTheme.typography.labelSmall,
                        color = CommentsMutedColor
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (comment.isChannelOwner) {
                    Surface(
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = comment.authorName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                } else {
                    Text(
                        text = comment.authorName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = CommentsMutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (comment.isVerified) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = "Đã xác minh",
                        tint = CommentsMutedColor,
                        modifier = Modifier.size(13.dp)
                    )
                }

                if (comment.publishedText.isNotBlank()) {
                    Text(
                        text = "• ${comment.publishedText}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CommentsMutedColor,
                        maxLines = 1
                    )
                }
            }

            Text(
                text = comment.content,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.94f)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ThumbUp,
                        contentDescription = null,
                        tint = CommentsMutedColor,
                        modifier = Modifier.size(14.dp)
                    )
                    if (comment.likeCountText.isNotBlank()) {
                        Text(
                            text = comment.likeCountText,
                            style = MaterialTheme.typography.labelSmall,
                            color = CommentsMutedColor
                        )
                    }
                }

                if (comment.isHeartedByCreator) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = "Chủ kênh đã thả tim",
                        tint = CommentsAccentRed,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommentAvatar(
    avatarUrl: String?,
    authorName: String,
    size: Dp
) {
    if (!avatarUrl.isNullOrBlank()) {
        val context = LocalContext.current
        val density = LocalDensity.current
        val sizePx = with(density) { size.roundToPx() }.coerceAtLeast(1)
        val imageRequest = remember(avatarUrl, sizePx, context) {
            ImageRequest.Builder(context)
                .data(avatarUrl)
                .size(sizePx, sizePx)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = imageRequest,
            contentDescription = authorName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
        )
    } else {
        val initial = authorName.firstOrNull()?.uppercase() ?: "U"
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

internal fun formatCommentsCount(count: Int): String {
    if (count < 0) return ""
    return when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
        else -> count.toString()
    }
}

private val CommentsSheetSurface = Color(0xFF18181E)
private val CommentsAccentRed = Color(0xFFFF3B30)
private val CommentsMutedColor = Color(0xFFB8B8C2)
private val ReplyLinkBlue = Color(0xFF6EA8FE)
