package ir.navid.lightplayer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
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

class MainActivity : ComponentActivity() {
    private lateinit var systemBarsController: WindowInsetsControllerCompat

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        systemBarsController = WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            LightPlayerTheme {
                LightPlayerApp(onSystemBarsVisible = ::setSystemBarsVisible)
            }
        }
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
private fun LightPlayerApp(onSystemBarsVisible: (Boolean) -> Unit) {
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
    var selectedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var externalSubtitle by remember { mutableStateOf<ExternalSubtitle?>(null) }
    var currentTrackPreferences by remember { mutableStateOf<TrackPreferences?>(null) }
    var subtitleFolderUriString by remember {
        mutableStateOf(subtitlePreferences.getString(SUBTITLE_FOLDER_URI_KEY, null))
    }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var mediaRequestId by remember { mutableIntStateOf(0) }
    var videoSelectionRequestId by remember { mutableIntStateOf(0) }
    var requestedStartPositionMs by remember { mutableLongStateOf(0L) }
    var shouldResumeSavedPosition by remember { mutableStateOf(true) }
    var playerStateVersion by remember { mutableIntStateOf(0) }
    var resumeCheckedRequestId by remember { mutableIntStateOf(-1) }
    var resumeStartOverRequestId by remember { mutableIntStateOf(0) }
    var appliedTrackPreferencesRequestId by remember { mutableIntStateOf(-1) }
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
    val player = remember(context) {
        ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context)
                    .setMediaCodecSelector(HardwareVideoDecoderSelector())
                    .setEnableDecoderFallback(false)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF),
            )
            .build()
            .apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                playWhenReady = true
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
    }
    val playbackDiagnostics = remember { PlaybackDiagnostics() }
    val mediaSession = remember(context, player) {
        MediaSession.Builder(context, player).build()
    }
    DisposableEffect(player, playbackDiagnostics) {
        player.addAnalyticsListener(playbackDiagnostics)
        onDispose { player.removeAnalyticsListener(playbackDiagnostics) }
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

    fun selectVideo(uriString: String, displayName: String?) {
        saveProgress(selectedUriString, selectedName)
        val requestId = videoSelectionRequestId + 1
        videoSelectionRequestId = requestId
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

    LaunchedEffect(mediaRequestId) {
        selectedUriString?.let { uriString ->
            playbackError = null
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
                playbackError = error.playbackErrorMessage()
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                if (tracks.hasUnsupportedVideo()) {
                    playbackError = UNSUPPORTED_HARDWARE_VIDEO_MESSAGE
                    player.stop()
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
            selectedUriString = null
            selectedName = null
            externalSubtitle = null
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
                onRequestVideoAccess = { requestVideoAccess.launch(videoLibraryPermission()) },
                onRefresh = { libraryRefreshVersion += 1 },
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
                tracksVersion = tracksVersion,
                onSystemBarsVisible = onSystemBarsVisible,
                onOpenLibrary = {
                    saveProgress(selectedUriString, selectedName)
                    player.pause()
                    selectedUriString = null
                    selectedName = null
                    externalSubtitle = null
                    libraryRefreshVersion += 1
                },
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

private fun Context.displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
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
