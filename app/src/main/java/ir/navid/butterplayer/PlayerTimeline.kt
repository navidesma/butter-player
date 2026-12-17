package ir.navid.butterplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private val TIMELINE_TOUCH_TARGET_HEIGHT = 56.dp
private val TIMELINE_TRACK_HEIGHT = 6.dp
private val TIMELINE_TRACK_BOTTOM_PADDING = 10.dp
private val TIMELINE_THUMB_RADIUS = 7.dp
private val TIMELINE_FOCUS_HALO_RADIUS = 16.dp
/**
 * The vertical distance the finger must travel above the track for the fine-seeking sensitivity
 * to halve again: at one band the speed is 1/2, at three bands 1/4, at five bands 1/6. The factor
 * is continuous in both directions, so lowering the finger back to the bar restores full speed
 * without a jump.
 */
private val FINE_SEEK_LIFT_BAND = 96.dp
private const val KEYBOARD_STEP_FRACTION = 1f / 100f

/**
 * Maps one timeline touch gesture to playback positions in milliseconds.
 *
 * The timeline has two drag zones, and both are written so a vertical move — or a return to the
 * bar after lifting — never jumps the playhead:
 *
 * - At or below the track ([dragAtBar]), positioning is absolute: the playhead sits at the
 *   position [anchorAt] recorded plus the finger's horizontal travel, so a normal drag moves it
 *   one to one with the finger. Every (re)entry into that zone anchors again at the finger's
 *   current position, so coming back down from a fine adjustment continues from where the
 *   playhead is instead of snapping back to the finger's x.
 * - Above the track ([dragAboveBar]), positioning uses only the *relative* horizontal delta,
 *   scaled by a sensitivity that falls off continuously with the distance the finger was
 *   lifted. A vertical move contributes no horizontal delta, so it cannot move the playhead.
 *
 * Coordinates are in track space: x runs from `0` to [trackWidthPx] between the two thumb
 * endpoints, so callers subtract the inset the visual track reserves for the thumb.
 */
internal class TimelineDragScrubber(
    private val durationMs: Long,
    private val trackWidthPx: Float,
    private val fineSeekLiftBandPx: Float,
) {
    init {
        require(durationMs > 0L) { "durationMs must be positive" }
        require(trackWidthPx > 0f) { "trackWidthPx must be positive" }
        require(fineSeekLiftBandPx > 0f) { "fineSeekLiftBandPx must be positive" }
    }

    private val maximumPositionMs = durationMs.toFloat()
    private val msPerPx = durationMs.toFloat() / trackWidthPx
    private var positionMs = 0f
    private var anchorTrackX = 0f
    private var anchorPositionMs = 0f

    /** The current mapped position, always inside `0..durationMs`. */
    val position: Long
        get() = positionMs.toLong().coerceIn(0L, durationMs)

    fun reset(startPositionMs: Long) {
        positionMs = startPositionMs.coerceIn(0L, durationMs).toFloat()
    }

    /**
     * Records the finger's x that maps to the playhead's current position for the absolute
     * bar-level drag. Called when the gesture enters the bar zone, so the mapping follows the
     * finger from wherever the playhead currently sits.
     */
    fun anchorAt(trackX: Float) {
        anchorTrackX = trackX
        anchorPositionMs = positionMs
    }

    /** Coarse positioning while the finger is at or below the track. */
    fun dragAtBar(trackX: Float, isRtl: Boolean): Long {
        val travelPx = if (isRtl) anchorTrackX - trackX else trackX - anchorTrackX
        positionMs = (anchorPositionMs + travelPx * msPerPx).coerceIn(0f, maximumPositionMs)
        return position
    }

    /**
     * Fine adjustment while the finger is lifted above the track. Only [horizontalDeltaPx] moves
     * the playhead, so raising or lowering the finger never does, and the sensitivity factor
     * `1 / (1 + lift / fineSeekLiftBandPx)` shrinks progressively the higher the finger sits.
     */
    fun dragAboveBar(horizontalDeltaPx: Float, liftPx: Float, isRtl: Boolean): Long {
        val sensitivity = 1f / (1f + liftPx.coerceAtLeast(0f) / fineSeekLiftBandPx)
        val directedDeltaPx = if (isRtl) -horizontalDeltaPx else horizontalDeltaPx
        positionMs = (positionMs + directedDeltaPx * msPerPx * sensitivity).coerceIn(0f, maximumPositionMs)
        return position
    }

    /** Absolute placement for a tap on the track. */
    fun positionAt(trackX: Float, isRtl: Boolean): Long {
        val fraction = (trackX / trackWidthPx).coerceIn(0f, 1f)
        positionMs = (if (isRtl) 1f - fraction else fraction) * maximumPositionMs
        return position
    }
}

