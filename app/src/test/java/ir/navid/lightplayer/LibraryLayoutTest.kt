package ir.navid.lightplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun parentFolderPath_dropsTheLastSegment() {
        assertEquals("Movies", parentFolderPath("Movies/2024"))
    }

    @Test
    fun parentFolderPath_staysAtTheRootForAFolderDirectlyUnderIt() {
        assertEquals("", parentFolderPath("Movies"))
    }

    @Test
    fun parentFolderPath_staysAtTheRootAtTheRoot() {
        assertEquals("", parentFolderPath(""))
    }

    @Test
    fun androidBackIsConsumedWhileSettingsAreOpenOrPlaybackRunsOrAFolderIsOpen() {
        assertTrue(isAndroidBackConsumedByLibrary(isSettingsOpen = true, isPlayerOpen = false, currentFolderPath = ""))
        assertTrue(isAndroidBackConsumedByLibrary(isSettingsOpen = false, isPlayerOpen = true, currentFolderPath = ""))
        assertTrue(isAndroidBackConsumedByLibrary(isSettingsOpen = false, isPlayerOpen = false, currentFolderPath = "Movies"))
    }

    @Test
    fun androidBackIsLeftToAndroidAtTheLibraryRoot() {
        assertFalse(isAndroidBackConsumedByLibrary(isSettingsOpen = false, isPlayerOpen = false, currentFolderPath = ""))
    }

    @Test
    fun androidBackIsLeftToAndroidWhenSettingsAndPlaybackAreGoneEvenWithABlankFolderPath() {
        assertFalse(isAndroidBackConsumedByLibrary(isSettingsOpen = false, isPlayerOpen = false, currentFolderPath = "  / "))
        assertFalse(isAndroidBackConsumedByLibrary(isSettingsOpen = false, isPlayerOpen = false, currentFolderPath = "//"))
    }

    @Test
    fun transitionDurationFollowsTheAnimatorScale() {
        assertEquals(180, scaledTransitionDurationMs(baseTransitionMs = 180, animatorScale = 1f))
        assertEquals(90, scaledTransitionDurationMs(baseTransitionMs = 180, animatorScale = 0.5f))
        assertEquals(135, scaledTransitionDurationMs(baseTransitionMs = 180, animatorScale = 0.75f))
    }

    @Test
    fun transitionDurationBecomesAnInstantCutWhenAnimationsAreOff() {
        assertEquals(0, scaledTransitionDurationMs(baseTransitionMs = 180, animatorScale = 0f))
    }

    @Test
    fun transitionDurationNeverGoesNegative() {
        assertEquals(0, scaledTransitionDurationMs(baseTransitionMs = 180, animatorScale = -1f))
    }
}
