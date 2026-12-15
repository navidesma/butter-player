package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the double-tap seek arbitration and the pending-seek target resolution. The
 * arbiter is driven directly with the tap, move, and pointer events the touch listener observes,
 * with a controllable clock and in-memory confirmation scheduling.
 */
class DoubleTapSeekGestureTest {
    private val seekIntervalMs = 5_000L
    private val doubleTapTimeoutMs = 300L
    private val doubleTapSlopPx = 64f
    private val touchSlopPx = 24f
    private val viewWidth = 1_080

    private var nowMs = 0L
    private var scheduledConfirmation = false
    private val events = mutableListOf<DoubleTapEvent>()
    private val arbiter = DoubleTapSeekArbiter(
        nowMs = { nowMs },
        doubleTapTimeoutMs = doubleTapTimeoutMs,
        doubleTapSlopPx = doubleTapSlopPx,
        touchSlopPx = touchSlopPx,
        seekOffsetForTap = { x, width -> if (x < width / 2f) -seekIntervalMs else seekIntervalMs },
        scheduleSingleTapConfirmation = { scheduledConfirmation = true },
        cancelSingleTapConfirmation = { scheduledConfirmation = false },
        onEvent = { event -> events.add(event) },
    )

    private fun tap(x: Float, advanceMs: Long = 0L) {
        nowMs += advanceMs
        arbiter.onDown(x, 800f)
        arbiter.onUp(x, 800f, viewWidth)
    }

    private fun doubleTap(x: Float, gapMs: Long = 60L) {
        tap(x)
        tap(x, advanceMs = gapMs)
    }

