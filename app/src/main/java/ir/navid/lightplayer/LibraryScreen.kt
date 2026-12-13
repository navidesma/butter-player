package ir.navid.lightplayer

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Locale

data class LibraryVideo(
    val uriString: String,
    val displayName: String,
    val relativePath: String,
    val durationMs: Long,
    val modifiedAtEpochMs: Long,
    val progress: PlaybackProgress?,
)

private data class LibraryFolder(
    val path: String,
    val displayName: String,
    val videoCount: Int,
)

private enum class LibrarySort(val label: String) {
    NEWEST("Newest"),
    NAME("Name"),
    DURATION("Duration"),
}

private class VideoThumbnailLoader(private val context: Context) {
    private val cache = object : LruCache<String, Bitmap>(24) {}
    private val extractionSemaphore = Semaphore(permits = 2)

    suspend fun load(uriString: String): Bitmap? {
        cache.get(uriString)?.let { return it }

        return extractionSemaphore.withPermit {
            cache.get(uriString)?.let { return@withPermit it }
            currentCoroutineContext().ensureActive()

            val uri = Uri.parse(uriString)
            val thumbnail = extractVideoFrame(uri)
                ?: runCatching { context.contentResolver.loadThumbnail(uri, Size(192, 108), null) }.getOrNull()
            currentCoroutineContext().ensureActive()
            thumbnail?.also { bitmap ->
                cache.put(uriString, bitmap)
            }
        }
    }

    private fun extractVideoFrame(uri: Uri): Bitmap? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: return@runCatching null
            retriever.getScaledFrameAtTime(
                durationMs * 300L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                192,
                108,
            )
        } finally {
            retriever.release()
        }
    }.getOrNull()
}

@Composable
fun LibraryScreen(
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    isLoading: Boolean,
    hasVideoAccess: Boolean,
    currentFolderPath: String,
    onRequestVideoAccess: () -> Unit,
    onRefresh: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenParentFolder: () -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
    onOpenSettings: () -> Unit,
    message: String?,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSortName by rememberSaveable { mutableStateOf(LibrarySort.NEWEST.name) }
    var isSortMenuVisible by remember { mutableStateOf(false) }
    val selectedSort = LibrarySort.valueOf(selectedSortName)
    val trimmedSearchQuery = searchQuery.trim()
    val visibleVideos = remember(videos, currentFolderPath) {
        videos.filter { it.relativePath == currentFolderPath }
    }
    val childFolders = remember(videos, currentFolderPath) {
        videos.childFoldersAt(currentFolderPath)
    }
    val isFiltering = hasVideoAccess && trimmedSearchQuery.isNotEmpty()
    val matchesSearch = remember(trimmedSearchQuery) {
        { displayName: String ->
            trimmedSearchQuery.isEmpty() || displayName.contains(trimmedSearchQuery, ignoreCase = true)
        }
    }
    val filteredVideos = if (isFiltering) visibleVideos.filter { matchesSearch(it.displayName) } else visibleVideos
    val filteredMostRecent = mostRecent?.takeIf { progress ->
        visibleVideos.any { it.uriString == progress.uri } && (!isFiltering || matchesSearch(progress.displayName))
    }
    val sortedVideos = remember(filteredVideos, selectedSort) {
        when (selectedSort) {
            LibrarySort.NEWEST -> filteredVideos.sortedByDescending { it.modifiedAtEpochMs }
            LibrarySort.NAME -> filteredVideos.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
            LibrarySort.DURATION -> filteredVideos.sortedByDescending { it.durationMs }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Library", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasVideoAccess && visibleVideos.isNotEmpty()) {
                    Box {
                        TextButton(onClick = { isSortMenuVisible = true }) {
                            Text("Sort: ${selectedSort.label}")
                        }
                        DropdownMenu(
                            expanded = isSortMenuVisible,
                            onDismissRequest = { isSortMenuVisible = false },
                        ) {
                            LibrarySort.values().forEach { sort ->
                                DropdownMenuItem(
                                    text = { Text(if (sort == selectedSort) "• ${sort.label}" else sort.label) },
                                    onClick = {
                                        selectedSortName = sort.name
                                        isSortMenuVisible = false
                                    },
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = onRefresh) {
                    Text("Refresh")
                }
                TextButton(onClick = onOpenVideo) {
                    Text("Open video")
                }
                TextButton(onClick = onOpenSettings) {
                    Text("Settings")
                }
            }
        }

        if (hasVideoAccess && visibleVideos.isNotEmpty()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("Search videos") },
                singleLine = true,
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        TextButton(onClick = { searchQuery = "" }) {
                            Text("Clear")
                        }
                    }
                } else {
                    null
                },
            )
        }

        if (message != null) {
            Text(
                message,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        when {
            isLoading -> LoadingLibrary()
            !hasVideoAccess && mostRecent == null -> LibraryPermissionState(onRequestVideoAccess)
            videos.isEmpty() && mostRecent == null -> EmptyLibrary()
            else -> LibraryList(
                currentFolderPath = currentFolderPath,
                childFolders = childFolders,
                videos = sortedVideos,
                mostRecent = filteredMostRecent,
                hasVideoAccess = hasVideoAccess,
                isFiltering = isFiltering,
                onRequestVideoAccess = onRequestVideoAccess,
                onOpenFolder = { path ->
                    searchQuery = ""
                    onOpenFolder(path)
                },
                onOpenParentFolder = {
                    searchQuery = ""
                    onOpenParentFolder()
                },
                onSelectVideo = onSelectVideo,
            )
        }
    }
}

