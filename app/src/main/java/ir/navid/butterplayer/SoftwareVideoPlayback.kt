package ir.navid.butterplayer

import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/** Marks an unset video format field; matches Media3's `Format.NO_VALUE`. */
internal const val VIDEO_FORMAT_UNSET: Int = Format.NO_VALUE

/**
 * The parts of a failed video track the offer decision needs. The profile matters because
 * built-in software decoders advertise only the profiles they implement: a software HEVC
 * decoder that reports Main but not Main 10 cannot play a Main 10 track even though it lists
 * `video/hevc`, so offering a retry for it would only fail again.
 */
internal data class VideoFormatRequirements(
    val sampleMimeType: String?,
    val width: Int = VIDEO_FORMAT_UNSET,
    val height: Int = VIDEO_FORMAT_UNSET,
    val profile: Int = VIDEO_FORMAT_UNSET,
)

/** A platform video decoder. Only `MediaCodec` implementations appear here, never bundled extensions. */
internal data class VideoDecoderInfo(
    val name: String,
    val isHardwareAccelerated: Boolean,
    val supportedTypes: List<String>,
    val supportedProfiles: Set<Int> = emptySet(),
)

/**
 * Reads the device's video decoders. Kept as an interface so local JVM tests can supply
 * fake registries instead of the Android `MediaCodecList`.
 */
internal fun interface VideoDecoderRegistry {
    fun videoDecoders(): List<VideoDecoderInfo>
}

/** Every `MediaCodec` decoder Android reports, including its built-in software video decoders. */
@OptIn(markerClass = [UnstableApi::class])
internal val platformVideoDecoderRegistry: VideoDecoderRegistry = VideoDecoderRegistry {
    MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        .asSequence()
        .filter { codec -> !codec.isEncoder && codec.supportedTypes.any(MimeTypes::isVideo) }
        .map { codec -> platformVideoDecoderInfo(codec) }
        .toList()
}

@OptIn(markerClass = [UnstableApi::class])
private fun platformVideoDecoderInfo(codec: android.media.MediaCodecInfo): VideoDecoderInfo {
    val videoType = codec.supportedTypes.first(MimeTypes::isVideo)
    val capabilities = runCatching { codec.getCapabilitiesForType(videoType) }.getOrNull()
    return VideoDecoderInfo(
        name = codec.name,
        isHardwareAccelerated = codec.isHardwareAccelerated,
        supportedTypes = codec.supportedTypes.toList(),
        supportedProfiles = capabilities?.profileLevels?.map { it.profile }?.toSet().orEmpty(),
    )
}

/**
 * Whether this decoder advertises support for the failed video track. Width, height, and level
 * are deliberately left to the decoder itself: they are only reported per actual playback, so a
 * mismatch there surfaces as a clear playback error after approval instead of a missing offer.
 */
@OptIn(markerClass = [UnstableApi::class])
internal fun VideoDecoderInfo.supportsVideoTrack(format: VideoFormatRequirements): Boolean {
    val mimeType = format.sampleMimeType
    if (mimeType == null || !MimeTypes.isVideo(mimeType)) return false
    if (supportedTypes.none { type -> type.equals(mimeType, ignoreCase = true) }) return false
    if (
        format.profile != VIDEO_FORMAT_UNSET &&
        supportedProfiles.isNotEmpty() &&
        format.profile !in supportedProfiles
    ) {
        return false
    }
    return true
}

/** A built-in software decoder that advertises support for the failed video track, or null. */
internal fun VideoDecoderRegistry.firstSoftwareDecoderFor(format: VideoFormatRequirements): VideoDecoderInfo? =
    videoDecoders().firstOrNull { codec -> !codec.isHardwareAccelerated && codec.supportsVideoTrack(format) }

/** Whether a decoder Android selected for the video is one of its software implementations. */
internal fun VideoDecoderRegistry.isSoftwareDecoderName(decoderName: String?): Boolean {
    if (decoderName == null) return false
    return videoDecoders().firstOrNull { codec -> codec.name == decoderName }
        ?.let { codec -> !codec.isHardwareAccelerated } ?: false
}

/**
 * Which video decoders the current playback session may use. Every video starts in
 * [HardwareOnly]; software decoding needs an approval that belongs to exactly one file
 * and one media load, so reopening a file or selecting another one starts over.
 */
internal sealed interface VideoDecodingMode {
    data object HardwareOnly : VideoDecodingMode

    data class SoftwareApproved(
        val uriString: String,
        val mediaRequestId: Int,
        val decoderName: String,
    ) : VideoDecodingMode
}

/** True only while the approved software session is still the loaded media for [uriString]. */
internal fun VideoDecodingMode.allowsSoftwareFor(uriString: String, mediaRequestId: Int): Boolean =
    this is VideoDecodingMode.SoftwareApproved &&
        this.uriString == uriString &&
        this.mediaRequestId == mediaRequestId

/**
 * True while the approved software session still covers [uriString]. Unlike [allowsSoftwareFor]
 * this ignores the media request id, so a mid-session reload (an external subtitle, for
 * instance) keeps the session: the decoder policy stays software-only until another file is
 * selected.
 */
internal fun VideoDecodingMode.approvedSessionFor(uriString: String?): Boolean =
    this is VideoDecodingMode.SoftwareApproved && this.uriString == uriString

/**
 * A pending offer to play one video once with a built-in software decoder. It belongs to the
 * single media load that failed, so a selection change can never let a stale offer or a late
 * player callback start software playback for another file.
 */
internal data class SoftwarePlaybackOffer(
    val uriString: String,
    val mediaRequestId: Int,
    val failurePositionMs: Long,
    val decoderName: String,
)

internal fun SoftwarePlaybackOffer.belongsTo(uriString: String, mediaRequestId: Int): Boolean =
    this.uriString == uriString && this.mediaRequestId == mediaRequestId

/** Builds the offer for a hardware video failure, or null when no software decoder can retry it. */
internal fun softwarePlaybackOfferFor(
    videoFormat: VideoFormatRequirements,
    uriString: String,
    mediaRequestId: Int,
    failurePositionMs: Long,
    registry: VideoDecoderRegistry,
): SoftwarePlaybackOffer? {
    val decoder = registry.firstSoftwareDecoderFor(videoFormat) ?: return null
    return SoftwarePlaybackOffer(
        uriString = uriString,
        mediaRequestId = mediaRequestId,
        failurePositionMs = failurePositionMs,
        decoderName = decoder.name,
    )
}
