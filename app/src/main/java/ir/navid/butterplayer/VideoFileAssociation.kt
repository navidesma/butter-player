package ir.navid.butterplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

internal const val SHARE_NOT_VIDEO_MESSAGE = "This file is not a video."
internal const val SHARE_NOT_LOCAL_MESSAGE = "This file is not a local video."
internal const val SHARE_UNREADABLE_MESSAGE = "Could not open this video."

/**
 * What a single incoming intent means for playback. This is decided from intent fields alone so
 * the rules stay testable without a device; the provider check that follows an [Open] result is
 * a separate step.
 */
internal sealed interface VideoShareTarget {
    /** Not a video view request: the launcher, or a `View` intent without local video data. */
    object Ignore : VideoShareTarget

    /** A local video URI to open through the normal video-selection pipeline. */
    data class Open(val uriString: String) : VideoShareTarget

    /** A video view request this app will not open; [message] is reported in the library. */
    data class Unsupported(val message: String) : VideoShareTarget
}

/**
 * The provider-side result of trying to open a resolved [VideoShareTarget.Open] URI.
 */
internal sealed interface SharedVideoCheck {
    data class Available(val uriString: String, val displayName: String?) : SharedVideoCheck

    data class Unavailable(val message: String) : SharedVideoCheck
}

/**
 * The only URI schemes an `Open with` handoff can play. Streaming and remote schemes are out of
 * scope: the player handles local files, and offering to open a remote URL would promise
 * playback the decoding policy and resume storage were not built for.
 */
private val SHARED_VIDEO_SCHEMES = setOf("content", "file")

/**
 * Container MIME types senders use for MP4 and Matroska files instead of a video wildcard
 * type. The manifest filters stay narrower than this list: `application/octet-stream` is
 * accepted here only because an explicit handoff from a naive sender can still be a real
 * video, while declaring it in a filter would route every untyped binary through the player.
 */
private val SHARED_VIDEO_CONTAINER_MIME_TYPES = setOf(
    "application/x-matroska",
    "application/x-matroska-3d",
    "application/mp4",
    "application/octet-stream",
)

/**
 * Resolves an incoming intent into a [VideoShareTarget]. A `null` MIME type is allowed: the
 * declared type is the sender's word, not proof, and playback itself is what decides whether
 * the file is really video.
 */
internal fun resolveVideoShareTarget(
    action: String?,
    uriString: String?,
    mimeType: String?,
): VideoShareTarget {
    if (action != Intent.ACTION_VIEW) return VideoShareTarget.Ignore
    if (uriString == null) return VideoShareTarget.Ignore

    val scheme = uriString.schemeOfUriString()
    if (scheme !in SHARED_VIDEO_SCHEMES) return VideoShareTarget.Unsupported(SHARE_NOT_LOCAL_MESSAGE)
    if (mimeType != null && !mimeType.isDeclaredVideoType()) {
        return VideoShareTarget.Unsupported(SHARE_NOT_VIDEO_MESSAGE)
    }
    return VideoShareTarget.Open(uriString)
}

internal fun Intent.videoShareTarget(): VideoShareTarget =
    resolveVideoShareTarget(action = action, uriString = dataString, mimeType = type)

private fun String.schemeOfUriString(): String =
    substringBefore(':', missingDelimiterValue = "").lowercase(Locale.ROOT)

private fun String.isDeclaredVideoType(): Boolean =
    startsWith("video/", ignoreCase = true) || lowercase(Locale.ROOT) in SHARED_VIDEO_CONTAINER_MIME_TYPES

/**
 * Checks that the content provider behind [uriString] really hands over readable bytes and
 * resolves its display name. The provider check runs off the main thread: a provider can take
 * its time, and an unreadable or revoked URI must stop the handoff rather than reach the player
 * as a confused decode failure.
 */
internal suspend fun Context.checkSharedVideo(uriString: String): SharedVideoCheck =
    withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriString)
        val displayName = runCatching { displayName(uri) }.getOrNull()
        val isReadable = runCatching {
            contentResolver.openFileDescriptor(uri, "r")?.use { } != null
        }.getOrDefault(false)
        if (isReadable) {
            SharedVideoCheck.Available(uriString, displayName ?: uri.lastPathSegment)
        } else {
            SharedVideoCheck.Unavailable(SHARE_UNREADABLE_MESSAGE)
        }
    }

internal fun Context.displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
