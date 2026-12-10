package ir.navid.lightplayer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

internal const val UNSUPPORTED_HARDWARE_VIDEO_MESSAGE =
    "This video is not supported by the device's hardware decoder."

internal const val NO_VIDEO_DECODER_MESSAGE = "No decoder on this device can play this video."

internal const val UNSUPPORTED_SOFTWARE_VIDEO_MESSAGE =
    "This video is not supported by any decoder on this device."

internal const val SOFTWARE_DECODING_FAILED_MESSAGE = "Software video decoding failed."

private const val SOFTWARE_DECODER_INIT_FAILED_MESSAGE = "The software video decoder could not start."

/**
 * Switches one player instance between hardware-only and software-allowed video decoding.
 * Software decoders are only consulted after the user approves them for a single session.
 */
internal class VideoDecoderPolicy {
    var allowsSoftwareVideoDecoding: Boolean = false
}

/**
 * Restricts video decoding to hardware codecs while [policy] forbids software decoding, and to
 * built-in software codecs once the user approved a one-session software retry. Media3 starts
 * the first decoder the selector returns, so an approved retry must not keep the hardware
 * decoder that just failed ahead of the approved software one. Audio codecs are never
 * restricted, and Media3 selectors only expose platform `MediaCodec` implementations, so
 * allowing software never pulls in bundled extension decoders.
 */
@OptIn(markerClass = [UnstableApi::class])
internal open class VideoDecoderSelector(
    private val policy: VideoDecoderPolicy = VideoDecoderPolicy(),
    private val delegate: MediaCodecSelector = MediaCodecSelector.DEFAULT,
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val decoders = delegate.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        return when {
            !MimeTypes.isVideo(mimeType) -> decoders
            policy.allowsSoftwareVideoDecoding -> decoders.filter { !it.hardwareAccelerated }
            else -> decoders.filter { it.hardwareAccelerated && !it.softwareOnly }
        }
    }
}

/** Hardware-only video selector used where software decoding must stay impossible. */
@OptIn(markerClass = [UnstableApi::class])
internal class HardwareVideoDecoderSelector(
    delegate: MediaCodecSelector = MediaCodecSelector.DEFAULT,
) : VideoDecoderSelector(VideoDecoderPolicy(), delegate)

// Media3 can otherwise play the audio alone when no video renderer supports the file.
internal fun Tracks.hasUnsupportedVideo(): Boolean =
    containsType(C.TRACK_TYPE_VIDEO) && !isTypeSupported(C.TRACK_TYPE_VIDEO)

/** The failed video track's format requirements, or null when every video track is supported. */
internal fun Tracks.unsupportedVideoFormat(): VideoFormatRequirements? =
    groups.firstNotNullOfOrNull { group ->
        if (group.type != C.TRACK_TYPE_VIDEO) return@firstNotNullOfOrNull null
        (0 until group.length)
            .firstOrNull { trackIndex -> !group.isTrackSupported(trackIndex) }
            ?.let { trackIndex -> group.getTrackFormat(trackIndex).toVideoFormatRequirements() }
    }

@OptIn(markerClass = [UnstableApi::class])
internal fun Format.toVideoFormatRequirements(): VideoFormatRequirements {
    val profileAndLevel = CodecSpecificDataUtil.getCodecProfileAndLevel(this)
    return VideoFormatRequirements(
        sampleMimeType = sampleMimeType,
        width = width,
        height = height,
        profile = profileAndLevel?.first ?: VIDEO_FORMAT_UNSET,
    )
}

/** The failed video track's format requirements, or null for errors that are not video decoding failures. */
@OptIn(markerClass = [UnstableApi::class])
internal fun PlaybackException.videoRendererFormat(): VideoFormatRequirements? {
    val rendererError = this as? ExoPlaybackException ?: return null
    if (rendererError.type != ExoPlaybackException.TYPE_RENDERER) return null
    val format = rendererError.rendererFormat ?: return null
    val mimeType = format.sampleMimeType ?: return null
    return mimeType.takeIf { MimeTypes.isVideo(mimeType) }?.let { format.toVideoFormatRequirements() }
}

internal fun PlaybackException.videoRendererMimeType(): String? = videoRendererFormat()?.sampleMimeType

internal fun PlaybackException.playbackErrorMessage(): String = videoErrorMessage(hardware = true)

internal fun PlaybackException.softwareVideoErrorMessage(): String = videoErrorMessage(hardware = false)

private fun PlaybackException.videoErrorMessage(hardware: Boolean): String {
    if (videoRendererMimeType() == null) return errorCodeName

    return when (errorCode) {
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
            if (hardware) UNSUPPORTED_HARDWARE_VIDEO_MESSAGE else UNSUPPORTED_SOFTWARE_VIDEO_MESSAGE
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
            if (hardware) "The hardware video decoder could not start." else SOFTWARE_DECODER_INIT_FAILED_MESSAGE
        PlaybackException.ERROR_CODE_DECODING_FAILED ->
            if (hardware) "Hardware video decoding failed." else SOFTWARE_DECODING_FAILED_MESSAGE
        else -> errorCodeName
    }
}
