package ir.navid.lightplayer

import kotlin.math.hypot

/**
 * The number of taps a multi-tap sequence must reach before its taps start seeking. The standard
 * platform double tap is two taps, so the second tap of every sequence is the first seek.
 */
private const val MINIMUM_TAPS_TO_SEEK = 2

internal sealed class DoubleTapEvent {
    /**
     * A tap that no follow-up tap joined within the double-tap timeout, so it is a deliberate
     * single tap rather than part of a seeking sequence.
     */
    object SingleTap : DoubleTapEvent()

    /**
     * One tap of a multi-tap sequence. Every tap after the first of its sequence seeks once, so a
     * deliberate double tap reports exactly one and a rapid four-tap burst reports three.
     * [sequenceSeekIndex] counts the seeks of one sequence from 1, letting the caller accumulate
     * per-sequence feedback across the taps.
     */
    data class Seek(val offsetMs: Long, val sequenceSeekIndex: Int) : DoubleTapEvent()
}

/**
 * Decides when taps on the video surface are single taps and when they are a multi-tap seeking
 * sequence, replacing `GestureDetector`'s inference for this gesture.
 *
 * The arbitration is intentionally simpler than the platform's: consecutive taps form a sequence
 * while each lands within the double-tap timeout and the double-tap slop of the previous tap, and
 * a scroll, a long press, an extra finger landing, or pointer cancellation ends whatever sequence
 * was open. A sequence of one tap reports one deferred [DoubleTapEvent.SingleTap] when the timeout
 * expires; a sequence of two or more reports one [DoubleTapEvent.Seek] per tap after the first and
 * never reports a single tap, so one deliberate double tap seeks exactly once while rapid tapping
 * keeps seeking predictably without toggling the control overlay.
 *
 * Taps beyond the second of one sequence are deliberate continued seeking, not noise: the third
 * tap of a triple taps a second interval and a four-tap burst a third, each from the position the
 * previous tap requested. A sequence that ends at two taps never seeks twice, and a third tap
 * arriving after the double-tap timeout is a fresh single tap that toggles the controls.
 *
 * Timing comes from [nowMs] and deferrals go through [scheduleSingleTapConfirmation] and
 * [cancelSingleTapConfirmation], so the state machine is deterministic on the JVM.
 */
internal class DoubleTapSeekArbiter(
    private val nowMs: () -> Long,
    private val doubleTapTimeoutMs: Long,
    private val doubleTapSlopPx: Float,
    private val touchSlopPx: Float,
    private val seekOffsetForTap: (x: Float, viewWidth: Int) -> Long,
    private val scheduleSingleTapConfirmation: () -> Unit,
    private val cancelSingleTapConfirmation: () -> Unit,
    private val onEvent: (DoubleTapEvent) -> Unit,
) {
    private data class TapSequence(
        val tapCount: Int,
        val lastTapUpMs: Long,
        val lastTapX: Float,
        val lastTapY: Float,
    )

    private val emptySequence = TapSequence(tapCount = 0, lastTapUpMs = 0L, lastTapX = 0f, lastTapY = 0f)
    private var sequence = emptySequence
    private var sequenceSeekIndex = 0
    private var tapInProgress = false
    private var downX = 0f
    private var downY = 0f
    private var longPressFired = false
    private var movedBeyondSlop = false

    fun onDown(x: Float, y: Float) {
        tapInProgress = true
        downX = x
        downY = y
        longPressFired = false
        movedBeyondSlop = false
    }

    fun onMove(x: Float, y: Float) {
        if (!tapInProgress) return
        if (hypot(x - downX, y - downY) > touchSlopPx) {
            movedBeyondSlop = true
            resetSequence()
        }
    }

    fun onLongPress() {
        longPressFired = true
        resetSequence()
    }

    fun onUp(x: Float, y: Float, viewWidth: Int) {
        if (!tapInProgress) return
        tapInProgress = false
        if (movedBeyondSlop || longPressFired) {
            resetSequence()
            return
        }

        val now = nowMs()
        val continuesSequence = sequence.tapCount >= 1 &&
            now - sequence.lastTapUpMs <= doubleTapTimeoutMs &&
            hypot(x - sequence.lastTapX, y - sequence.lastTapY) <= doubleTapSlopPx
        if (continuesSequence) {
            cancelSingleTapConfirmation()
            sequence = TapSequence(
                tapCount = sequence.tapCount + 1,
                lastTapUpMs = now,
                lastTapX = x,
                lastTapY = y,
            )
            if (sequence.tapCount >= MINIMUM_TAPS_TO_SEEK) {
                sequenceSeekIndex += 1
                onEvent(DoubleTapEvent.Seek(seekOffsetForTap(x, viewWidth), sequenceSeekIndex))
            }
            return
        }

        // A tap that is too late or too far away starts a new sequence and supersedes the
        // pending single tap of the previous one, so alternating far taps do not double-toggle
        // the control overlay.
        cancelSingleTapConfirmation()
        sequenceSeekIndex = 0
        sequence = TapSequence(tapCount = 1, lastTapUpMs = now, lastTapX = x, lastTapY = y)
        scheduleSingleTapConfirmation()
    }

    fun onTapConfirmationTimeout() {
        if (sequence.tapCount == 1) onEvent(DoubleTapEvent.SingleTap)
        sequence = emptySequence
    }

    fun onCancel() {
        tapInProgress = false
        resetSequence()
    }

    private fun resetSequence() {
        cancelSingleTapConfirmation()
        sequence = emptySequence
        sequenceSeekIndex = 0
    }
}

