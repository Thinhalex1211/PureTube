package com.puretube.app.ui.splash

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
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
 * Minimalist 3-beat cinematic cold-launch overlay blending seamlessly from `#0B0A10`:
 * - Dual overlapping Violet (`#7C3AED`) + Red (`#FF2A4B`) radial Prism glows
 * - Beat 1 (`0ms -> 340ms`): `ic_puretube_prism_logo` scales `0.86f -> 1.0f`, alpha `0.6f -> 1.0f`
 * - Beat 2 (`140ms -> 460ms`): `PureTube` slides up (`10.dp -> 0.dp`), fades in, tightens tracking (`4.sp -> 0.8.sp`)
 * - Beat 3 (`>= 650ms`, capped at `1900ms`): zoom-forward `1.0f -> 1.16f` + `260ms` dissolve into YouTube Home
 */
@Composable
fun PureTubeSplashOverlay(
    isWebViewFirstFrameReady: StateFlow<Boolean>,
    onSplashFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current

    val logoScale = remember { Animatable(0.86f) }
    val logoAlpha = remember { Animatable(0.60f) }
    val titleOffsetPx = remember { Animatable(with(density) { 10.dp.toPx() }) }
    val titleAlpha = remember { Animatable(0f) }
    val titleLetterSpacingSp = remember { Animatable(4.0f) }
    val exitScale = remember { Animatable(1.0f) }
    val overlayAlpha = remember { Animatable(1.0f) }

    LaunchedEffect(Unit) {
        // Beat 1: Logo & dual Prism glows emerge (0ms -> 340ms)
        launch {
            logoScale.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = BEAT1_LOGO_MS, easing = FastOutSlowInEasing)
            )
        }
        launch {
            logoAlpha.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = BEAT1_LOGO_MS, easing = FastOutSlowInEasing)
            )
        }

        // Beat 2: Brand wordmark slides up, fades in & settles tracking (140ms -> 460ms)
        launch {
            delay(BEAT2_DELAY_MS)
            coroutineScope {
                launch {
                    titleOffsetPx.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = BEAT2_DURATION_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
                launch {
                    titleAlpha.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = BEAT2_DURATION_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
                launch {
                    titleLetterSpacingSp.animateTo(
                        targetValue = 0.8f,
                        animationSpec = tween(
                            durationMillis = BEAT2_DURATION_MS,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
            }
        }

        // Minimum showcase duration before checking WebView readiness
        delay(MIN_HOLD_DURATION_MS)
        if (!isWebViewFirstFrameReady.value) {
            withTimeoutOrNull(MAX_HOLD_DURATION_MS - MIN_HOLD_DURATION_MS) {
                isWebViewFirstFrameReady.first { it }
            }
        }

        // Beat 3: Forward cinematic zoom + seamless 260ms dissolve into WebView
        coroutineScope {
            launch {
                exitScale.animateTo(
                    targetValue = 1.16f,
                    animationSpec = tween(
                        durationMillis = EXIT_DISSOLVE_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
            launch {
                overlayAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = EXIT_DISSOLVE_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
        }

        onSplashFinished()
    }

    val brandWordmark = remember {
        buildAnnotatedString {
            withStyle(SpanStyle(color = WordmarkWhite)) {
                append("Pure")
            }
            withStyle(
                SpanStyle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            WordmarkWhite,
                            Color(0xFFFFA8BA)
                        )
                    )
                )
            ) {
                append("Tube")
            }
        }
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
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        val combinedScale = logoScale.value * exitScale.value
                        scaleX = combinedScale
                        scaleY = combinedScale
                    }
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val glowRadius = 108.dp.toPx()
                    val shift = 16.dp.toPx()

                    val violetCenter = Offset(cx - shift, cy - shift)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                PrismVioletGlow.copy(alpha = 0.26f * logoAlpha.value),
                                Color.Transparent
                            ),
                            center = violetCenter,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = violetCenter
                    )

                    val redCenter = Offset(cx + shift, cy + shift)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                PrismRedGlow.copy(alpha = 0.22f * logoAlpha.value),
                                Color.Transparent
                            ),
                            center = redCenter,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = redCenter
                    )
                }

                // Prism artwork spans 58/108 of the 108dp vector viewport -> requiredSize(156.dp) renders ~84.dp Prism
                Image(
                    painter = painterResource(id = R.drawable.ic_puretube_prism_logo),
                    contentDescription = "PureTube",
                    modifier = Modifier
                        .requiredSize(156.dp)
                        .graphicsLayer { alpha = logoAlpha.value }
                )
            }

            Text(
                text = brandWordmark,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 27.sp,
                    letterSpacing = titleLetterSpacingSp.value.sp
                ),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer {
                    translationY = titleOffsetPx.value
                    alpha = titleAlpha.value
                }
            )
        }
    }
}

private const val BEAT1_LOGO_MS = 340
private const val BEAT2_DELAY_MS = 140L
private const val BEAT2_DURATION_MS = 320
private const val MIN_HOLD_DURATION_MS = 650L
private const val MAX_HOLD_DURATION_MS = 1_900L
private const val EXIT_DISSOLVE_MS = 260
private val SplashBackdropColor = Color(0xFF0B0A10)
private val PrismVioletGlow = Color(0xFF7C3AED)
private val PrismRedGlow = Color(0xFFFF2A4B)
private val WordmarkWhite = Color(0xFFF8FAFC)
