package ir.navid.lightplayer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.MediaCodecList
import android.net.Uri
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
private const val MINIMUM_RESUME_POSITION_MS = 10_000L
private const val RESUME_END_MARGIN_MS = 10_000L
private const val RESUME_DURATION_TOLERANCE_MS = 5_000L
private const val SUBTITLE_FOLDER_PREFERENCES = "subtitle_settings"
private const val SUBTITLE_FOLDER_URI_KEY = "subtitle_folder_uri"
private const val LIBRARY_PREFERENCES = "library_settings"
private const val LAST_LIBRARY_FOLDER_PATH_KEY = "last_library_folder_path"
/**
 * Android 13 and later use the scoped `READ_MEDIA_VIDEO` permission for MediaStore video access.
 * Android 10–12 still use the broader `READ_EXTERNAL_STORAGE` permission, which the manifest
 * caps at API 32 so newer devices never install it.
 */
private fun videoLibraryPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/**
 * The single activity's base context, with the interface locale overriding only the locale of an
 * otherwise empty configuration.
 *
 * A locale-only override is what really leaves every other field following the device. The
 * framework re-applies a configuration context's stored override on top of every later
 * configuration change, and [Configuration.updateFrom] copies every field the override defines
 * while skipping the undefined ones. A full copy of the launch configuration would therefore
 * keep re-pinning its launch-time orientation, screen size, and density across the rotations
 * this activity handles in place instead of being recreated.
 *
 * The user's font scale is carried over because a fresh [Configuration] defaults to `1` and
 * `updateFrom` copies a defined scale verbatim, so the default would silently disable
 * accessibility text scaling. A font-scale change is not among the manifest's handled changes,
 * so it recreates this activity and re-reads that value.
 *
 * `AppBundleLocaleChanges` is suppressed with intent: this is not a per-app language feature and
 * the app has no translations to switch between, so the system's `LocaleManager` machinery is not
 * the right tool. The pin is only what keeps the single English interface left-to-right.
 */
@SuppressLint("AppBundleLocaleChanges")
private fun Context.withInterfaceLocale(): Context {
    val baseConfiguration = resources.configuration
    return createConfigurationContext(
        Configuration().apply {
            setLocale(InterfaceLocale)
            fontScale = baseConfiguration.fontScale
        },
    )
}

class MainActivity : ComponentActivity() {
    private lateinit var systemBarsController: WindowInsetsControllerCompat
    /**
     * The video another app asked this activity to open, or [VideoShareTarget.Ignore] when the
     * launch was the normal launcher entry. [pendingShareToken] ticks once per handoff and the
     * consumer keys on that token, so every handoff is processed exactly once — including a
     * repeated handoff of the same URI, which state alone could not distinguish from one
     * already in flight.
     *
     * The activity runs as a single task exactly so this stays a single instance: a second
     * `ACTION_VIEW` routes to `onNewIntent` here instead of stacking a second activity with
     * its own player and MediaSession on top.
     */
    private val pendingShareTarget = mutableStateOf<VideoShareTarget>(VideoShareTarget.Ignore)
    private val pendingShareToken = mutableIntStateOf(0)

    private fun deliverVideoIntent(intent: Intent) {
        val target = intent.videoShareTarget()
        if (target is VideoShareTarget.Ignore) return
        pendingShareTarget.value = target
        pendingShareToken.intValue += 1
    }

