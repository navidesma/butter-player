package ir.navid.butterplayer

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.util.ArrayList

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

/**
 * The decoder-initialization candidates: every hardware decoder, but only the first software
 * decoder. Media3 walks this list when the decoder it picked cannot start; keeping every
 * hardware candidate is what lets a hardware attempt retry the device's other hardware
 * decoders, while capping software at one candidate keeps an approved one-session retry on the
 * single software decoder Media3 picks instead of silently wandering to another one: the user
 * approves software playback for the session, not a particular decoder.
 */
@OptIn(markerClass = [UnstableApi::class])
internal fun limitSoftwareDecoderInitCandidates(candidates: List<MediaCodecInfo>): List<MediaCodecInfo> {
    val limited = ArrayList<MediaCodecInfo>(candidates.size)
    var seenSoftwareDecoder = false
    candidates.forEach { candidate ->
        when {
            candidate.hardwareAccelerated -> limited.add(candidate)
            !seenSoftwareDecoder -> {
                seenSoftwareDecoder = true
                limited.add(candidate)
            }
        }
    }
    return limited
}

/**
 * A video renderer that caps the software decoders Media3 may initialize at one. This is the
 * narrowest hook for keeping Media3's decoder-initialization fallback hardware-only:
 * [getDecoderInfos] feeds codec initialization alone (Media3 probes format support through its
 * own static `MediaCodecUtil` path), so the override cannot alter track eligibility, and the
 * [MediaCodecSelector] keeps deciding the candidates of every decoding mode, so the cap is a
 * no-op while hardware-only decoding excludes software decoders entirely.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class SoftwareCappedVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
) : MediaCodecVideoRenderer(builder) {

    protected override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean,
    ): List<MediaCodecInfo> = limitSoftwareDecoderInitCandidates(
        super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
    )
}

/**
 * The app's renderers with Media3's decoder-initialization fallback enabled for the video
 * renderer alone. [DefaultRenderersFactory] exposes that fallback only as a factory-wide flag
 * that would also make audio initialization wander between audio decoders, and hard-wires a
 * stock video renderer, so the video builder is mirrored here to install
 * [SoftwareCappedVideoRenderer] with the fallback enabled. The [MediaCodecSelector] still
 * decides the candidates of every decoding mode, so a hardware-only attempt can only fall back
 * to another hardware decoder, and when every candidate fails to initialize Media3 reports the
 * first decoder's failure, which keeps the one-session software offer unchanged. Parameters the
 * factory leaves at its own defaults stay at the matching Media3 Builder defaults.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class VideoDecoderFallbackRenderersFactory(
    context: Context,
    mediaCodecSelector: MediaCodecSelector,
) : DefaultRenderersFactory(context) {
    init {
        setMediaCodecSelector(mediaCodecSelector)
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        out.add(
            SoftwareCappedVideoRenderer(
                MediaCodecVideoRenderer.Builder(context)
                    .setCodecAdapterFactory(getCodecAdapterFactory())
                    .setMediaCodecSelector(mediaCodecSelector)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(true)
                    .setEventHandler(eventHandler)
                    .setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(
                        DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
                    )
            )
        )
    }
}

/** Returns the failed selection, or the first video format when Media3 selected no video. */
@OptIn(markerClass = [UnstableApi::class])
internal fun Tracks.unsupportedVideoFormat(
    canTryBeyondAdvertisedLimits: (Format) -> Boolean,
): VideoFormatRequirements? {
    var firstVideo: Format? = null
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_VIDEO) continue
        for (index in 0 until group.length) {
            val format = group.getTrackFormat(index)
            if (firstVideo == null) firstVideo = format
            if (!group.isTrackSelected(index)) continue
            when (group.getTrackSupport(index)) {
                C.FORMAT_HANDLED -> Unit
                C.FORMAT_EXCEEDS_CAPABILITIES -> {
                    if (!canTryBeyondAdvertisedLimits(format)) return format.toVideoFormatRequirements()
                }
                else -> return format.toVideoFormatRequirements()
            }
        }
    }
    return if (isTypeSelected(C.TRACK_TYPE_VIDEO)) null else firstVideo?.toVideoFormatRequirements()
}

@OptIn(markerClass = [UnstableApi::class])
internal fun VideoDecoderSelector.canTryBeyondAdvertisedLimits(context: Context, format: Format): Boolean {
    if (format.sampleMimeType == null) return false
    return try {
        MediaCodecUtil.getDecoderInfosSoftMatch(this, format, format.drmInitData != null, false)
            .any { it.isFormatFunctionallySupported(context, format) }
    } catch (_: MediaCodecUtil.DecoderQueryException) {
        false
    }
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