/**
 * The player timeline: a wide rounded track with a thumb and a 56 dp touch target.
 *
 * A normal horizontal drag moves the playhead one to one with the finger, including the travel
 * between the last move sample and the lift, which the release commit adopts as its target.
 * Lifting the finger upward without releasing progressively slows the drag — the horizontal
 * deltas stay relative, so vertical movement never jumps the playhead and returning to the bar
 * continues from the current position. No seek is issued while the drag is held; a single exact
 * seek is committed on release (see `PlayerScreen`'s `onScrubFinished`). Tapping the track
 * places the playhead at the tapped point, keyboard arrows step through the timeline, and the
 * adjustable slider semantics stay available to accessibility services.
 */
@Composable
internal fun PlayerTimeline(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    isScrubbing: Boolean,
    onScrubStarted: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubFinished: () -> Unit,
    onScrubCancelled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    require(durationMs > 0L) { "durationMs must be positive" }

    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thumbRadiusPx = with(density) { TIMELINE_THUMB_RADIUS.toPx() }
    val trackHeightPx = with(density) { TIMELINE_TRACK_HEIGHT.toPx() }
    val focusHaloRadiusPx = with(density) { TIMELINE_FOCUS_HALO_RADIUS.toPx() }
    val fineSeekLiftBandPx = with(density) { FINE_SEEK_LIFT_BAND.toPx() }
    val trackCenterOffsetPx = with(density) { (TIMELINE_TRACK_BOTTOM_PADDING + TIMELINE_TRACK_HEIGHT / 2).toPx() }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val currentPosition by rememberUpdatedState(positionMs)
    var touchTargetWidthPx by remember { mutableIntStateOf(0) }
    var timestampWidthPx by remember { mutableIntStateOf(0) }
    val fraction = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val colorScheme = MaterialTheme.colorScheme
    val idleTrackColor = if (enabled) {
        Color.White.copy(alpha = 0.56f).compositeOver(colorScheme.scrim)
    } else {
        colorScheme.onSurface.copy(alpha = 0.12f)
    }
    val playedColor = if (enabled) colorScheme.primary else colorScheme.onSurface.copy(alpha = 0.38f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TIMELINE_TOUCH_TARGET_HEIGHT)
            .onGloballyPositioned { touchTargetWidthPx = it.size.width }
            .timelineGestures(
                enabled = enabled,
                durationMs = durationMs,
                isRtl = isRtl,
                thumbInsetPx = thumbRadiusPx,
                fineSeekLiftBandPx = fineSeekLiftBandPx,
                trackCenterOffsetPx = trackCenterOffsetPx,
                startPosition = { currentPosition },
                onScrubStarted = onScrubStarted,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                onScrubCancelled = onScrubCancelled,
            )
            .timelineKeyEvents(
                enabled = enabled,
                durationMs = durationMs,
                isRtl = isRtl,
                currentPosition = { currentPosition },
            ) { targetPositionMs ->
                onScrubStarted()
                onScrub(targetPositionMs)
                onScrubFinished()
            }
            .focusable(enabled, interactionSource)
            .semantics(mergeDescendants = true) {
                stateDescription = formatTime(positionMs)
                if (!enabled) {
                    disabled()
                } else {
                    setProgress { targetFraction ->
                        onScrubStarted()
                        onScrub((targetFraction * durationMs).toLong().coerceIn(0L, durationMs))
                        onScrubFinished()
                        true
                    }
                }
            }
            .progressSemantics(fraction, 0f..1f, 0),
    ) {
        // The track, thumb, and focus halo draw inside the touch box itself so nothing clips;
        // the draw code and the gesture code share the same track-center formula.
        TimelineTrack(
            fraction = fraction,
            idleTrackColor = idleTrackColor,
            playedColor = playedColor,
            trackHeightPx = trackHeightPx,
            thumbRadiusPx = thumbRadiusPx,
            focusHaloRadiusPx = focusHaloRadiusPx,
            trackCenterOffsetPx = trackCenterOffsetPx,
            isFocused = isFocused,
            modifier = Modifier.fillMaxSize(),
        )
        // The drag timestamp is a transient readout: it appears with the drag and never while
        // the finger is off the bar without a drag, and never shows a frame or thumbnail.
        if (isScrubbing) {
            Text(
                text = formatTime(positionMs),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        IntOffset(
                            timestampOffsetPx(fraction, touchTargetWidthPx, timestampWidthPx, thumbRadiusPx),
                            0,
                        )
                    }
                    .onGloballyPositioned { timestampWidthPx = it.size.width }
                    // The bar's stateDescription already speaks the position; without this the
                    // merged SeekBar would announce the same timestamp twice while scrubbing.
                    .clearAndSetSemantics { },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun TimelineTrack(
    fraction: Float,
    idleTrackColor: Color,
    playedColor: Color,
    trackHeightPx: Float,
    thumbRadiusPx: Float,
    focusHaloRadiusPx: Float,
    trackCenterOffsetPx: Float,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val trackCenterY = size.height - trackCenterOffsetPx
        val cornerRadius = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)
        val thumbX = thumbRadiusPx + fraction * (size.width - 2f * thumbRadiusPx).coerceAtLeast(0f)
        drawRoundRect(
            color = idleTrackColor,
            topLeft = Offset(0f, trackCenterY - trackHeightPx / 2f),
            size = Size(size.width, trackHeightPx),
            cornerRadius = cornerRadius,
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = playedColor,
                topLeft = Offset(0f, trackCenterY - trackHeightPx / 2f),
                size = Size(thumbX, trackHeightPx),
                cornerRadius = cornerRadius,
            )
        }
        if (isFocused) {
            drawCircle(
                color = playedColor.copy(alpha = 0.24f),
                radius = focusHaloRadiusPx,
                center = Offset(thumbX, trackCenterY),
            )
        }
        drawCircle(
            color = playedColor,
            radius = thumbRadiusPx,
            center = Offset(thumbX, trackCenterY),
        )
    }
}