    @Test
    fun oneDeliberateDoubleTapSeeksExactlyOnceAndNeverTogglesControls() {
        doubleTap(x = 810f)

        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.Seek(seekIntervalMs, 1)), events)
        // The confirmation stays scheduled only for a sequence that never grew past one tap.
        assertTrue("the single-tap confirmation must be cancelled", !scheduledConfirmation)

        nowMs += doubleTapTimeoutMs + 1
        arbiter.onTapConfirmationTimeout()
        assertEquals("no single tap may follow a completed double tap", 1, events.size)
    }

    @Test
    fun loneTapReportOnceAfterTheDoubleTapTimeout() {
        tap(x = 810f)
        assertEquals("a tap must not report immediately", 0, events.size)
        assertTrue("the confirmation must be scheduled", scheduledConfirmation)

        arbiter.onTapConfirmationTimeout()
        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.SingleTap), events)
    }

    @Test
    fun leftHalfSeeksBackward() {
        doubleTap(x = 270f)
        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.Seek(-seekIntervalMs, 1)), events)
    }

    @Test
    fun tripleTapSeeksTwiceOncePerTapAfterTheFirst() {
        // Taps beyond the second of one sequence are deliberate continued seeking, so a triple
        // tap steps two intervals — the same one-seek-per-tap rule a four-tap burst follows.
        repeat(3) { tap(x = 810f, advanceMs = 60L) }

        assertEquals(
            listOf(
                DoubleTapEvent.Seek(seekIntervalMs, 1),
                DoubleTapEvent.Seek(seekIntervalMs, 2),
            ),
            events,
        )
    }

    @Test
    fun rapidTapsSeekOncePerTapAfterTheFirstWithoutTogglingControls() {
        repeat(4) { tap(x = 810f, advanceMs = 60L) }

        assertEquals(
            listOf(
                DoubleTapEvent.Seek(seekIntervalMs, 1),
                DoubleTapEvent.Seek(seekIntervalMs, 2),
                DoubleTapEvent.Seek(seekIntervalMs, 3),
            ),
            events,
        )
        assertTrue("no confirmation may be pending after a seeking sequence", !scheduledConfirmation)

        nowMs += doubleTapTimeoutMs + 1
        arbiter.onTapConfirmationTimeout()
        assertEquals("the sequence must not report a single tap after it ends", 3, events.size)
    }

    @Test
    fun newSequenceStartsAfterTheDoubleTapTimeout() {
        doubleTap(x = 810f)
        // A tap after the timeout is a fresh sequence: it becomes a lone single tap again.
        tap(x = 810f, advanceMs = doubleTapTimeoutMs + 1)
        arbiter.onTapConfirmationTimeout()

        assertTrue(DoubleTapEvent.Seek(seekIntervalMs, 1) in events)
        assertEquals("the delayed tap toggles the controls", 2, events.size)
        assertTrue(events.last() is DoubleTapEvent.SingleTap)
    }

    @Test
    fun secondTapOutsideTheSlopSupersedesThePendingSingleTap() {
        // Two quick taps far apart cannot be one double tap, so the second tap restarts the
        // sequence; the first tap's confirmation is replaced by the second's instead of firing
        // twice and double-toggling the overlay.
        tap(x = 100f)
        tap(x = 1_000f, advanceMs = 60L)
        arbiter.onTapConfirmationTimeout()

        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.SingleTap), events)
        assertEquals("both taps together toggle the overlay once, not twice", 1, events.size)
    }

    @Test
    fun scrollBreaksTheOpenSequence() {
        // The first tap's finger moves past the touch slop, so it is a scroll, not a tap; the
        // quick follow-up tap must therefore be a lone single tap, not a double-tap seek.
        nowMs += 60L
        arbiter.onDown(810f, 800f)
        arbiter.onMove(810f + touchSlopPx + 1f, 800f)
        arbiter.onUp(810f + touchSlopPx + 1f, 800f, viewWidth)
        tap(x = 810f, advanceMs = 60L)
        arbiter.onTapConfirmationTimeout()

        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.SingleTap), events)
    }

    @Test
    fun longPressBreaksTheOpenSequence() {
        nowMs += 60L
        arbiter.onDown(810f, 800f)
        arbiter.onLongPress()
        arbiter.onUp(810f, 800f, viewWidth)
        tap(x = 810f, advanceMs = 60L)
        arbiter.onTapConfirmationTimeout()

        assertEquals(listOf<DoubleTapEvent>(DoubleTapEvent.SingleTap), events)
    }

    @Test
    fun cancelClearsThePendingSingleTap() {
        tap(x = 810f)
        assertTrue(scheduledConfirmation)
        arbiter.onCancel()
        assertTrue("the confirmation must be cancelled", !scheduledConfirmation)

        nowMs += doubleTapTimeoutMs + 1
        arbiter.onTapConfirmationTimeout()
        assertEquals("a cancelled sequence reports nothing", 0, events.size)
    }

    @Test
    fun mixedDirectionRapidTapsEachSeekTheirOwnSide() {
        // Taps straddle the middle line within the double-tap slop (520 and 560 px on a 1_080 px
        // wide view), so they stay one sequence while alternating sides: the three seeks after
        // the first tap net +5 s rather than cancelling the burst.
        repeat(2) {
            tap(x = 520f, advanceMs = 60L)
            tap(x = 560f, advanceMs = 60L)
        }
        val offsets = events.map { (it as DoubleTapEvent.Seek).offsetMs }
        assertEquals(
            listOf(seekIntervalMs, -seekIntervalMs, seekIntervalMs),
            offsets,
        )
    }

    @Test
    fun rapidSeeksAccumulateFromTheReportedPosition() {
        // The caller feeds the player's reported position back in, which Media3 keeps at the
        // previous tap's requested target while that seek is still pending, so a rapid burst
        // accumulates interval on interval instead of every tap restarting from the first base.
        var reportedPositionMs = 20_000L
        val first = resolveDoubleTapSeekTarget(
            playerPositionMs = reportedPositionMs,
            durationMs = 120_000L,
            offsetMs = seekIntervalMs,
        ) as DoubleTapSeekResolution.Seek
        reportedPositionMs = first.targetMs
        val second = resolveDoubleTapSeekTarget(
            playerPositionMs = reportedPositionMs,
            durationMs = 120_000L,
            offsetMs = seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 20_000L, targetMs = 25_000L), first)
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 25_000L, targetMs = 30_000L), second)
    }

    @Test
    fun backwardSeeksAccumulateFromTheReportedPosition() {
        val first = resolveDoubleTapSeekTarget(
            playerPositionMs = 22_000L,
            durationMs = 120_000L,
            offsetMs = -seekIntervalMs,
        ) as DoubleTapSeekResolution.Seek
        val second = resolveDoubleTapSeekTarget(
            playerPositionMs = first.targetMs,
            durationMs = 120_000L,
            offsetMs = -seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 22_000L, targetMs = 17_000L), first)
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 17_000L, targetMs = 12_000L), second)
    }

    @Test
    fun reportedPositionOutsideTheMediaIsClampedToTheBase() {
        val resolution = resolveDoubleTapSeekTarget(
            playerPositionMs = -1_000L,
            durationMs = 120_000L,
            offsetMs = seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 0L, targetMs = 5_000L), resolution)
    }

    @Test
    fun clampsToTheStartOfTheMediaAndReportsTheEffectiveOffset() {
        val resolution = resolveDoubleTapSeekTarget(
            playerPositionMs = 2_000L,
            durationMs = 120_000L,
            offsetMs = -seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 2_000L, targetMs = 0L), resolution)
        assertEquals(-2_000L, (resolution as DoubleTapSeekResolution.Seek).effectiveOffsetMs)
    }

    @Test
    fun clampsToTheEndOfTheMediaAndReportsTheEffectiveOffset() {
        val resolution = resolveDoubleTapSeekTarget(
            playerPositionMs = 118_000L,
            durationMs = 120_000L,
            offsetMs = seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Seek(baseMs = 118_000L, targetMs = 120_000L), resolution)
        assertEquals(2_000L, (resolution as DoubleTapSeekResolution.Seek).effectiveOffsetMs)
    }

    @Test
    fun unknownDurationHasNoSeekTarget() {
        val beforeMedia = resolveDoubleTapSeekTarget(
            playerPositionMs = 0L,
            durationMs = 0L,
            offsetMs = seekIntervalMs,
        )
        assertEquals(DoubleTapSeekResolution.Unavailable, beforeMedia)
    }

    @Test
    fun feedbackLabelShowsSignedAmountAndTarget() {
        assertEquals("+5.0 s · 0:12", doubleTapFeedbackLabel(amountMs = 5_000L, targetMs = 12_034L))
        assertEquals("-2.0 s · 0:00", doubleTapFeedbackLabel(amountMs = -2_000L, targetMs = 0L))
    }
    @Test
    fun `buffering cannot indefinitely block a newer target`() {
        assertEquals(0L, gestureSeekDelayMs(1_000L, -1L, buffering = true, swipePreview = false))
        assertEquals(90L, gestureSeekDelayMs(1_030L, 1_000L, buffering = true, swipePreview = false))
        assertEquals(0L, gestureSeekDelayMs(1_120L, 1_000L, buffering = true, swipePreview = false))
        assertEquals(0L, gestureSeekDelayMs(1_030L, 1_000L, buffering = false, swipePreview = false))
    }

    @Test
    fun `swipe releases bypass the preview interval and buffering wait`() {
        assertEquals(45L, gestureSeekDelayMs(1_030L, 1_000L, buffering = false, swipePreview = true))
        assertEquals(90L, gestureSeekDelayMs(1_030L, 1_000L, buffering = true, swipePreview = true))
        assertEquals(
            0L,
            gestureSeekDelayMs(1_030L, 1_000L, buffering = true, swipePreview = false, swipeRelease = true),
        )
    }

}
