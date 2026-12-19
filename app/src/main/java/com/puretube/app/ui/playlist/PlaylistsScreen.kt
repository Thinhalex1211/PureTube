package com.puretube.app.ui.playlist

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.puretube.app.data.playlist.LocalPlaylist
import com.puretube.app.data.playlist.PlaylistRepository
import com.puretube.app.data.playlist.PlaylistVideoItem
import com.puretube.app.data.playlist.RemotePlaylistData
import com.puretube.app.ui.player.RelatedVideosLoadingSkeleton
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Navigation state inside the full-screen Playlist library overlay.
 */
sealed interface RemotePlaylistUiState {
    data object Idle : RemotePlaylistUiState
    data class Loading(val playlistId: String) : RemotePlaylistUiState
    data class Success(val data: RemotePlaylistData) : RemotePlaylistUiState
    data class Error(val playlistId: String, val sourceUrl: String, val message: String) : RemotePlaylistUiState
}

/**
 * Screen presenting local user playlists, individual local playlist editing/reordering,
 * and remote YouTube playlist inspection with 1-tap local import.
 */
@Composable
fun PlaylistsScreen(
    playlistRepository: PlaylistRepository,
    selectedLocalPlaylistId: String?,
    remotePlaylistState: RemotePlaylistUiState,
    onSelectLocalPlaylist: (String?) -> Unit,
    onRetryRemotePlaylist: (String) -> Unit,
    onPlayQueue: (
        playlistId: String?,
        playlistName: String,
        items: List<PlaylistVideoItem>,
        startIndex: Int,
        shuffle: Boolean,
        isLocal: Boolean
    ) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playlists by playlistRepository.playlists.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LocalPlaylist?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalPlaylist?>(null) }
    var savedRemoteId by remember(remotePlaylistState) { mutableStateOf<String?>(null) }

    val viewKey = when {
        remotePlaylistState !is RemotePlaylistUiState.Idle -> "remote"
        selectedLocalPlaylistId != null -> "local_$selectedLocalPlaylistId"
        else -> "overview"
    }

    Surface(
        color = PlaylistsScreenBg,
        contentColor = Color.White,
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        AnimatedContent(
            targetState = viewKey,
            transitionSpec = {
                val forward = targetState != "overview"
                val enter = slideInHorizontally(
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                ) { width -> if (forward) width / 4 else -width / 4 } +
                    fadeIn(tween(durationMillis = 180))
                val exit = slideOutHorizontally(
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                ) { width -> if (forward) -width / 4 else width / 4 } +
                    fadeOut(tween(durationMillis = 140))
                enter.togetherWith(exit)
            },
            label = "playlists_screen_nav"
        ) { targetKey ->
            when {
                targetKey == "remote" -> {
                    RemotePlaylistDetailContent(
                        state = remotePlaylistState,
                        isSavedLocally = (remotePlaylistState as? RemotePlaylistUiState.Success)
                            ?.data?.playlistId == savedRemoteId,
                        onBack = onClose,
                        onRetry = onRetryRemotePlaylist,
                        onPlayAll = { data ->
                            onPlayQueue(
                                data.playlistId,
                                data.title,
                                data.items,
                                0,
                                false,
                                false
                            )
                        },
                        onShufflePlay = { data ->
                            val randomStart = data.items.indices.randomOrNull() ?: 0
                            onPlayQueue(
                                data.playlistId,
                                data.title,
                                data.items,
                                randomStart,
                                true,
                                false
                            )
                        },
                        onPlayItem = { data, index ->
                            onPlayQueue(
                                data.playlistId,
                                data.title,
                                data.items,
                                index,
                                false,
                                false
                            )
                        },
                        onSaveToLocal = { data ->
                            scope.launch {
                                val created = playlistRepository.saveRemotePlaylistAsLocal(
                                    name = data.title,
                                    items = data.items
                                )
                                if (created != null) {
                                    savedRemoteId = data.playlistId
                                }
                            }
                        }
                    )
                }

                targetKey.startsWith("local_") -> {
                    val activeId = targetKey.removePrefix("local_")
                    val activePlaylist = playlists.firstOrNull { it.id == activeId }
                    if (activePlaylist == null) {
                        PlaylistsOverviewContent(
                            playlists = playlists,
                            onBack = onClose,
                            onCreateClick = { showCreateDialog = true },
                            onOpenPlaylist = { onSelectLocalPlaylist(it.id) },
                            onRenamePlaylist = { renameTarget = it },
                            onDeletePlaylist = { deleteTarget = it }
                        )
                    } else {
                        LocalPlaylistDetailContent(
                            playlist = activePlaylist,
                            onBack = { onSelectLocalPlaylist(null) },
                            onPlayAll = {
                                if (activePlaylist.items.isNotEmpty()) {
                                    onPlayQueue(
                                        activePlaylist.id,
                                        activePlaylist.name,
                                        activePlaylist.items,
                                        0,
                                        false,
                                        true
                                    )
                                }
                            },
                            onShufflePlay = {
                                if (activePlaylist.items.isNotEmpty()) {
                                    onPlayQueue(
                                        activePlaylist.id,
                                        activePlaylist.name,
                                        activePlaylist.items,
                                        activePlaylist.items.indices.random(),
                                        true,
                                        true
                                    )
                                }
                            },
                            onPlayItem = { index ->
                                onPlayQueue(
                                    activePlaylist.id,
                                    activePlaylist.name,
                                    activePlaylist.items,
                                    index,
                                    false,
                                    true
                                )
                            },
                            onMoveUp = { index ->
                                scope.launch {
                                    playlistRepository.moveVideo(activePlaylist.id, index, index - 1)
                                }
                            },
                            onMoveDown = { index ->
                                scope.launch {
                                    playlistRepository.moveVideo(activePlaylist.id, index, index + 1)
                                }
                            },
                            onRemoveItem = { videoId ->
                                scope.launch {
                                    playlistRepository.removeVideoFromPlaylist(activePlaylist.id, videoId)
                                }
                            }
                        )
                    }
                }

                else -> {
                    PlaylistsOverviewContent(
                        playlists = playlists,
                        onBack = onClose,
                        onCreateClick = { showCreateDialog = true },
                        onOpenPlaylist = { onSelectLocalPlaylist(it.id) },
                        onRenamePlaylist = { renameTarget = it },
                        onDeletePlaylist = { deleteTarget = it }
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateOrRenamePlaylistDialog(
            title = "Tạo danh sách phát mới",
            confirmLabel = "Tạo mới",
            initialName = "",
            onConfirm = { name ->
                showCreateDialog = false
                scope.launch { playlistRepository.createPlaylist(name) }
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    val activeRename = renameTarget
    if (activeRename != null) {
        CreateOrRenamePlaylistDialog(
            title = "Đổi tên danh sách phát",
            confirmLabel = "Lưu",
            initialName = activeRename.name,
            onConfirm = { newName ->
                renameTarget = null
                scope.launch { playlistRepository.renamePlaylist(activeRename.id, newName) }
            },
            onDismiss = { renameTarget = null }
        )
    }

    val activeDelete = deleteTarget
    if (activeDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = PlaylistSheetSurface,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text(text = "Xóa danh sách phát?") },
            text = {
                Text(
                    text = "Bạn muốn xóa \"${activeDelete.name}\" (${activeDelete.items.size} video)?",
                    color = PlaylistMutedText
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        if (selectedLocalPlaylistId == activeDelete.id) {
                            onSelectLocalPlaylist(null)
                        }
                        scope.launch { playlistRepository.deletePlaylist(activeDelete.id) }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PlaylistAccentRed,
                        contentColor = Color.White
                    )
                ) {
                    Text(text = "Xóa")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(text = "Hủy", color = PlaylistMutedText)
                }
            }
        )
    }
}

@Composable
private fun PlaylistsOverviewContent(
    playlists: List<LocalPlaylist>,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onOpenPlaylist: (LocalPlaylist) -> Unit,
    onRenamePlaylist: (LocalPlaylist) -> Unit,
    onDeletePlaylist: (LocalPlaylist) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Quay lại",
                    tint = Color.White
                )
            }
            Text(
                text = "Danh sách phát của tôi",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = onCreateClick,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = PlaylistAccentRed.copy(alpha = 0.20f),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "Tạo mới", style = MaterialTheme.typography.labelLarge)
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            itemsIndexed(
                items = playlists,
                key = { _, p -> p.id }
            ) { _, playlist ->
                LocalPlaylistSummaryCard(
                    playlist = playlist,
                    onClick = { onOpenPlaylist(playlist) },
                    onRename = { onRenamePlaylist(playlist) },
                    onDelete = { onDeletePlaylist(playlist) }
                )
            }
        }
    }
}

