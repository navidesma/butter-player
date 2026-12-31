package ir.navid.butterplayer

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LibraryDeletionResult(
    val requested: Int,
    val deleted: Int,
    val cancelled: Boolean,
) {
    val message: String
        get() {
            val videoCount = if (deleted == 1) "1 video" else "$deleted videos"
            return when {
                cancelled && deleted == 0 -> "Deletion cancelled."
                cancelled -> "Deletion cancelled. Deleted $videoCount."
                deleted == requested -> "Deleted $videoCount."
                deleted == 0 && requested == 1 -> "Could not delete the video."
                deleted == 0 -> "Could not delete the selected videos."
                else -> "Deleted $deleted of $requested videos."
            }
        }
}

@RequiresApi(Build.VERSION_CODES.R)
internal suspend fun deleteLibraryVideos(
    resolver: ContentResolver,
    uris: List<Uri>,
    approve: suspend (IntentSenderRequest) -> Boolean,
): LibraryDeletionResult {
    var deleted = 0
    var cancelled = false
    try {
        // Android 16 limits requests to 2,000 URIs for apps targeting API 36.
        for (batch in uris.chunked(2_000)) {
            val existing = withContext(Dispatchers.IO) { batch.filter { resolver.containsVideo(it) } }
            if (existing.isEmpty()) continue
            val request = withContext(Dispatchers.IO) {
                MediaStore.createDeleteRequest(resolver, existing)
            }
            if (!approve(IntentSenderRequest.Builder(request.intentSender).build())) {
                cancelled = true
                break
            }
            for (uri in existing) {
                if (withContext(Dispatchers.IO) { !resolver.containsVideo(uri) }) deleted++
            }
        }
    } catch (cancelledOperation: CancellationException) {
        throw cancelledOperation
    } catch (_: SecurityException) {
        // Access can change while the user is confirming a request.
    } catch (_: IllegalArgumentException) {
        // MediaStore may reject an item whose storage volume became unavailable.
    } catch (_: IllegalStateException) {
        // The provider or activity may no longer be available.
    }
    return LibraryDeletionResult(uris.size, deleted, cancelled)
}

private fun ContentResolver.containsVideo(uri: Uri): Boolean =
    checkNotNull(query(uri, arrayOf(BaseColumns._ID), null, null, null)).use { it.moveToFirst() }
