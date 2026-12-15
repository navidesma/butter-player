package ir.navid.butterplayer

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

internal enum class DeviceOrientation {
    UPRIGHT,
    CLOCKWISE,
    UPSIDE_DOWN,
    COUNTERCLOCKWISE;

    fun playerOrientation(naturalLandscape: Boolean): PlayerOrientation =
        if ((ordinal % 2 == 0) == naturalLandscape) PlayerOrientation.LANDSCAPE
        else PlayerOrientation.PORTRAIT

    // Display rotation and the physical sensor angle use opposite directions.
    fun quarterTurnsFromDisplay(displayRotation: Int): Int = (ordinal + displayRotation) % 4
}

/** Leave a dead zone between the four stable holds, including while the device is flat. */
internal fun Int.toDeviceOrientation(): DeviceOrientation? = when (this) {
    in 0..30, in 330..359 -> DeviceOrientation.UPRIGHT
    in 60..120 -> DeviceOrientation.CLOCKWISE
    in 150..210 -> DeviceOrientation.UPSIDE_DOWN
    in 240..300 -> DeviceOrientation.COUNTERCLOCKWISE
    else -> null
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
    private val onStableDeviceOrientation: (DeviceOrientation) -> Unit,
) {
    private var candidate: DeviceOrientation? = null
    private var stabilityJob: Job? = null
    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            val deviceOrientation = orientation.toDeviceOrientation()
            if (deviceOrientation == candidate) return
            candidate = deviceOrientation
            stabilityJob?.cancel()
            stabilityJob = if (deviceOrientation == null) null else scope.launch {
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
