package ir.navid.lightplayer

import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val SEEK_INTERVAL_MS = 5_000L
private const val CONTROL_HIDE_DELAY_MS = 3_500L
private const val SWIPE_SEEK_MS_PER_PIXEL = 120L
private const val SWIPE_SEEK_UPDATE_INTERVAL_MS = 75L
const val EXTERNAL_SUBTITLE_TRACK_KEY = "id:external-subtitle"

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
            Text(text = "Light Player", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Text(text = hardwareSupport, style = MaterialTheme.typography.bodyMedium, color = Color.LightGray)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onOpenVideo) {
                Text("Open video")
            }
        }
    }
}

@Composable
fun PlayerScreen(
    player: ExoPlayer,
    fileName: String,
    playbackError: String?,
    tracksVersion: Int,
    onSystemBarsVisible: (Boolean) -> Unit,
    onOpenLibrary: () -> Unit,
    resumeStartOverRequestId: Int,
    onStartOver: () -> Unit,
    externalSubtitleName: String?,
    hasSubtitleFolder: Boolean,
    onPickExternalSubtitle: () -> Unit,
    onChooseSubtitleFolder: () -> Unit,
    onClearExternalSubtitle: () -> Unit,
    onTrackSelected: (trackType: Int, trackKey: String) -> Unit,
    onSubtitlesDisabled: () -> Unit,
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
    var isStartOverVisible by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val composeView = LocalView.current
    val videoGestureListener = remember(player) {
        PlayerVideoGestureListener(
            context = context,
            player = player,
            onTap = { controlsVisible = !controlsVisible },
            onDoubleTap = { x, width ->
                player.seekBy(if (x < width / 2f) -SEEK_INTERVAL_MS else SEEK_INTERVAL_MS)
                controlsVisible = true
            },
            onSpeedBoostChanged = { isSpeedBoostActive = it },
            onSwipeSeekStarted = {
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
                if (isSwipeSeeking) player.seekTo(swipeSeekPositionMs)
                isSwipeSeeking = false
                controlsVisible = true
            },
            shouldPassThroughToControls = { x, y, width, height ->
                controlsVisible && (
                    (y < height * 0.18f && (x < width * 0.24f || x > width * 0.76f)) ||
                        (x in width * 0.4f..width * 0.6f && y in height * 0.35f..height * 0.65f) ||
                        y > height * 0.72f
                    )
            },
        )
    }

    DisposableEffect(composeView, isPlaying) {
        composeView.keepScreenOn = isPlaying
        onDispose {
            composeView.keepScreenOn = false
        }
    }

    LaunchedEffect(player) {
        while (isActive) {
            if (!isScrubbing) {
                playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            }
            durationMs = player.duration.coerceAtLeast(0L)
            isPlaying = player.isPlaying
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
    LaunchedEffect(resumeStartOverRequestId) {
        if (resumeStartOverRequestId > 0) {
            isStartOverVisible = true
            delay(3_000L)
            isStartOverVisible = false
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    subtitleView?.setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                            android.graphics.Color.BLACK,
                            viewContext.resources.getFont(R.font.vazirmatn_regular),
                        ),
                    )
                    this.player = player
                    setOnTouchListener(videoGestureListener)
                }
            },
            update = {
                it.player = player
                it.setOnTouchListener(videoGestureListener)
            },
        )
        if (controlsVisible) {
            PlayerControls(
                isPlaying = isPlaying,
                fileName = fileName,
                playbackPositionMs = when {
                    isScrubbing -> scrubPositionMs
                    isSwipeSeeking -> swipeSeekPositionMs
                    else -> playbackPositionMs
                },
                durationMs = durationMs,
                playbackError = playbackError,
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
                    player.seekTo(scrubPositionMs)
                    isScrubbing = false
                    controlsVisible = true
                },
                onOpenLibrary = onOpenLibrary,
                onShowTracks = { isTrackSheetVisible = true },
                showStartOver = isStartOverVisible,
                onStartOver = {
                    isStartOverVisible = false
                    onStartOver()
                },
            )
        }
        if (isSpeedBoostActive) {
            Text(
                text = "2×",
                modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.72f)).padding(16.dp),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        if (isSwipeSeeking) {
            Text(
                text = "${formatTime(swipeSeekPositionMs)} / ${formatTime(durationMs)}",
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(16.dp),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }

    if (isTrackSheetVisible) {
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

private class PlayerVideoGestureListener(
    context: android.content.Context,
    private val player: ExoPlayer,
    private val onTap: () -> Unit,
    private val onDoubleTap: (x: Float, width: Int) -> Unit,
    private val onSpeedBoostChanged: (Boolean) -> Unit,
    private val onSwipeSeekStarted: () -> Unit,
    private val onSwipeSeekDragged: (distancePx: Float) -> Unit,
    private val onSwipeSeekFinished: () -> Unit,
    private val shouldPassThroughToControls: (x: Float, y: Float, width: Int, height: Int) -> Boolean,
) : View.OnTouchListener {
    private var isSwipeSeeking = false
    private var isSpeedBoostActive = false
    private var isPassingThroughToControls = false
    private var viewWidth = 0
    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                onTap()
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                onDoubleTap(event.x, viewWidth)
                return true
            }

            override fun onLongPress(event: MotionEvent) {
                if (player.isPlaying) {
                    player.setPlaybackSpeed(2f)
                    isSpeedBoostActive = true
                    onSpeedBoostChanged(true)
                }
            }

            override fun onScroll(
                downEvent: MotionEvent?,
                moveEvent: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (!isSwipeSeeking && kotlin.math.abs(distanceX) <= kotlin.math.abs(distanceY)) return false
                if (!isSwipeSeeking) {
                    isSwipeSeeking = true
                    onSwipeSeekStarted()
                }
                onSwipeSeekDragged(-distanceX)
                return true
            }
        },
    )

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        viewWidth = view.width
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            isPassingThroughToControls = shouldPassThroughToControls(
                event.x,
                event.y,
                view.width,
                view.height,
            )
        }
        if (isPassingThroughToControls) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                isPassingThroughToControls = false
            }
            return false
        }
        detector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (isSwipeSeeking) {
                onSwipeSeekFinished()
                isSwipeSeeking = false
            }
            if (isSpeedBoostActive) {
                player.setPlaybackSpeed(1f)
                isSpeedBoostActive = false
                onSpeedBoostChanged(false)
            }
        }
        return true
    }
}

