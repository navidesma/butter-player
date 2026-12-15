package ir.navid.butterplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the duplicate-seek-target guard used by the three discrete seek paths (swipe
 * release, timeline release, double-tap commit). The guard is an exact equality against the
 * player's reported position, mirroring how `ExoPlayer` masks the reported position to a
 * requested target while the seek is still pending.
 */
class DuplicateSeekTargetTest {
    @Test
    fun `an exact match is a duplicate`() {
        assertTrue(isDuplicateSeekTarget(currentPositionMs = 61_219L, targetMs = 61_219L))
        assertTrue(isDuplicateSeekTarget(currentPositionMs = 0L, targetMs = 0L))
    }

    @Test
    fun `a nearby but different target is not a duplicate`() {
        // A resolved exact seek lands a few milliseconds off its requested target, so the
        // guard must not treat that as already-there.
        assertFalse(isDuplicateSeekTarget(currentPositionMs = 89_999L, targetMs = 90_000L))
        assertFalse(isDuplicateSeekTarget(currentPositionMs = 61_219L, targetMs = 61_220L))
        assertFalse(isDuplicateSeekTarget(currentPositionMs = 25_806L, targetMs = 24_566L))
    }

    @Test
    fun `a position before or after the target is not a duplicate`() {
        assertFalse(isDuplicateSeekTarget(currentPositionMs = 14_072L, targetMs = 34_693L))
        assertFalse(isDuplicateSeekTarget(currentPositionMs = 76_829L, targetMs = 55_377L))
    }
}
