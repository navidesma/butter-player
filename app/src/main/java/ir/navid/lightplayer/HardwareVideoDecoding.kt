package ir.navid.lightplayer

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

internal const val UNSUPPORTED_HARDWARE_VIDEO_MESSAGE =
    "This video is not supported by the device's hardware decoder."

/** Restricts video playback to hardware codecs without restricting audio codecs. */
internal class HardwareVideoDecoderSelector(
    private val delegate: MediaCodecSelector = MediaCodecSelector.DEFAULT,
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val decoders = delegate.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        return if (MimeTypes.isVideo(mimeType)) {
            decoders.filter { it.hardwareAccelerated && !it.softwareOnly }
        } else {
            decoders
        }
    }
}

// Media3 can otherwise play the audio alone when no video renderer supports the file.
internal fun Tracks.hasUnsupportedVideo(): Boolean =
    containsType(C.TRACK_TYPE_VIDEO) && !isTypeSupported(C.TRACK_TYPE_VIDEO)

internal fun PlaybackException.playbackErrorMessage(): String {
    val isVideoRendererError = this is ExoPlaybackException &&
        type == ExoPlaybackException.TYPE_RENDERER &&
        MimeTypes.isVideo(rendererFormat?.sampleMimeType)
    if (!isVideoRendererError) return errorCodeName

    return when (errorCode) {
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> UNSUPPORTED_HARDWARE_VIDEO_MESSAGE
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "The hardware video decoder could not start."
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "Hardware video decoding failed."
        else -> errorCodeName
    }
}
