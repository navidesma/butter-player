package ir.navid.butterplayer

import android.app.Activity
import android.content.Context
import android.database.ContentObserver
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.view.OneShotPreDrawListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

private const val SEEK_INTERVAL_MS = 5_000L
private const val CONTROL_HIDE_DELAY_MS = 3_500L
private const val ROTATION_SUGGESTION_TIMEOUT_MS = 5_000L
private const val ROTATION_SUGGESTION_ENTER_MS = 200
private const val ROTATION_SUGGESTION_EXIT_MS = 120
private const val SWIPE_SEEK_MS_PER_PIXEL = 120L

private const val DOUBLE_TAP_FEEDBACK_DURATION_MS = 3_000L
private const val PLAYBACK_GESTURE_PREFERENCES = "playback_gesture_preferences"
private const val PLAYBACK_BRIGHTNESS_KEY = "playback_brightness"
private const val DEFAULT_PLAYBACK_BRIGHTNESS = 0.5f
private const val MIN_PLAYBACK_BRIGHTNESS = 0.05f
private const val ANDROID_17_QPR2 = 3_700_002
const val EXTERNAL_SUBTITLE_TRACK_KEY = "id:external-subtitle"
/**
 * The central Play/Pause action keeps one fixed touch target in both of its states, so the
 * double-tap gesture regions that flank it keep stable boundaries and a tap that misses the
 * action by a few pixels seeks in either state.
 */
private val CENTRAL_ACTION_WIDTH = 72.dp
private val PLAYER_CONTROLS_VERTICAL_PADDING = 16.dp
private val BOTTOM_CONTROLS_FADE_LEAD = 48.dp

private data class GestureSeek(val positionMs: Long, val exact: Boolean)
private val CENTRAL_ACTION_HEIGHT = 56.dp
/**
 * The transient seek and gesture feedback anchors this far above and below the central action's
 * center, clear of its fixed touch target. A short landscape can shrink the region between the
 * top row and the bottom unit below twice this distance; [Modifier.feedbackAnchor] then shrinks
 * the offset so a chip's own bounds stay inside the region instead of covering a persistent
 * control.
 */
private val TRANSIENT_FEEDBACK_OFFSET = 72.dp
/**
 * Half the height a transient feedback chip reaches with its padding, plus the margin that must
 * stay between a chip and whatever it must clear: the region's edges, and the central action's
 * fixed touch target.
 */
private val TRANSIENT_CHIP_HALF_HEIGHT = 16.dp
private val TRANSIENT_CHIP_EDGE_MARGIN = 4.dp

private enum class VerticalGestureSide {
    BRIGHTNESS,
    VOLUME,
}

private enum class PlayerGestureMode {
    NONE,
    HORIZONTAL_SEEK,
    BRIGHTNESS,
    VOLUME,
}

private data class GestureAdjustment(
    val label: String,
    val percentage: Int,
)

private data class DoubleTapFeedback(
    val amountMs: Long,
    val targetMs: Long,
)

private class PlaybackBrightnessController(context: Context) {
    private val supportsQuickSettingsBrightnessOverride =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            Build.VERSION.SDK_INT_FULL >= ANDROID_17_QPR2
    private val contentResolver = context.applicationContext.contentResolver
    private val preferences = context.applicationContext.getSharedPreferences(
        PLAYBACK_GESTURE_PREFERENCES,
        Context.MODE_PRIVATE,
    )

    private var resetOnNextPreview = false
    private var pendingPreview: OneShotPreDrawListener? = null
    private var pendingBrightness = DEFAULT_PLAYBACK_BRIGHTNESS

    fun attach(window: Window?): () -> Unit {
        if (window == null) return {}
        if (preferences.contains(PLAYBACK_BRIGHTNESS_KEY)) {
            val saved = preferences.getFloat(PLAYBACK_BRIGHTNESS_KEY, DEFAULT_PLAYBACK_BRIGHTNESS)
            window.setPlaybackBrightness(saved.coerceIn(MIN_PLAYBACK_BRIGHTNESS, 1f))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA ||
            Build.VERSION.SDK_INT_FULL < ANDROID_17_QPR2
        ) return {}

        val view = window.decorView
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) resetOnNextPreview = true
        }
        var observing = true
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (!observing) return
                // Quick Settings bypasses the override until the window releases it.
                clearOverride(window)
            }
        }
        val displayManager = window.context.getSystemService(DisplayManager::class.java)
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (observing && !view.hasWindowFocus() && view.display?.displayId == displayId) {
                    clearOverride(window)
                }
            }
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
            false,
            observer,
        )
        displayManager.registerDisplayListener(
            window.context.mainExecutor,
            DisplayManager.EVENT_TYPE_DISPLAY_BRIGHTNESS,
            displayListener,
        )
        return {
            observing = false
            displayManager.unregisterDisplayListener(displayListener)
            contentResolver.unregisterContentObserver(observer)
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            clearOverride(window)
        }
    }

    fun currentBrightness(activity: Activity?): Float = activity?.window?.attributes?.screenBrightness
        ?.takeIf { it in MIN_PLAYBACK_BRIGHTNESS..1f }
        ?: if (supportsQuickSettingsBrightnessOverride) {
            val systemBrightness = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (systemBrightness in 0..255) {
                (systemBrightness / 255f).coerceAtLeast(MIN_PLAYBACK_BRIGHTNESS)
            } else {
                DEFAULT_PLAYBACK_BRIGHTNESS
            }
        } else {
            preferences.getFloat(PLAYBACK_BRIGHTNESS_KEY, DEFAULT_PLAYBACK_BRIGHTNESS)
        }

    fun preview(activity: Activity?, brightness: Float) {
        val window = activity?.window ?: return
        pendingBrightness = brightness.coerceIn(MIN_PLAYBACK_BRIGHTNESS, 1f)
        if (pendingPreview != null) return
        if (resetOnNextPreview &&
            window.attributes.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        ) {
            // A slider interaction can bypass the override without changing the saved setting.
            // Submit its release before the next traversal applies the new gesture value.
            clearOverride(window)
            pendingPreview = OneShotPreDrawListener.add(window.decorView) {
                pendingPreview = null
                window.setPlaybackBrightness(pendingBrightness)
            }
        } else {
            resetOnNextPreview = false
            window.setPlaybackBrightness(pendingBrightness)
        }
    }

    private fun clearOverride(window: Window) {
        resetOnNextPreview = false
        pendingPreview?.removeListener()
        pendingPreview = null
        window.setPlaybackBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
    }

    fun save(brightness: Float) {
        preferences.edit().putFloat(PLAYBACK_BRIGHTNESS_KEY, brightness).apply()
    }
}

private fun Window.setPlaybackBrightness(brightness: Float) {
    if (attributes.screenBrightness == brightness) return
    attributes = attributes.apply {
        screenBrightness = brightness
    }
}

private data class TrackOption(
    val trackType: Int,
    val trackGroup: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val preferenceKey: String,
    val isSelected: Boolean,
)

@Composable
fun EmptyPlayerState(hardwareSupport: String, onOpenVideo: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(PaddingValues(horizontal = 32.dp, vertical = 24.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "Butter Player", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            Text(text = hardwareSupport, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onOpenVideo) {
                Text("Open video")
            }
        }
    }
}