private fun timestampOffsetPx(
    fraction: Float,
    touchTargetWidthPx: Int,
    timestampWidthPx: Int,
    thumbInsetPx: Float,
): Int {
    if (touchTargetWidthPx <= 0 || timestampWidthPx <= 0) return 0
    val thumbX = thumbInsetPx + fraction * (touchTargetWidthPx - 2f * thumbInsetPx).coerceAtLeast(0f)
    val maximumOffsetPx = (touchTargetWidthPx - timestampWidthPx).coerceAtLeast(0)
    return (thumbX - timestampWidthPx / 2f).roundToInt().coerceIn(0, maximumOffsetPx)
}

/**
 * The timeline's touch handling. The finger keeps ownership of the gesture while it is down, so
 * it can be lifted well past the touch target's top edge to slow the drag and Compose still
 * delivers the horizontal deltas.
 */
private fun Modifier.timelineGestures(
    enabled: Boolean,
    durationMs: Long,
    isRtl: Boolean,
    thumbInsetPx: Float,
    fineSeekLiftBandPx: Float,
    trackCenterOffsetPx: Float,
    startPosition: () -> Long,
    onScrubStarted: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubFinished: () -> Unit,
    onScrubCancelled: () -> Unit,
): Modifier = pointerInput(
    enabled,
    durationMs,
    isRtl,
    thumbInsetPx,
    fineSeekLiftBandPx,
    trackCenterOffsetPx,
) {
    if (!enabled || thumbInsetPx <= 0f) return@pointerInput
    val touchSlop = viewConfiguration.touchSlop
    val trackCenterYPx = size.height - trackCenterOffsetPx
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val usableTrackWidthPx = size.width - 2f * thumbInsetPx
        if (usableTrackWidthPx <= 0f) return@awaitEachGesture
        down.consume()
        val scrubber = TimelineDragScrubber(
            durationMs = durationMs,
            trackWidthPx = usableTrackWidthPx,
            fineSeekLiftBandPx = fineSeekLiftBandPx,
        )
        scrubber.reset(startPosition())
        scrubber.anchorAt(down.position.x - thumbInsetPx)
        var isDragging = false
        var fingerIsAtBar = true
        var previousX = down.position.x
        var gestureCommitted = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.changedToUp()) {
                    change.consume()
                    gestureCommitted = true
                    if (isDragging) {
                        // The final touch sample arrives with the lift, so the release x can
                        // sit past the last MOVE the scrubber saw. Finish the drag at the
                        // finger's real position so the one release seek targets it: a
                        // bar-level release keeps the absolute mapping, a lifted release
                        // applies the trailing delta at the release lift, which cannot jump
                        // because both are the same computation the drag itself used.
                        if (fingerIsAtBar) {
                            onScrub(scrubber.dragAtBar(change.position.x - thumbInsetPx, isRtl))
                        } else {
                            val releaseLiftPx = trackCenterYPx - change.position.y
                            onScrub(
                                scrubber.dragAboveBar(
                                    change.position.x - previousX,
                                    releaseLiftPx,
                                    isRtl,
                                )
                            )
                        }
                        onScrubFinished()
                    } else {
                        onScrubStarted()
                        onScrub(scrubber.positionAt(change.position.x - thumbInsetPx, isRtl))
                        onScrubFinished()
                    }
                    break
                }
                if (!change.pressed) break
                val position = change.position
                if (
                    !isDragging &&
                        abs(position.x - down.position.x) + abs(position.y - down.position.y) > touchSlop
                ) {
                    isDragging = true
                    // Anchor at the playhead's current position so the drag starts there and the
                    // pre-slop travel never tugs it.
                    scrubber.anchorAt(position.x - thumbInsetPx)
                    onScrubStarted()
                }
                val liftPx = trackCenterYPx - position.y
                if ((liftPx <= 0f) != fingerIsAtBar) {
                    fingerIsAtBar = !fingerIsAtBar
                    // Coming back to the bar re-anchors the absolute mapping where the playhead
                    // is now, so the transition cannot jump it.
                    if (fingerIsAtBar) scrubber.anchorAt(position.x - thumbInsetPx)
                }
                if (isDragging) {
                    if (fingerIsAtBar) {
                        onScrub(scrubber.dragAtBar(position.x - thumbInsetPx, isRtl))
                    } else {
                        onScrub(scrubber.dragAboveBar(position.x - previousX, liftPx, isRtl))
                    }
                }
                previousX = position.x
                change.consume()
            }
        } finally {
            // A cancelled gesture — the composable left the composition, the pointer was
            // cancelled, or the player entered a blocked state mid-drag — must never seek and
            // must release the position state the drag borrowed.
            if (!gestureCommitted) onScrubCancelled()
        }
    }
}

/**
 * Keyboard stepping on the timeline: arrows move by 1% of the duration, matching the step the
 * Material slider used, and Home/End jump to the ends. Each step commits immediately.
 */
private fun Modifier.timelineKeyEvents(
    enabled: Boolean,
    durationMs: Long,
    isRtl: Boolean,
    currentPosition: () -> Long,
    onSeekTo: (Long) -> Unit,
): Modifier = if (!enabled) this else onKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
    val stepMs = (durationMs * KEYBOARD_STEP_FRACTION).toLong().coerceAtLeast(1L)
    val targetPositionMs: Long? = when (event.key) {
        Key.MoveHome -> 0L
        Key.MoveEnd -> durationMs
        Key.DirectionRight, Key.DirectionUp -> {
            val direction = if (event.key == Key.DirectionRight && isRtl) -1 else 1
            currentPosition() + direction * stepMs
        }

        Key.DirectionLeft, Key.DirectionDown -> {
            val direction = if (event.key == Key.DirectionLeft && isRtl) 1 else -1
            currentPosition() + direction * stepMs
        }

        else -> null
    }
    if (targetPositionMs == null) return@onKeyEvent false
    onSeekTo(targetPositionMs.coerceIn(0L, durationMs))
    true
}