    /**
     * The whole activity — the Compose tree and every View it inflates, including the Media3
     * `PlayerView` — resolves against the English interface locale, so a right-to-left device
     * locale cannot mirror the app's own layout. This wraps only this process's resource
     * configuration: the device locale, system UI, and the app's stored data are untouched.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withInterfaceLocale())
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        systemBarsController = WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        // A cold start through a View intent carries the video to open; the launcher intent
        // resolves to Ignore and opens the library as before. Deliver only on a fresh launch:
        // a View intent stays this activity's launch intent, so a later recreation (a config
        // change the manifest does not handle, or a task revival) would otherwise re-deliver
        // it and reopen a video the user may have already left or be playing.
        if (savedInstanceState == null) deliverVideoIntent(intent)
        setContent {
            LightPlayerTheme {
                // The view hierarchy's direction would already resolve left-to-right through
                // [attachBaseContext]; this pins the same direction for Compose in words, so the
                // library, the player overlay, and the tracks sheet stay left-to-right whatever
                // the device locale. User content inside a `Text` keeps its own bidi shaping.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    LightPlayerApp(
                        onSystemBarsVisible = ::setSystemBarsVisible,
                        pendingShareTarget = pendingShareTarget.value,
                        pendingShareToken = pendingShareToken.intValue,
                    )
                }
            }
        }
    }

    /**
     * A warm `View` intent arrives while this activity already runs: the shared video replaces
     * the current selection through the same pipeline the library and picker use, and the
     * current video's progress is saved on the way out. The fresh-launch guard in [onCreate]
     * keeps a later recreation from re-delivering this intent through the launch path.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliverVideoIntent(intent)
    }

    private fun setSystemBarsVisible(visible: Boolean) {
        systemBarsController.systemBarsBehavior = if (visible) {
            WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        } else {
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (visible) {
            systemBarsController.isAppearanceLightStatusBars = false
            systemBarsController.isAppearanceLightNavigationBars = false
            systemBarsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            systemBarsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private val ACCEPTED_VIDEO_MIME_TYPES = arrayOf(
    "video/*",
    "video/x-matroska",
    "application/x-matroska",
    "application/octet-stream",
)

private val ACCEPTED_SUBTITLE_MIME_TYPES = arrayOf(
    "application/x-subrip",
    "text/vtt",
    "text/x-ssa",
    "text/*",
    "application/octet-stream",
)

private val SUBTITLE_MIME_TYPES = mapOf(
    "srt" to "application/x-subrip",
    "vtt" to "text/vtt",
    "ass" to "text/x-ssa",
    "ssa" to "text/x-ssa",
)

private data class ExternalSubtitle(
    val uriString: String,
    val displayName: String,
)

private fun TrackPreferences.externalSubtitle(): ExternalSubtitle? =
    externalSubtitleUri?.let { uriString ->
        ExternalSubtitle(uriString, externalSubtitleName.orEmpty())
    }

private fun TrackPreferences.hasSubtitleChoice(): Boolean =
    subtitlesDisabled || subtitleTrackKey != null

@Composable
private fun LightPlayerApp(
    onSystemBarsVisible: (Boolean) -> Unit,
    pendingShareTarget: VideoShareTarget,
    pendingShareToken: Int,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val progressRepository = remember(context.applicationContext) {
        PlaybackProgressRepository(context.applicationContext)
    }
    val trackPreferencesRepository = remember(context.applicationContext) {
        TrackPreferencesRepository(context.applicationContext)
    }
    val subtitlePreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(SUBTITLE_FOLDER_PREFERENCES, Context.MODE_PRIVATE)
    }
    val libraryPreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(LIBRARY_PREFERENCES, Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()
    val activity = context.findActivity()
    var selectedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var externalSubtitle by remember { mutableStateOf<ExternalSubtitle?>(null) }
    var currentTrackPreferences by remember { mutableStateOf<TrackPreferences?>(null) }
    var subtitleFolderUriString by remember {
        mutableStateOf(subtitlePreferences.getString(SUBTITLE_FOLDER_URI_KEY, null))
    }
    var playbackError by remember { mutableStateOf<String?>(null) }
    val decoderPolicy = remember { VideoDecoderPolicy() }
    var decodingMode by remember { mutableStateOf<VideoDecodingMode>(VideoDecodingMode.HardwareOnly) }
    var softwarePlaybackOffer by remember { mutableStateOf<SoftwarePlaybackOffer?>(null) }
    var softwareVideoDecoderName by remember { mutableStateOf<String?>(null) }
    /**
     * The software decoder the current approved session used, remembered when playback reaches
     * the end so the **Software decoding** badge can come back if the same session plays again.
     * Media3 reuses a decoder across a restart seek, so `onVideoDecoderInitialized` never fires
     * again and the badge would stay hidden without this.
     */
    var softwareBadgeRestoreName by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var mediaRequestId by remember { mutableIntStateOf(0) }
    var videoSelectionRequestId by remember { mutableIntStateOf(0) }
    var requestedStartPositionMs by remember { mutableLongStateOf(0L) }
    var shouldResumeSavedPosition by remember { mutableStateOf(true) }
    var playerStateVersion by remember { mutableIntStateOf(0) }
    var resumeCheckedRequestId by remember { mutableIntStateOf(-1) }
    var resumeStartOverRequestId by remember { mutableIntStateOf(0) }
    var appliedTrackPreferencesRequestId by remember { mutableIntStateOf(-1) }
    /**
     * A concise message shown in the library when a video another app handed over could not be
     * opened. It clears on a refresh and as soon as any video opens; a message set while the
     * player was showing stays put so the user sees it when they return to the library — it
     * is the only feedback a failed warm handoff gives.
     */
    var libraryMessage by remember { mutableStateOf<String?>(null) }
    /**
     * Guards the provider check of a handed-over video so a newer handoff always wins, even if
     * its check resolves after an older one.
     */
    var shareResolutionId by remember { mutableIntStateOf(0) }
    var hasVideoAccess by remember {
        mutableStateOf(context.checkSelfPermission(videoLibraryPermission()) == PackageManager.PERMISSION_GRANTED)
    }
    var libraryVideos by remember { mutableStateOf<List<LibraryVideo>>(emptyList()) }
    var mostRecentProgress by remember { mutableStateOf<PlaybackProgress?>(null) }
    var isLibraryLoading by remember { mutableStateOf(hasVideoAccess) }
    var libraryRefreshVersion by remember { mutableIntStateOf(0) }
    var currentLibraryFolderPath by remember {
        mutableStateOf(libraryPreferences.getString(LAST_LIBRARY_FOLDER_PATH_KEY, "").orEmpty())
    }
    /**
     * The orientation the player is manually locked to. The library is always portrait; the
     * player keeps whichever orientation the user last chose, and turning the device never
     * changes it because the requested orientation is sensor-free.
     */
    var playerOrientation by remember { mutableStateOf(PlayerOrientation.PORTRAIT) }
    DisposableEffect(activity, selectedUriString, playerOrientation) {
        activity?.requestedOrientation = if (selectedUriString == null) {
            PlayerOrientation.PORTRAIT.requestedOrientation
        } else {
            playerOrientation.requestedOrientation
        }
        onDispose {}
    }
    val player = remember(context) {
        buildExoPlayer(context, decoderPolicy)
    }
    val playbackDiagnostics = remember { PlaybackDiagnostics() }
    val sessionPlaybackBlocker = remember { SessionPlaybackBlocker() }
    val mediaSession = remember(context, player) {
        // The session is bound to a forwarding player so system Play (media buttons, Bluetooth,
        // or another controller) cannot resume audio-only playback while a software-decoding
        // approval is pending or after the user dismissed it. The in-app controls already block
        // those states; this keeps system controllers equally blocked.
        MediaSession.Builder(context, buildSessionPlayer(player, sessionPlaybackBlocker)).build()
    }
    LaunchedEffect(softwarePlaybackOffer, playbackError) {
        sessionPlaybackBlocker.isBlocked = softwarePlaybackOffer != null || playbackError != null
    }
    DisposableEffect(player, playbackDiagnostics) {
        player.addAnalyticsListener(playbackDiagnostics)
        onDispose { player.removeAnalyticsListener(playbackDiagnostics) }
    }
    DisposableEffect(player) {
        val decoderListener = SoftwareDecoderInitializedListener { name ->
            softwareVideoDecoderName = name
        }
        player.addAnalyticsListener(decoderListener)
        onDispose { player.removeAnalyticsListener(decoderListener) }
    }
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun progressSnapshot(uriString: String?, displayName: String?): PlaybackProgress? {
        val durationMs = player.duration
        val currentMediaUriString = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (uriString == null || currentMediaUriString != uriString || durationMs <= 0L) return null

        return PlaybackProgress(
            uri = uriString,
            displayName = displayName.orEmpty(),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = durationMs,
            lastPlayedAtEpochMs = System.currentTimeMillis(),
        )
    }

