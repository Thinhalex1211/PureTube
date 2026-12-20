package com.puretube.app.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretube.app.data.extractor.VideoQualityOption

enum class PlayerSheetPage {
    SETTINGS,
    QUALITY,
    SPEED
}

/**
 * Unified YouTube-style Material 3 bottom sheet supporting smooth horizontal navigation
 * between Video Settings, Quality, and Playback Speed (`1x..8x`) without closing/reopening
 * overlapping modal sheets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettingsSheet(
    initialPage: PlayerSheetPage = PlayerSheetPage.SETTINGS,
    qualityOptions: List<VideoQualityOption>,
    selectedQuality: VideoQualityOption?,
    isLiveStream: Boolean,
    isAutoplayEnabled: Boolean,
    currentSpeed: Float,
    currentQualityLabel: String,
    currentSpeedLabel: String,
    streamSourceLabel: String? = null,
    onSelectQuality: (VideoQualityOption) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onSwitchToWebView: () -> Unit,
    onPageChanged: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activePage by rememberSaveable(initialPage) { mutableStateOf(initialPage) }
    val openedDirectlyToSubPage = initialPage != PlayerSheetPage.SETTINGS

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlayerSettingsSheetSurface,
        contentColor = Color.White
    ) {
        AnimatedContent(
            targetState = activePage,
            transitionSpec = {
                val forward = targetState != PlayerSheetPage.SETTINGS
                val enter = slideInHorizontally(
                    animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
                ) { width -> if (forward) width / 3 else -width / 3 } +
                    fadeIn(animationSpec = tween(durationMillis = 170))
                val exit = slideOutHorizontally(
                    animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
                ) { width -> if (forward) -width / 3 else width / 3 } +
                    fadeOut(animationSpec = tween(durationMillis = 130))
                enter.togetherWith(exit).using(SizeTransform(clip = false))
            },
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ),
            label = "player_settings_sheet_nav"
        ) { page ->
            when (page) {
                PlayerSheetPage.SETTINGS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlayerSettingsOptionRow(
                            icon = Icons.Rounded.HighQuality,
                            title = "Chất lượng video",
                            trailingValue = currentQualityLabel,
                            subtitle = null,
                            onClick = {
                                onPageChanged()
                                activePage = PlayerSheetPage.QUALITY
                            }
                        )

                        PlayerSettingsOptionRow(
                            icon = Icons.Rounded.Speed,
                            title = "Tốc độ phát",
                            trailingValue = currentSpeedLabel,
                            subtitle = null,
                            onClick = {
                                onPageChanged()
                                activePage = PlayerSheetPage.SPEED
                            }
                        )

                        PlayerSettingsOptionRow(
                            icon = Icons.Rounded.Public,
                            title = "Chuyển sang WebView (dự phòng)",
                            trailingValue = null,
                            subtitle = "Phát video hiện tại trực tiếp trên trình duyệt chặn quảng cáo",
                            onClick = {
                                onDismiss()
                                onSwitchToWebView()
                            }
                        )

                        PlayerSettingsToggleRow(
                            icon = Icons.Rounded.AutoMode,
                            title = "Tự động phát",
                            subtitle = "Chuyển video tiếp theo khi kết thúc",
                            checked = isAutoplayEnabled,
                            onCheckedChange = onToggleAutoplay
                        )

                        if (!streamSourceLabel.isNullOrBlank()) {
                            Text(
                                text = streamSourceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlayerSettingsMutedText.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(top = 4.dp)
                            )
                        }
                    }
                }

                PlayerSheetPage.QUALITY -> {
                    QualitySelectorContent(
                        options = qualityOptions,
                        selectedOption = selectedQuality,
                        isLiveStream = isLiveStream,
                        onSelectQuality = { option ->
                            onSelectQuality(option)
                            onDismiss()
                        },
                        onBack = if (openedDirectlyToSubPage) {
                            null
                        } else {
                            {
                                onPageChanged()
                                activePage = PlayerSheetPage.SETTINGS
                            }
                        }
                    )
                }

                PlayerSheetPage.SPEED -> {
                    SpeedSelectorContent(
                        currentSpeed = currentSpeed,
                        onSelectSpeed = { speed ->
                            onSelectSpeed(speed)
                            onDismiss()
                        },
                        onBack = if (openedDirectlyToSubPage) {
                            null
                        } else {
                            {
                                onPageChanged()
                                activePage = PlayerSheetPage.SETTINGS
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerSettingsOptionRow(
    icon: ImageVector,
    title: String,
    trailingValue: String?,
    subtitle: String?,
    onClick: () -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.05f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(22.dp)
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlayerSettingsMutedText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!trailingValue.isNullOrBlank()) {
                Text(
                    text = trailingValue,
                    style = MaterialTheme.typography.labelLarge,
                    color = PlayerSettingsMutedText,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(2.dp))

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = PlayerSettingsMutedText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun PlayerSettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.05f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics {
                    stateDescription = if (checked) "Đang bật" else "Đang tắt"
                }
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = PlayerSettingsMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFFFF3B30)
                )
            )
        }
    }
}

private val PlayerSettingsSheetSurface = Color(0xFF18181E)
private val PlayerSettingsMutedText = Color(0xFFB8B8C2)
