package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryLayoutTest {
    @Test
    fun folderPathSegments_splitsRelativePathOutsideIn() {
        assertEquals(listOf("Movies", "2024"), folderPathSegments("Movies/2024"))
    }

    @Test
    fun folderPathSegments_ignoresLeadingTrailingAndDuplicateSeparators() {
        assertEquals(listOf("Movies", "2024"), folderPathSegments("/Movies/2024/"))
        assertEquals(listOf("Movies", "2024"), folderPathSegments("Movies//2024"))
    }

    @Test
    fun folderPathSegments_treatsRootAndBlankAsEmpty() {
        assertEquals(emptyList<String>(), folderPathSegments(""))
        assertEquals(emptyList<String>(), folderPathSegments("/"))
    }
}
