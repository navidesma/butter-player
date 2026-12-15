package ir.navid.butterplayer

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareVideoDecodingTest {
    @Test
    fun softwareVideoIsExcludedEvenWhenListedBeforeHardware() {
        val software = decoder("software", MimeTypes.VIDEO_H265, hardware = false)
        val hardware = decoder("hardware", MimeTypes.VIDEO_H265, hardware = true)
        val selector = HardwareVideoDecoderSelector { _, _, _ -> listOf(software, hardware) }

        assertEquals(listOf(hardware), selector.getDecoderInfos(MimeTypes.VIDEO_H265, false, false))
    }

    @Test
    fun softwareOnlyVideoHasNoDecoder() {
        val selector = HardwareVideoDecoderSelector { _, _, _ ->
            listOf(decoder("software", MimeTypes.VIDEO_H265, hardware = false))
        }

        assertTrue(selector.getDecoderInfos(MimeTypes.VIDEO_H265, false, false).isEmpty())
    }

    @Test
    fun hardwareOrderAndDecoderRequirementsArePreserved() {
        val first = decoder("first", MimeTypes.VIDEO_H264, hardware = true)
        val second = decoder("second", MimeTypes.VIDEO_H264, hardware = true)
        val delegate = MediaCodecSelector { mimeType, secure, tunneling ->
            assertEquals(MimeTypes.VIDEO_H264, mimeType)
            assertTrue(secure)
            assertTrue(tunneling)
            listOf(first, second)
        }

        assertEquals(
            listOf(first, second),
            HardwareVideoDecoderSelector(delegate).getDecoderInfos(MimeTypes.VIDEO_H264, true, true),
        )
    }

    @Test
    fun softwareAudioRemainsAvailable() {
        val audio = decoder("audio", MimeTypes.AUDIO_AAC, hardware = false)
        val selector = HardwareVideoDecoderSelector { _, _, _ -> listOf(audio) }

        assertEquals(listOf(audio), selector.getDecoderInfos(MimeTypes.AUDIO_AAC, false, false))
    }

    @Test
    fun supportedAudioDoesNotHideUnsupportedVideo() {
        val tracks = Tracks(
            listOf(
                group(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED, selected = true),
                group(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE),
            ),
        )

        assertNotNull(tracks.unsupportedVideoFormat { false })
    }

    @Test
    fun unselectedVideoExceedingHardwareCapabilitiesCannotPlayAudioAlone() {
        val tracks = Tracks(listOf(group(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES)))

        assertNotNull(tracks.unsupportedVideoFormat { true })
    }

    @Test
    fun aSupportedVideoTrackAllowsPlayback() {
        val tracks = Tracks(
            listOf(
                group(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE),
                group(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED, selected = true),
            ),
        )

        assertNull(tracks.unsupportedVideoFormat { false })
    }

    @Test
    fun emptyTracksAndAudioOnlyDoNotProduceHardwareVideoErrors() {
        val audioOnly = Tracks(listOf(group(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED, selected = true)))

        assertNull(Tracks.EMPTY.unsupportedVideoFormat { false })
        assertNull(audioOnly.unsupportedVideoFormat { false })
    }

    @Test
    fun everyHardwareDecoderStaysAnInitCandidate() {
        val first = decoder("first", MimeTypes.VIDEO_H264, hardware = true)
        val second = decoder("second", MimeTypes.VIDEO_H264, hardware = true)

        assertEquals(
            listOf(first, second),
            limitSoftwareDecoderInitCandidates(listOf(first, second)),
        )
    }

    @Test
    fun onlyTheFirstSoftwareDecoderStaysAnInitCandidate() {
        val first = decoder("first", MimeTypes.VIDEO_AV1, hardware = false)
        val second = decoder("second", MimeTypes.VIDEO_AV1, hardware = false)

        assertEquals(
            listOf(first),
            limitSoftwareDecoderInitCandidates(listOf(first, second)),
        )
    }

    @Test
    fun mixedCandidatesKeepTheirOrderAndTheFirstSoftwareDecoder() {
        val hardware = decoder("hardware", MimeTypes.VIDEO_H264, hardware = true)
        val firstSoftware = decoder("first-software", MimeTypes.VIDEO_H264, hardware = false)
        val secondSoftware = decoder("second-software", MimeTypes.VIDEO_H264, hardware = false)

        assertEquals(
            listOf(hardware, firstSoftware),
            limitSoftwareDecoderInitCandidates(listOf(hardware, firstSoftware, secondSoftware)),
        )
    }

    @Test
    fun noCandidatesStayNoCandidates() {
        assertEquals(emptyList<MediaCodecInfo>(), limitSoftwareDecoderInitCandidates(emptyList()))
    }

    private fun decoder(name: String, mimeType: String, hardware: Boolean): MediaCodecInfo =
        MediaCodecInfo.newInstance(
            name, mimeType, mimeType, null, hardware, !hardware, hardware, false, false,
        )

    private fun group(mimeType: String, support: Int, selected: Boolean = false): Tracks.Group =
        Tracks.Group(
            TrackGroup(mimeType, Format.Builder().setSampleMimeType(mimeType).build()),
            false,
            intArrayOf(support),
            booleanArrayOf(selected),
        )
}
