package ir.navid.butterplayer

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SoftwareVideoPlaybackTest {
    private val registry = VideoDecoderRegistry {
        listOf(
            videoDecoder("c2.qti.hevc.decoder", MimeTypes.VIDEO_H265, hardware = true),
            videoDecoder("c2.qti.avc.decoder", MimeTypes.VIDEO_H264, hardware = true),
            videoDecoder("c2.android.hevc.decoder", MimeTypes.VIDEO_H265, hardware = false, profiles = setOf(1, 4)),
            videoDecoder("c2.android.avc.decoder", MimeTypes.VIDEO_H264, hardware = false, profiles = setOf(1, 2, 0x40, 0x8000)),
        )
    }

    @Test
    fun hardwareOnlyRegistryOffersNoSoftwareFallback() {
        val hardwareOnly = VideoDecoderRegistry {
            listOf(
                videoDecoder("c2.qti.hevc.decoder", MimeTypes.VIDEO_H265, hardware = true),
                videoDecoder("c2.android.avc.decoder", MimeTypes.VIDEO_H264, hardware = false),
            )
        }

        assertNull(hardwareOnly.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H265)))
        assertNull(
            softwarePlaybackOfferFor(videoFormat(MimeTypes.VIDEO_H265), URI_A, REQUEST_ID, 30_000L, hardwareOnly),
        )
    }

    @Test
    fun missingAndNonVideoFormatsNeverProduceAnOffer() {
        assertNull(registry.firstSoftwareDecoderFor(videoFormat(null)))
        assertNull(registry.firstSoftwareDecoderFor(videoFormat(MimeTypes.AUDIO_AAC)))

        assertNull(softwarePlaybackOfferFor(videoFormat(null), URI_A, REQUEST_ID, 30_000L, registry))
        assertNull(softwarePlaybackOfferFor(videoFormat(MimeTypes.AUDIO_AAC), URI_A, REQUEST_ID, 30_000L, registry))
    }

    @Test
    fun softwareDecoderIsFoundForTheFailedVideoType() {
        assertEquals("c2.android.hevc.decoder", registry.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H265))?.name)
        assertEquals("c2.android.avc.decoder", registry.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H264))?.name)
    }

    @Test
    fun offerIsOnlyBuiltForFormatsTheSoftwareDecoderAdvertises() {
        // HEVC Main 10 (profile 2) is not among the software decoder's advertised profiles, so the
        // retry cannot play it either and the player must show the clear error instead of an offer.
        assertNull(registry.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H265, profile = 2)))
        assertNull(softwarePlaybackOfferFor(videoFormat(MimeTypes.VIDEO_H265, profile = 2), URI_A, REQUEST_ID, 0L, registry))

        // Main profile 1 is advertised, so the offer is built for it.
        assertEquals(
            "c2.android.hevc.decoder",
            registry.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H265, profile = 1))?.name,
        )

        // A decoder that reports no profiles cannot be ruled out by profile alone, so the offer
        // stays available and a format mismatch still fails later with a clear playback error.
        val profileLess = VideoDecoderRegistry {
            listOf(videoDecoder("c2.android.hevc.decoder", MimeTypes.VIDEO_H265, hardware = false, profiles = emptySet()))
        }
        assertEquals(
            "c2.android.hevc.decoder",
            profileLess.firstSoftwareDecoderFor(videoFormat(MimeTypes.VIDEO_H265, profile = 2))?.name,
        )
    }

    @Test
    fun offerCarriesTheFailurePositionAndItsOwnSession() {
        val offer = softwarePlaybackOfferFor(videoFormat(MimeTypes.VIDEO_H265), URI_A, REQUEST_ID, 42_000L, registry)

        assertEquals(URI_A, offer!!.uriString)
        assertEquals(REQUEST_ID, offer.mediaRequestId)
        assertEquals(42_000L, offer.failurePositionMs)
        assertEquals("c2.android.hevc.decoder", offer.decoderName)
        assertTrue(offer.belongsTo(URI_A, REQUEST_ID))
        assertFalse(offer.belongsTo(URI_B, REQUEST_ID))
        assertFalse(offer.belongsTo(URI_A, REQUEST_ID + 1))
    }

    @Test
    fun approvalOnlyAllowsSoftwareDecodingForItsOwnVideoSession() {
        val approved = VideoDecodingMode.SoftwareApproved(URI_A, REQUEST_ID, "c2.android.hevc.decoder")

        assertTrue(approved.allowsSoftwareFor(URI_A, REQUEST_ID))
        assertFalse(approved.allowsSoftwareFor(URI_A, REQUEST_ID + 1))
        assertFalse(approved.allowsSoftwareFor(URI_B, REQUEST_ID))
        assertFalse(VideoDecodingMode.HardwareOnly.allowsSoftwareFor(URI_A, REQUEST_ID))
    }

    /** The badge-restore check follows the file, not the media request id. */
    @Test
    fun approvedSessionFollowsItsVideoAcrossMidSessionReloads() {
        val approved = VideoDecodingMode.SoftwareApproved(URI_A, REQUEST_ID, "c2.android.hevc.decoder")

        assertTrue(approved.approvedSessionFor(URI_A))
        assertFalse(approved.approvedSessionFor(URI_B))
        assertFalse(approved.approvedSessionFor(null))
        assertFalse(VideoDecodingMode.HardwareOnly.approvedSessionFor(URI_A))
    }

    /** Approving file A never lets a later selection of A or of another file run software decoders. */
    @Test
    fun reopeningOrChangingFilesRestartsInHardwareMode() {
        val offer = softwarePlaybackOfferFor(videoFormat(MimeTypes.VIDEO_H265), URI_A, REQUEST_ID, 0L, registry)!!
        val approved = VideoDecodingMode.SoftwareApproved(offer.uriString, offer.mediaRequestId, offer.decoderName)

        // Reopening the same file loads it again, so it gets a new media request id.
        assertFalse(approved.allowsSoftwareFor(URI_A, REQUEST_ID + 1))
        // Another file keeps its own request id.
        assertFalse(approved.allowsSoftwareFor(URI_B, REQUEST_ID + 1))
        // A fresh selection drops the pending offer, so the stale one can no longer be approved.
        assertFalse(offer.belongsTo(URI_A, REQUEST_ID + 1))
        assertFalse(offer.belongsTo(URI_B, REQUEST_ID + 1))
    }

    @Test
    fun softwareDecoderDetectionReflectsTheSelectedDecoder() {
        assertTrue(registry.isSoftwareDecoderName("c2.android.hevc.decoder"))
        assertFalse(registry.isSoftwareDecoderName("c2.qti.hevc.decoder"))
        assertFalse(registry.isSoftwareDecoderName(null))
        assertFalse(registry.isSoftwareDecoderName("not.a.codec"))
    }

    @Test
    fun policySelectorKeepsHardwareOnlyUntilSoftwareIsApproved() {
        val software = mediaCodecDecoder("c2.android.hevc.decoder", MimeTypes.VIDEO_H265, hardware = false)
        val hardware = mediaCodecDecoder("c2.qti.hevc.decoder", MimeTypes.VIDEO_H265, hardware = true)
        val audio = mediaCodecDecoder("c2.android.mp3.decoder", MimeTypes.AUDIO_MPEG, hardware = false)
        val decodersByMimeType = mapOf(
            MimeTypes.VIDEO_H265 to listOf(hardware, software),
            MimeTypes.AUDIO_MPEG to listOf(audio),
        )
        val delegate = MediaCodecSelector { mimeType, _, _ -> decodersByMimeType[mimeType].orEmpty() }
        val policy = VideoDecoderPolicy()
        val selector = VideoDecoderSelector(policy, delegate)

        // Media3 starts the first decoder it is offered, so the approved retry must be software only.
        assertEquals(listOf(hardware), selector.getDecoderInfos(MimeTypes.VIDEO_H265, false, false))

        policy.allowsSoftwareVideoDecoding = true
        assertEquals(listOf(software), selector.getDecoderInfos(MimeTypes.VIDEO_H265, false, false))

        // Audio stays platform-managed in both modes.
        assertEquals(listOf(audio), selector.getDecoderInfos(MimeTypes.AUDIO_MPEG, false, false))
    }

    @Test
    fun unsupportedVideoFormatNamesTheFailedTrack() {
        val tracks = Tracks(
            listOf(
                group(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED, selected = true),
                group(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE),
            ),
        )

        assertEquals(MimeTypes.VIDEO_H265, tracks.unsupportedVideoFormat { false }?.sampleMimeType)
        assertNull(Tracks.EMPTY.unsupportedVideoFormat { false })
        assertNull(
            Tracks(tracks.groups + group(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED, selected = true))
                .unsupportedVideoFormat { false },
        )
    }

    @Test
    fun selectedVideoBeyondAdvertisedLimitsRequiresFunctionalDecoderSupport() {
        val tracks = Tracks(listOf(group(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES, selected = true)))

        assertNull(tracks.unsupportedVideoFormat { true })
        assertEquals(MimeTypes.VIDEO_H265, tracks.unsupportedVideoFormat { false }?.sampleMimeType)

        val unselected = Tracks(listOf(group(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES)))
        assertEquals(MimeTypes.VIDEO_H265, unselected.unsupportedVideoFormat { true }?.sampleMimeType)
    }

    @Test
    fun rendererErrorReportsVideoTypeAndBothFailureMessages() {
        val error = rendererError(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)

        assertEquals(MimeTypes.VIDEO_H265, error.videoRendererMimeType())
        assertEquals(UNSUPPORTED_HARDWARE_VIDEO_MESSAGE, error.playbackErrorMessage())
        assertEquals(UNSUPPORTED_SOFTWARE_VIDEO_MESSAGE, error.softwareVideoErrorMessage())
    }

    @Test
    fun rendererErrorReportsTheFailedVideoMimeTypeAndDimensions() {
        val error = rendererError(
            MimeTypes.VIDEO_H265,
            C.FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            codecs = HEVC_MAIN10_CODECS,
            width = 1_920,
            height = 1_080,
        )

        val format = error.videoRendererFormat()!!
        assertEquals(MimeTypes.VIDEO_H265, format.sampleMimeType)
        assertEquals(1_920, format.width)
        assertEquals(1_080, format.height)
    }

    @Test
    fun formatWithoutCodecProfileInformationProducesNoKnownProfile() {
        val error = rendererError(
            MimeTypes.VIDEO_H265,
            C.FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        )

        assertEquals(VIDEO_FORMAT_UNSET, error.videoRendererFormat()!!.profile)
    }

    @Test
    fun approvedSoftwareFailureUsesSoftwareCopy() {
        val decoderFailure = rendererError(
            MimeTypes.VIDEO_H265,
            C.FORMAT_HANDLED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        val initFailure = rendererError(
            MimeTypes.VIDEO_H264,
            C.FORMAT_HANDLED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        )

        assertEquals(SOFTWARE_DECODING_FAILED_MESSAGE, decoderFailure.softwareVideoErrorMessage())
        assertEquals("Hardware video decoding failed.", decoderFailure.playbackErrorMessage())
        assertEquals("The software video decoder could not start.", initFailure.softwareVideoErrorMessage())
        assertEquals("The hardware video decoder could not start.", initFailure.playbackErrorMessage())
    }

    @Test
    fun nonVideoErrorsAreNotTreatedAsVideoDecodingFailures() {
        val sourceError: PlaybackException =
            ExoPlaybackException.createForSource(IOException("missing file"), PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)

        assertNull(sourceError.videoRendererMimeType())
        assertEquals(PlaybackException.getErrorCodeName(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND), sourceError.playbackErrorMessage())
    }

    /**
     * Builds a renderer error for the given video track. The profile is left to
     * [HardwareVideoDecodingKt.toVideoFormatRequirements] and the container codecs string:
     * `android.util.Pair`, which Media3's profile parser returns, is stubbed by the local JVM
     * unit-test environment, so the codecs-to-profile mapping itself can only be verified on a
     * device or emulator.
     */
    @Suppress("DEPRECATION") // Media3's replacement is not public in this release.
    private fun rendererError(
        mimeType: String,
        formatSupport: Int,
        errorCode: Int,
        codecs: String? = null,
        width: Int = 0,
        height: Int = 0,
    ): ExoPlaybackException =
        ExoPlaybackException.createForRenderer(
            RuntimeException("decoder failure"),
            "Video",
            0,
            Format.Builder()
                .setSampleMimeType(mimeType)
                .setCodecs(codecs)
                .setWidth(width)
                .setHeight(height)
                .build(),
            formatSupport,
            false,
            errorCode,
        )

    private fun videoDecoder(name: String, mimeType: String, hardware: Boolean, profiles: Set<Int> = emptySet()) =
        VideoDecoderInfo(name, hardware, listOf(mimeType), profiles)

    private fun videoFormat(mimeType: String?, profile: Int = VIDEO_FORMAT_UNSET) =
        VideoFormatRequirements(sampleMimeType = mimeType, profile = profile)

    private fun mediaCodecDecoder(name: String, mimeType: String, hardware: Boolean): MediaCodecInfo =
        MediaCodecInfo.newInstance(name, mimeType, mimeType, null, hardware, !hardware, hardware, false, false)

    private fun group(mimeType: String, support: Int, selected: Boolean = false): Tracks.Group =
        Tracks.Group(
            TrackGroup(mimeType, Format.Builder().setSampleMimeType(mimeType).build()),
            false,
            intArrayOf(support),
            booleanArrayOf(selected),
        )

    private companion object {
        const val URI_A = "content://media/external/video/media/1"
        const val URI_B = "content://media/external/video/media/2"
        const val REQUEST_ID = 7

        // HEVC Main 10 as an RFC 6381 codecs string, in the form Media3 parses.
        const val HEVC_MAIN10_CODECS = "hvc1.2.4.L150.B0"
    }
}
