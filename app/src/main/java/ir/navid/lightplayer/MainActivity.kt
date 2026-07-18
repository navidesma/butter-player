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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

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
    val player = remember(context) {
        ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context)
                    .setEnableDecoderFallback(false)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF),
            )
            .build()
            .apply { playWhenReady = true }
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
            PlaybackScreen(
                player = player,
                fileName = selectedName.orEmpty(),
                playbackError = playbackError,
                onOpenAnother = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
            )
        }
    }
}

@Composable
private fun EmptyPlayerState(hardwareSupport: String, onOpenVideo: () -> Unit) {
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
private fun PlaybackScreen(
    player: ExoPlayer,
    fileName: String,
    playbackError: String?,
    onOpenAnother: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = true
                    controllerShowTimeoutMs = 4_000
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    this.player = player
                }
            },
            update = { it.player = player },
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = fileName,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            playbackError?.let { error ->
                Text(
                    text = "Playback failed: $error",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(onClick = onOpenAnother) {
                Text("Open another video")
            }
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
