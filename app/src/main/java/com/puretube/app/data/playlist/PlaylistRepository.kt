package com.puretube.app.data.playlist

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Single video entry stored inside a local playlist or extracted from a YouTube playlist.
 */
data class PlaylistVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val addedAtMs: Long = System.currentTimeMillis()
)

/**
 * User-managed playlist persisted locally in `filesDir/puretube_playlists.json`.
 */
data class LocalPlaylist(
    val id: String,
    val name: String,
    val items: List<PlaylistVideoItem> = emptyList(),
    val isSystemDefault: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val coverThumbnailUrl: String?
        get() = items.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
}

/**
 * Remote YouTube playlist metadata and videos extracted via NewPipeExtractor.
 */
data class RemotePlaylistData(
    val playlistId: String,
    val title: String,
    val uploaderName: String,
    val thumbnailUrl: String?,
    val streamCount: Long,
    val items: List<PlaylistVideoItem>,
    val sourceUrl: String
)

/**
 * Lightweight, Room-free local playlist storage backed by atomic JSON writes on [Dispatchers.IO].
 *
 * Always guarantees a protected system-default "Xem sau" playlist exists.
 */
class PlaylistRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val appContext = context.applicationContext
    private val storageFile = File(appContext.filesDir, STORAGE_FILE_NAME)
    private val tempFile = File(appContext.filesDir, "$STORAGE_FILE_NAME.tmp")
    private val mutex = Mutex()
    private val initScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _playlists = MutableStateFlow(listOf(createDefaultWatchLater()))
    val playlists: StateFlow<List<LocalPlaylist>> = _playlists.asStateFlow()

    @Volatile
    private var loadedFromDisk = false

    init {
        initScope.launch {
            ensureLoaded()
        }
    }

    suspend fun ensureLoaded() {
        if (loadedFromDisk) return
        mutex.withLock {
            if (loadedFromDisk) return
            val loaded = withContext(ioDispatcher) { readFromDisk() }
            _playlists.value = ensureDefaultPlaylistExists(loaded)
            loadedFromDisk = true
        }
    }

    suspend fun createPlaylist(
        name: String,
        initialItems: List<PlaylistVideoItem> = emptyList()
    ): LocalPlaylist? {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        ensureLoaded()
        return mutex.withLock {
            val now = System.currentTimeMillis()
            val dedupedItems = initialItems
                .distinctBy { it.videoId }
                .map { item -> if (item.addedAtMs > 0L) item else item.copy(addedAtMs = now) }
            val created = LocalPlaylist(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                items = dedupedItems,
                isSystemDefault = false,
                updatedAtMs = now
            )
            val updated = _playlists.value + created
            persistAndEmit(updated)
            created
        }
    }

    suspend fun renamePlaylist(playlistId: String, newName: String): Boolean {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return false
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            if (target.isSystemDefault || target.name == cleanName) return@withLock false
            val now = System.currentTimeMillis()
            val updated = current.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(name = cleanName, updatedAtMs = now)
                } else {
                    playlist
                }
            }
            persistAndEmit(updated)
            true
        }
    }

    suspend fun deletePlaylist(playlistId: String): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            if (target.isSystemDefault) return@withLock false
            val updated = ensureDefaultPlaylistExists(current.filterNot { it.id == playlistId })
            persistAndEmit(updated)
            true
        }
    }

    suspend fun addVideoToPlaylist(playlistId: String, item: PlaylistVideoItem): Boolean {
        if (item.videoId.isBlank()) return false
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            if (target.items.any { it.videoId == item.videoId }) return@withLock false
            val now = System.currentTimeMillis()
            val normalized = item.copy(addedAtMs = now)
            val updated = current.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(items = playlist.items + normalized, updatedAtMs = now)
                } else {
                    playlist
                }
            }
            persistAndEmit(updated)
            true
        }
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            val filtered = target.items.filterNot { it.videoId == videoId }
            if (filtered.size == target.items.size) return@withLock false
            val now = System.currentTimeMillis()
            val updated = current.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(items = filtered, updatedAtMs = now)
                } else {
                    playlist
                }
            }
            persistAndEmit(updated)
            true
        }
    }

    suspend fun toggleVideoInPlaylist(playlistId: String, item: PlaylistVideoItem): Boolean {
        if (item.videoId.isBlank()) return false
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            val exists = target.items.any { it.videoId == item.videoId }
            val now = System.currentTimeMillis()
            val updatedItems = if (exists) {
                target.items.filterNot { it.videoId == item.videoId }
            } else {
                target.items + item.copy(addedAtMs = now)
            }
            val updated = current.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(items = updatedItems, updatedAtMs = now)
                } else {
                    playlist
                }
            }
            persistAndEmit(updated)
            !exists
        }
    }

    suspend fun moveVideo(playlistId: String, fromIndex: Int, toIndex: Int): Boolean {
        ensureLoaded()
        return mutex.withLock {
            val current = _playlists.value
            val target = current.firstOrNull { it.id == playlistId } ?: return@withLock false
            if (fromIndex !in target.items.indices ||
                toIndex !in target.items.indices ||
                fromIndex == toIndex
            ) {
                return@withLock false
            }
            val mutable = target.items.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            val now = System.currentTimeMillis()
            val updated = current.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(items = mutable, updatedAtMs = now)
                } else {
                    playlist
                }
            }
            persistAndEmit(updated)
            true
        }
    }

    suspend fun saveRemotePlaylistAsLocal(
        name: String,
        items: List<PlaylistVideoItem>
    ): LocalPlaylist? {
        val resolvedName = name.trim().ifBlank { "Danh sách phát YouTube" }
        return createPlaylist(name = resolvedName, initialItems = items)
    }

    fun isVideoSaved(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        return _playlists.value.any { playlist ->
            playlist.items.any { it.videoId == videoId }
        }
    }

    private suspend fun persistAndEmit(updated: List<LocalPlaylist>) {
        withContext(ioDispatcher) {
            writeAtomically(updated)
        }
        _playlists.value = updated
    }

    private fun ensureDefaultPlaylistExists(source: List<LocalPlaylist>): List<LocalPlaylist> {
        val existingDefault = source.firstOrNull { it.id == DEFAULT_WATCH_LATER_ID }
        if (existingDefault != null) {
            val normalizedDefault = existingDefault.copy(
                name = DEFAULT_WATCH_LATER_NAME,
                isSystemDefault = true
            )
            val others = source.filterNot { it.id == DEFAULT_WATCH_LATER_ID }
            return listOf(normalizedDefault) + others
        }
        return listOf(createDefaultWatchLater()) + source
    }

    private fun createDefaultWatchLater(): LocalPlaylist = LocalPlaylist(
        id = DEFAULT_WATCH_LATER_ID,
        name = DEFAULT_WATCH_LATER_NAME,
        items = emptyList(),
        isSystemDefault = true,
        updatedAtMs = System.currentTimeMillis()
    )

    private fun readFromDisk(): List<LocalPlaylist> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val text = storageFile.readText(Charsets.UTF_8)
            if (text.isBlank()) return emptyList()
            val root = JSONObject(text)
            val array = root.optJSONArray("playlists") ?: return emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    val isDefault = obj.optBoolean("isSystemDefault", id == DEFAULT_WATCH_LATER_ID)
                    val updatedAt = obj.optLong("updatedAtMs", System.currentTimeMillis())
                    val itemsArray = obj.optJSONArray("items") ?: JSONArray()
                    val items = buildList {
                        for (j in 0 until itemsArray.length()) {
                            val itemObj = itemsArray.optJSONObject(j) ?: continue
                            val videoId = itemObj.optString("videoId").trim()
                            if (videoId.isEmpty()) continue
                            add(
                                PlaylistVideoItem(
                                    videoId = videoId,
                                    title = itemObj.optString("title").ifBlank { "Video YouTube" },
                                    channelName = itemObj.optString("channelName").ifBlank { "YouTube" },
                                    thumbnailUrl = itemObj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                                    durationSeconds = itemObj.optLong("durationSeconds", 0L).coerceAtLeast(0L),
                                    addedAtMs = itemObj.optLong("addedAtMs", updatedAt)
                                )
                            )
                        }
                    }
                    add(
                        LocalPlaylist(
                            id = id,
                            name = name,
                            items = items,
                            isSystemDefault = isDefault,
                            updatedAtMs = updatedAt
                        )
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeAtomically(playlists: List<LocalPlaylist>) {
        val root = JSONObject()
        val array = JSONArray()
        for (playlist in playlists) {
            val playlistObj = JSONObject().apply {
                put("id", playlist.id)
                put("name", playlist.name)
                put("isSystemDefault", playlist.isSystemDefault)
                put("updatedAtMs", playlist.updatedAtMs)
                val itemsArray = JSONArray()
                for (item in playlist.items) {
                    itemsArray.put(
                        JSONObject().apply {
                            put("videoId", item.videoId)
                            put("title", item.title)
                            put("channelName", item.channelName)
                            put("thumbnailUrl", item.thumbnailUrl.orEmpty())
                            put("durationSeconds", item.durationSeconds)
                            put("addedAtMs", item.addedAtMs)
                        }
                    )
                }
                put("items", itemsArray)
            }
            array.put(playlistObj)
        }
        root.put("version", 1)
        root.put("playlists", array)

        storageFile.parentFile?.mkdirs()
        tempFile.writeText(root.toString(), Charsets.UTF_8)
        if (!tempFile.renameTo(storageFile)) {
            if (storageFile.exists()) {
                storageFile.delete()
            }
            if (!tempFile.renameTo(storageFile)) {
                tempFile.copyTo(storageFile, overwrite = true)
                tempFile.delete()
            }
        }
    }

    companion object {
        private const val STORAGE_FILE_NAME = "puretube_playlists.json"
        const val DEFAULT_WATCH_LATER_ID = "watch_later"
        const val DEFAULT_WATCH_LATER_NAME = "Xem sau"
    }
}