@Composable
private fun LoadingLibrary() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun LibraryPermissionState(onRequestVideoAccess: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Allow video access to browse this device.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRequestVideoAccess) {
            Text("Allow video access")
        }
    }
}

@Composable
private fun EmptyLibrary() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No videos found", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun LibraryList(
    currentFolderPath: String,
    childFolders: List<LibraryFolder>,
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    hasVideoAccess: Boolean,
    isFiltering: Boolean,
    onRequestVideoAccess: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenParentFolder: () -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
) {
    val context = LocalContext.current
    val thumbnailLoader = remember(context.applicationContext) {
        VideoThumbnailLoader(context.applicationContext)
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (currentFolderPath.isNotEmpty()) {
            item {
                TextButton(onClick = onOpenParentFolder) {
                    Text("Up")
                }
                Text(
                    currentFolderPath.substringAfterLast('/'),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
        if (isFiltering && videos.isEmpty()) {
            item {
                Spacer(modifier = Modifier.height(24.dp))
                Text("No matching videos", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            }
        }
        if (!hasVideoAccess) {
            item {
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = onRequestVideoAccess) {
                    Text("Allow video access")
                }
            }
        } else {
            if (childFolders.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(20.dp))
                    Text("Folders", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                }
                items(childFolders, key = { it.path }) { folder ->
                    FolderRow(folder = folder, onClick = { onOpenFolder(folder.path) })
                    HorizontalDivider()
                }
            }
            if (videos.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(20.dp))
                    Text("Videos", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                }
            }
            items(videos, key = { it.uriString }) { video ->
                VideoRow(
                    uriString = video.uriString,
                    displayName = video.displayName,
                    durationMs = video.durationMs,
                    progress = video.progress,
                    thumbnailLoader = thumbnailLoader,
                    isLastPlayed = video.uriString == mostRecent?.uri,
                    onClick = { onSelectVideo(video.uriString, video.displayName) },
                )
                HorizontalDivider()
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun FolderRow(folder: LibraryFolder, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(folder.displayName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Text(
                "${folder.videoCount} ${if (folder.videoCount == 1) "video" else "videos"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun VideoRow(
    uriString: String,
    displayName: String,
    durationMs: Long,
    progress: PlaybackProgress?,
    thumbnailLoader: VideoThumbnailLoader,
    isLastPlayed: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VideoThumbnail(uriString, thumbnailLoader)
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isLastPlayed) {
                Text(
                    "Last played",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatTime(durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                progress?.let {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${progressPercent(it)}% watched",
                        style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            progress?.let {
                LinearProgressIndicator(
                    progress = { playbackFraction(it) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun VideoThumbnail(uriString: String, thumbnailLoader: VideoThumbnailLoader) {
    val thumbnail by produceState<Bitmap?>(initialValue = null, uriString, thumbnailLoader) {
        value = withContext(Dispatchers.IO) { thumbnailLoader.load(uriString) }
    }
    Box(
        modifier = Modifier
            .size(width = 112.dp, height = 63.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        thumbnail?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun playbackFraction(progress: PlaybackProgress): Float =
    if (progress.durationMs <= 0L) 0f else (progress.positionMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)

private fun progressPercent(progress: PlaybackProgress): Int = (playbackFraction(progress) * 100).toInt()

private fun List<LibraryVideo>.childFoldersAt(currentFolderPath: String): List<LibraryFolder> {
    val currentSegments = currentFolderPath.pathSegments()
    val videoCountsByFolder = linkedMapOf<List<String>, Int>()

    forEach { video ->
        val segments = video.relativePath.pathSegments()
        if (segments.size <= currentSegments.size || !segments.hasPrefix(currentSegments)) return@forEach

        val childSegments = segments.take(currentSegments.size + 1)
        videoCountsByFolder[childSegments] = (videoCountsByFolder[childSegments] ?: 0) + 1
    }

    return videoCountsByFolder
        .map { (segments, videoCount) ->
            LibraryFolder(
                path = segments.joinToString("/"),
                displayName = segments.last(),
                videoCount = videoCount,
            )
        }
        .sortedBy { it.displayName.lowercase(Locale.ROOT) }
}

private fun String.pathSegments(): List<String> =
    trim('/').split('/').filter { it.isNotBlank() }

private fun List<String>.hasPrefix(prefix: List<String>): Boolean =
    prefix.indices.all { index -> get(index) == prefix[index] }

suspend fun Context.libraryVideos(progress: List<PlaybackProgress>): List<LibraryVideo> =
    withContext(Dispatchers.IO) {
        val progressByUri = progress.associateBy { it.uri }
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_MODIFIED,
        )
        contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val relativePathColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
            buildList {
                while (cursor.moveToNext()) {
                    val uri = Uri.withAppendedPath(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idColumn).toString(),
                    )
                    val uriString = uri.toString()
                    add(
                        LibraryVideo(
                            uriString = uriString,
                            displayName = cursor.getString(nameColumn).orEmpty(),
                            relativePath = cursor.getString(relativePathColumn).orEmpty().trim('/'),
                            durationMs = cursor.getLong(durationColumn).coerceAtLeast(0L),
                            modifiedAtEpochMs = cursor.getLong(modifiedColumn) * 1_000L,
                            progress = progressByUri[uriString],
                        ),
                    )
                }
            }
        }.orEmpty()
    }