/**
 * Builds the surface Media3 renders the video and its embedded subtitles into. Media3 marks the
 * resize mode, the subtitle view styling, and [CaptionStyleCompat] as an unstable API surface, so
 * the opt-in is accepted for this builder only. Spelled fully qualified because this file keeps
 * Kotlin's `@OptIn` for Compose experimental APIs.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private fun buildPlayerView(
    context: Context,
    player: ExoPlayer,
    gestureListener: PlayerVideoGestureListener,
): SubtitleAwarePlayerView = SubtitleAwarePlayerView(context).apply {
    useController = false
    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    subtitleView?.setStyle(
        CaptionStyleCompat(
            android.graphics.Color.WHITE,
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            android.graphics.Color.BLACK,
            context.resources.getFont(R.font.vazirmatn_regular),
        ),
    )
    this.player = player
    setOnTouchListener(gestureListener)
    // Cancels a still-pending single-tap confirmation when the surface leaves the window, so no
    // deferred tap toggles the controls of a player screen that is already gone.
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            gestureListener.onDetach()
        }
    })
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private class SubtitleAwarePlayerView(context: Context) : PlayerView(context) {
    var onToggleControls: (() -> Unit)? = null
    var subtitleClearancePx: Int = 0
        set(value) {
            if (field == value) return
            field = value
            updateSubtitlePadding()
        }

    private val subtitleBounds = Rect()
    private var subtitlePaddingFraction = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION

    override fun performClick(): Boolean {
        val toggle = onToggleControls ?: return super.performClick()
        super.performClick()
        toggle()
        return true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateSubtitlePadding()
    }

    private fun updateSubtitlePadding() {
        val subtitles = subtitleView ?: return
        if (subtitles.height == 0) return
        subtitleBounds.set(0, 0, subtitles.width, subtitles.height)
        offsetDescendantRectToMyCoords(subtitles, subtitleBounds)
        // The fit-mode subtitle view ends at the video edge, which can sit above the fade.
        val overlapPx = subtitleBounds.bottom - (height - subtitleClearancePx)
        val padding = (overlapPx.toFloat() / subtitles.height).coerceIn(
            SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION,
            // Leave room for multiline subtitles even in a short player window.
            0.8f,
        )
        if (padding != subtitlePaddingFraction) {
            subtitles.setBottomPaddingFraction(padding)
            subtitlePaddingFraction = padding
        }
    }
}

@Composable
internal fun PlayerScreen(
    player: ExoPlayer,
    fileName: String,
    playbackError: String?,
    softwareDecodingActive: Boolean,
    softwarePlaybackOffer: SoftwarePlaybackOffer?,
    onPlayOnceWithSoftwareDecoding: () -> Unit,
    onDismissSoftwarePlayback: () -> Unit,
    tracksVersion: Int,
    onSystemBarsVisible: (Boolean) -> Unit,
    onOpenLibrary: () -> Unit,
    playerOrientation: PlayerOrientation,
    onRotateTo: (PlayerOrientation) -> Unit,
    resumeStartOverRequestId: Int,
    onStartOver: () -> Unit,
    externalSubtitleName: String?,
    hasSubtitleFolder: Boolean,
    onPickExternalSubtitle: () -> Unit,
    onChooseSubtitleFolder: () -> Unit,
    onClearExternalSubtitle: () -> Unit,
    onTrackSelected: (trackType: Int, trackKey: String) -> Unit,
    onSubtitlesDisabled: () -> Unit,
    isInPictureInPicture: Boolean,
    isPlayerActive: Boolean,
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var isSpeedBoostActive by remember { mutableStateOf(false) }
    var isTrackSheetVisible by remember { mutableStateOf(false) }
    var playbackPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var swipeSeekStartPositionMs by remember { mutableLongStateOf(0L) }
    var swipeSeekPositionMs by remember { mutableLongStateOf(0L) }
    var swipeSeekDistancePx by remember { mutableStateOf(0f) }
    var isSwipeSeeking by remember { mutableStateOf(false) }
    var pendingGestureSeek by remember(player) { mutableStateOf<GestureSeek?>(null) }
    var lastGestureSeekMs by remember(player) { mutableLongStateOf(-1L) }
    var playbackState by remember(player) { mutableIntStateOf(player.playbackState) }
    var playWhenReady by remember(player) { mutableStateOf(player.playWhenReady) }
    var brightnessGestureStart by remember { mutableStateOf(DEFAULT_PLAYBACK_BRIGHTNESS) }
    var brightnessGestureDistancePx by remember { mutableStateOf(0f) }
    var brightnessGestureValue by remember { mutableStateOf(DEFAULT_PLAYBACK_BRIGHTNESS) }
    var volumeGestureStart by remember { mutableLongStateOf(0L) }
    var volumeGestureDistancePx by remember { mutableStateOf(0f) }
    var volumeGestureValue by remember { mutableLongStateOf(0L) }
    var gestureAdjustment by remember { mutableStateOf<GestureAdjustment?>(null) }
    /**
     * The position the current multi-tap seek sequence started from, so its transient feedback
     * reports the cumulative move instead of a per-tap slice. Only the taps of one sequence use
     * it; a later tap that starts a new sequence replaces it with that sequence's own base.
     */
    var doubleTapSequenceBaseMs by remember { mutableLongStateOf(0L) }
    var doubleTapFeedback by remember { mutableStateOf<DoubleTapFeedback?>(null) }
    var doubleTapFeedbackId by remember { mutableIntStateOf(0) }
    var isStartOverVisible by remember { mutableStateOf(false) }
    var rotationSuggestion by remember { mutableStateOf<PlayerOrientation?>(null) }
    /**
     * The latest device orientation the watcher reported as stable, including a reading that
     * matches the lock. Deduping the suggestion against this — instead of against the last
     * orientation suggested — is what keeps both halves of the round trip correct: a replayed
     * unchanged sensor sample (after the suggestion expires, a manual rotate, or backgrounding)
     * never repeats it, while a stable return to the locked orientation dismisses the stale
     * chip and lets the next stable move to the opposite orientation raise a fresh one.
     */
    var lastStableDeviceOrientation by remember { mutableStateOf<DeviceOrientation?>(null) }
    /**
     * The center of the region between the controls' top row and bottom controls, in root
     * coordinates, as [PlayerControls] reports it, together with that region's height. Only
     * persistent content sizes that region, so the central action stays at this one position
     * whatever the transient messages add, and the transient feedback anchored here keeps the
     * same position once the controls hide.
     */
    var controlsCenterYPx by remember { mutableStateOf<Float?>(null) }
    var controlsRegionHeightPx by remember { mutableStateOf<Float?>(null) }
    var overlayHeightPx by remember { mutableIntStateOf(0) }
    var bottomControlsHeight by remember { mutableIntStateOf(0) }
    val shouldUpdatePlayerPosition by rememberUpdatedState(!isScrubbing && !isSwipeSeeking)
    val isAwaitingSoftwareApproval by rememberUpdatedState(softwarePlaybackOffer != null)
    /**
     * The gesture listener is remembered per player, so the error string itself must flow through
     * [rememberUpdatedState]: a plain capture in the listener would keep the value from the
     * composition that created it (always before any error existed) and never block a seek.
     */
    val currentPlaybackError by rememberUpdatedState(playbackError)
    val context = LocalContext.current
    val activity = context.findActivity()
    val brightnessController = remember(context.applicationContext) {
        PlaybackBrightnessController(context.applicationContext)
    }
    val audioManager = remember(context.applicationContext) {
        context.applicationContext.getSystemService(AudioManager::class.java)
    }
    val composeView = LocalView.current
    val rotationScope = rememberCoroutineScope()
    val lockedOrientation by rememberUpdatedState(playerOrientation)
    val rotationWatcher = remember(context, rotationScope) {
        DeviceRotationWatcher(
            context = context,
            scope = rotationScope,
            onStableDeviceOrientation = { deviceOrientation ->
                val displayMode = composeView.display?.mode
                val naturalLandscape = displayMode != null && displayMode.physicalWidth > displayMode.physicalHeight
                val previousStableDeviceOrientation = lastStableDeviceOrientation
                lastStableDeviceOrientation = deviceOrientation
                rotationSuggestion = nextRotationSuggestion(
                    deviceOrientation = deviceOrientation.playerOrientation(naturalLandscape),
                    lockedOrientation = lockedOrientation,
                    previousStableDeviceOrientation = previousStableDeviceOrientation?.playerOrientation(naturalLandscape),
                    currentSuggestion = rotationSuggestion,
                )
            },
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    fun seekWaitMs(seek: GestureSeek, nowMs: Long): Long = gestureSeekDelayMs(
        nowMs = nowMs,
        lastSeekMs = lastGestureSeekMs,
        buffering = player.playbackState == Player.STATE_BUFFERING,
        swipePreview = !seek.exact && isSwipeSeeking,
        swipeRelease = !seek.exact && !isSwipeSeeking,
    )

    fun dispatchGestureSeek() {
        val seek = pendingGestureSeek ?: return
        if (isAwaitingSoftwareApproval || currentPlaybackError != null ||
            player.playbackState == Player.STATE_IDLE
        ) {
            pendingGestureSeek = null
            return
        }
        val nowMs = SystemClock.elapsedRealtime()
        if (seekWaitMs(seek, nowMs) > 0L) return

        pendingGestureSeek = null
        // During buffering the reported position may still be a masked closest-sync request.
        if (isDuplicateSeekTarget(player.currentPosition, seek.positionMs) &&
            (!seek.exact || player.playbackState != Player.STATE_BUFFERING)
        ) return
        lastGestureSeekMs = nowMs
        if (seek.exact) player.seekToExactly(seek.positionMs) else player.seekTo(seek.positionMs)
    }

    fun updateSwipeTarget(distancePx: Float) {
        swipeSeekDistancePx += distancePx
        val targetMs = (
            swipeSeekStartPositionMs + swipeSeekDistancePx * SWIPE_SEEK_MS_PER_PIXEL
        ).toLong().coerceIn(0L, player.duration.coerceAtLeast(0L))
        if (targetMs != swipeSeekPositionMs) {
            swipeSeekPositionMs = targetMs
            pendingGestureSeek = GestureSeek(targetMs, exact = false)
        }
    }

    val videoGestureListener = remember(player) {
        PlayerVideoGestureListener(
            context = context,
            player = player,
            onSeekTap = { offsetMs, sequenceSeekIndex ->
                // A double-tap seek belongs to the same blocked states as every other seek: the
                // offer path owns an unprepared player, an error means playback is stopped, and an
                // unknown duration means no target exists yet.
                if (isAwaitingSoftwareApproval || currentPlaybackError != null) {
                    return@PlayerVideoGestureListener
                }
                when (
                    val resolution = resolveDoubleTapSeekTarget(
                        playerPositionMs = pendingGestureSeek?.positionMs ?: player.currentPosition,
                        durationMs = player.duration.coerceAtLeast(0L),
                        offsetMs = offsetMs,
                    )
                ) {
                    DoubleTapSeekResolution.Unavailable -> Unit
                    is DoubleTapSeekResolution.Seek -> {
                        pendingGestureSeek = GestureSeek(resolution.targetMs, exact = true)
                        dispatchGestureSeek()
                        val sequenceBaseMs = if (sequenceSeekIndex == 1) {
                            resolution.baseMs
                        } else {
                            doubleTapSequenceBaseMs
                        }
                        doubleTapSequenceBaseMs = sequenceBaseMs
                        doubleTapFeedback = DoubleTapFeedback(
                            amountMs = resolution.targetMs - sequenceBaseMs,
                            targetMs = resolution.targetMs,
                        )
                        doubleTapFeedbackId += 1
                    }
                }
            },
            onSpeedBoostChanged = { isSpeedBoostActive = it && !isAwaitingSoftwareApproval },
            onSwipeSeekStarted = {
                if (isAwaitingSoftwareApproval || currentPlaybackError != null) {
                    return@PlayerVideoGestureListener
                }
                swipeSeekStartPositionMs =
                    (pendingGestureSeek?.positionMs ?: player.currentPosition).coerceAtLeast(0L)
                swipeSeekPositionMs = swipeSeekStartPositionMs
                swipeSeekDistancePx = 0f
                isSwipeSeeking = player.duration > 0L
                if (isSwipeSeeking) doubleTapFeedback = null
            },
            onSwipeSeekDragged = { distancePx ->
                if (isSwipeSeeking) {
                    updateSwipeTarget(distancePx)
                    dispatchGestureSeek()
                }
            },
            onSwipeSeekFinished = { releaseDistancePx ->
                if (isSwipeSeeking) {
                    isSwipeSeeking = false
                    if (releaseDistancePx == null) {
                        if (pendingGestureSeek?.exact == false) pendingGestureSeek = null
                        playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
                    } else {
                        updateSwipeTarget(releaseDistancePx)
                        playbackPositionMs = swipeSeekPositionMs
                        dispatchGestureSeek()
                    }
                }
            },
            onVerticalGestureStarted = { side ->
                if (isAwaitingSoftwareApproval) return@PlayerVideoGestureListener
                when (side) {
                    VerticalGestureSide.BRIGHTNESS -> {
                        brightnessGestureStart = brightnessController.currentBrightness(activity)
                        brightnessGestureDistancePx = 0f
                        brightnessGestureValue = brightnessGestureStart
                        gestureAdjustment = GestureAdjustment(
                            label = "Brightness",
                            percentage = (brightnessGestureValue * 100).roundToInt(),
                        )
                    }

                    VerticalGestureSide.VOLUME -> {
                        volumeGestureStart = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toLong()
                        volumeGestureDistancePx = 0f
                        volumeGestureValue = volumeGestureStart
                        gestureAdjustment = GestureAdjustment(
                            label = "Volume",
                            percentage = audioManager.volumePercentage(),
                        )
                    }
                }
            },
            onVerticalGestureDragged = { side, distancePx, height ->
                if (isAwaitingSoftwareApproval) return@PlayerVideoGestureListener
                when (side) {
                    VerticalGestureSide.BRIGHTNESS -> {
                        brightnessGestureDistancePx += distancePx
                        brightnessGestureValue = (
                            brightnessGestureStart + brightnessGestureDistancePx / height
                        ).coerceIn(MIN_PLAYBACK_BRIGHTNESS, 1f)
                        brightnessController.preview(activity, brightnessGestureValue)
                        gestureAdjustment = GestureAdjustment(
                            label = "Brightness",
                            percentage = (brightnessGestureValue * 100).roundToInt(),
                        )
                    }

                    VerticalGestureSide.VOLUME -> {
                        volumeGestureDistancePx += distancePx
                        val maximumVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val volume = (
                            volumeGestureStart + (volumeGestureDistancePx / height * maximumVolume).roundToInt()
                        ).toInt().coerceIn(0, maximumVolume)
                        if (volume.toLong() != volumeGestureValue) {
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
                            volumeGestureValue = volume.toLong()
                        }
                        gestureAdjustment = GestureAdjustment(
                            label = "Volume",
                            percentage = audioManager.volumePercentage(),
                        )
                    }
                }
            },
            onVerticalGestureFinished = { side ->
                if (isAwaitingSoftwareApproval) return@PlayerVideoGestureListener
                if (side == VerticalGestureSide.BRIGHTNESS) {
                    brightnessController.save(brightnessGestureValue)
                }
                gestureAdjustment = null
            },
        )
    }

    DisposableEffect(activity, brightnessController) {
        val detach = brightnessController.attach(activity?.window)
        onDispose { detach() }
    }

    DisposableEffect(composeView, isPlaying, isInPictureInPicture) {
        // A kept-awake screen belongs to playback the user is actually watching in this window;
        // the picture-in-picture window must not hold the whole display awake.
        composeView.keepScreenOn = isPlaying && !isInPictureInPicture
        onDispose {
            composeView.keepScreenOn = false
        }
    }

    DisposableEffect(player) {
        fun syncPlayerState() {
            durationMs = player.duration.coerceAtLeast(0L)
            isPlaying = player.isPlaying
            playbackState = player.playbackState
            playWhenReady = player.playWhenReady
            if (shouldUpdatePlayerPosition) {
                playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            }
        }

        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncPlayerState()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                // A direct seek (timeline, session, Start over) supersedes a queued gesture.
                // Gesture dispatch clears its own pending target before calling seekTo.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) pendingGestureSeek = null
                syncPlayerState()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                pendingGestureSeek = null
                lastGestureSeekMs = -1L
                doubleTapFeedback = null
                isSwipeSeeking = false
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                syncPlayerState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncPlayerState()
            }
        }
        player.addListener(listener)
        syncPlayerState()
        onDispose { player.removeListener(listener) }
    }
    val hasPendingGestureSeek = pendingGestureSeek != null
    LaunchedEffect(player, hasPendingGestureSeek, playbackState, lastGestureSeekMs, isSwipeSeeking) {
        val seek = pendingGestureSeek ?: return@LaunchedEffect
        val waitMs = seekWaitMs(seek, SystemClock.elapsedRealtime())
        if (waitMs > 0L) delay(waitMs)
        dispatchGestureSeek()
    }

    LaunchedEffect(player, controlsVisible, isPlaying, isScrubbing, isSwipeSeeking) {
        if (!controlsVisible || !isPlaying || isScrubbing || isSwipeSeeking) return@LaunchedEffect

        while (isActive && player.isPlaying) {
            playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            delay(250)
        }
    }
    LaunchedEffect(controlsVisible, isPlaying, isScrubbing) {
        if (controlsVisible && isPlaying && !isScrubbing) {
            delay(CONTROL_HIDE_DELAY_MS)
            controlsVisible = false
        }
    }
    LaunchedEffect(playWhenReady) {
        if (!playWhenReady) controlsVisible = true
    }
    LaunchedEffect(playbackState, playbackError, softwarePlaybackOffer) {
        if (playbackState == Player.STATE_ENDED || playbackError != null || softwarePlaybackOffer != null) {
            controlsVisible = true
        }
    }
    LaunchedEffect(controlsVisible) {
        onSystemBarsVisible(controlsVisible)
    }
    LaunchedEffect(doubleTapFeedbackId) {
        if (doubleTapFeedbackId == 0) return@LaunchedEffect
        delay(DOUBLE_TAP_FEEDBACK_DURATION_MS)
        doubleTapFeedback = null
    }
    LaunchedEffect(resumeStartOverRequestId) {
        if (resumeStartOverRequestId > 0) {
            isStartOverVisible = true
            delay(3_000L)
            isStartOverVisible = false
        }
    }
    /**
     * The watcher runs only while the player is the foreground screen so the emulator's idle
     * sensor cannot raise a suggestion from the library, and backgrounding clears any stale one.
     */
    DisposableEffect(lifecycleOwner, rotationWatcher, isPlayerActive, isInPictureInPicture) {
        if (!isPlayerActive || isInPictureInPicture) {
            rotationSuggestion = null
            isTrackSheetVisible = false
            return@DisposableEffect onDispose {}
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> rotationWatcher.enable()
                Lifecycle.Event.ON_PAUSE -> {
                    rotationWatcher.disable()
                    rotationSuggestion = null
                    pendingGestureSeek = null
                    isSwipeSeeking = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            rotationWatcher.disable()
        }
    }
    fun rotateTo(target: PlayerOrientation) {
        rotationSuggestion = null
        onRotateTo(target)
    }

    // Android Back closes the track sheet before it leaves the player for the library.
    val showTrackSheet = isPlayerActive && !isInPictureInPicture && isTrackSheetVisible
    BackHandler(enabled = showTrackSheet) { isTrackSheetVisible = false }
    val showPlayerControls = controlsVisible && !isInPictureInPicture
    val canToggleControls = !isInPictureInPicture && softwarePlaybackOffer == null
    val toggleControlsLabel = if (canToggleControls) {
        stringResource(if (showPlayerControls) R.string.hide_playback_controls else R.string.show_playback_controls)
    } else {
        null
    }
    val safeDrawing = WindowInsets.safeDrawing
    val feedbackInsets = safeDrawing.only(WindowInsetsSides.Horizontal)
    val subtitleClearancePx = if (showPlayerControls && bottomControlsHeight > 0) {
        with(LocalDensity.current) {
            bottomControlsHeight + safeDrawing.getBottom(this) +
                (PLAYER_CONTROLS_VERTICAL_PADDING + BOTTOM_CONTROLS_FADE_LEAD).roundToPx()
        }
    } else {
        0
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned { overlayHeightPx = it.size.height }) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                buildPlayerView(viewContext, player, videoGestureListener)
            },
            update = {
                it.player = player
                it.setOnTouchListener(videoGestureListener)
                it.subtitleClearancePx = subtitleClearancePx
                it.isClickable = canToggleControls
                it.contentDescription = toggleControlsLabel
                it.onToggleControls = if (canToggleControls) {
                    { controlsVisible = !controlsVisible }
                } else {
                    null
                }
            },
        )
        // The picture-in-picture window shows the video alone: Android draws its own controls
        // there, so the app's overlay — controls, chips, sheets — stays out of the small window.
        if (showPlayerControls) {
            PlayerControls(
                isPlaying = playWhenReady && playbackState != Player.STATE_ENDED,
                fileName = fileName,
                playbackPositionMs = when {
                    isScrubbing -> scrubPositionMs
                    isSwipeSeeking -> swipeSeekPositionMs
                    else -> pendingGestureSeek?.positionMs ?: playbackPositionMs
                },
                durationMs = durationMs,
                isScrubbing = isScrubbing,
                playbackError = playbackError,
                softwareDecodingActive = softwareDecodingActive,
                softwarePlaybackOffer = softwarePlaybackOffer,
                onTogglePlayback = {
                    if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
                        player.pause()
                    } else {
                        player.play()
                    }
                    controlsVisible = true
                },
                onScrub = { positionMs ->
                    isScrubbing = true
                    scrubPositionMs = positionMs
                },
                onScrubStarted = {
                    pendingGestureSeek = null
                    isScrubbing = true
                    scrubPositionMs = playbackPositionMs
                },
                onScrubFinished = {
                    // During buffering the reported position may still be a masked sync seek.
                    if (player.playbackState == Player.STATE_BUFFERING ||
                        !isDuplicateSeekTarget(player.currentPosition, scrubPositionMs)
                    ) {
                        player.seekToExactly(scrubPositionMs)
                    }
                    // Seek callbacks can run while scrubbing still owns the timeline. Read
                    // the new position before giving the timeline back to playback updates.
                    playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
                    isScrubbing = false
                    controlsVisible = true
                },
                onScrubCancelled = {
                    if (isScrubbing) {
                        playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
                        isScrubbing = false
                    }
                },
                onOpenLibrary = {
                    pendingGestureSeek = null
                    onOpenLibrary()
                },
                onShowTracks = { isTrackSheetVisible = true },
                playerOrientation = playerOrientation,
                onRotateTo = ::rotateTo,
                showStartOver = isStartOverVisible,
                onStartOver = {
                    isStartOverVisible = false
                    onStartOver()
                },
                onPlayOnceWithSoftwareDecoding = onPlayOnceWithSoftwareDecoding,
                onDismissSoftwarePlayback = onDismissSoftwarePlayback,
                onCenterRegionPositioned = { centerYPx, regionHeightPx ->
                    controlsCenterYPx = centerYPx
                    controlsRegionHeightPx = regionHeightPx
                },
                bottomControlsHeight = { bottomControlsHeight },
                onBottomControlsSizeChanged = { bottomControlsHeight = it },
            )
        }
        rotationSuggestion?.takeIf { isPlayerActive && !isInPictureInPicture }?.let { suggestion ->
            val quarterTurns = lastStableDeviceOrientation
                ?.quarterTurnsFromDisplay(composeView.display?.rotation ?: 0) ?: 0
            val alignment = when (quarterTurns) {
                1 -> Alignment.CenterStart
                2 -> Alignment.BottomCenter
                3 -> Alignment.CenterEnd
                else -> Alignment.TopCenter
            }
            RotationSuggestionChip(
                target = suggestion,
                quarterTurns = quarterTurns,
                onClick = { rotateTo(suggestion) },
                onExpired = { rotationSuggestion = null },
                modifier = Modifier
                    .align(alignment)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp)
                    .zIndex(3f)
                    .rotateSuggestion(quarterTurns),
            )
        }
        if (isSpeedBoostActive && !isInPictureInPicture) {
            Text(
                text = "2×",
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(feedbackInsets)
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
                        shape = MaterialTheme.shapes.large,
                    )
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        if (isSwipeSeeking && !isInPictureInPicture) {
            Text(
                text = "${formatTime(swipeSeekPositionMs)} / ${formatTime(durationMs)}",
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(feedbackInsets)
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
                        shape = MaterialTheme.shapes.large,
                    )
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        doubleTapFeedback?.takeIf { !isInPictureInPicture }?.let { feedback ->
            Text(
                text = doubleTapFeedbackLabel(feedback.amountMs, feedback.targetMs),
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(feedbackInsets)
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
                        shape = MaterialTheme.shapes.large,
                    )
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        gestureAdjustment?.takeIf { !isInPictureInPicture }?.let { adjustment ->
            Text(
                text = "${adjustment.label} ${adjustment.percentage}%",
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(feedbackInsets)
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
                        shape = MaterialTheme.shapes.large,
                    )
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }

    if (showTrackSheet) {
        TrackSelectionSheet(
            player = player,
            tracksVersion = tracksVersion,
            onDismiss = { isTrackSheetVisible = false },
            externalSubtitleName = externalSubtitleName,
            hasSubtitleFolder = hasSubtitleFolder,
            onPickExternalSubtitle = {
                isTrackSheetVisible = false
                onPickExternalSubtitle()
            },
            onChooseSubtitleFolder = {
                isTrackSheetVisible = false
                onChooseSubtitleFolder()
            },
            onClearExternalSubtitle = onClearExternalSubtitle,
            onTrackSelected = onTrackSelected,
            onSubtitlesDisabled = onSubtitlesDisabled,
        )
    }
}

/**
 * Owns every touch on the video surface.
 *
 * The `GestureDetector` keeps the scroll (swipe-seek / brightness / volume) and long-press (2×)
 * handling that was already validated; the tap side no longer relies on its inference. A
 * [DoubleTapSeekArbiter] decides single tap versus multi-tap seek sequence, so one deliberate
 * double tap seeks exactly once, rapid repeated taps keep seeking without toggling the overlay,
 * and no third tap of a burst can fall through to a control. The Compose control overlay sits
 * above this surface and consumes the touches that actually land on its controls — including the
 * Material minimum touch targets around small controls such as the central Play/Pause button — so
 * the listener does not carve out control regions itself: a tap that does not hit a real control
 * belongs to the gesture layer, not a dead zone around the controls. A second finger landing
 * while a sequence is open ends it through [DoubleTapSeekArbiter.onCancel], since a multi-pointer
 * touch is never a double tap, and the view's detach cancels any still-pending single-tap
 * confirmation so no deferred tap fires after the player screen is gone.
 */
private class PlayerVideoGestureListener(
    context: android.content.Context,
    private val player: ExoPlayer,
    private val onSeekTap: (offsetMs: Long, sequenceSeekIndex: Int) -> Unit,
    private val onSpeedBoostChanged: (Boolean) -> Unit,
    private val onSwipeSeekStarted: () -> Unit,
    private val onSwipeSeekDragged: (distancePx: Float) -> Unit,
    private val onSwipeSeekFinished: (releaseDistancePx: Float?) -> Unit,
    private val onVerticalGestureStarted: (VerticalGestureSide) -> Unit,
    private val onVerticalGestureDragged: (side: VerticalGestureSide, distancePx: Float, height: Float) -> Unit,
    private val onVerticalGestureFinished: (VerticalGestureSide) -> Unit,
) : View.OnTouchListener {
    private var isSpeedBoostActive = false
    private var gestureMode = PlayerGestureMode.NONE
    private var viewWidth = 0
    private var viewHeight = 0
    /**
     * The x of the last `ACTION_MOVE` the surface saw, so the release can fold in the travel
     * between the final move sample and the lift (see [onTouch]).
     */
    private var lastSurfaceX = 0f
    private var attachedView: View? = null
    private val singleTapConfirmation: Runnable = Runnable { tapArbiter.onTapConfirmationTimeout() }
    private val tapArbiter = DoubleTapSeekArbiter(
        nowMs = { SystemClock.elapsedRealtime() },
        doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong(),
        doubleTapSlopPx = ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat(),
        touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        seekOffsetForTap = { x, width -> if (x < width / 2f) -SEEK_INTERVAL_MS else SEEK_INTERVAL_MS },
        scheduleSingleTapConfirmation = {
            attachedView?.postDelayed(singleTapConfirmation, ViewConfiguration.getDoubleTapTimeout().toLong())
        },
        cancelSingleTapConfirmation = { attachedView?.removeCallbacks(singleTapConfirmation) },
        onEvent = { event ->
            when (event) {
                DoubleTapEvent.SingleTap -> attachedView?.performClick()
                is DoubleTapEvent.Seek -> onSeekTap(event.offsetMs, event.sequenceSeekIndex)
            }
        },
    )
    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onLongPress(event: MotionEvent) {
                if (player.isPlaying) {
                    player.setPlaybackSpeed(2f)
                    isSpeedBoostActive = true
                    onSpeedBoostChanged(true)
                }
                tapArbiter.onLongPress()
            }

            override fun onScroll(
                downEvent: MotionEvent?,
                moveEvent: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (gestureMode == PlayerGestureMode.NONE) {
                    gestureMode = if (kotlin.math.abs(distanceX) > kotlin.math.abs(distanceY)) {
                        PlayerGestureMode.HORIZONTAL_SEEK
                    } else if ((downEvent?.x ?: 0f) < viewWidth / 2f) {
                        PlayerGestureMode.BRIGHTNESS
                    } else {
                        PlayerGestureMode.VOLUME
                    }
                    if (isSpeedBoostActive) {
                        player.setPlaybackSpeed(1f)
                        isSpeedBoostActive = false
                        onSpeedBoostChanged(false)
                    }
                    when (gestureMode) {
                        PlayerGestureMode.HORIZONTAL_SEEK -> {
                            onSwipeSeekStarted()
                        }

                        PlayerGestureMode.BRIGHTNESS -> {
                            onVerticalGestureStarted(VerticalGestureSide.BRIGHTNESS)
                        }

                        PlayerGestureMode.VOLUME -> {
                            onVerticalGestureStarted(VerticalGestureSide.VOLUME)
                        }

                        PlayerGestureMode.NONE -> Unit
                    }
                }
                when (gestureMode) {
                    PlayerGestureMode.HORIZONTAL_SEEK -> onSwipeSeekDragged(-distanceX)
                    PlayerGestureMode.BRIGHTNESS -> onVerticalGestureDragged(
                        VerticalGestureSide.BRIGHTNESS,
                        distanceY,
                        viewHeight.toFloat().coerceAtLeast(1f),
                    )

                    PlayerGestureMode.VOLUME -> onVerticalGestureDragged(
                        VerticalGestureSide.VOLUME,
                        distanceY,
                        viewHeight.toFloat().coerceAtLeast(1f),
                    )

                    PlayerGestureMode.NONE -> Unit
                }
                return true
            }
        },
    )

    fun onDetach() {
        tapArbiter.onCancel()
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        attachedView = view
        viewWidth = view.width
        viewHeight = view.height
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> tapArbiter.onDown(event.x, event.y)
            MotionEvent.ACTION_MOVE -> {
                tapArbiter.onMove(event.x, event.y)
                lastSurfaceX = event.x
            }
            MotionEvent.ACTION_UP -> tapArbiter.onUp(event.x, event.y, viewWidth)
            // An extra finger makes the touch a multi-pointer gesture, never a tap sequence: the
            // first finger's lift is then a pointer-up the arbiter never sees, so the open
            // sequence must not survive to be joined by the last finger's coordinates.
            MotionEvent.ACTION_POINTER_DOWN -> tapArbiter.onCancel()
            MotionEvent.ACTION_CANCEL -> tapArbiter.onCancel()
        }
        detector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            when (gestureMode) {
                PlayerGestureMode.HORIZONTAL_SEEK -> {
                    // Include motion between the last move and the lift in the final seek.
                    val releaseDistancePx = if (event.actionMasked == MotionEvent.ACTION_UP) {
                        event.x - lastSurfaceX
                    } else {
                        null
                    }
                    onSwipeSeekFinished(releaseDistancePx)
                }
                PlayerGestureMode.BRIGHTNESS -> onVerticalGestureFinished(VerticalGestureSide.BRIGHTNESS)
                PlayerGestureMode.VOLUME -> onVerticalGestureFinished(VerticalGestureSide.VOLUME)
                PlayerGestureMode.NONE -> Unit
            }
            gestureMode = PlayerGestureMode.NONE
            if (isSpeedBoostActive) {
                player.setPlaybackSpeed(1f)
                isSpeedBoostActive = false
                onSpeedBoostChanged(false)
            }
        }
        return true
    }
}

