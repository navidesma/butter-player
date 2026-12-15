package ir.navid.lightplayer

import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The library header keeps its title and its actions on one row while the window is at least this
 * wide. Anything narrower — a phone in portrait — stacks the actions under the title, so every
 * header control stays reachable without the row overflowing or scrolling.
 */
internal val COMPACT_HEADER_MAX_WIDTH = 560.dp

/**
 * The folder path a breadcrumb row or a `MediaStore` relative path names, outside in, with the
 * empty list meaning the library root: "Movies/2024" is ["Movies", "2024"].
 */
internal fun folderPathSegments(folderPath: String): List<String> =
    folderPath.trim('/').split('/').filter { it.isNotBlank() }

/**
 * The one ancestor the library opens when a user step takes one folder up from [folderPath]:
 * the path without its last segment, or the empty root when [folderPath] is already the root.
 * The library root is where Android Back leaves the library and Hands control back to Android.
 */
internal fun parentFolderPath(folderPath: String): String {
    val segments = folderPathSegments(folderPath)
    if (segments.isEmpty()) return ""
    return segments.take(segments.size - 1).joinToString("/")
}

/**
 * Whether Android Back has something to consume on the library path — a settings screen to close,
 * a player to leave, or a parent folder to step into. At the library root nothing applies, so
 * Back is left to Android and leaves the app instead of being swallowed.
 */
internal fun isAndroidBackConsumedByLibrary(
    isSettingsOpen: Boolean,
    isPlayerOpen: Boolean,
    currentFolderPath: String,
): Boolean = isSettingsOpen || isPlayerOpen || folderPathSegments(currentFolderPath).isNotEmpty()

/**
 * The length of the open/close handoff between the library and the player, scaled by the system's
 * animator duration scale: the developer option slows the handoff along with every other animator
 * and switches it off at 0, where the handoff becomes an instant cut.
 */
internal fun scaledTransitionDurationMs(baseTransitionMs: Int, animatorScale: Float): Int =
    (baseTransitionMs * animatorScale).roundToInt().coerceAtLeast(0)
