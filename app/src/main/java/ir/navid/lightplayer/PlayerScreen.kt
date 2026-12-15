package ir.navid.lightplayer

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

private const val SEEK_INTERVAL_MS = 5_000L
private const val CONTROL_HIDE_DELAY_MS = 3_500L
private const val ROTATION_SUGGESTION_TIMEOUT_MS = 5_000L
private const val SWIPE_SEEK_MS_PER_PIXEL = 120L
private const val SWIPE_SEEK_UPDATE_INTERVAL_MS = 75L
private const val DOUBLE_TAP_FEEDBACK_DURATION_MS = 3_000L
private const val PLAYBACK_GESTURE_PREFERENCES = "playback_gesture_preferences"
private const val PLAYBACK_BRIGHTNESS_KEY = "playback_brightness"
private const val DEFAULT_PLAYBACK_BRIGHTNESS = 0.5f
private const val MIN_PLAYBACK_BRIGHTNESS = 0.05f
const val EXTERNAL_SUBTITLE_TRACK_KEY = "id:external-subtitle"
/**
 * The central Play/Pause action keeps one fixed touch target in both of its states, so the
 * double-tap gesture regions that flank it keep stable boundaries and a tap that misses the
 * action by a few pixels seeks in either state.
 */
private val CENTRAL_ACTION_WIDTH = 72.dp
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
    private val preferences = context.applicationContext.getSharedPreferences(
        PLAYBACK_GESTURE_PREFERENCES,
        Context.MODE_PRIVATE,
    )

    fun restore(activity: Activity?) {
        val brightness = preferences.takeIf { it.contains(PLAYBACK_BRIGHTNESS_KEY) }
            ?.getFloat(PLAYBACK_BRIGHTNESS_KEY, DEFAULT_PLAYBACK_BRIGHTNESS)
            ?: return
        activity?.window?.setPlaybackBrightness(brightness)
    }

    fun currentBrightness(activity: Activity?): Float = activity?.window?.attributes?.screenBrightness
        ?.takeIf { it in MIN_PLAYBACK_BRIGHTNESS..1f }
        ?: preferences.getFloat(PLAYBACK_BRIGHTNESS_KEY, DEFAULT_PLAYBACK_BRIGHTNESS)

    fun preview(activity: Activity?, brightness: Float) {
        activity?.window?.setPlaybackBrightness(brightness)
    }

    fun save(brightness: Float) {
        preferences.edit().putFloat(PLAYBACK_BRIGHTNESS_KEY, brightness).apply()
    }
}

