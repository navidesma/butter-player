package ir.navid.butterplayer

import androidx.compose.ui.unit.dp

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
