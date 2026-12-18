package com.puretube.app.ui.splash

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretube.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Layer-2 cold-launch splash overlay matching `#0F0F0F` seamlessly with the system splash screen.
 * Animates PureTube's logo, wordmark, and sleek progress bar, then fades/scales out once the
 * WebView renders its first frame (after a minimum 650ms reveal and capped at 2200ms).
 */
@Composable
fun PureTubeSplashOverlay(
    isWebViewFirstFrameReady: StateFlow<Boolean>,
    onSplashFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleState = remember { MutableTransitionState(true) }
    val density = LocalDensity.current

    val logoScale = remember { Animatable(0.82f) }
    val logoAlpha = remember { Animatable(0f) }
    val titleOffsetPx = remember { Animatable(with(density) { 16.dp.toPx() }) }
    val titleAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            logoAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
            )
        }
        launch {
            logoScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        launch {
            delay(80L)
            launch {
                titleAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                )
            }
            launch {
                titleOffsetPx.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing)
                )
            }
        }

        delay(MIN_SPLASH_DURATION_MS)
        if (!isWebViewFirstFrameReady.value) {
            withTimeoutOrNull(MAX_SPLASH_DURATION_MS - MIN_SPLASH_DURATION_MS) {
                isWebViewFirstFrameReady.first { it }
            }
        }
        visibleState.targetState = false
    }

    LaunchedEffect(visibleState.isIdle, visibleState.currentState) {
        if (visibleState.isIdle && !visibleState.currentState) {
            onSplashFinished()
        }
    }

    AnimatedVisibility(
        visibleState = visibleState,
        exit = fadeOut(animationSpec = tween(durationMillis = EXIT_ANIMATION_MS)) +
            scaleOut(
                targetScale = 1.06f,
                animationSpec = tween(durationMillis = EXIT_ANIMATION_MS)
            ),
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SplashBackgroundColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(164.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = logoAlpha.value }
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        SplashBrandRed.copy(alpha = 0.24f),
                                        SplashBrandRed.copy(alpha = 0.06f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = "PureTube",
                        modifier = Modifier
                            .size(124.dp)
                            .graphicsLayer {
                                scaleX = logoScale.value
                                scaleY = logoScale.value
                                alpha = logoAlpha.value
                            }
                    )
                }

                Text(
                    text = "PureTube",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 26.sp,
                        letterSpacing = 0.4.sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.graphicsLayer {
                        translationY = titleOffsetPx.value
                        alpha = titleAlpha.value
                    }
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 52.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LinearProgressIndicator(
                    color = SplashBrandRed,
                    trackColor = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier
                        .width(140.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

private const val MIN_SPLASH_DURATION_MS = 650L
private const val MAX_SPLASH_DURATION_MS = 2_200L
private const val EXIT_ANIMATION_MS = 260
private val SplashBackgroundColor = Color(0xFF0F0F0F)
private val SplashBrandRed = Color(0xFFFF2442)