private fun Window.setPlaybackBrightness(brightness: Float) {
    attributes = attributes.apply {
        screenBrightness = brightness.coerceIn(MIN_PLAYBACK_BRIGHTNESS, 1f)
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
            Text(text = "Light Player", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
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
): PlayerView = PlayerView(context).apply {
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
    var lastSwipeSeekRequestMs by remember { mutableLongStateOf(0L) }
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
    var lastStableDeviceOrientation by remember { mutableStateOf<PlayerOrientation?>(null) }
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
                val previousStableDeviceOrientation = lastStableDeviceOrientation
                lastStableDeviceOrientation = deviceOrientation
                rotationSuggestion = nextRotationSuggestion(
                    deviceOrientation = deviceOrientation,
                    lockedOrientation = lockedOrientation,
                    previousStableDeviceOrientation = previousStableDeviceOrientation,
                    currentSuggestion = rotationSuggestion,
                )
            },
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val videoGestureListener = remember(player) {
        PlayerVideoGestureListener(
            context = context,
            player = player,
            onTap = {
                if (!isAwaitingSoftwareApproval) controlsVisible = !controlsVisible
            },
            onSeekTap = { offsetMs, sequenceSeekIndex ->
                // A double-tap seek belongs to the same blocked states as every other seek: the
                // offer path owns an unprepared player, an error means playback is stopped, and an
                // unknown duration means no target exists yet.
                if (isAwaitingSoftwareApproval || currentPlaybackError != null) {
                    return@PlayerVideoGestureListener
                }
                when (
                    val resolution = resolveDoubleTapSeekTarget(
                        playerPositionMs = player.currentPosition,
                        durationMs = player.duration.coerceAtLeast(0L),
                        offsetMs = offsetMs,
                    )
                ) {
                    DoubleTapSeekResolution.Unavailable -> Unit
                    is DoubleTapSeekResolution.Seek -> {
                        // A repeated tap whose target is clamped to the position an in-flight
                        // step already requested re-requests it; [isDuplicateSeekTarget] skips
                        // the redundant seek. The feedback below still shows the cumulative move.
                        if (!isDuplicateSeekTarget(player.currentPosition, resolution.targetMs)) {
                            player.seekToExactly(resolution.targetMs)
                        }
                        // The player's reported position already carries the requested target,
                        // so the next tap of a rapid sequence accumulates from it. A rapid burst
                        // reports within itself: the first seek of a sequence reports from the
                        // position it started at, every later tap of that sequence from the shared
                        // base, so the chip shows the cumulative move instead of a per-tap slice.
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
                        controlsVisible = true
                    }
                }
            },
            onSpeedBoostChanged = { isSpeedBoostActive = it && !isAwaitingSoftwareApproval },
            onSwipeSeekStarted = {
                if (isAwaitingSoftwareApproval) return@PlayerVideoGestureListener
                swipeSeekStartPositionMs = player.currentPosition.coerceAtLeast(0L)
                swipeSeekPositionMs = swipeSeekStartPositionMs
                swipeSeekDistancePx = 0f
                isSwipeSeeking = player.duration > 0L
                lastSwipeSeekRequestMs = 0L
            },
            onSwipeSeekDragged = { distancePx ->
                swipeSeekDistancePx += distancePx
                swipeSeekPositionMs = (
                    swipeSeekStartPositionMs + swipeSeekDistancePx * SWIPE_SEEK_MS_PER_PIXEL
                ).toLong().coerceIn(0L, player.duration.coerceAtLeast(0L))
                val nowMs = SystemClock.elapsedRealtime()
                if (
                    isSwipeSeeking &&
                        nowMs - lastSwipeSeekRequestMs >= SWIPE_SEEK_UPDATE_INTERVAL_MS
                ) {
                    player.seekTo(swipeSeekPositionMs)
                    lastSwipeSeekRequestMs = nowMs
                }
            },
            onSwipeSeekFinished = {
                // The 75 ms limiter already issued this exact target when the finger stopped
                // here, so re-requesting it would only run the same seek machinery twice (see
                // [isDuplicateSeekTarget]). A trailing target the limiter dropped still
                // compares unequal and seeks.
                if (
                    isSwipeSeeking &&
                        !isDuplicateSeekTarget(player.currentPosition, swipeSeekPositionMs)
                ) {
                    player.seekTo(swipeSeekPositionMs)
                }
                isSwipeSeeking = false
                // The position display is suppressed while the swipe owns it (controls show the
                // live swipe value), and the 250 ms refresh loop only runs while playing, so a
                // swipe that ends while paused would leave the elapsed label on its pre-swipe
                // value. The requested target is exactly what the player reports, so adopt it.
                playbackPositionMs = swipeSeekPositionMs
                controlsVisible = true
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
        brightnessController.restore(activity)
        onDispose {}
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
            if (shouldUpdatePlayerPosition) {
                playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            }
        }

        val listener = object : androidx.media3.common.Player.Listener {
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
    LaunchedEffect(isPlaying) {
        if (!isPlaying) controlsVisible = true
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
    LaunchedEffect(rotationSuggestion) {
        if (rotationSuggestion != null) {
            delay(ROTATION_SUGGESTION_TIMEOUT_MS)
            rotationSuggestion = null
        }
    }
    /**
     * The watcher runs only while the player is the foreground screen so the emulator's idle
     * sensor cannot raise a suggestion from the library, and backgrounding clears any stale one.
     */
    DisposableEffect(lifecycleOwner, rotationWatcher) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> rotationWatcher.enable()
                Lifecycle.Event.ON_PAUSE -> {
                    rotationWatcher.disable()
                    rotationSuggestion = null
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
    BackHandler(enabled = isTrackSheetVisible) { isTrackSheetVisible = false }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned { overlayHeightPx = it.size.height }) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                buildPlayerView(viewContext, player, videoGestureListener)
            },
            update = {
                it.player = player
                it.setOnTouchListener(videoGestureListener)
            },
        )
        // The picture-in-picture window shows the video alone: Android draws its own controls
        // there, so the app's overlay — controls, chips, sheets — stays out of the small window.
        if (controlsVisible && !isInPictureInPicture) {
            PlayerControls(
                isPlaying = isPlaying,
                fileName = fileName,
                playbackPositionMs = when {
                    isScrubbing -> scrubPositionMs
                    isSwipeSeeking -> swipeSeekPositionMs
                    else -> playbackPositionMs
                },
                durationMs = durationMs,
                isScrubbing = isScrubbing,
                playbackError = playbackError,
                softwareDecodingActive = softwareDecodingActive,
                softwarePlaybackOffer = softwarePlaybackOffer,
                onTogglePlayback = {
                    if (player.isPlaying) player.pause() else player.play()
                    controlsVisible = true
                },
                onScrub = { positionMs ->
                    isScrubbing = true
                    scrubPositionMs = positionMs
                },
                onScrubStarted = {
                    isScrubbing = true
                    scrubPositionMs = playbackPositionMs
                },
                onScrubFinished = {
                    // Skipping here is the duplicate case [isDuplicateSeekTarget] documents:
                    // inert unless the release targets the position the player already reports.
                    if (!isDuplicateSeekTarget(player.currentPosition, scrubPositionMs)) {
                        player.seekToExactly(scrubPositionMs)
                    }
                    isScrubbing = false
                    controlsVisible = true
                },
                onScrubCancelled = {
                    isScrubbing = false
                },
                onOpenLibrary = onOpenLibrary,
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
            )
        }
        rotationSuggestion?.takeIf { !isInPictureInPicture }?.let { suggestion ->
            RotationSuggestionChip(
                target = suggestion,
                onClick = { rotateTo(suggestion) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 96.dp)
                    .zIndex(3f),
            )
        }
        if (isSpeedBoostActive && !isInPictureInPicture) {
            Text(
                text = "2×",
                modifier = Modifier
                    .align(Alignment.Center)
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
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
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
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
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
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
                    .feedbackAnchor(controlsCenterYPx, controlsRegionHeightPx, overlayHeightPx, -TRANSIENT_FEEDBACK_OFFSET)
                    .zIndex(2f)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }

    if (isTrackSheetVisible && !isInPictureInPicture) {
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
    private val onTap: () -> Unit,
    private val onSeekTap: (offsetMs: Long, sequenceSeekIndex: Int) -> Unit,
    private val onSpeedBoostChanged: (Boolean) -> Unit,
    private val onSwipeSeekStarted: () -> Unit,
    private val onSwipeSeekDragged: (distancePx: Float) -> Unit,
    private val onSwipeSeekFinished: () -> Unit,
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
                DoubleTapEvent.SingleTap -> onTap()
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
                    // The final touch sample arrives with the lift, so the release x can sit
                    // past the last MOVE the swipe accumulated from. Fold that trailing travel
                    // in before the release commit — [onSwipeSeekDragged] makes it the new
                    // swipe target — so the playhead lands where the finger stopped instead of
                    // one move sample behind. A zero gap, the common case, makes this a no-op,
                    // and a cancelled gesture must not move the target.
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onSwipeSeekDragged(event.x - lastSurfaceX)
                    }
                    onSwipeSeekFinished()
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
) {
    val isPlaybackBlocked = playbackError != null || softwarePlaybackOffer != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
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
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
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
            Button(
                onClick = onTogglePlayback,
                enabled = !isPlaybackBlocked,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = CENTRAL_ACTION_WIDTH, height = CENTRAL_ACTION_HEIGHT),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Text(if (isPlaying) "Pause" else "Play")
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
        // The bottom controls stay bottom-anchored as one unit, identical in portrait and
        // landscape: the filename, the wide timeline with its aligned elapsed/total labels, and
        // the grouped Tracks/Rotate row beneath them.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = fileName,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (durationMs > 0L) {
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
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(playbackPositionMs), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium)
                    Text(formatTime(durationMs), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                FilledTonalButton(
                    onClick = { onRotateTo(playerOrientation.toggled()) },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        stringResource(
                            if (playerOrientation == PlayerOrientation.PORTRAIT) R.string.rotate_to_landscape
                            else R.string.rotate_to_portrait,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                FilledTonalButton(
                    onClick = onShowTracks,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("Tracks", style = MaterialTheme.typography.labelLarge)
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

/**
 * The transient tappable offer the player raises when the device is held in the orientation the
 * player is not locked to. It stays available while the playback controls are hidden.
 */
@Composable
private fun RotationSuggestionChip(
    target: PlayerOrientation,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            stringResource(
                if (target == PlayerOrientation.LANDSCAPE) R.string.rotate_to_landscape
                else R.string.rotate_to_portrait,
            ),
            style = MaterialTheme.typography.labelLarge,
        )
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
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

/**
 * Whether a discrete seek would re-request the position the player already reports, so the
 * caller can skip it and let an in-flight seek finish instead of queueing a duplicate.
 *
 * `ExoPlayer.seekTo` masks the player's playback information on the calling thread before the
 * seek is processed (verified against the Media3 1.10.1 bytecode: `ExoPlayerImpl.seekTo` masks
 * through `maskWindowPositionMsOrGetPeriodPositionUs`, which stores the *unadjusted* requested
 * target), and `getCurrentPosition()` returns that unadjusted target until the seek resolves.
 * An exact equality therefore means a seek to this exact target is already in flight — under
 * whatever parameters that request carried — or playback genuinely rests here. Equality alone
 * cannot tell the caller which, so each call site must be able to justify skipping on it:
 *
 * - The **swipe release** is where equality proves a genuine duplicate. Its 75 ms limiter
 *   issued the very same `seekTo` to the very same target under the same default parameters,
 *   so skipping discards a byte-identical request — and this is the one duplicate Media3 does
 *   *not* collapse internally. `ExoPlayerImplInternal.seekToInternal` short-circuits only when
 *   the seek-parameter-**adjusted** target equals the reported position; the swipe uses
 *   closest-sync parameters, so while the limiter's request is still in flight the reported
 *   position is the *unadjusted* masked target, and off-keyframe it does not equal its own
 *   closest-sync adjustment. The duplicate would therefore run the full seek path
 *   (`seekToPeriodPosition`: stop the renderers, mask the state, and re-read the media period
 *   at the same sync point the pending request is already landing on — the prepared period is
 *   reused, so this is seek machinery, not a decoder restart) for a playhead that ends where
 *   the pending request already targets. No on-screen latency win is claimed for it: the
 *   pending request lands at the same sync point in the same time either way, which is why
 *   before/after buffering measurements matched. The provable benefit is the skipped redundant
 *   seek itself. This is the case that fires in normal use.
 * - The **exact commits** (timeline release, double tap) engage the guard only when their
 *   target is the position the player already reports: a drag that returns to its anchor, or a
 *   double-tap step fully clamped at the media start or end. These are exactly the requests
 *   Media3's own short-circuit already collapses while `READY` or `BUFFERING` — an exact
 *   target is its own adjusted value — so the skip saves the app-side buffer-state mask and
 *   the message round trip, not a decoder restart. Their independent value is at `ENDED`,
 *   where Media3 deliberately skips the short-circuit: whether the guard can engage there is
 *   media-dependent, because at `ENDED` the reported position is the last sample's position
 *   rather than the duration (observed 90007 ms for a 90000 ms fixture), so only a file whose
 *   last sample lands exactly at the duration can compare equal. `IDLE` cannot reach either
 *   call site: the guarded double tap is rejected while the software offer or an error is
 *   shown, and the timeline renders and stays disabled for both.
 *
 * The one case equality conflates rather than proves is a pending *closest-sync* request
 * masking the reported position while an exact commit targets the same number: the pending
 * request resolves to its nearest sync point, so the skipped exact seek would have landed up
 * to one GOP away. That needs a cross-gesture coincidence — the previous request masked the
 * position to exactly the number the next commit clamps to or returns its anchor to — and its
 * outcomes differ only inside the same GOP the user's own previous request already targeted,
 * so no guard here can silently drop a seek to a genuinely different place.
 *
 * A seek that has resolved usually reports a position a few milliseconds off its requested
 * target (the frame the extractor actually lands on), so a genuinely new target almost never
 * compares equal and this guard stays inert for it; the inequality is exact, not
 * tolerance-based, so a nearby but different target always seeks.
 */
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
