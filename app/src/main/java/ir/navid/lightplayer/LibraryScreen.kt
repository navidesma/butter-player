package ir.navid.lightplayer

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class LibraryVideo(
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
    val modifiedAtEpochMs: Long,
    val progress: PlaybackProgress?,
)

@Composable
fun LibraryScreen(
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    isLoading: Boolean,
    hasVideoAccess: Boolean,
    onRequestVideoAccess: () -> Unit,
    onOpenVideo: () -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Library", style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = onOpenVideo) {
                Text("Open video")
            }
        }

        when {
            isLoading -> LoadingLibrary()
            !hasVideoAccess && mostRecent == null -> LibraryPermissionState(onRequestVideoAccess)
            videos.isEmpty() && mostRecent == null -> EmptyLibrary()
            else -> LibraryList(videos, mostRecent, hasVideoAccess, onRequestVideoAccess, onSelectVideo)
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
        Text("Allow video access to browse this device.", style = MaterialTheme.typography.bodyLarge)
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
        Text("No videos found", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun LibraryList(
    videos: List<LibraryVideo>,
    mostRecent: PlaybackProgress?,
    hasVideoAccess: Boolean,
    onRequestVideoAccess: () -> Unit,
    onSelectVideo: (uriString: String, displayName: String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        mostRecent?.let { progress ->
            item {
                Spacer(modifier = Modifier.height(20.dp))
                Text("Last played", style = MaterialTheme.typography.titleMedium)
                VideoRow(
                    displayName = progress.displayName,
                    durationMs = progress.durationMs,
                    progress = progress,
                    onClick = { onSelectVideo(progress.uri, progress.displayName) },
                )
                HorizontalDivider()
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
            item {
                Spacer(modifier = Modifier.height(20.dp))
                Text("Videos", style = MaterialTheme.typography.titleMedium)
            }
            items(videos, key = { it.uriString }) { video ->
                VideoRow(
                    displayName = video.displayName,
                    durationMs = video.durationMs,
                    progress = video.progress,
                    onClick = { onSelectVideo(video.uriString, video.displayName) },
                )
                HorizontalDivider()
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun VideoRow(
    displayName: String,
    durationMs: Long,
    progress: PlaybackProgress?,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = displayName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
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

private fun playbackFraction(progress: PlaybackProgress): Float =
    if (progress.durationMs <= 0L) 0f else (progress.positionMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)

private fun progressPercent(progress: PlaybackProgress): Int = (playbackFraction(progress) * 100).toInt()

suspend fun Context.libraryVideos(progress: List<PlaybackProgress>): List<LibraryVideo> =
    withContext(Dispatchers.IO) {
        val progressByUri = progress.associateBy { it.uri }
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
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
                            durationMs = cursor.getLong(durationColumn).coerceAtLeast(0L),
                            modifiedAtEpochMs = cursor.getLong(modifiedColumn) * 1_000L,
                            progress = progressByUri[uriString],
                        ),
                    )
                }
            }
        }.orEmpty()
    }
