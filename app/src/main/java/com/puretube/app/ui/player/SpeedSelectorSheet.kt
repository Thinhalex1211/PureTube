package com.puretube.app.ui.player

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.puretube.app.player.PlayerManager
import kotlin.math.abs

/**
 * Material 3 bottom sheet allowing tactile selection of playback speed (`1x..8x`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedSelectorSheet(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
    speeds: List<Float> = PlayerManager.SUPPORTED_SPEEDS
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetSurfaceColor,
        contentColor = Color.White
    ) {
        SpeedSelectorContent(
            currentSpeed = currentSpeed,
            onSelectSpeed = { speed ->
                onSelectSpeed(speed)
                onDismiss()
            },
            speeds = speeds
        )
    }
}

@Composable
internal fun SpeedSelectorContent(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    speeds: List<Float> = PlayerManager.SUPPORTED_SPEEDS,
    onBack: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 12.dp, start = 4.dp, end = 4.dp)
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Quay lại",
                        tint = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            } else {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = null,
                    tint = AccentRedColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column {
                Text(
                    text = "Tốc độ phát",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = "Giữ ổn định cao độ giọng nói từ 1x đến 8x",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedTextColor
                )
            }
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(items = speeds, key = { it }) { speed ->
                val isSelected = abs(speed - currentSpeed) < 0.05f
                SpeedOptionRow(
                    speed = speed,
                    isSelected = isSelected,
                    onClick = { onSelectSpeed(speed) }
                )
            }
        }
    }
}

@Composable
private fun SpeedOptionRow(
    speed: Float,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (isSelected) {
        AccentRedColor.copy(alpha = 0.18f)
    } else {
        Color.White.copy(alpha = 0.05f)
    }
    val labelColor = if (isSelected) Color.White else Color.White.copy(alpha = 0.90f)
    val speedLabel = formatPlaybackSpeed(speed)
    val description = when {
        abs(speed - 1.0f) < 0.05f -> "Bình thường"
        speed <= 2.0f -> "Xem nhanh"
        speed <= 4.0f -> "Tua nhanh"
        else -> "Siêu tốc"
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .semantics { selected = isSelected }
            .clickable(role = Role.RadioButton, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = speedLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = labelColor
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedTextColor
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Đang chọn",
                    tint = AccentRedColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

internal fun formatPlaybackSpeed(speed: Float): String {
    return if (speed % 1.0f == 0.0f) {
        "${speed.toInt()}x"
    } else {
        "${speed}x"
    }
}

private val SheetSurfaceColor = Color(0xFF18181E)
private val AccentRedColor = Color(0xFFFF4B3E)
private val MutedTextColor = Color(0xFFB8B8C2)
