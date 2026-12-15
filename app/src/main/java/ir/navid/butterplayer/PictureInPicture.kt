package ir.navid.butterplayer

import android.util.Rational

/**
 * The bounds Android allows a picture-in-picture window's aspect ratio to take. The system rejects
 * a [Rational] outside this range, so an out-of-range video size is clamped instead of losing PiP.
 */
private const val PIP_ASPECT_RATIO_MIN = 100f / 239f
private const val PIP_ASPECT_RATIO_MAX = 239f / 100f

/**
 * The clamped aspect ratio for the picture-in-picture window of a video [width] x [height], as a
 * numerator/denominator pair, or null when no size is known. In-range sizes pass through verbatim
 * so the PiP window keeps the video's exact shape; extremes clamp to the nearest bound. The pair
 * stays unreduced — [Rational] reduces it — so this function stays testable without Android.
 */
internal fun pipWindowRatio(width: Int, height: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0) return null
    val ratio = width.toFloat() / height
    return when {
        ratio < PIP_ASPECT_RATIO_MIN -> 100 to 239
        ratio > PIP_ASPECT_RATIO_MAX -> 239 to 100
        else -> width to height
    }
}

/**
 * The aspect ratio for the picture-in-picture window of a video [width] x [height], or null when
 * no size is known, as the [Rational] Android's PiP builder takes.
 */
internal fun pipAspectRatio(width: Int, height: Int): Rational? =
    pipWindowRatio(width, height)?.let { (numerator, denominator) ->
        Rational(numerator, denominator)
    }

/**
 * Whether the activity should become the picture-in-picture window as the user leaves it. The
 * feature must be on and the device must expose it, a video must be playing, and it must not be
 * stopped behind a software-decoding offer or a playback error — a small window cannot act on
 * either, so those states keep the plain pause-on-foreground-loss rule.
 */
internal fun shouldEnterPictureInPicture(
    miniPlayerEnabled: Boolean,
    hasPictureInPictureFeature: Boolean,
    selectedUriString: String?,
    isPlaying: Boolean,
    softwarePlaybackOffer: SoftwarePlaybackOffer?,
    playbackError: String?,
): Boolean = miniPlayerEnabled &&
    hasPictureInPictureFeature &&
    selectedUriString != null &&
    isPlaying &&
    softwarePlaybackOffer == null &&
    playbackError == null

/**
 * Whether dismissing the picture-in-picture window hands playback to the background audio service
 * instead of stopping it: only when background playback is on, a video is loaded, and playback is
 * actually running. A paused video in a dismissed window has nothing to keep alive.
 */
internal fun shouldContinueAudioAfterPictureInPictureDismissal(
    backgroundPlaybackEnabled: Boolean,
    selectedUriString: String?,
    isPlaying: Boolean,
): Boolean = backgroundPlaybackEnabled && selectedUriString != null && isPlaying