    fun saveProgress(uriString: String?, displayName: String?) {
        progressSnapshot(uriString, displayName)?.let { progress ->
            scope.launch { progressRepository.save(progress) }
        }
    }

    fun reloadWithExternalSubtitle(subtitle: ExternalSubtitle?, startPositionMs: Long) {
        externalSubtitle = subtitle
        requestedStartPositionMs = startPositionMs.coerceAtLeast(0L)
        shouldResumeSavedPosition = false
        mediaRequestId += 1
    }

    fun updateTrackPreferences(transform: (TrackPreferences) -> TrackPreferences) {
        val uriString = selectedUriString ?: return
        val updated = transform(
            currentTrackPreferences ?: TrackPreferences(
                uri = uriString,
                audioTrackKey = null,
                subtitleTrackKey = null,
                subtitlesDisabled = false,
                externalSubtitleUri = null,
                externalSubtitleName = null,
            ),
        )
        currentTrackPreferences = updated
        scope.launch { trackPreferencesRepository.save(updated) }
    }

    fun resetVideoDecoding() {
        decodingMode = VideoDecodingMode.HardwareOnly
        decoderPolicy.allowsSoftwareVideoDecoding = false
        softwarePlaybackOffer = null
        softwareVideoDecoderName = null
        softwareBadgeRestoreName = null
    }

