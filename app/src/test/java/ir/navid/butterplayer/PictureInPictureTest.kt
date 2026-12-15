package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPictureTest {

    @Test
    fun unknownVideoSizeGivesNoAspectRatio() {
        assertNull(pipWindowRatio(0, 0))
        assertNull(pipWindowRatio(1920, 0))
        assertNull(pipWindowRatio(0, 1080))
    }

    @Test
    fun usualSizesPassThroughExact() {
        assertEquals(1920 to 1080, pipWindowRatio(1920, 1080))
        assertEquals(1440 to 1080, pipWindowRatio(1440, 1080))
        assertEquals(1080 to 1920, pipWindowRatio(1080, 1920))
    }

    @Test
    fun veryTallVideoClampsToTheLowerBound() {
        assertEquals(100 to 239, pipWindowRatio(360, 1280))
    }

    @Test
    fun veryWideVideoClampsToTheUpperBound() {
        assertEquals(239 to 100, pipWindowRatio(2560, 720))
    }

    @Test
    fun enteringPictureInPictureNeedsTheFeatureAPlayingVideoAndNoBlocks() {
        assertTrue(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = true,
                selectedUriString = "content://video",
                isPlaying = true,
                softwarePlaybackOffer = null,
                playbackError = null,
            ),
        )
    }

    @Test
    fun aDisabledMiniPlayerDoesNotEnterPictureInPicture() {
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = false,
                hasPictureInPictureFeature = true,
                selectedUriString = "content://video",
                isPlaying = true,
                softwarePlaybackOffer = null,
                playbackError = null,
            ),
        )
    }

    @Test
    fun aDeviceWithoutPictureInPictureDoesNotEnterIt() {
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = false,
                selectedUriString = "content://video",
                isPlaying = true,
                softwarePlaybackOffer = null,
                playbackError = null,
            ),
        )
    }

    @Test
    fun aPausedOrUnselectedVideoDoesNotEnterPictureInPicture() {
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = true,
                selectedUriString = "content://video",
                isPlaying = false,
                softwarePlaybackOffer = null,
                playbackError = null,
            ),
        )
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = true,
                selectedUriString = null,
                isPlaying = true,
                softwarePlaybackOffer = null,
                playbackError = null,
            ),
        )
    }

    @Test
    fun aSoftwareOfferOrErrorKeepsThePlainPauseRule() {
        val offer = SoftwarePlaybackOffer(
            uriString = "content://video",
            mediaRequestId = 1,
            failurePositionMs = 0L,
            decoderName = "c2.android.av1-dav1d.decoder",
        )
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = true,
                selectedUriString = "content://video",
                isPlaying = true,
                softwarePlaybackOffer = offer,
                playbackError = null,
            ),
        )
        assertFalse(
            shouldEnterPictureInPicture(
                miniPlayerEnabled = true,
                hasPictureInPictureFeature = true,
                selectedUriString = "content://video",
                isPlaying = true,
                softwarePlaybackOffer = null,
                playbackError = "Playback failed.",
            ),
        )
    }

    @Test
    fun dismissingTheMiniPlayerContinuesAudioOnlyWithEverythingSet() {
        assertTrue(
            shouldContinueAudioAfterPictureInPictureDismissal(
                backgroundPlaybackEnabled = true,
                selectedUriString = "content://video",
                isPlaying = true,
            ),
        )
    }

    @Test
    fun dismissingTheMiniPlayerStopsWithoutBackgroundPlayback() {
        assertFalse(
            shouldContinueAudioAfterPictureInPictureDismissal(
                backgroundPlaybackEnabled = false,
                selectedUriString = "content://video",
                isPlaying = true,
            ),
        )
    }

    @Test
    fun dismissingTheMiniPlayerStopsAPausedOrUnselectedVideo() {
        assertFalse(
            shouldContinueAudioAfterPictureInPictureDismissal(
                backgroundPlaybackEnabled = true,
                selectedUriString = "content://video",
                isPlaying = false,
            ),
        )
        assertFalse(
            shouldContinueAudioAfterPictureInPictureDismissal(
                backgroundPlaybackEnabled = true,
                selectedUriString = null,
                isPlaying = true,
            ),
        )
    }
}
