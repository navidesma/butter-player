package ir.navid.butterplayer

import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerOrientationTest {
    @Test
    fun unknownSensorAngleMapsToNothing() {
        assertNull(OrientationEventListener.ORIENTATION_UNKNOWN.toDeviceOrientation())
    }

    @Test
    fun uprightAnglesMapToPortraitEitherWayUp() {
        listOf(0, 30, 150, 180, 210, 330, 359).forEach { angle ->
            assertEquals("angle $angle", PlayerOrientation.PORTRAIT, angle.toDeviceOrientation()?.playerOrientation(naturalLandscape = false))
        }
    }

    @Test
    fun sidewaysAnglesMapToLandscape() {
        listOf(60, 90, 120, 240, 270, 300).forEach { angle ->
            assertEquals("angle $angle", PlayerOrientation.LANDSCAPE, angle.toDeviceOrientation()?.playerOrientation(naturalLandscape = false))
        }
    }

    @Test
    fun intermediateAnglesDoNotCountAsStableHolds() {
        listOf(31, 59, 121, 149, 211, 239, 301, 329).forEach { angle ->
            assertNull(angle.toDeviceOrientation())
        }
    }

    @Test
    fun physicalTopTracksBothDirectionsRelativeToTheDisplay() {
        assertEquals(1, 90.toDeviceOrientation()?.quarterTurnsFromDisplay(0))
        assertEquals(3, 270.toDeviceOrientation()?.quarterTurnsFromDisplay(0))
        assertEquals(1, 0.toDeviceOrientation()?.quarterTurnsFromDisplay(1))
        assertEquals(3, 180.toDeviceOrientation()?.quarterTurnsFromDisplay(1))
        assertEquals(0, 270.toDeviceOrientation()?.quarterTurnsFromDisplay(1))
        assertEquals(0, 90.toDeviceOrientation()?.quarterTurnsFromDisplay(3))
    }

    @Test
    fun sensorAnglesRespectTheDisplaysNaturalOrientation() {
        assertEquals(PlayerOrientation.LANDSCAPE, 0.toDeviceOrientation()?.playerOrientation(naturalLandscape = true))
        assertEquals(PlayerOrientation.PORTRAIT, 90.toDeviceOrientation()?.playerOrientation(naturalLandscape = true))
    }

    @Test
    fun rotateTogglesBetweenTheTwoOrientations() {
        assertEquals(PlayerOrientation.LANDSCAPE, PlayerOrientation.PORTRAIT.toggled())
        assertEquals(PlayerOrientation.PORTRAIT, PlayerOrientation.LANDSCAPE.toggled())
    }

    @Test
    fun orientationsUseExplicitSensorFreeScreenRequests() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            PlayerOrientation.PORTRAIT.requestedOrientation,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            PlayerOrientation.LANDSCAPE.requestedOrientation,
        )
    }

    @Test
    fun firstStableOrientationOppositeTheLockRaisesSuggestion() {
        assertEquals(
            PlayerOrientation.LANDSCAPE,
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.LANDSCAPE,
                lockedOrientation = PlayerOrientation.PORTRAIT,
                previousStableDeviceOrientation = null,
                currentSuggestion = null,
            ),
        )
    }

    @Test
    fun firstStableOrientationMatchingTheLockSuppressesSuggestion() {
        assertNull(
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.PORTRAIT,
                lockedOrientation = PlayerOrientation.PORTRAIT,
                previousStableDeviceOrientation = null,
                currentSuggestion = null,
            ),
        )
    }

    @Test
    fun stableReadingMatchingTheLockDismissesStaleSuggestion() {
        assertNull(
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.PORTRAIT,
                lockedOrientation = PlayerOrientation.PORTRAIT,
                previousStableDeviceOrientation = PlayerOrientation.LANDSCAPE,
                currentSuggestion = PlayerOrientation.LANDSCAPE,
            ),
        )
    }

    @Test
    fun roundTripToLockAndBackReRaisesTheSuggestion() {
        val lock = PlayerOrientation.PORTRAIT
        var previousStable: PlayerOrientation? = null
        var suggestion: PlayerOrientation? = null

        // The device is held landscape: the suggestion appears.
        suggestion = nextRotationSuggestion(PlayerOrientation.LANDSCAPE, lock, previousStable, suggestion)
        previousStable = PlayerOrientation.LANDSCAPE
        assertEquals(PlayerOrientation.LANDSCAPE, suggestion)

        // The device stably returns to the locked orientation while the chip is still showing:
        // the stale suggestion is dismissed so it cannot be tapped for an outdated rotation.
        suggestion = nextRotationSuggestion(PlayerOrientation.PORTRAIT, lock, previousStable, suggestion)
        previousStable = PlayerOrientation.PORTRAIT
        assertNull(suggestion)

        // A later stable move back to the opposite orientation raises a fresh suggestion instead
        // of being deduped away by the earlier one.
        suggestion = nextRotationSuggestion(PlayerOrientation.LANDSCAPE, lock, previousStable, suggestion)
        previousStable = PlayerOrientation.LANDSCAPE
        assertEquals(PlayerOrientation.LANDSCAPE, suggestion)
    }

    @Test
    fun replayedStableReadingDoesNotRepeatAnExpiredSuggestion() {
        // Raised, then the chip expired while the device stayed landscape.
        var suggestion = nextRotationSuggestion(PlayerOrientation.LANDSCAPE, PlayerOrientation.PORTRAIT, null, null)
        assertEquals(PlayerOrientation.LANDSCAPE, suggestion)
        suggestion = null

        // The sensor replays the same landscape reading, whether through band jitter or the
        // watcher re-arming after backgrounding: no repeat.
        assertNull(
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.LANDSCAPE,
                lockedOrientation = PlayerOrientation.PORTRAIT,
                previousStableDeviceOrientation = PlayerOrientation.LANDSCAPE,
                currentSuggestion = suggestion,
            ),
        )
    }

    @Test
    fun replayedStableReadingKeepsTheShowingSuggestion() {
        val suggestion = nextRotationSuggestion(
            deviceOrientation = PlayerOrientation.LANDSCAPE,
            lockedOrientation = PlayerOrientation.PORTRAIT,
            previousStableDeviceOrientation = null,
            currentSuggestion = null,
        )
        assertEquals(
            PlayerOrientation.LANDSCAPE,
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.LANDSCAPE,
                lockedOrientation = PlayerOrientation.PORTRAIT,
                previousStableDeviceOrientation = PlayerOrientation.LANDSCAPE,
                currentSuggestion = suggestion,
            ),
        )
    }

    @Test
    fun unchangedReadingAfterAManualRotateDoesNotSuggest() {
        // The lock was portrait and the device was held portrait; the user then manually locked
        // landscape, so the still-held portrait reading is now the opposite orientation. The
        // sensor only replays the unchanged reading, and that must not raise a suggestion.
        assertNull(
            nextRotationSuggestion(
                deviceOrientation = PlayerOrientation.PORTRAIT,
                lockedOrientation = PlayerOrientation.LANDSCAPE,
                previousStableDeviceOrientation = PlayerOrientation.PORTRAIT,
                currentSuggestion = null,
            ),
        )
    }
}