    /**
     * Stops everything, including audio, after hardware or approved software video decoding
     * failed, then either offers a one-session software retry or shows the final error.
     */
    fun handleVideoDecodingFailure(
        videoFormat: VideoFormatRequirements?,
        hardwareMessage: String,
        softwareMessage: String,
    ) {
        val uriString = selectedUriString ?: return
        val currentMediaUriString = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (currentMediaUriString != uriString) return
        if (softwarePlaybackOffer != null || playbackError != null) return
        if (videoFormat == null) return

        val failurePositionMs = player.currentPosition.coerceIn(0L, player.duration.coerceAtLeast(0L))
        saveProgress(uriString, selectedName)
        player.stop()
        softwareVideoDecoderName = null
        softwareBadgeRestoreName = null
        when (decodingMode) {
            VideoDecodingMode.HardwareOnly -> {
                val offer = softwarePlaybackOfferFor(
                    videoFormat = videoFormat,
                    uriString = uriString,
                    mediaRequestId = mediaRequestId,
                    failurePositionMs = failurePositionMs,
                    registry = platformVideoDecoderRegistry,
                )
                if (offer == null) {
                    playbackError = NO_VIDEO_DECODER_MESSAGE
                } else {
                    softwarePlaybackOffer = offer
                }
            }

            is VideoDecodingMode.SoftwareApproved -> playbackError = softwareMessage
        }
    }

    fun playOnceWithSoftwareDecoding() {
        val offer = softwarePlaybackOffer ?: return
        val uriString = selectedUriString
        if (uriString == null || !offer.belongsTo(uriString, mediaRequestId)) {
            softwarePlaybackOffer = null
            return
        }
        decodingMode = VideoDecodingMode.SoftwareApproved(
            uriString = offer.uriString,
            mediaRequestId = offer.mediaRequestId,
            decoderName = offer.decoderName,
        )
        decoderPolicy.allowsSoftwareVideoDecoding = true
        softwarePlaybackOffer = null
        playbackError = null
        requestedStartPositionMs = offer.failurePositionMs
        shouldResumeSavedPosition = false
        mediaRequestId += 1
    }

    fun dismissSoftwarePlayback() {
        if (softwarePlaybackOffer == null) return
        softwarePlaybackOffer = null
        playbackError = UNSUPPORTED_HARDWARE_VIDEO_MESSAGE
    }

    fun selectVideo(uriString: String, displayName: String?) {
        saveProgress(selectedUriString, selectedName)
        val requestId = videoSelectionRequestId + 1
        videoSelectionRequestId = requestId
        resetVideoDecoding()
        playbackError = null
        libraryMessage = null
        selectedUriString = uriString
        selectedName = displayName
        externalSubtitle = null
        currentTrackPreferences = null
        requestedStartPositionMs = 0L
        shouldResumeSavedPosition = true
        scope.launch {
            val savedTrackPreferences = trackPreferencesRepository.find(uriString)
            val matchedSubtitle = withContext(Dispatchers.IO) {
                context.findMatchingSubtitle(subtitleFolderUriString, displayName)
            }
            if (requestId == videoSelectionRequestId && selectedUriString == uriString) {
                currentTrackPreferences = savedTrackPreferences
                externalSubtitle = savedTrackPreferences?.externalSubtitle() ?: matchedSubtitle
                mediaRequestId += 1
            }
        }
    }

