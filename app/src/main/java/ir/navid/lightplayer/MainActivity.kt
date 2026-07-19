package ir.navid.lightplayer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.net.Uri
import android.content.pm.PackageManager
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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

private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
private const val MINIMUM_RESUME_POSITION_MS = 10_000L
private const val RESUME_END_MARGIN_MS = 10_000L
private const val SUBTITLE_FOLDER_PREFERENCES = "subtitle_settings"
private const val SUBTITLE_FOLDER_URI_KEY = "subtitle_folder_uri"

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
            MaterialTheme {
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

@Composable
private fun LightPlayerApp(onSystemBarsVisible: (Boolean) -> Unit) {
    val context = LocalContext.current
    val progressRepository = remember(context.applicationContext) {
        PlaybackProgressRepository(context.applicationContext)
    }
    val subtitlePreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(SUBTITLE_FOLDER_PREFERENCES, Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()
    var selectedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var externalSubtitle by remember { mutableStateOf<ExternalSubtitle?>(null) }
    var subtitleFolderUriString by remember {
        mutableStateOf(subtitlePreferences.getString(SUBTITLE_FOLDER_URI_KEY, null))
    }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var mediaRequestId by remember { mutableIntStateOf(0) }
    var videoSelectionRequestId by remember { mutableIntStateOf(0) }
    var requestedStartPositionMs by remember { mutableLongStateOf(0L) }
    var shouldOfferResume by remember { mutableStateOf(true) }
    var playerStateVersion by remember { mutableIntStateOf(0) }
    var resumeCheckedRequestId by remember { mutableIntStateOf(-1) }
    var pendingResume by remember { mutableStateOf<PlaybackProgress?>(null) }
    var hasVideoAccess by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED)
    }
    var libraryVideos by remember { mutableStateOf<List<LibraryVideo>>(emptyList()) }
    var mostRecentProgress by remember { mutableStateOf<PlaybackProgress?>(null) }
    var isLibraryLoading by remember { mutableStateOf(hasVideoAccess) }
    var libraryRefreshVersion by remember { mutableIntStateOf(0) }
    val player = remember(context) {
        ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context)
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
    val mediaSession = remember(context, player) {
        MediaSession.Builder(context, player).build()
    }
    fun progressSnapshot(uriString: String?, displayName: String?): PlaybackProgress? {
        val durationMs = player.duration
        if (uriString == null || durationMs <= 0L) return null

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
        shouldOfferResume = false
        mediaRequestId += 1
    }

    fun selectVideo(uriString: String, displayName: String?) {
        saveProgress(selectedUriString, selectedName)
        val requestId = videoSelectionRequestId + 1
        videoSelectionRequestId = requestId
        selectedUriString = uriString
        selectedName = displayName
        externalSubtitle = null
        requestedStartPositionMs = 0L
        shouldOfferResume = true
        scope.launch {
            val matchedSubtitle = withContext(Dispatchers.IO) {
                context.findMatchingSubtitle(subtitleFolderUriString, displayName)
            }
            if (requestId == videoSelectionRequestId && selectedUriString == uriString) {
                externalSubtitle = matchedSubtitle
                mediaRequestId += 1
            }
        }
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
            reloadWithExternalSubtitle(
                subtitle = ExternalSubtitle(uri.toString(), context.displayName(uri).orEmpty()),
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
            pendingResume = null
            resumeCheckedRequestId = -1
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
        isLibraryLoading = false
    }
    LaunchedEffect(player, selectedUriString, selectedName) {
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            progressSnapshot(selectedUriString, selectedName)?.let { progressRepository.save(it) }
        }
    }
    LaunchedEffect(selectedUriString, mediaRequestId, playerStateVersion, shouldOfferResume) {
        val uriString = selectedUriString ?: return@LaunchedEffect
        val requestId = mediaRequestId
        if (player.playbackState != Player.STATE_READY || resumeCheckedRequestId == requestId) return@LaunchedEffect

        resumeCheckedRequestId = requestId
        val progress = if (shouldOfferResume) progressRepository.find(uriString) else null
        if (requestId != mediaRequestId) return@LaunchedEffect

        if (progress?.isResumable() == true) {
            pendingResume = progress
            player.pause()
        } else {
            player.play()
        }
    }
    DisposableEffect(player, selectedUriString, selectedName, externalSubtitle?.uriString) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                if (externalSubtitle != null) player.selectExternalSubtitle()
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

    BackHandler(enabled = selectedUriString != null) {
        saveProgress(selectedUriString, selectedName)
        player.pause()
        selectedUriString = null
        selectedName = null
        externalSubtitle = null
        pendingResume = null
        libraryRefreshVersion += 1
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
        if (selectedUriString == null) {
            LibraryScreen(
                videos = libraryVideos,
                mostRecent = mostRecentProgress,
                isLoading = isLibraryLoading,
                hasVideoAccess = hasVideoAccess,
                onRequestVideoAccess = { requestVideoAccess.launch(Manifest.permission.READ_MEDIA_VIDEO) },
                onRefresh = { libraryRefreshVersion += 1 },
                onOpenVideo = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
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
                    pendingResume = null
                    libraryRefreshVersion += 1
                },
                externalSubtitleName = externalSubtitle?.displayName,
                hasSubtitleFolder = subtitleFolderUriString != null,
                onPickExternalSubtitle = { pickExternalSubtitle.launch(ACCEPTED_SUBTITLE_MIME_TYPES) },
                onChooseSubtitleFolder = { chooseSubtitleFolder.launch(null) },
                onClearExternalSubtitle = {
                    if (externalSubtitle != null) {
                        reloadWithExternalSubtitle(null, player.currentPosition)
                    }
                },
            )
        }
    }

    pendingResume?.let { progress ->
        ResumePlaybackDialog(
            onStartOver = {
                pendingResume = null
                player.seekTo(0L)
                player.play()
            },
            onResume = {
                pendingResume = null
                player.seekTo(progress.positionMs.coerceAtMost(player.duration.coerceAtLeast(0L)))
                player.play()
            },
        )
    }
}

@Composable
private fun ResumePlaybackDialog(onStartOver: () -> Unit, onResume: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStartOver,
        title = { Text("Resume video?") },
        text = { Text("Continue from where you stopped?") },
        dismissButton = {
            TextButton(onClick = onStartOver) {
                Text("Start over")
            }
        },
        confirmButton = {
            TextButton(onClick = onResume) {
                Text("Resume")
            }
        },
    )
}

private fun PlaybackProgress.isResumable(): Boolean =
    positionMs >= MINIMUM_RESUME_POSITION_MS && durationMs - positionMs >= RESUME_END_MARGIN_MS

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
