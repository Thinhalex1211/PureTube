package com.puretube.app.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Creates a GPU-light horizontal shimmer brush.
 *
 * Callers MUST mount this only inside active loading branches (`if (isLoading)`) so the
 * transition is completely disposed when content is ready and consumes zero idle CPU/battery.
 */
@Composable
internal fun rememberShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "puretube_loading_shimmer")
    val progress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_offset"
    )
    val startX = progress.value * 950f - 320f
    return Brush.linearGradient(
        colors = ShimmerColors,
        start = Offset(startX, 0f),
        end = Offset(startX + 340f, 160f)
    )
}

@Composable
internal fun ShimmerBlock(
    brush: Brush,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush)
    )
}

@Composable
internal fun ShimmerCircle(
    brush: Brush,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(brush)
    )
}

@Composable
internal fun VideoHeaderLoadingSkeleton(
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ShimmerBlock(
            brush = brush,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .height(18.dp),
            cornerRadius = 6.dp
        )
        ShimmerBlock(
            brush = brush,
            modifier = Modifier
                .fillMaxWidth(0.64f)
                .height(18.dp),
            cornerRadius = 6.dp
        )
        ShimmerBlock(
            brush = brush,
            modifier = Modifier
                .fillMaxWidth(0.46f)
                .height(12.dp),
            cornerRadius = 5.dp
        )
    }
}

@Composable
internal fun ChannelBarLoadingSkeleton(
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ShimmerCircle(brush = brush, size = 38.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ShimmerBlock(
                brush = brush,
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .height(14.dp),
                cornerRadius = 5.dp
            )
            ShimmerBlock(
                brush = brush,
                modifier = Modifier
                    .fillMaxWidth(0.28f)
                    .height(11.dp),
                cornerRadius = 5.dp
            )
        }
    }
}

@Composable
internal fun CommentsPreviewLoadingSkeleton(
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShimmerCircle(brush = brush, size = 24.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ShimmerBlock(
                brush = brush,
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .height(12.dp),
                cornerRadius = 5.dp
            )
            ShimmerBlock(
                brush = brush,
                modifier = Modifier
                    .fillMaxWidth(0.54f)
                    .height(11.dp),
                cornerRadius = 5.dp
            )
        }
    }
}

@Composable
internal fun RelatedVideosLoadingSkeleton(
    count: Int = 3,
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        repeat(count) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                ShimmerBlock(
                    brush = brush,
                    modifier = Modifier
                        .width(148.dp)
                        .aspectRatio(16f / 9f),
                    cornerRadius = 10.dp
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.95f)
                            .height(14.dp),
                        cornerRadius = 5.dp
                    )
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(14.dp),
                        cornerRadius = 5.dp
                    )
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(11.dp),
                        cornerRadius = 5.dp
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommentsListLoadingSkeleton(
    count: Int = 4,
    avatarSize: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        repeat(count) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                ShimmerCircle(brush = brush, size = avatarSize)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.36f)
                            .height(11.dp),
                        cornerRadius = 5.dp
                    )
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(13.dp),
                        cornerRadius = 5.dp
                    )
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(13.dp),
                        cornerRadius = 5.dp
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommentRepliesLoadingSkeleton(
    count: Int = 2,
    modifier: Modifier = Modifier
) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        repeat(count) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                ShimmerCircle(brush = brush, size = 26.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.34f)
                            .height(10.dp),
                        cornerRadius = 4.dp
                    )
                    ShimmerBlock(
                        brush = brush,
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .height(12.dp),
                        cornerRadius = 5.dp
                    )
                }
            }
        }
    }
}

private val ShimmerColors = listOf(
    Color(0xFF23232D),
    Color(0xFF323240),
    Color(0xFF23232D)
)
