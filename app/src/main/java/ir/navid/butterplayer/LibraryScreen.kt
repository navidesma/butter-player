package ir.navid.butterplayer

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
    val deletionUri: Uri,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    isLibraryActive: Boolean,
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    isLoading: Boolean,
    hasVideoAccess: Boolean,
    currentFolderPath: String,
    onRequestVideoAccess: () -> Unit,
    onRefresh: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
    onOpenSettings: () -> Unit,
    message: String?,
    deletionMessage: String?,
    deletionInProgress: Boolean,
    onDeleteVideos: (List<LibraryVideo>) -> Unit,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSortName by rememberSaveable { mutableStateOf(LibrarySort.NEWEST.name) }
    var isSortMenuVisible by remember { mutableStateOf(false) }
    val canDeleteVideos = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var isSelecting by remember(currentFolderPath) { mutableStateOf(false) }
    var selection by remember(currentFolderPath) { mutableStateOf(emptySet<Uri>()) }

    fun exitSelection() {
        isSelecting = false
        selection = emptySet()
    }

    LaunchedEffect(isLibraryActive) {
        if (!isLibraryActive) {
            isSortMenuVisible = false
            exitSelection()
        }
    }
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
    val visibleSelection = remember(filteredVideos, selection) {
        filteredVideos.filter { it.deletionUri in selection }
    }
    LaunchedEffect(filteredVideos) {
        if (selection.isNotEmpty()) {
            selection = selection.intersect(filteredVideos.map { it.deletionUri }.toSet())
        }
    }

    fun requestDeletion(targets: List<LibraryVideo>) {
        if (!canDeleteVideos || !isLibraryActive || deletionInProgress || targets.isEmpty()) return
        onDeleteVideos(targets)
        exitSelection()
    }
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
    // The list state lives here rather than on the LazyColumn's default: this level is the one
    // whose saveable state actually survives the library layer leaving composition during a
    // player visit, so the scroll position restores alongside the query and the sort choice.
    // The default state is created inside LibraryList, which only composes once the post-return
    // MediaStore re-query finishes, and comes back at the top of the list every time.
    val listState = rememberLazyListState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        BackHandler(enabled = isLibraryActive && isSelecting) { exitSelection() }
        BackHandler(enabled = isLibraryActive && isSortMenuVisible) { isSortMenuVisible = false }

        LibraryHeader(
            showsSortControl = hasVideoAccess && visibleVideos.isNotEmpty(),
            selectedSort = selectedSort,
            isSortMenuVisible = isLibraryActive && isSortMenuVisible,
            onSortMenuVisibilityChange = { isSortMenuVisible = it },
            onSortSelected = { sort ->
                selectedSortName = sort.name
                isSortMenuVisible = false
            },
            onRefresh = onRefresh,
            onOpenVideo = onOpenVideo,
            onOpenSettings = onOpenSettings,
        )

        FolderBreadcrumbs(
            currentFolderPath = currentFolderPath,
            onOpenFolder = { path ->
                searchQuery = ""
                onOpenFolder(path)
            },
            modifier = Modifier.padding(top = 8.dp),
        )

        if (hasVideoAccess && visibleVideos.isNotEmpty()) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("Search videos") },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                },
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

        if (!isSelecting && deletionMessage != null) {
            Text(
                deletionMessage,
                modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (isSelecting) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${visibleSelection.size} selected", style = MaterialTheme.typography.titleSmall)
                TextButton(
                    enabled = visibleSelection.isNotEmpty() && !deletionInProgress,
                    onClick = { requestDeletion(visibleSelection) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    ButtonLeadingIcon(R.drawable.ic_delete)
                    Text("Delete permanently")
                }
                TextButton(onClick = { exitSelection() }) { Text("Cancel") }
            }
        }

        when {
            isLoading -> LoadingLibrary()
            !hasVideoAccess && mostRecent == null -> LibraryPermissionState(onRequestVideoAccess)
            hasVideoAccess && videos.isEmpty() -> EmptyLibrary()
            else -> LibraryList(
                childFolders = childFolders,
                videos = sortedVideos,
                mostRecent = filteredMostRecent,
                hasVideoAccess = hasVideoAccess,
                isFiltering = isFiltering,
                canDeleteVideos = canDeleteVideos,
                isSelecting = isSelecting,
                selection = selection,
                actionsEnabled = !deletionInProgress,
                listState = listState,
                onRequestVideoAccess = onRequestVideoAccess,
                onOpenFolder = { path ->
                    searchQuery = ""
                    onOpenFolder(path)
                },
                onSelectVideo = onSelectVideo,
                onStartSelection = { isSelecting = true },
                onToggleVideo = { video ->
                    isSelecting = true
                    selection = if (video.deletionUri in selection) selection - video.deletionUri
                    else selection + video.deletionUri
                },
                onDeleteVideo = { requestDeletion(listOf(it)) },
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

/**
 * The library's header row. While the window is wide enough the title and its actions share one
 * row; on a narrow window the actions move to their own row and wrap, so every header control
 * stays reachable without the row overflowing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryHeader(
    showsSortControl: Boolean,
    selectedSort: LibrarySort,
    isSortMenuVisible: Boolean,
    onSortMenuVisibilityChange: (Boolean) -> Unit,
    onSortSelected: (LibrarySort) -> Unit,
    onRefresh: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val title = @Composable {
        Text("Library", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
    }
    val actions = @Composable {
        if (showsSortControl) {
            SortControl(
                selectedSort = selectedSort,
                isSortMenuVisible = isSortMenuVisible,
                onSortMenuVisibilityChange = onSortMenuVisibilityChange,
                onSortSelected = onSortSelected,
            )
        }
        TextButton(onClick = onRefresh) {
            ButtonLeadingIcon(R.drawable.ic_refresh)
            Text("Refresh")
        }
        TextButton(onClick = onOpenVideo) {
            ButtonLeadingIcon(R.drawable.ic_open_video)
            Text("Open video")
        }
        TextButton(onClick = onOpenSettings) {
            ButtonLeadingIcon(R.drawable.ic_settings)
            Text("Settings")
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= COMPACT_HEADER_MAX_WIDTH) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                title()
                // The actions take the remaining width and wrap inside it, so a window wide
                // enough for one row keeps one row, while a large accessibility font scale
                // wraps the actions to the next line instead of spilling them past the edge.
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { actions() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                title()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { actions() }
            }
        }
    }
}

@Composable
private fun SortControl(
    selectedSort: LibrarySort,
    isSortMenuVisible: Boolean,
    onSortMenuVisibilityChange: (Boolean) -> Unit,
    onSortSelected: (LibrarySort) -> Unit,
) {
    Box {
        TextButton(onClick = { onSortMenuVisibilityChange(true) }) {
            Text("Sort: ${selectedSort.label}")
        }
        DropdownMenu(
            expanded = isSortMenuVisible,
            onDismissRequest = { onSortMenuVisibilityChange(false) },
        ) {
            LibrarySort.values().forEach { sort ->
                DropdownMenuItem(
                    text = { Text(if (sort == selectedSort) "\u2022 ${sort.label}" else sort.label) },
                    onClick = { onSortSelected(sort) },
                )
            }
        }
    }
}

/**
 * The header's one-line folder path: every ancestor of the current folder is a direct, tappable
 * step back — the library root included — and the current folder is the final crumb. The row
 * scrolls horizontally so a deep path keeps one line, and it follows the path to its end so the
 * folder the user is standing on stays in view.
 */
@Composable
private fun FolderBreadcrumbs(
    currentFolderPath: String,
    onOpenFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = folderPathSegments(currentFolderPath)
    if (segments.isEmpty()) return
    val scrollState = rememberScrollState()
    // The row follows its path to the end whenever the folder changes or the path measures longer
    // for the first time, so the crumb the user is standing on is the one in view rather than the
    // root the row opens at. Instant rather than animated: the row moves with the user's step.
    LaunchedEffect(currentFolderPath, scrollState.maxValue) {
        scrollState.scrollTo(scrollState.maxValue)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crumb(label = "Library", onClick = { onOpenFolder("") })
        segments.forEachIndexed { index, segment ->
            // Cleared, not labelled: the separators are layout, not content, so a screen reader
            // walks the crumbs themselves without a "slash" between every one.
            Text(
                text = "/",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clearAndSetSemantics { },
            )
            if (index == segments.lastIndex) {
                Text(
                    text = segment,
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            } else {
                Crumb(
                    label = segment,
                    onClick = { onOpenFolder(segments.take(index + 1).joinToString("/")) },
                )
            }
        }
    }
}

@Composable
private fun Crumb(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
    childFolders: List<LibraryFolder>,
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    hasVideoAccess: Boolean,
    isFiltering: Boolean,
    canDeleteVideos: Boolean,
    isSelecting: Boolean,
    selection: Set<Uri>,
    actionsEnabled: Boolean,
    listState: LazyListState,
    onRequestVideoAccess: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
    onStartSelection: () -> Unit,
    onToggleVideo: (LibraryVideo) -> Unit,
    onDeleteVideo: (LibraryVideo) -> Unit,
) {
    val context = LocalContext.current
    val thumbnailLoader = remember(context.applicationContext) {
        VideoThumbnailLoader(context.applicationContext)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Videos", style = MaterialTheme.typography.titleMedium)
                        if (canDeleteVideos && !isSelecting) {
                            TextButton(enabled = actionsEnabled, onClick = onStartSelection) {
                                ButtonLeadingIcon(R.drawable.ic_select)
                                Text("Select")
                            }
                        }
                    }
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
                    canDelete = canDeleteVideos,
                    isSelecting = isSelecting,
                    isSelected = video.deletionUri in selection,
                    actionsEnabled = actionsEnabled,
                    onClick = { onSelectVideo(video.uriString, video.displayName) },
                    onToggleSelection = { onToggleVideo(video) },
                    onDelete = { onDeleteVideo(video) },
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
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    canDelete: Boolean,
    isSelecting: Boolean,
    isSelected: Boolean,
    actionsEnabled: Boolean,
    onClick: () -> Unit,
    onToggleSelection: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val rowAction = if (isSelecting) {
        Modifier.toggleable(
            value = isSelected,
            enabled = actionsEnabled,
            role = Role.Checkbox,
            onValueChange = { onToggleSelection() },
        )
    } else if (canDelete) {
        Modifier.combinedClickable(
            enabled = actionsEnabled,
            onClickLabel = "Play",
            onLongClickLabel = "Select video",
            onLongClick = onToggleSelection,
            onClick = onClick,
        )
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowAction)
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
        if (isSelecting) {
            Spacer(Modifier.width(8.dp))
            Checkbox(checked = isSelected, onCheckedChange = null, enabled = actionsEnabled)
        } else if (canDelete) {
            Box {
                IconButton(enabled = actionsEnabled, onClick = { showMenu = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "Actions for $displayName")
                }
                DropdownMenu(expanded = showMenu && actionsEnabled, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Delete permanently", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            showMenu = false
                            onDelete()
                        },
                    )
                }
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
    val currentSegments = folderPathSegments(currentFolderPath)
    val videoCountsByFolder = linkedMapOf<List<String>, Int>()

    forEach { video ->
        val segments = folderPathSegments(video.relativePath)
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
            MediaStore.Video.Media.VOLUME_NAME,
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
            val volumeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.VOLUME_NAME)
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn).toString()
                    val uri = Uri.withAppendedPath(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )
                    val uriString = uri.toString()
                    add(
                        LibraryVideo(
                            uriString = uriString,
                            deletionUri = Uri.withAppendedPath(
                                MediaStore.Video.Media.getContentUri(cursor.getString(volumeColumn)),
                                id,
                            ),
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