    fun selectLibraryFolder(path: String) {
        currentLibraryFolderPath = path
        libraryPreferences.edit().putString(LAST_LIBRARY_FOLDER_PATH_KEY, path).apply()
    }

    val openVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            selectVideo(uri.toString(), context.displayName(uri))
        }
    }
    val requestVideoAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasVideoAccess = granted
    }
    val pickExternalSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            val subtitle = ExternalSubtitle(uri.toString(), context.displayName(uri).orEmpty())
            updateTrackPreferences { preferences ->
                preferences.copy(
                    subtitleTrackKey = EXTERNAL_SUBTITLE_TRACK_KEY,
                    subtitlesDisabled = false,
                    externalSubtitleUri = subtitle.uriString,
                    externalSubtitleName = subtitle.displayName,
                )
            }
            reloadWithExternalSubtitle(
                subtitle = subtitle,
                startPositionMs = player.currentPosition,
            )
        }
    }
    val chooseSubtitleFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            val uriString = uri.toString()
            subtitlePreferences.edit().putString(SUBTITLE_FOLDER_URI_KEY, uriString).apply()
            subtitleFolderUriString = uriString
            val currentPositionMs = player.currentPosition
            val currentVideoName = selectedName
            scope.launch {
                val matchedSubtitle = withContext(Dispatchers.IO) {
                    context.findMatchingSubtitle(uriString, currentVideoName)
                }
                if (matchedSubtitle != null && selectedName == currentVideoName) {
                    reloadWithExternalSubtitle(matchedSubtitle, currentPositionMs)
                }
            }
        }
    }

    /**
     * Opens the video another app handed over. The token ticks once per handoff and is the only
     * key, so the effect body never invalidates its own key, a repeated handoff of the same URI
     * is processed again, and the provider check — which switches threads — is never cancelled
     * mid-flight by the handoff state itself.
     */
    LaunchedEffect(pendingShareToken) {
        when (val target = pendingShareTarget) {
            VideoShareTarget.Ignore -> Unit

            is VideoShareTarget.Unsupported -> libraryMessage = target.message

            is VideoShareTarget.Open -> {
                val requestId = shareResolutionId + 1
                shareResolutionId = requestId
                val outcome = context.checkSharedVideo(target.uriString)
                // A newer handoff that started while this one was being checked must win.
                if (requestId != shareResolutionId) return@LaunchedEffect
                when (outcome) {
                    is SharedVideoCheck.Available -> selectVideo(outcome.uriString, outcome.displayName)
                    is SharedVideoCheck.Unavailable -> libraryMessage = outcome.message
                }
            }
        }
    }
    LaunchedEffect(mediaRequestId) {
        selectedUriString?.let { uriString ->
            playbackError = null
            softwarePlaybackOffer = null
            softwareVideoDecoderName = null
            softwareBadgeRestoreName = null
            resumeCheckedRequestId = -1
            appliedTrackPreferencesRequestId = -1
            player.pause()
            player.setMediaItem(
                Uri.parse(uriString).mediaItemWithExternalSubtitle(externalSubtitle, selectedName),
                requestedStartPositionMs,
            )
            player.prepare()
        }
    }
    LaunchedEffect(selectedUriString) {
        if (selectedUriString == null) onSystemBarsVisible(true)
    }
    LaunchedEffect(hasVideoAccess, libraryRefreshVersion) {
        isLibraryLoading = true
        val savedProgress = progressRepository.all()
        mostRecentProgress = savedProgress.firstOrNull()
        if (!hasVideoAccess) {
            isLibraryLoading = false
            libraryVideos = emptyList()
            return@LaunchedEffect
        }

        libraryVideos = context.libraryVideos(savedProgress)
        if (currentLibraryFolderPath.isNotEmpty() && libraryVideos.none { video ->
                video.relativePath == currentLibraryFolderPath || video.relativePath.startsWith("$currentLibraryFolderPath/")
            }
        ) {
            selectLibraryFolder("")
        }
        isLibraryLoading = false
    }
    LaunchedEffect(player, selectedUriString, selectedName) {
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            progressSnapshot(selectedUriString, selectedName)?.let { progressRepository.save(it) }
        }
    }
    LaunchedEffect(selectedUriString, mediaRequestId, playerStateVersion, shouldResumeSavedPosition) {
        val uriString = selectedUriString ?: return@LaunchedEffect
        val requestId = mediaRequestId
        val currentMediaUriString = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (
            playbackError != null ||
                softwarePlaybackOffer != null ||
                player.playbackState != Player.STATE_READY ||
                currentMediaUriString != uriString ||
                resumeCheckedRequestId == requestId
        ) {
            return@LaunchedEffect
        }

        resumeCheckedRequestId = requestId
        val progress = if (shouldResumeSavedPosition) progressRepository.find(uriString) else null
        if (requestId != mediaRequestId) return@LaunchedEffect

        if (progress?.isResumableFor(player.duration) == true) {
            player.seekTo(progress.positionMs)
            resumeStartOverRequestId += 1
        }
        player.play()
    }
    DisposableEffect(player, selectedUriString, selectedName, externalSubtitle?.uriString) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                softwareVideoDecoderName = null
                softwareBadgeRestoreName = null
                val videoFormat = error.videoRendererFormat()
                if (videoFormat == null) {
                    playbackError = error.playbackErrorMessage()
                } else {
                    handleVideoDecodingFailure(
                        videoFormat = videoFormat,
                        hardwareMessage = error.playbackErrorMessage(),
                        softwareMessage = error.softwareVideoErrorMessage(),
                    )
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                val unsupportedVideoFormat = tracks.unsupportedVideoFormat()
                if (unsupportedVideoFormat != null) {
                    handleVideoDecodingFailure(
                        videoFormat = unsupportedVideoFormat,
                        hardwareMessage = UNSUPPORTED_HARDWARE_VIDEO_MESSAGE,
                        softwareMessage = UNSUPPORTED_SOFTWARE_VIDEO_MESSAGE,
                    )
                    return
                }
                if (appliedTrackPreferencesRequestId != mediaRequestId) {
                    currentTrackPreferences?.let { preferences ->
                        player.restoreTrackPreferences(preferences)
                    }
                    if (externalSubtitle != null && currentTrackPreferences?.hasSubtitleChoice() != true) {
                        player.selectExternalSubtitle()
                    }
                    appliedTrackPreferencesRequestId = mediaRequestId
                }
                tracksVersion += 1
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                playerStateVersion += 1
                if (playbackState == Player.STATE_ENDED) {
                    // The badge hides at the end. The approval still covers this file, so keep
                    // the decoder name for the replay; system Play restarts the same session and
                    // Media3 may reuse the decoder without a new initialization callback.
                    if (decodingMode.approvedSessionFor(selectedUriString)) {
                        softwareBadgeRestoreName = softwareVideoDecoderName
                            ?: (decodingMode as? VideoDecodingMode.SoftwareApproved)?.decoderName
                    }
                    softwareVideoDecoderName = null
                } else if (
                    playbackState == Player.STATE_READY &&
                    softwareVideoDecoderName == null &&
                    decodingMode.approvedSessionFor(selectedUriString)
                ) {
                    // The approved session played again (or seeked back after ending) and the
                    // decoder was reused, so restore the badge from the saved name.
                    softwareVideoDecoderName = softwareBadgeRestoreName
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) saveProgress(selectedUriString, selectedName)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            saveProgress(selectedUriString, selectedName)
        }
    }
    DisposableEffect(player, mediaSession) {
        onDispose {
            mediaSession.release()
            player.release()
        }
    }

    BackHandler {
        if (selectedUriString != null) {
            saveProgress(selectedUriString, selectedName)
            player.pause()
            resetVideoDecoding()
            selectedUriString = null
            selectedName = null
            externalSubtitle = null
            // A handoff message set while the player was showing is the only feedback a failed
            // warm handoff gives, so it must survive the return to the library; Refresh and
            // opening any video clear it.
            libraryRefreshVersion += 1
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (selectedUriString == null) {
            LibraryScreen(
                videos = libraryVideos,
                mostRecent = mostRecentProgress,
                isLoading = isLibraryLoading,
                hasVideoAccess = hasVideoAccess,
                currentFolderPath = currentLibraryFolderPath,
                message = libraryMessage,
                onRequestVideoAccess = { requestVideoAccess.launch(videoLibraryPermission()) },
                onRefresh = {
                    libraryMessage = null
                    libraryRefreshVersion += 1
                },
                onOpenVideo = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
                onOpenFolder = ::selectLibraryFolder,
                onOpenParentFolder = {
                    selectLibraryFolder(currentLibraryFolderPath.substringBeforeLast('/', missingDelimiterValue = ""))
                },
                onSelectVideo = { uriString, displayName -> selectVideo(uriString, displayName) },
            )
        } else {
            PlayerScreen(
                player = player,
                fileName = selectedName.orEmpty(),
                playbackError = playbackError,
                softwareDecodingActive = softwareVideoDecoderName != null,
                softwarePlaybackOffer = softwarePlaybackOffer,
                onPlayOnceWithSoftwareDecoding = ::playOnceWithSoftwareDecoding,
                onDismissSoftwarePlayback = ::dismissSoftwarePlayback,
                tracksVersion = tracksVersion,
                onSystemBarsVisible = onSystemBarsVisible,
                onOpenLibrary = {
                    saveProgress(selectedUriString, selectedName)
                    player.pause()
                    resetVideoDecoding()
                    selectedUriString = null
                    selectedName = null
                    externalSubtitle = null
                    libraryRefreshVersion += 1
                },
                playerOrientation = playerOrientation,
                onRotateTo = { target -> playerOrientation = target },
                resumeStartOverRequestId = resumeStartOverRequestId,
                onStartOver = {
                    player.seekTo(0L)
                    player.play()
                },
                externalSubtitleName = externalSubtitle?.displayName,
                hasSubtitleFolder = subtitleFolderUriString != null,
                onPickExternalSubtitle = { pickExternalSubtitle.launch(ACCEPTED_SUBTITLE_MIME_TYPES) },
                onChooseSubtitleFolder = { chooseSubtitleFolder.launch(null) },
                onClearExternalSubtitle = {
                    if (externalSubtitle != null) {
                        updateTrackPreferences { preferences ->
                            preferences.copy(
                                subtitleTrackKey = null,
                                subtitlesDisabled = false,
                                externalSubtitleUri = null,
                                externalSubtitleName = null,
                            )
                        }
                        reloadWithExternalSubtitle(null, player.currentPosition)
                    }
                },
                onTrackSelected = { trackType, trackKey ->
                    updateTrackPreferences { preferences ->
                        when (trackType) {
                            C.TRACK_TYPE_AUDIO -> preferences.copy(audioTrackKey = trackKey)
                            C.TRACK_TYPE_TEXT -> preferences.copy(
                                subtitleTrackKey = trackKey,
                                subtitlesDisabled = false,
                            )
                            else -> preferences
                        }
                    }
                },
                onSubtitlesDisabled = {
                    updateTrackPreferences { preferences ->
                        preferences.copy(subtitleTrackKey = null, subtitlesDisabled = true)
                    }
                },
            )
        }
    }

}