private fun AudioManager.volumePercentage(): Int {
    val maximumVolume = getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    return (getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maximumVolume).roundToInt()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerControls(
    isPlaying: Boolean,
    fileName: String,
    playbackPositionMs: Long,
    durationMs: Long,
    isScrubbing: Boolean,
    playbackError: String?,
    softwareDecodingActive: Boolean,
    softwarePlaybackOffer: SoftwarePlaybackOffer?,
    onTogglePlayback: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubStarted: () -> Unit,
    onScrubFinished: () -> Unit,
    onScrubCancelled: () -> Unit,
    onOpenLibrary: () -> Unit,
    onShowTracks: () -> Unit,
    playerOrientation: PlayerOrientation,
    onRotateTo: (PlayerOrientation) -> Unit,
    showStartOver: Boolean,
    onStartOver: () -> Unit,
    onPlayOnceWithSoftwareDecoding: () -> Unit,
    onDismissSoftwarePlayback: () -> Unit,
    onCenterRegionPositioned: (centerYPx: Float, regionHeightPx: Float) -> Unit,
    bottomControlsHeight: () -> Int,
    onBottomControlsSizeChanged: (heightPx: Int) -> Unit,
) {
    val isPlaybackBlocked = playbackError != null || softwarePlaybackOffer != null
    val statusBars = WindowInsets.statusBars
    val safeDrawing = WindowInsets.safeDrawing
    val colors = MaterialTheme.colorScheme
    val scrim = colors.scrim
    val bottomButtonBorder = BorderStroke(1.dp, colors.outline)
    val bottomButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSecondaryContainer)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
            .drawWithCache {
                val statusBarHeight = statusBars.getTop(this).toFloat()
                val fadeEnd = statusBarHeight + 12.dp.toPx()
                // Keep the full system inset dark, then fade into the video below it.
                val protection = Brush.verticalGradient(
                    colors = listOf(scrim.copy(alpha = 0.8f), Color.Transparent),
                    startY = statusBarHeight,
                    endY = fadeEnd,
                )
                // Ease into the filename, then deepen the shade behind the timeline and buttons.
                val fadeLead = BOTTOM_CONTROLS_FADE_LEAD.toPx()
                val measuredBottomControlsHeight = bottomControlsHeight()
                val bottomFadeHeight = fadeLead + measuredBottomControlsHeight +
                    PLAYER_CONTROLS_VERTICAL_PADDING.toPx() + safeDrawing.getBottom(this)
                val bottomFadeStart = size.height - bottomFadeHeight
                val filenameStop = fadeLead / bottomFadeHeight
                val controlsSpan = 1f - filenameStop
                val bottomFade = Brush.verticalGradient(
                    0f to Color.Transparent,
                    (filenameStop * 0.25f) to scrim.copy(alpha = 0.06f),
                    (filenameStop * 0.60f) to scrim.copy(alpha = 0.31f),
                    filenameStop to scrim.copy(alpha = 0.60f),
                    (filenameStop + controlsSpan * 0.32f) to scrim.copy(alpha = 0.75f),
                    (filenameStop + controlsSpan * 0.70f) to colors.background.copy(alpha = 0.82f),
                    1f to colors.background.copy(alpha = 0.84f),
                    startY = bottomFadeStart,
                    endY = size.height,
                )
                onDrawBehind {
                    if (statusBarHeight > 0f) {
                        drawRect(protection, size = Size(size.width, fadeEnd))
                    }
                    if (measuredBottomControlsHeight > 0) {
                        drawRect(
                            brush = bottomFade,
                            topLeft = Offset(0f, bottomFadeStart),
                            size = Size(size.width, bottomFadeHeight),
                        )
                    }
                }
            }
            .windowInsetsPadding(safeDrawing)
            .padding(horizontal = 20.dp, vertical = PLAYER_CONTROLS_VERTICAL_PADDING),
    ) {
        // The top of the overlay keeps the Software decoding badge above the Library control,
        // both leading, clear of the status bar in every orientation.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (softwareDecodingActive) {
                SoftwareDecodingBadge()
            }
            FilledTonalButton(
                onClick = onOpenLibrary,
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = "Back to library"
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back_to_library),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                // The visible "Library" label is a duplicate of the control's accessibility label
                // ("Back to library"): TalkBack merges the button's subtree, so an unlabeled text
                // child here would make it announce both.
                Text(
                    "Library",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
        // The video area between the top row and the bottom controls. Only persistent content
        // sizes this region — the transient messages below the central action never enter the
        // flow that measures it — so the central action keeps one fixed position and the
        // transient feedback anchored to this center never moves a persistent control.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { coordinates ->
                    onCenterRegionPositioned(
                        coordinates.positionInRoot().y + coordinates.size.height / 2f,
                        coordinates.size.height.toFloat(),
                    )
                },
        ) {
            IconButton(
                onClick = onTogglePlayback,
                enabled = !isPlaybackBlocked,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = CENTRAL_ACTION_WIDTH, height = CENTRAL_ACTION_HEIGHT),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = colors.onPrimary,
                    disabledContentColor = colors.onSurface.copy(alpha = 0.38f),
                ),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(
                            if (isPlaybackBlocked) scrim.copy(alpha = 0.68f) else colors.primary,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                softwarePlaybackOffer?.let { offer ->
                    SoftwareDecodingOffer(
                        onPlayOnceWithSoftwareDecoding = onPlayOnceWithSoftwareDecoding,
                        onDismissSoftwarePlayback = onDismissSoftwarePlayback,
                    )
                }
                playbackError?.let { error ->
                    Text(
                        text = "Playback failed: $error",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (showStartOver) {
                    Button(
                        modifier = Modifier.align(Alignment.Start),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        onClick = onStartOver,
                        enabled = !isPlaybackBlocked,
                    ) {
                        Text("Start over", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth()
                .onSizeChanged { onBottomControlsSizeChanged(it.height) },
        ) {
            val configuration = LocalConfiguration.current
            val compactControls = configuration.smallestScreenWidthDp < 600 &&
                maxWidth >= 280.dp && LocalDensity.current.fontScale <= 1.3f
            val rotateLabel = stringResource(
                if (playerOrientation == PlayerOrientation.PORTRAIT) R.string.rotate_to_landscape
                else R.string.rotate_to_portrait,
            )
            val videoTitle: @Composable (Modifier) -> Unit = { modifier ->
                Text(
                    text = fileName,
                    modifier = modifier,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            val actions: @Composable () -> Unit = {
                FlowRow(
                    modifier = if (compactControls) Modifier else Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRotateTo(playerOrientation.toggled()) },
                        modifier = Modifier.semantics {
                            contentDescription = rotateLabel
                        },
                        colors = bottomButtonColors,
                        border = bottomButtonBorder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        if (!compactControls) ButtonLeadingIcon(R.drawable.ic_rotate)
                        Text(
                            if (compactControls) "Rotate" else rotateLabel,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    }
                    OutlinedButton(
                        onClick = onShowTracks,
                        colors = bottomButtonColors,
                        border = bottomButtonBorder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        if (!compactControls) ButtonLeadingIcon(R.drawable.ic_tracks)
                        Text("Tracks", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (compactControls) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        videoTitle(Modifier.weight(1f))
                        actions()
                    }
                } else {
                    videoTitle(Modifier)
                }
                if (durationMs > 0L) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PlayerTimeline(
                            positionMs = playbackPositionMs,
                            durationMs = durationMs,
                            enabled = !isPlaybackBlocked,
                            isScrubbing = isScrubbing,
                            onScrub = onScrub,
                            onScrubStarted = onScrubStarted,
                            onScrubFinished = onScrubFinished,
                            onScrubCancelled = onScrubCancelled,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                formatTime(playbackPositionMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                formatTime(durationMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                if (!compactControls) {
                    actions()
                }
            }
        }
    }
}

/**
 * Anchors a transient feedback text to the central playback action: [PlayerControls] reports the
 * center of the region between its top row and its bottom controls, and the signed [offset] keeps
 * the text clear of the action's fixed touch target. The chips stay outside the controls' layout,
 * so showing them cannot move a persistent control, and the anchor survives the controls hiding.
 *
 * The offset shrinks when the region is too short for it — a short landscape can leave less than
 * the default distance between the action and each persistent control — so the chip's own bounds
 * stay inside the region. The action's touch target stays clear above all: a region too short for
 * both invariants keeps the action clear and lets the chip touch the nearest persistent control
 * rather than cover the primary one.
 */
private fun Modifier.feedbackAnchor(
    centerYPx: Float?,
    regionHeightPx: Float?,
    overlayHeightPx: Int,
    offset: Dp,
): Modifier = offset {
    val actionHalfPx = CENTRAL_ACTION_HEIGHT.toPx() / 2f
    val chipClearancePx = (TRANSIENT_CHIP_HALF_HEIGHT + TRANSIENT_CHIP_EDGE_MARGIN).toPx()
    val minOffsetPx = actionHalfPx + chipClearancePx
    val availableHalfPx = (regionHeightPx ?: overlayHeightPx.toFloat()) / 2f
    val maxOffsetPx = (availableHalfPx - chipClearancePx).coerceAtLeast(minOffsetPx)
    val signedOffsetPx = offset.toPx()
    val magnitudePx = (if (signedOffsetPx < 0f) -signedOffsetPx else signedOffsetPx)
        .coerceIn(minOffsetPx, maxOffsetPx)
    val anchoredOffsetPx = if (signedOffsetPx < 0f) -magnitudePx else magnitudePx
    val center = centerYPx ?: overlayHeightPx / 2f
    IntOffset(0, (center - overlayHeightPx / 2f + anchoredOffsetPx).roundToInt())
}

@Composable
private fun SoftwareDecodingBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.software_decoding),
        modifier = modifier
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** Reserve the rotated footprint so the entire button stays inside the window edge. */
private fun Modifier.rotateSuggestion(quarterTurns: Int): Modifier = layout { measurable, constraints ->
    val sideways = quarterTurns % 2 != 0
    val child = measurable.measure(
        if (sideways) Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth)
        else constraints,
    )
    val width = if (sideways) child.height else child.width
    val height = if (sideways) child.width else child.height
    layout(width, height) {
        child.place((width - child.width) / 2, (height - child.height) / 2)
    }
}.rotate(-90f * quarterTurns)

/**
 * The transient tappable offer the player raises when the device is held in the orientation the
 * player is not locked to. It stays available while the playback controls are hidden.
 */
@Composable
private fun RotationSuggestionChip(
    target: PlayerOrientation,
    quarterTurns: Int,
    onClick: () -> Unit,
    onExpired: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entrance = remember(target) { Animatable(0f) }
    val exitAlpha = remember(target) { Animatable(1f) }
    var expired by remember(target) { mutableStateOf(false) }
    val expireSuggestion by rememberUpdatedState(onExpired)
    val turn = if (quarterTurns == 3) -90f else 90f
    val finalAngle = if (target == PlayerOrientation.LANDSCAPE) turn else 0f

    LaunchedEffect(entrance) {
        entrance.animateTo(1f, tween(ROTATION_SUGGESTION_ENTER_MS, easing = LinearOutSlowInEasing))
    }
    LaunchedEffect(exitAlpha) {
        delay(ROTATION_SUGGESTION_TIMEOUT_MS)
        expired = true
        exitAlpha.animateTo(0f, tween(ROTATION_SUGGESTION_EXIT_MS))
        expireSuggestion()
    }

    Box(
        modifier = modifier.then(if (expired) Modifier.clearAndSetSemantics {} else Modifier),
    ) {
        FilledTonalButton(
            onClick = { if (!expired) onClick() },
            enabled = !expired,
            colors = ButtonDefaults.filledTonalButtonColors(
                disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            // The enclosing layout has already turned this local axis toward the physical top.
            modifier = Modifier.graphicsLayer {
                alpha = entrance.value * exitAlpha.value
                translationY = -6.dp.toPx() * (1f - entrance.value)
            },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        ) {
            ButtonLeadingIcon(
                R.drawable.ic_rotate,
                modifier = Modifier.graphicsLayer {
                    rotationZ = finalAngle - turn * (1f - entrance.value)
                },
            )
            Text(
                stringResource(
                    if (target == PlayerOrientation.LANDSCAPE) R.string.rotate_to_landscape
                    else R.string.rotate_to_portrait,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun SoftwareDecodingOffer(
    onPlayOnceWithSoftwareDecoding: () -> Unit,
    onDismissSoftwarePlayback: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = UNSUPPORTED_HARDWARE_VIDEO_MESSAGE,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onPlayOnceWithSoftwareDecoding) {
            Text("Play once with software decoding")
        }
        TextButton(onClick = onDismissSoftwarePlayback) {
            Text("Not now")
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun TrackSelectionSheet(
    player: ExoPlayer,
    tracksVersion: Int,
    onDismiss: () -> Unit,
    externalSubtitleName: String?,
    hasSubtitleFolder: Boolean,
    onPickExternalSubtitle: () -> Unit,
    onChooseSubtitleFolder: () -> Unit,
    onClearExternalSubtitle: () -> Unit,
    onTrackSelected: (trackType: Int, trackKey: String) -> Unit,
    onSubtitlesDisabled: () -> Unit,
) {
    val audioOptions = remember(tracksVersion) { player.trackOptions(C.TRACK_TYPE_AUDIO) }
    val subtitleOptions = remember(tracksVersion) { player.trackOptions(C.TRACK_TYPE_TEXT) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Tracks", style = MaterialTheme.typography.titleLarge)
            TrackSection(
                title = "Audio",
                options = audioOptions,
                emptyLabel = "Default audio",
                onSelect = { option ->
                    player.selectTrack(option)
                    onTrackSelected(option.trackType, option.preferenceKey)
                },
            )
            HorizontalDivider()
            TrackSection(
                title = "Subtitles",
                options = subtitleOptions,
                emptyLabel = "No subtitles",
                onSelect = { option ->
                    player.selectTrack(option)
                    onTrackSelected(option.trackType, option.preferenceKey)
                },
                onDisable = {
                    player.disableSubtitles()
                    onSubtitlesDisabled()
                },
            )
            HorizontalDivider()
            ExternalSubtitleSection(
                subtitleName = externalSubtitleName,
                hasSubtitleFolder = hasSubtitleFolder,
                onPickSubtitle = onPickExternalSubtitle,
                onChooseFolder = onChooseSubtitleFolder,
                onClearSubtitle = onClearExternalSubtitle,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ExternalSubtitleSection(
    subtitleName: String?,
    hasSubtitleFolder: Boolean,
    onPickSubtitle: () -> Unit,
    onChooseFolder: () -> Unit,
    onClearSubtitle: () -> Unit,
) {
    Text("External subtitles", style = MaterialTheme.typography.titleMedium)
    subtitleName?.let { name ->
        Text(
            text = name,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    TextButton(onClick = onPickSubtitle) {
        Text("Pick subtitle")
    }
    TextButton(onClick = onChooseFolder) {
        Text(if (hasSubtitleFolder) "Change subtitle folder" else "Choose subtitle folder")
    }
    if (subtitleName != null) {
        TextButton(onClick = onClearSubtitle) {
            Text("Clear external subtitle")
        }
    }
}

@Composable
private fun TrackSection(
    title: String,
    options: List<TrackOption>,
    emptyLabel: String,
    onSelect: (TrackOption) -> Unit,
    onDisable: (() -> Unit)? = null,
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (onDisable != null) {
        TextButton(onClick = onDisable) {
            Text(emptyLabel)
        }
    }
    if (options.isEmpty()) {
        Text(emptyLabel, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    } else {
        options.forEach { option ->
            TextButton(onClick = { onSelect(option) }) {
                Text(if (option.isSelected) "• ${option.label}" else option.label)
            }
        }
    }
}

private fun ExoPlayer.trackOptions(trackType: Int): List<TrackOption> =
    currentTracks.groups
        .filter { group -> group.type == trackType }
        .flatMap { group ->
            (0 until group.length)
                .filter { trackIndex -> group.isTrackSupported(trackIndex) }
                .map { trackIndex -> group to trackIndex }
        }
        .mapIndexed { optionIndex, (group, trackIndex) ->
            val format = group.getTrackFormat(trackIndex)
            TrackOption(
                trackType = trackType,
                trackGroup = group.mediaTrackGroup,
                trackIndex = trackIndex,
                label = format.trackLabel(trackType, optionIndex),
                preferenceKey = format.trackPreferenceKey(),
                isSelected = group.isTrackSelected(trackIndex),
            )
        }

private fun ExoPlayer.selectTrack(option: TrackOption) {
    trackSelectionParameters = trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(option.trackType, false)
        .setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndex))
        .build()
}

fun ExoPlayer.restoreTrackPreferences(preferences: TrackPreferences) {
    val builder = trackSelectionParameters.buildUpon()
    trackOptions(C.TRACK_TYPE_AUDIO)
        .firstOrNull { it.preferenceKey == preferences.audioTrackKey }
        ?.let { option ->
            builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            builder.setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndex))
        }

    when {
        preferences.subtitlesDisabled -> builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        preferences.subtitleTrackKey != null -> trackOptions(C.TRACK_TYPE_TEXT)
            .firstOrNull { it.preferenceKey == preferences.subtitleTrackKey }
            ?.let { option ->
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.setOverrideForType(TrackSelectionOverride(option.trackGroup, option.trackIndex))
            }
    }

    trackSelectionParameters = builder.build()
}

fun ExoPlayer.selectExternalSubtitle() {
    val externalTrack = currentTracks.groups.firstNotNullOfOrNull { group ->
        if (group.type != C.TRACK_TYPE_TEXT) return@firstNotNullOfOrNull null

        (0 until group.length)
            .firstOrNull { trackIndex -> group.getTrackFormat(trackIndex).id == "external-subtitle" }
            ?.let { trackIndex -> group to trackIndex }
    } ?: return

    val (group, trackIndex) = externalTrack
    if (group.isTrackSelected(trackIndex)) return

    trackSelectionParameters = trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        .build()
}

private fun ExoPlayer.disableSubtitles() {
    trackSelectionParameters = trackSelectionParameters
        .buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        .build()
}

/** Skips a seek when the player already reports that exact position. */
internal fun isDuplicateSeekTarget(currentPositionMs: Long, targetMs: Long): Boolean =
    currentPositionMs == targetMs

/**
 * Commits a discrete seek — the timeline's release-to-seek or one double-tap step — with Media3's
 * exact seek parameters, leaving the continuous swipe-seek on the player's closest-sync default.
 *
 * Exact seeking matters for double-tap steps in long-GOP media, where closest-sync can land an
 * isolated five-second backward tap on the same keyframe the playback position already sits on.
 * `ExoPlayer` has no per-seek parameters, so this switches the parameter around the single
 * [seekTo]: both [setSeekParameters] calls and the seek itself enqueue messages on the
 * playback thread in call order, so the playback thread resolves the seek while exact is in
 * effect and restores closest-sync before any later seek is processed. The same ordering makes
 * the restore safe when the timeline commits from the main thread while playback is running.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private fun ExoPlayer.seekToExactly(positionMs: Long) {
    setSeekParameters(SeekParameters.EXACT)
    seekTo(positionMs)
    setSeekParameters(SeekParameters.CLOSEST_SYNC)
}

private fun Format.trackLabel(trackType: Int, trackIndex: Int): String {
    val embeddedLabel = label?.trim().orEmpty()
    if (embeddedLabel.isNotEmpty()) return embeddedLabel

    val languageCode = language?.trim().orEmpty()
    if (languageCode.isNotEmpty() && languageCode != C.LANGUAGE_UNDETERMINED) {
        // The language fallback is interface text, so it renders in the interface locale rather
        // than the device's: this sheet stays English on a Persian device while an embedded
        // label above it still keeps its own language.
        val languageLabel = Locale.forLanguageTag(languageCode)
            .getDisplayLanguage(InterfaceLocale)
            .trim()
        if (languageLabel.isNotEmpty()) {
            return languageLabel.replaceFirstChar { firstCharacter ->
                firstCharacter.titlecase(InterfaceLocale)
            }
        }
    }

    return if (trackType == C.TRACK_TYPE_AUDIO) "Audio ${trackIndex + 1}" else "Subtitle ${trackIndex + 1}"
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private fun Format.trackPreferenceKey(): String =
    id?.let { trackId -> "id:$trackId" }
        ?: listOf(
            sampleMimeType.orEmpty(),
            language.orEmpty(),
            label.orEmpty(),
            channelCount.toString(),
            bitrate.toString(),
        ).joinToString(separator = "\u001F")

/**
 * Formats a player or library position as `H:MM:SS` or `MM:SS`.
 *
 * The locale is pinned to the interface locale because this is an interface readout: `String.format`
 * otherwise follows [java.util.Locale.getDefault] and a Persian or Arabic device locale rewrites
 * the digits and separators in its script. User content never flows through this formatter.
 */
fun formatTime(timeMs: Long): String {
    val totalSeconds = (timeMs / 1_000).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60

    return if (hours > 0) {
        "%d:%02d:%02d".format(InterfaceLocale, hours, minutes, seconds)
    } else {
        "%d:%02d".format(InterfaceLocale, minutes, seconds)
    }
}
