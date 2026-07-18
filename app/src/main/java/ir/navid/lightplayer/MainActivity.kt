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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    var selectedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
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
    val openVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            selectedUriString = uri.toString()
            selectedName = context.displayName(uri)
        }
    }

    LaunchedEffect(selectedUriString) {
        selectedUriString?.let { uriString ->
            playbackError = null
            player.setMediaItem(MediaItem.fromUri(Uri.parse(uriString)))
            player.prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                tracksVersion += 1
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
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