/**
 * The player wired to the hardware-first [VideoDecoderSelector]. Its renderers factory turns on
 * Media3's decoder-initialization fallback for the video renderer alone, so a hardware attempt
 * tries the device's other hardware decoders before playback fails; audio renderers keep their
 * single-decoder behavior. Media3 marks the renderers factory and the seek parameters as an
 * unstable API surface, so the opt-in is accepted for this builder only.
 */
@OptIn(markerClass = [UnstableApi::class])
private fun buildExoPlayer(context: Context, decoderPolicy: VideoDecoderPolicy): ExoPlayer =
    ExoPlayer.Builder(context)
        .setRenderersFactory(
            VideoDecoderFallbackRenderersFactory(context, VideoDecoderSelector(decoderPolicy)),
        )
        .build()
        .apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            playWhenReady = true
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
        }

@OptIn(markerClass = [UnstableApi::class])
private fun buildSessionPlayer(player: Player, sessionPlaybackBlocker: SessionPlaybackBlocker): ForwardingPlayer =
    object : ForwardingPlayer(player) {
        override fun play() {
            if (sessionPlaybackBlocker.isBlocked) return
            super.play()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady && sessionPlaybackBlocker.isBlocked) return
            super.setPlayWhenReady(playWhenReady)
        }

        override fun seekTo(positionMs: Long) {
            if (sessionPlaybackBlocker.isBlocked) return
            super.seekTo(positionMs)
        }

        override fun prepare() {
            if (sessionPlaybackBlocker.isBlocked) return
            super.prepare()
        }
    }

