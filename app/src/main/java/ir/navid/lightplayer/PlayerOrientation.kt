package ir.navid.lightplayer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The two orientations the player can be manually locked to. Both use explicit, sensor-free
 * requested orientations so once the player locks one, turning the device never rotates the
 * window on its own.
 */
internal enum class PlayerOrientation(val requestedOrientation: Int) {
    PORTRAIT(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
    LANDSCAPE(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

    /** The orientation the Rotate control switches to. */
    fun toggled(): PlayerOrientation = if (this == PORTRAIT) LANDSCAPE else PORTRAIT
}

/** Sensor-angle bands that mean the device is held on its side; everything else is upright. */
private const val LANDSCAPE_MIN_ANGLE = 60
private const val LANDSCAPE_MAX_ANGLE = 120
private const val REVERSE_LANDSCAPE_MIN_ANGLE = 240
private const val REVERSE_LANDSCAPE_MAX_ANGLE = 300

/**
 * Maps a sensor angle as [OrientationEventListener] reports it (0–359, or
 * [OrientationEventListener.ORIENTATION_UNKNOWN]) to the locked orientation the device is
 * physically held in: near 0 or 180 degrees is portrait either way up, near 90 or 270 is
 * landscape.
 */
internal fun Int.toDeviceOrientation(): PlayerOrientation? {
    if (this == OrientationEventListener.ORIENTATION_UNKNOWN) return null
    return if (this in LANDSCAPE_MIN_ANGLE..LANDSCAPE_MAX_ANGLE ||
        this in REVERSE_LANDSCAPE_MIN_ANGLE..REVERSE_LANDSCAPE_MAX_ANGLE
    ) {
        PlayerOrientation.LANDSCAPE
    } else {
        PlayerOrientation.PORTRAIT
    }
}

private const val DEVICE_ORIENTATION_STABILITY_MS = 600L

/**
 * Decides which rotation suggestion should show after the watcher reports [deviceOrientation]
 * as a stable reading, given the orientation the player is locked to, the stable reading
 * reported just before it ([previousStableDeviceOrientation], null once the player opens),
 * and the suggestion currently showing ([currentSuggestion], null once it expires or is
 * cleared).
 *
 * - A stable reading that matches the lock dismisses a stale suggestion: the device is already
 *   held the way the video is locked, so the chip is no longer relevant. Recording that return
 *   is what re-arms the suggestion: a later stable move to the opposite orientation is a fresh
 *   transition and may raise a new one.
 * - A stable reading of the opposite orientation raises the suggestion once per transition. A
 *   replayed unchanged reading — sensor band jitter, or the watcher re-arming after
 *   backgrounding — never repeats it, whether or not the previous one expired.
 *
 * The caller owns the other dismissals: the suggestion timeout, a manual rotate, and
 * backgrounding all clear it without touching this state.
 */
internal fun nextRotationSuggestion(
    deviceOrientation: PlayerOrientation,
    lockedOrientation: PlayerOrientation,
    previousStableDeviceOrientation: PlayerOrientation?,
    currentSuggestion: PlayerOrientation?,
): PlayerOrientation? = when {
    deviceOrientation == lockedOrientation -> null
    deviceOrientation != previousStableDeviceOrientation && currentSuggestion == null -> deviceOrientation
    else -> currentSuggestion
}

/**
 * Watches the device's *physical* orientation. The player keeps an explicit requested
 * orientation, so the window rotation never reveals how the user holds the device; this reads
 * the accelerometer through [OrientationEventListener] instead and reports an orientation only
 * after it has stayed unchanged for [DEVICE_ORIENTATION_STABILITY_MS], so mid-rotation jitter
 * and a device laid flat do not reach the caller.
 */
internal class DeviceRotationWatcher(
    context: Context,
    private val scope: CoroutineScope,
    private val onStableDeviceOrientation: (PlayerOrientation) -> Unit,
) {
    private var candidate: PlayerOrientation? = null
    private var stabilityJob: Job? = null
    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            val deviceOrientation = orientation.toDeviceOrientation() ?: return
            if (deviceOrientation == candidate) return
            candidate = deviceOrientation
            stabilityJob?.cancel()
            stabilityJob = scope.launch {
                delay(DEVICE_ORIENTATION_STABILITY_MS)
                onStableDeviceOrientation(deviceOrientation)
            }
        }
    }

    /** Starts watching. The sensor's first report goes through the same stability delay. */
    fun enable() {
        candidate = null
        listener.enable()
    }

    fun disable() {
        stabilityJob?.cancel()
        stabilityJob = null
        listener.disable()
    }
}

/** Walks a Compose context up to its hosting activity. */
internal fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