internal sealed class DoubleTapSeekResolution {
    /**
     * The media has no usable duration, so no seek target can be computed. The tap is ignored
     * instead of seeking somewhere arbitrary.
     */
    object Unavailable : DoubleTapSeekResolution()

    /**
     * @param baseMs the position the offset was applied to, which is the player's reported
     *     position. Media3 keeps that position at the most recent requested target while the seek
     *     is still pending (see [resolveDoubleTapSeekTarget]), so it is both the current playback
     *     position and the accumulation point for the next tap of a rapid sequence.
     * @param targetMs the clamped position to seek to.
     */
    data class Seek(val baseMs: Long, val targetMs: Long) : DoubleTapSeekResolution() {
        /** What the resolution actually moved, which is less than the requested offset at the
         * start or end of the media. */
        val effectiveOffsetMs: Long
            get() = targetMs - baseMs
    }
}

/**
 * The target of one double-tap seek, resolved against the player's reported position.
 *
 * `ExoPlayer.seekTo` masks the position synchronously on the calling thread: the requested
 * position is stored in the player's playback information before the seek is processed, and
 * `getCurrentPosition()` returns it until the seek resolves. The caller therefore does not need
 * to remember the requested target to accumulate a rapid sequence — the second tap of a burst
 * reads the masked target of the first through [playerPositionMs], and every other seek path
 * (timeline release, swipe-seek, system MediaSession seek, Start over) replaces the masked
 * position with its own target, so the next double tap always starts from the position the
 * player reports rather than a stale request.
 */
internal fun resolveDoubleTapSeekTarget(
    playerPositionMs: Long,
    durationMs: Long,
    offsetMs: Long,
): DoubleTapSeekResolution {
    if (durationMs <= 0L) return DoubleTapSeekResolution.Unavailable

    val base = playerPositionMs.coerceIn(0L, durationMs)
    val target = (base + offsetMs).coerceIn(0L, durationMs)
    return DoubleTapSeekResolution.Seek(baseMs = base, targetMs = target)
}

/**
 * The transient label for a double-tap seek: the cumulative amount the sequence moved and the
 * resulting position, so the direction, the amount, and the clamped edge result are all visible.
 * The interface locale keeps the digits and the decimal separator ASCII on any device locale.
 */
internal fun doubleTapFeedbackLabel(amountMs: Long, targetMs: Long): String =
    "%+.1f s · %s".format(InterfaceLocale, amountMs / 1000.0, formatTime(targetMs))