/**
 * Reports the video decoder Media3 picked so the **Software decoding** badge can tell a
 * hardware-decoded session from an approved software one. Media3 marks the analytics callback
 * type as an unstable API surface, so the opt-in is accepted for this listener only.
 */
@OptIn(markerClass = [UnstableApi::class])
private class SoftwareDecoderInitializedListener(
    private val onDecoderName: (String?) -> Unit,
) : AnalyticsListener {
    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        onDecoderName(decoderName.takeIf { platformVideoDecoderRegistry.isSoftwareDecoderName(it) })
    }
}

private fun PlaybackProgress.isResumableFor(currentDurationMs: Long): Boolean =
    currentDurationMs > 0L &&
        abs(durationMs - currentDurationMs) <= RESUME_DURATION_TOLERANCE_MS &&
        positionMs >= MINIMUM_RESUME_POSITION_MS &&
        durationMs - positionMs >= RESUME_END_MARGIN_MS &&
        currentDurationMs - positionMs >= RESUME_END_MARGIN_MS

private fun Uri.mediaItemWithExternalSubtitle(
    externalSubtitle: ExternalSubtitle?,
    displayName: String?,
): MediaItem {
    val builder = MediaItem.Builder().setUri(this)
    displayName?.takeIf { it.isNotBlank() }?.let { title ->
        builder.setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
    }
    externalSubtitle?.let { subtitle ->
        builder.setSubtitleConfigurations(
            listOf(
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.uriString))
                    .setId("external-subtitle")
                    .setMimeType(subtitle.displayName.subtitleMimeType())
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build(),
            ),
        )
    }
    return builder.build()
}

