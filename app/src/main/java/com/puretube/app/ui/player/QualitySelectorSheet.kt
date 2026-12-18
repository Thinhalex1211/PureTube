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
import androidx.compose.material.icons.rounded.HighQuality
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
import com.puretube.app.data.extractor.VideoQualityOption

/**
 * Material 3 bottom sheet for switching video quality while preserving position and speed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySelectorSheet(
    options: List<VideoQualityOption>,
    selectedOption: VideoQualityOption?,
    isLiveStream: Boolean,
    onSelectQuality: (VideoQualityOption) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = QualitySheetSurfaceColor,
        contentColor = Color.White
    ) {
        QualitySelectorContent(
            options = options,
            selectedOption = selectedOption,
            isLiveStream = isLiveStream,
            onSelectQuality = { option ->
                onSelectQuality(option)
                onDismiss()
            }
        )
    }
}

@Composable
internal fun QualitySelectorContent(
    options: List<VideoQualityOption>,
    selectedOption: VideoQualityOption?,
    isLiveStream: Boolean,
    onSelectQuality: (VideoQualityOption) -> Unit,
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
                    imageVector = Icons.Rounded.HighQuality,
                    contentDescription = null,
                    tint = QualityAccentColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column {
                Text(
                    text = "Chất lượng video",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = "Giữ nguyên mốc thời gian và tốc độ khi chuyển",
                    style = MaterialTheme.typography.bodySmall,
                    color = QualityMutedTextColor
                )
            }
        }

        if (options.isEmpty()) {
            Surface(
                color = Color.White.copy(alpha = 0.05f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isLiveStream) {
                        "Luồng phát trực tiếp đang tự động điều chỉnh chất lượng (HLS)."
                    } else {
                        "Không có tùy chọn độ phân giải khác cho video này."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = QualityMutedTextColor,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(items = options, key = { it.id }) { option ->
                    val isSelected = option.id == selectedOption?.id
                    QualityOptionRow(
                        option = option,
                        isSelected = isSelected,
                        onClick = { onSelectQuality(option) }
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityOptionRow(
    option: VideoQualityOption,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (isSelected) {
        QualityAccentColor.copy(alpha = 0.18f)
    } else {
        Color.White.copy(alpha = 0.05f)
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = Color.White
                )
                Text(
                    text = buildQualitySubtitle(option),
                    style = MaterialTheme.typography.bodySmall,
                    color = QualityMutedTextColor
                )
            }

            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Đang chọn",
                    tint = QualityAccentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun buildQualitySubtitle(option: VideoQualityOption): String {
    val streamKind = if (option.isVideoOnly) {
        "Tách luồng HD + Audio"
    } else {
        "Luồng gộp sẵn"
    }
    val codecLabel = option.codec
        ?.substringBefore('.')
        ?.uppercase()
        ?.takeIf { it.isNotBlank() }
    return if (codecLabel != null) {
        "$streamKind • $codecLabel"
    } else {
        streamKind
    }
}

private val QualitySheetSurfaceColor = Color(0xFF18181E)
private val QualityAccentColor = Color(0xFFFF4B3E)
private val QualityMutedTextColor = Color(0xFFB8B8C2)
