package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTimelineTest {
    private val durationMs = 10_000L
    private val trackWidthPx = 1_000f
    private val liftBandPx = 200f

    private fun newScrubber(startPositionMs: Long = 0L): TimelineDragScrubber =
        TimelineDragScrubber(
            durationMs = durationMs,
            trackWidthPx = trackWidthPx,
            fineSeekLiftBandPx = liftBandPx,
        ).apply { reset(startPositionMs) }

    @Test
    fun coarseDragAtTheBarMovesOneToOneWithTheFinger() {
        val scrubber = newScrubber(startPositionMs = 2_000L)
        scrubber.anchorAt(trackX = 200f)
        // 200 px on a 1_000 px track is 20% of a 10 s video, and the drag is absolute from
        // the anchor, so the playhead follows the finger position exactly.
        assertEquals(4_000L, scrubber.dragAtBar(trackX = 400f, isRtl = false))
        assertEquals(2_000L, scrubber.dragAtBar(trackX = 200f, isRtl = false))
    }

    @Test
    fun coarseDragClampsToTheMediaRange() {
        val scrubber = newScrubber(startPositionMs = 9_000L)
        scrubber.anchorAt(trackX = 900f)
        assertEquals(10_000L, scrubber.dragAtBar(trackX = 1_500f, isRtl = false))
        assertEquals(0L, scrubber.dragAtBar(trackX = -500f, isRtl = false))
    }

    @Test
    fun rtlReversesTheCoarseDragDirection() {
        val scrubber = newScrubber(startPositionMs = 2_000L)
        scrubber.anchorAt(trackX = 200f)
        assertEquals(0L, scrubber.dragAtBar(trackX = 400f, isRtl = true))
    }

    @Test
    fun tapPlacesThePlayheadAtTheTappedFraction() {
        val scrubber = newScrubber(startPositionMs = 5_000L)
        assertEquals(7_500L, scrubber.positionAt(trackX = 750f, isRtl = false))
    }

    @Test
    fun rtlTapPlacesThePlayheadAtTheMirroredFraction() {
        val scrubber = newScrubber(startPositionMs = 5_000L)
        assertEquals(2_500L, scrubber.positionAt(trackX = 750f, isRtl = true))
    }

    @Test
    fun tapOutsideTheTrackClamps() {
        val scrubber = newScrubber(startPositionMs = 5_000L)
        assertEquals(0L, scrubber.positionAt(trackX = -100f, isRtl = false))
        assertEquals(10_000L, scrubber.positionAt(trackX = trackWidthPx + 100f, isRtl = false))
    }

    @Test
    fun liftingTheFingerSlowsTheDragProgressively() {
        val atBar = newScrubber(startPositionMs = 2_000L).apply {
            dragAboveBar(horizontalDeltaPx = 500f, liftPx = 0f, isRtl = false)
        }
        // One band of lift halves the speed: 500 px costs 2.5 s at the bar, 1.25 s above it.
        val halfSpeed = newScrubber(startPositionMs = 2_000L).apply {
            dragAboveBar(horizontalDeltaPx = 500f, liftPx = liftBandPx, isRtl = false)
        }
        val quarterSpeed = newScrubber(startPositionMs = 2_000L).apply {
            dragAboveBar(horizontalDeltaPx = 500f, liftPx = 3 * liftBandPx, isRtl = false)
        }
        assertEquals(7_000L, atBar.position)
        assertEquals(4_500L, halfSpeed.position)
        assertEquals(3_250L, quarterSpeed.position)
        assertTrue(halfSpeed.position < atBar.position)
        assertTrue(quarterSpeed.position < halfSpeed.position)
    }

    @Test
    fun verticalMovementAloneNeverMovesThePlayhead() {
        val scrubber = newScrubber(startPositionMs = 3_000L)
        scrubber.dragAboveBar(horizontalDeltaPx = 0f, liftPx = 100f, isRtl = false)
        assertEquals(3_000L, scrubber.position)
        scrubber.dragAboveBar(horizontalDeltaPx = 0f, liftPx = 400f, isRtl = false)
        assertEquals(3_000L, scrubber.position)
    }

    @Test
    fun rtlReversesTheFineDragDirection() {
        val scrubber = newScrubber(startPositionMs = 5_000L)
        scrubber.dragAboveBar(horizontalDeltaPx = 200f, liftPx = liftBandPx, isRtl = true)
        // One band of lift halves the speed: 200 px costs 1 s forward at the bar, so 1 s back.
        assertEquals(4_000L, scrubber.position)
    }

    @Test
    fun returningToTheBarContinuesFromThePlayheadWithoutJumping() {
        val scrubber = newScrubber(startPositionMs = 2_000L)
        // Drag at the bar to 6 s, then lift the finger and fine-adjust a little.
        scrubber.anchorAt(trackX = 200f)
        scrubber.dragAtBar(trackX = 600f, isRtl = false)
        assertEquals(6_000L, scrubber.position)
        // One band of lift halves the speed, so 100 px costs 0.5 s above the bar.
        scrubber.dragAboveBar(horizontalDeltaPx = 100f, liftPx = liftBandPx, isRtl = false)
        assertEquals(6_500L, scrubber.position)
        // Returning to the bar re-anchors at the finger's x: the playhead stays at 6.5 s while
        // the finger sits still, instead of snapping to the x the bar mapping would give it.
        scrubber.anchorAt(trackX = 620f)
        assertEquals(6_500L, scrubber.dragAtBar(trackX = 620f, isRtl = false))
    }

    @Test
    fun liftingFromTheBarContinuesFromThePlayheadWithoutJumping() {
        val scrubber = newScrubber(startPositionMs = 4_000L)
        scrubber.anchorAt(trackX = 400f)
        scrubber.dragAtBar(trackX = 700f, isRtl = false)
        assertEquals(7_000L, scrubber.position)
        // The first fine delta continues from the current position: one band of lift halves
        // the speed, so 100 px costs 0.5 s — no jump even though the finger sits far right of
        // where the playhead is.
        scrubber.dragAboveBar(horizontalDeltaPx = 100f, liftPx = liftBandPx, isRtl = false)
        assertEquals(7_500L, scrubber.position)
    }

    @Test
    fun fineDragClampsToTheMediaRange() {
        val scrubber = newScrubber(startPositionMs = 9_600L)
        scrubber.dragAboveBar(horizontalDeltaPx = 5_000f, liftPx = 0f, isRtl = false)
        assertEquals(10_000L, scrubber.position)
    }

    @Test
    fun fineDragSensitivityIsCappedAtFullSpeedBelowTheBar() {
        val above = newScrubber(startPositionMs = 0L).apply {
            dragAboveBar(horizontalDeltaPx = 100f, liftPx = -50f, isRtl = false)
        }
        val atBar = newScrubber(startPositionMs = 0L).apply {
            dragAboveBar(horizontalDeltaPx = 100f, liftPx = 0f, isRtl = false)
        }
        assertEquals(atBar.position, above.position)
        assertEquals(1_000L, atBar.position)
    }

    @Test
    fun resetClampsTheStartPositionToTheMediaRange() {
        assertEquals(10_000L, newScrubber(startPositionMs = 99_999L).position)
        assertEquals(0L, newScrubber(startPositionMs = -99_999L).position)
    }
}
