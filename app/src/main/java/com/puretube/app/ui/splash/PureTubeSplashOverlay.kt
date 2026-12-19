package com.puretube.app.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretube.app.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Cinema Bloom cold-launch overlay blending seamlessly from `#090A0F` with zero spinner:
 * - Dual radial bloom glows (Cyber Red `#FF1E42` top-left, Electric Cyan `#00D4FF` bottom-right)
 *   expanding smoothly from `0.65f -> 1.25f`.
 * - Beat 1 (`0ms -> 420ms`): `ic_neyako_logo` (`88.dp`) fades `0f -> 1f` and scales `0.78f -> 1.0f`
 *   using `CubicBezierEasing(0.16f, 1f, 0.3f, 1f)`.
 * - Beat 2 (`180ms -> 520ms`): `Neyako` + `YT` pill badge slides up (`8.dp -> 0.dp`), fades in,
 *   and tightens tracking (`5.sp -> 0.5.sp`).
 * - Beat 3 (min `700ms`, max `1900ms`): blooms forward (`1.0f -> 1.18f`) and dissolves over `280ms`.
 */
@Composable
fun PureTubeSplashOverlay(
    isWebViewFirstFrameReady: StateFlow<Boolean>,
    onSplashFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    val bloomScale = remember { Animatable(0.65f) }
    val bloomIntensity = remember { Animatable(0f) }
    val logoScale = remember { Animatable(0.78f) }
    val logoAlpha = remember { Animatable(0f) }
    val titleOffsetPx = remember { Animatable(with(density) { 8.dp.toPx() }) }
    val titleAlpha = remember { Animatable(0f) }
    val titleLetterSpacingSp = remember { Animatable(5.0f) }
    val exitScale = remember { Animatable(1.0f) }
    val overlayAlpha = remember { Animatable(1.0f) }

    LaunchedEffect(Unit) {
        // Beat 1: Cinema bloom & Cyber Obsidian logo emergence (0ms -> 420ms)
        launch {
            bloomScale.animateTo(
                targetValue = 1.25f,
                animationSpec = tween(durationMillis = BLOOM_EXPAND_MS, easing = CinemaDecelEasing)
            )
        }
        launch {
            bloomIntensity.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = BEAT1_LOGO_MS, easing = CinemaDecelEasing)
            )
        }
        launch {
            logoScale.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = BEAT1_LOGO_MS, easing = CinemaDecelEasing)
            )
        }
        launch {
            logoAlpha.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = BEAT1_LOGO_MS, easing = CinemaDecelEasing)
            )
        }

        // Beat 2: Cinematic brand reveal (180ms -> 520ms)
        launch {
            delay(BEAT2_DELAY_MS)
            coroutineScope {
                launch {
                    titleOffsetPx.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = BEAT2_DURATION_MS, easing = CinemaDecelEasing)
                    )
                }
                launch {
                    titleAlpha.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = BEAT2_DURATION_MS, easing = CinemaDecelEasing)
                    )
                }
                launch {
                    titleLetterSpacingSp.animateTo(
                        targetValue = 0.5f,
                        animationSpec = tween(durationMillis = BEAT2_DURATION_MS, easing = CinemaDecelEasing)
                    )
                }
            }
        }

        // Ensure complete Cinema Bloom beat before dissolving into WebView home
        delay(MIN_HOLD_DURATION_MS)
        if (!isWebViewFirstFrameReady.value) {
            withTimeoutOrNull(MAX_HOLD_DURATION_MS - MIN_HOLD_DURATION_MS) {
                isWebViewFirstFrameReady.first { it }
            }
        }

        // Beat 3: Forward bloom dissolve (280ms)
        coroutineScope {
            launch {
                exitScale.animateTo(
                    targetValue = 1.18f,
                    animationSpec = tween(durationMillis = EXIT_DISSOLVE_MS, easing = FastOutSlowInEasing)
                )
            }
            launch {
                overlayAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = EXIT_DISSOLVE_MS, easing = FastOutSlowInEasing)
                )
            }
        }

        onSplashFinished()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(SplashBackdropColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer {
                    val s = exitScale.value
                    scaleX = s
                    scaleY = s
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(100.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val b = bloomScale.value
                            scaleX = b
                            scaleY = b
                        }
                ) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val glowRadius = 114.dp.toPx()
                    val shift = 18.dp.toPx()
                    val intensity = bloomIntensity.value

                    val redCenter = Offset(cx - shift, cy - shift)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                CyberRedAccent.copy(alpha = 0.30f * intensity),
                                Color.Transparent
                            ),
                            center = redCenter,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = redCenter
                    )

                    val cyanCenter = Offset(cx + shift, cy + shift)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                CyberCyanGlow.copy(alpha = 0.22f * intensity),
                                Color.Transparent
                            ),
                            center = cyanCenter,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = cyanCenter
                    )
                }

                // Squircle spans 58/108 of the 108dp vector viewport -> 164.dp renders ~88.dp logo
                Image(
                    painter = painterResource(id = R.drawable.ic_neyako_logo),
                    contentDescription = "Neyako YT",
                    modifier = Modifier
                        .requiredSize(164.dp)
                        .graphicsLayer {
                            val s = logoScale.value
                            scaleX = s
                            scaleY = s
                            alpha = logoAlpha.value
                        }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.graphicsLayer {
                    translationY = titleOffsetPx.value
                    alpha = titleAlpha.value
                }
            ) {
                Text(
                    text = "Neyako",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 26.sp,
                        letterSpacing = titleLetterSpacingSp.value.sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = WordmarkWhite
                )
                Surface(
                    color = CyberRedAccent,
                    shape = RoundedCornerShape(7.dp)
                ) {
                    Text(
                        text = "YT",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 15.sp,
                            letterSpacing = 0.6.sp
                        ),
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

private val CinemaDecelEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private const val BLOOM_EXPAND_MS = 720
private const val BEAT1_LOGO_MS = 420
private const val BEAT2_DELAY_MS = 180L
private const val BEAT2_DURATION_MS = 340
private const val MIN_HOLD_DURATION_MS = 700L
private const val MAX_HOLD_DURATION_MS = 1_900L
private const val EXIT_DISSOLVE_MS = 280
private val SplashBackdropColor = Color(0xFF090A0F)
private val CyberRedAccent = Color(0xFFFF1E42)
private val CyberCyanGlow = Color(0xFF00D4FF)
private val WordmarkWhite = Color(0xFFF8FAFC)