@Composable
private fun PlayerControls(
    isPlaying: Boolean,
    fileName: String,
    playbackPositionMs: Long,
    durationMs: Long,
    playbackError: String?,
    onTogglePlayback: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubStarted: () -> Unit,
    onScrubFinished: () -> Unit,
    onOpenLibrary: () -> Unit,
    onShowTracks: () -> Unit,
    showStartOver: Boolean,
    onStartOver: () -> Unit,
) {
    val timelineInteractionSource = remember { MutableInteractionSource() }
    val isTimelinePressed by timelineInteractionSource.collectIsPressedAsState()

    LaunchedEffect(isTimelinePressed) {
        if (isTimelinePressed) onScrubStarted()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1f)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FilledTonalButton(
                onClick = onOpenLibrary,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text("Library", style = MaterialTheme.typography.labelLarge)
            }
            FilledTonalButton(
                onClick = onShowTracks,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text("Tracks", style = MaterialTheme.typography.labelLarge)
            }
        }
        Button(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            onClick = onTogglePlayback,
        ) {
            Text(if (isPlaying) "Pause" else "Play")
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            playbackError?.let { error ->
                Text(
                    text = "Playback failed: $error",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = fileName,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (showStartOver) {
                Button(
                    modifier = Modifier.align(Alignment.Start),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    onClick = onStartOver,
                ) {
                    Text("Start over", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (durationMs > 0L) {
                Slider(
                    value = playbackPositionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    onValueChange = { onScrub(it.toLong()) },
                    onValueChangeFinished = onScrubFinished,
                    valueRange = 0f..durationMs.toFloat(),
                    interactionSource = timelineInteractionSource,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(playbackPositionMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Text(formatTime(durationMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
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
            color = Color.LightGray,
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
        Text(emptyLabel, color = Color.LightGray, style = MaterialTheme.typography.bodyMedium)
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
                .map { trackIndex ->
                    val format = group.getTrackFormat(trackIndex)
                    TrackOption(
                        trackType = trackType,
                        trackGroup = group.mediaTrackGroup,
                        trackIndex = trackIndex,
                        label = format.trackLabel(trackType, trackIndex),
                        preferenceKey = format.trackPreferenceKey(),
                        isSelected = group.isTrackSelected(trackIndex),
                    )
                }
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

private fun ExoPlayer.seekBy(offsetMs: Long) {
    val maximumPosition = duration.coerceAtLeast(0L)
    seekTo((currentPosition + offsetMs).coerceIn(0L, maximumPosition))
}

private fun Format.trackLabel(trackType: Int, trackIndex: Int): String =
    label
        ?: language?.let { languageCode ->
            Locale.forLanguageTag(languageCode).displayLanguage.replaceFirstChar { firstCharacter ->
                firstCharacter.titlecase(Locale.getDefault())
            }
        }
        ?: if (trackType == C.TRACK_TYPE_AUDIO) "Audio ${trackIndex + 1}" else "Subtitle ${trackIndex + 1}"

private fun Format.trackPreferenceKey(): String =
    id?.let { trackId -> "id:$trackId" }
        ?: listOf(
            sampleMimeType.orEmpty(),
            language.orEmpty(),
            label.orEmpty(),
            channelCount.toString(),
            bitrate.toString(),
        ).joinToString(separator = "\u001F")

fun formatTime(timeMs: Long): String {
    val totalSeconds = (timeMs / 1_000).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60

    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
