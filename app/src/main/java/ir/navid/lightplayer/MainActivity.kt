package ir.navid.lightplayer

import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
private const val MINIMUM_RESUME_POSITION_MS = 10_000L
private const val RESUME_END_MARGIN_MS = 10_000L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                LightPlayerApp()
            }
        }
    }
}

private val ACCEPTED_VIDEO_MIME_TYPES = arrayOf(
    "video/*",
    "video/x-matroska",
    "application/x-matroska",
    "application/octet-stream",
)

@Composable
private fun LightPlayerApp() {
    val context = LocalContext.current
    val progressRepository = remember(context.applicationContext) {
        PlaybackProgressRepository(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    var selectedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var mediaRequestId by remember { mutableIntStateOf(0) }
    var playerStateVersion by remember { mutableIntStateOf(0) }
    var resumeCheckedRequestId by remember { mutableIntStateOf(-1) }
    var pendingResume by remember { mutableStateOf<PlaybackProgress?>(null) }
    val player = remember(context) {
        ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context)
                    .setEnableDecoderFallback(false)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF),
            )
            .build()
            .apply {
                playWhenReady = true
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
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

    val openVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            saveProgress(selectedUriString, selectedName)
            context.persistReadPermission(uri)
            selectedUriString = uri.toString()
            selectedName = context.displayName(uri)
            mediaRequestId += 1
        }
    }

    LaunchedEffect(selectedUriString, mediaRequestId) {
        selectedUriString?.let { uriString ->
            playbackError = null
            pendingResume = null
            resumeCheckedRequestId = -1
            player.pause()
            player.setMediaItem(MediaItem.fromUri(Uri.parse(uriString)))
            player.prepare()
        }
    }
    LaunchedEffect(player, selectedUriString, selectedName) {
        while (isActive) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            progressSnapshot(selectedUriString, selectedName)?.let { progressRepository.save(it) }
        }
    }
    LaunchedEffect(selectedUriString, mediaRequestId, playerStateVersion) {
        val uriString = selectedUriString ?: return@LaunchedEffect
        val requestId = mediaRequestId
        if (player.playbackState != Player.STATE_READY || resumeCheckedRequestId == requestId) return@LaunchedEffect

        resumeCheckedRequestId = requestId
        val progress = progressRepository.find(uriString)
        if (requestId != mediaRequestId) return@LaunchedEffect

        if (progress?.isResumable() == true) {
            pendingResume = progress
            player.pause()
        } else {
            player.play()
        }
    }
    DisposableEffect(player, selectedUriString, selectedName) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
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
    DisposableEffect(player) {
        onDispose {
            player.release()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
        if (selectedUriString == null) {
            EmptyPlayerState(
                hardwareSupport = context.hardwareVideoSupport(),
                onOpenVideo = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
            )
        } else {
            PlayerScreen(
                player = player,
                fileName = selectedName.orEmpty(),
                playbackError = playbackError,
                tracksVersion = tracksVersion,
                onOpenAnother = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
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