private fun String.subtitleMimeType(): String =
    SUBTITLE_MIME_TYPES[substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)]
        ?: "application/x-subrip"

private fun Context.findMatchingSubtitle(
    subtitleFolderUriString: String?,
    videoName: String?,
): ExternalSubtitle? {
    val videoStem = videoName?.substringBeforeLast('.', missingDelimiterValue = videoName) ?: return null
    val folderUri = subtitleFolderUriString ?: return null

    return runCatching {
        DocumentFile.fromTreeUri(this, Uri.parse(folderUri))
            ?.listFiles()
            ?.firstOrNull { file ->
                val name = file.name ?: return@firstOrNull false
                val extension = name.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
                extension in SUBTITLE_MIME_TYPES &&
                    name.substringBeforeLast('.', missingDelimiterValue = name).equals(videoStem, ignoreCase = true)
            }
            ?.let { file ->
                ExternalSubtitle(file.uri.toString(), file.name.orEmpty())
            }
    }.getOrNull()
}

private fun Context.persistReadPermission(uri: Uri) {
    runCatching {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/**
 * Gate for the MediaSession's forwarding player. While blocked, system Play and Seek commands
 * must not restart playback, which would otherwise resume audio-only after a video decoding
 * failure while the in-app actions are disabled.
 */
private class SessionPlaybackBlocker {
    @Volatile
    var isBlocked: Boolean = false
}


private fun Context.hardwareVideoSupport(): String {
    val supportedMimeTypes = listOf(
        "video/avc" to "H.264",
        "video/hevc" to "H.265",
    ).filter { (mimeType, _) ->
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { codec ->
            !codec.isEncoder && codec.isHardwareAccelerated && codec.supportedTypes.any { it == mimeType }
        }
    }.joinToString(separator = " · ") { (_, label) -> label }

    return if (supportedMimeTypes.isEmpty()) {
        "No hardware H.264/H.265 decoder detected"
    } else {
        "Hardware decoder detected: $supportedMimeTypes"
    }
}