@Composable
private fun LocalPlaylistSummaryCard(
    playlist: LocalPlaylist,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = PlaylistCardBg,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PlaylistThumbnail(
                thumbnailUrl = playlist.coverThumbnailUrl,
                durationSeconds = 0L,
                modifier = Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 9f)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (playlist.isSystemDefault) {
                        "${playlist.items.size} video • Mặc định"
                    } else {
                        "${playlist.items.size} video"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = PlaylistMutedText
                )
            }

            if (!playlist.isSystemDefault) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Tùy chọn danh sách phát",
                            tint = PlaylistMutedText
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = PlaylistSheetSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text("Đổi tên", color = Color.White) },
                            leadingIcon = {
                                Icon(Icons.Rounded.Edit, contentDescription = null, tint = Color.White)
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Xóa danh sách", color = PlaylistAccentRed) },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = PlaylistAccentRed
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalPlaylistDetailContent(
    playlist: LocalPlaylist,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    onPlayItem: (Int) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onRemoveItem: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PlaylistDetailTopBar(title = playlist.name, onBack = onBack)

        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            item(key = "local_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "${playlist.items.size} video",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlaylistMutedText
                    )
                    if (playlist.items.isNotEmpty()) {
                        PlaylistActionButtonsRow(
                            onPlayAll = onPlayAll,
                            onShufflePlay = onShufflePlay
                        )
                    }
                }
            }

            if (playlist.items.isEmpty()) {
                item(key = "local_empty") {
                    Text(
                        text = "Danh sách phát chưa có video nào. Hãy nhấn nút \"Lưu\" khi đang xem video để thêm vào đây.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlaylistMutedText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)
                    )
                }
            } else {
                itemsIndexed(
                    items = playlist.items,
                    key = { _, item -> item.videoId }
                ) { index, item ->
                    LocalPlaylistVideoRow(
                        item = item,
                        canMoveUp = index > 0,
                        canMoveDown = index < playlist.items.lastIndex,
                        onClick = { onPlayItem(index) },
                        onMoveUp = { onMoveUp(index) },
                        onMoveDown = { onMoveDown(index) },
                        onRemove = { onRemoveItem(item.videoId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RemotePlaylistDetailContent(
    state: RemotePlaylistUiState,
    isSavedLocally: Boolean,
    onBack: () -> Unit,
    onRetry: (String) -> Unit,
    onPlayAll: (RemotePlaylistData) -> Unit,
    onShufflePlay: (RemotePlaylistData) -> Unit,
    onPlayItem: (RemotePlaylistData, Int) -> Unit,
    onSaveToLocal: (RemotePlaylistData) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        val barTitle = when (state) {
            is RemotePlaylistUiState.Success -> state.data.title
            else -> "Danh sách phát YouTube"
        }
        PlaylistDetailTopBar(title = barTitle, onBack = onBack)

        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

        when (state) {
            is RemotePlaylistUiState.Idle,
            is RemotePlaylistUiState.Loading -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RelatedVideosLoadingSkeleton(count = 6)
                }
            }

            is RemotePlaylistUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = PlaylistAccentRed,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlaylistMutedText
                        )
                        Button(
                            onClick = { onRetry(state.sourceUrl) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PlaylistAccentRed,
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

            is RemotePlaylistUiState.Success -> {
                val data = state.data
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                ) {
                    item(key = "remote_header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlaylistThumbnail(
                                    thumbnailUrl = data.thumbnailUrl,
                                    durationSeconds = 0L,
                                    modifier = Modifier
                                        .width(128.dp)
                                        .aspectRatio(16f / 9f)
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = data.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${data.uploaderName} • ${data.items.size} video",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PlaylistMutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            PlaylistActionButtonsRow(
                                onPlayAll = { onPlayAll(data) },
                                onShufflePlay = { onShufflePlay(data) }
                            )

                            FilledTonalButton(
                                onClick = { if (!isSavedLocally) onSaveToLocal(data) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (isSavedLocally) {
                                        Color(0xFF1F3B2B)
                                    } else {
                                        Color.White.copy(alpha = 0.10f)
                                    },
                                    contentColor = if (isSavedLocally) Color(0xFF4ADE80) else Color.White
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSavedLocally) {
                                        Icons.Rounded.Check
                                    } else {
                                        Icons.AutoMirrored.Rounded.PlaylistAdd
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isSavedLocally) {
                                        "Đã lưu vào Danh sách phát của tôi"
                                    } else {
                                        "Lưu về Danh sách phát của tôi"
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }

                    itemsIndexed(
                        items = data.items,
                        key = { _, item -> item.videoId }
                    ) { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onPlayItem(data, index) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlaylistThumbnail(
                                thumbnailUrl = item.thumbnailUrl,
                                durationSeconds = item.durationSeconds,
                                modifier = Modifier
                                    .width(124.dp)
                                    .aspectRatio(16f / 9f)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.channelName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlaylistMutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailTopBar(
    title: String,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Quay lại",
                tint = Color.White
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PlaylistActionButtonsRow(
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = onPlayAll,
            colors = ButtonDefaults.buttonColors(
                containerColor = PlaylistAccentRed,
                contentColor = Color.White
            ),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = "Phát tất cả")
        }

        FilledTonalButton(
            onClick = onShufflePlay,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = Color.White.copy(alpha = 0.12f),
                contentColor = Color.White
            ),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = "Trộn bài")
        }
    }
}

@Composable
private fun LocalPlaylistVideoRow(
    item: PlaylistVideoItem,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PlaylistThumbnail(
            thumbnailUrl = item.thumbnailUrl,
            durationSeconds = item.durationSeconds,
            modifier = Modifier
                .width(116.dp)
                .aspectRatio(16f / 9f)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.channelName,
                style = MaterialTheme.typography.bodySmall,
                color = PlaylistMutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconButton(
                onClick = onMoveUp,
                enabled = canMoveUp,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "Di chuyển lên",
                    tint = if (canMoveUp) Color.White else PlaylistMutedText.copy(alpha = 0.28f),
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onMoveDown,
                enabled = canMoveDown,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = "Di chuyển xuống",
                    tint = if (canMoveDown) Color.White else PlaylistMutedText.copy(alpha = 0.28f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Xóa khỏi danh sách phát",
                tint = PlaylistMutedText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun PlaylistThumbnail(
    thumbnailUrl: String?,
    durationSeconds: Long,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF281A38), Color(0xFF191923))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!thumbnailUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val density = LocalDensity.current
            val targetW = with(density) { 148.dp.roundToPx() }.coerceAtLeast(1)
            val targetH = with(density) { 83.dp.roundToPx() }.coerceAtLeast(1)
            val request = remember(thumbnailUrl, targetW, targetH, context) {
                ImageRequest.Builder(context)
                    .data(thumbnailUrl)
                    .size(targetW, targetH)
                    .precision(Precision.INEXACT)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(28.dp)
            )
        }

        if (durationSeconds > 0L) {
            Surface(
                color = Color.Black.copy(alpha = 0.80f),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
            ) {
                Text(
                    text = formatPlaylistDuration(durationSeconds),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
    }
}

internal fun formatPlaylistDuration(durationSeconds: Long): String {
    val safe = durationSeconds.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

private val PlaylistsScreenBg = Color(0xFF0F0F13)
private val PlaylistCardBg = Color(0xFF1A1A22)
