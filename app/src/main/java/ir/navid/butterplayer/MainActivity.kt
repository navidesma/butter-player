package ir.navid.butterplayer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageInstaller
import android.content.res.Configuration
import android.graphics.Color
import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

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
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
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
 * The user's font scale is carried over because a fresh [Configuration] defaults `fontScale` to
 * `1` and `updateFrom` copies a defined scale verbatim, so the default would silently disable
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
    /** Whether the activity is currently the picture-in-picture window. */
    private val inPictureInPicture = mutableStateOf(false)
    /**
     * Latched once the activity entered picture-in-picture, so [onDestroy] can tell the dismissal
     * of that window — the activity finishing while it was the PiP window — from an ordinary
     * finish, even when the mode-change callback has already reset the flag.
     */
    private var hadPictureInPicture = false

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
     * configuration: the device locale, system UI, and stored data are untouched.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withInterfaceLocale())
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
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
        if (savedInstanceState == null) {
            deliverVideoIntent(intent)
        }
        // The installer's status can also arrive through a fresh launch: installing the app's
        // own update kills this process, and the installer's pending intent then relaunches the
        // activity — with a saved instance state, because the activity was stopped when the
        // confirmation opened — so the video guard above would drop it. It is consumed without
        // that guard, and stripped there so a later revival cannot replay a stale outcome.
        if (!consumeInstallStatus(intent)) {
            AppUpdateController.get(this).checkForUpdatesOnLaunch(restoringActivity = savedInstanceState != null)
        }
        setContent {
            ButterPlayerTheme {
                // The view hierarchy's direction would already resolve left-to-right through
                // [attachBaseContext]; this pins the same direction for Compose in words, so the
                // library, the player overlay, and the tracks sheet stay left-to-right whatever
                // the device locale. User content inside a `Text` keeps its own bidi shaping.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    ButterPlayerApp(
                        onSystemBarsVisible = ::setSystemBarsVisible,
                        pendingShareTarget = pendingShareTarget.value,
                        pendingShareToken = pendingShareToken.intValue,
                        isInPictureInPicture = inPictureInPicture.value,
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
     *
     * The package installer's status arrives on the same activity through its pending intent,
     * so it is routed to the update controller first and never mistaken for a video handoff —
     * and stripped there, so a later recreation cannot replay it through [onCreate] either.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (consumeInstallStatus(intent)) return
        setIntent(intent)
        deliverVideoIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            AppUpdateController.get(this).checkForUpdatesOnLaunch()
        }
    }

    /**
     * Routes an intent carrying a package-installer status to the update controller and removes
     * the status extras from the activity's launch intent. Returns whether the intent was an
     * installer status, so the caller knows not to treat it as anything else.
     */
    private fun consumeInstallStatus(intent: Intent): Boolean {
        if (!intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return false
        AppUpdateController.get(this).handleInstallStatus(intent)
        setIntent(Intent(intent).apply {
            removeExtra(PackageInstaller.EXTRA_STATUS)
            removeExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            removeExtra(Intent.EXTRA_INTENT)
        })
        return true
    }

    /**
     * The user is leaving this activity on their own — Home, Recents, or a gesture — while a
     * video is playing and the mini player is on and available: the activity becomes the
     * picture-in-picture window instead of losing the foreground, so playback runs on inside it
     * and the pause-on-foreground-loss rule does not engage.
     *
     * Either way this is the last moment the app is still in the foreground, so the playback
     * service is positioned for the audio handoff a leave can turn into now — starting it later,
     * from a dismissed mini window, is refused on Android 12 and later.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val controller = PlaybackController.getOrNull() ?: return
        if (controller.shouldEnterPictureInPicture()) {
            val params = PictureInPictureParams.Builder().apply {
                controller.pictureInPictureAspectRatio()?.let { aspectRatio -> setAspectRatio(aspectRatio) }
            }.build()
            runCatching { enterPictureInPictureMode(params) }
        }
        controller.prepareForUserLeave()
    }

    @Suppress("DEPRECATION") // The two-arg variant is API 30+; the one-arg callback is the API 29 path.
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (isInPictureInPictureMode) hadPictureInPicture = true
        inPictureInPicture.value = isInPictureInPictureMode
        val controller = PlaybackController.getOrNull()
        controller?.isInPictureInPicture = isInPictureInPictureMode
        if (!isInPictureInPictureMode && controller != null) {
            // Leaving the mini player is either an expand back to fullscreen or a dismissal, and
            // the activity's lifecycle state tells them apart: an expand brings it to STARTED or
            // above, where the foreground rules and the composition take over — the service that
            // waited out the mini window goes idle, since the app's own window holds the process
            // again; a dismissal leaves it stopped with no destruction to come (the system can
            // un-pin the task without finishing the activity), which is the foreground-loss
            // decision the user expects.
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                controller.handleForegroundLoss(inPictureInPicture = false)
            } else {
                controller.handlePictureInPictureExpanded()
            }
        }
    }

    override fun onDestroy() {
        // Finishing while the activity was the picture-in-picture window is the user dismissing
        // the mini player: hand playback to the background audio service when the settings say so,
        // before the composition's disposal decides whether to release everything.
        if (isFinishing && hadPictureInPicture) {
            PlaybackController.getOrNull()?.handlePictureInPictureDismissed()
        }
        super.onDestroy()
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

private enum class AppScreen { LIBRARY, SETTINGS, PLAYER }

/**
 * The unanimated length of the open/close handoff between the library and the player. Short on
 * purpose: it only softens the switch, never delays it. Never scaled here by hand: Compose's
 * `Animatable` already scales every animation by the system's animator duration scale (the
 * window's recomposer carries it, and 0 makes an animation land on its first frame), so the
 * handoff slows and speeds along with every other animator on the device — including the
 * instant cut at 0, and including a scale the user changes while the app runs.
 */
private const val SCREEN_TRANSITION_MS = 180
private const val LIBRARY_LAYER_SAVEABLE_KEY = "library-layer"

@Composable
private fun ButterPlayerApp(
    onSystemBarsVisible: (Boolean) -> Unit,
    pendingShareTarget: VideoShareTarget,
    pendingShareToken: Int,
    isInPictureInPicture: Boolean,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val progressRepository = remember(context.applicationContext) {
        PlaybackProgressRepository(context.applicationContext)
    }
    val subtitlePreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(SUBTITLE_FOLDER_PREFERENCES, Context.MODE_PRIVATE)
    }
    val libraryPreferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(LIBRARY_PREFERENCES, Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()
    val activity = context.findActivity()
    /**
     * Bumped once for each controller release this composition survives, so the remember below
     * re-runs and re-attaches to a live controller instead of staying bound to a released one.
     */
    var controllerReleaseGeneration by remember { mutableIntStateOf(0) }
    /**
     * The process's single playback owner. Remembered so a recreated composition reattaches to
     * the same player — position, track selection, and the software-decoding approval the
     * controller holds never reload — and released here only when the playback service is not
     * holding playback past the activity's lifetime.
     *
     * One release can arrive while this composition still lives: the notification's Stop runs
     * while the activity is stopped, not destroyed, so the composition survives it still
     * attached to the released controller — a frozen player screen, since every call on a
     * released player is a silent no-op. The controller's release flag is observable for
     * exactly that case: it bumps the key below, the composition acquires a fresh controller,
     * and the library takes over from the screen that can no longer play.
     */
    val controller = remember(context.applicationContext, controllerReleaseGeneration) {
        PlaybackController.get(context.applicationContext)
    }
    LaunchedEffect(controller, controller.isReleased, controller.isActivityStarted) {
        // Only when the app's window is visible: re-attaching while it is not would build a
        // player and a media session for nobody, and Stop's promise is that the session and
        // the service are gone. A release the app never returns from leaves the released
        // controller to the composition's own disposal instead.
        if (controller.isReleased && controller.isActivityStarted) controllerReleaseGeneration += 1
    }
    val settings = remember(context.applicationContext) {
        PlaybackSettings(context.applicationContext)
    }
    /**
     * The process's single update controller, so a configuration change or the installer's
     * permission round trip reattaches to the same check, download, and verified file.
     */
    val updateController = remember(context.applicationContext) {
        AppUpdateController.get(context.applicationContext)
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showUpdatesOnEntry by rememberSaveable { mutableStateOf(false) }
    var resolvedShareToken by remember { mutableIntStateOf(-1) }
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    var subtitleFolderUriString by remember {
        mutableStateOf(subtitlePreferences.getString(SUBTITLE_FOLDER_URI_KEY, null))
    }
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
    var deletionInProgress by remember { mutableStateOf(false) }
    var deletionApproval by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var deletionMessage by remember { mutableStateOf<String?>(null) }
    val deleteApprovalLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val approval = deletionApproval ?: return@rememberLauncherForActivityResult
        if (result.data?.hasExtra(
                ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION,
            ) == true
        ) {
            approval.completeExceptionally(IllegalStateException("Could not request deletion"))
        } else {
            approval.complete(result.resultCode == Activity.RESULT_OK)
        }
    }

    fun deleteVideos(videos: List<LibraryVideo>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            deletionInProgress || !hasVideoAccess || videos.isEmpty()
        ) return
        val uris = videos.map { it.deletionUri }.distinct()
        deletionInProgress = true
        deletionMessage = null
        scope.launch {
            try {
                val result = deleteLibraryVideos(context.contentResolver, uris) { request ->
                    val approval = CompletableDeferred<Boolean>()
                    deletionApproval = approval
                    deleteApprovalLauncher.launch(request)
                    approval.await()
                }
                deletionMessage = result.message
                libraryRefreshVersion += 1
            } finally {
                deletionApproval = null
                deletionInProgress = false
            }
        }
    }
    var currentLibraryFolderPath by remember {
        mutableStateOf(libraryPreferences.getString(LAST_LIBRARY_FOLDER_PATH_KEY, "").orEmpty())
    }
    /**
     * The orientation the player is manually locked to. The library is always portrait; the
     * player keeps whichever orientation the user last chose, and turning the device never
     * changes it because the requested orientation is sensor-free. Saveable so an activity
     * destroyed after a background or PiP handoff still restores the lock the user chose.
     */
    var playerOrientationName by rememberSaveable { mutableStateOf(PlayerOrientation.PORTRAIT.name) }
    val playerOrientation = remember(playerOrientationName) { PlayerOrientation.valueOf(playerOrientationName) }

    LaunchedEffect(settings.miniPlayerEnabled, settings.backgroundPlaybackEnabled) {
        controller.setSettings(settings.miniPlayerEnabled, settings.backgroundPlaybackEnabled)
    }
    DisposableEffect(activity, controller.selectedUriString, playerOrientation) {
        activity?.requestedOrientation = if (controller.selectedUriString == null) {
            PlayerOrientation.PORTRAIT.requestedOrientation
        } else {
            playerOrientation.requestedOrientation
        }
        onDispose {}
    }
    DisposableEffect(controller, activity) {
        onDispose {
            // The composition is leaving with the activity. Only the playback service may keep
            // the controller alive past that — while background audio runs — and a configuration
            // change recreates the activity and reattaches the new composition to the same
            // controller, so a rotation, dark-mode, or locale change survives without reloading
            // the video. Everything else — finishing, or the task being torn down — releases.
            val activityIsRecreating = activity?.isChangingConfigurations == true
            if (!controller.heldForBackgroundPlayback && !activityIsRecreating) {
                controller.release()
                // An in-flight update download belongs to this activity's lifetime; the user
                // prompts it again from the settings when they come back.
                updateController.cancelDownload()
            }
        }
    }
    /**
     * The pause-on-foreground-loss rule runs on ON_STOP rather than ON_PAUSE because ON_PAUSE is
     * exactly what entering picture-in-picture sends: the PiP callback lands first, so the check
     * the controller makes already knows the activity is the visible PiP window. The live mode is
     * read here, at stop time, because dismissing the PiP window un-pins the task without letting
     * the callback matter: the controller must see the mode the activity is in now, not the mode
     * a callback happened to record.
     */
    DisposableEffect(lifecycleOwner, controller, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> controller.handleForegroundLoss(
                    inPictureInPicture = activity?.isInPictureInPictureMode == true,
                )
                Lifecycle.Event.ON_START -> {
                    controller.handleActivityStarted()
                    updateController.handleActivityStarted()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun selectVideo(uriString: String, displayName: String?) {
        libraryMessage = null
        controller.selectVideo(uriString, displayName, subtitleFolderUriString)
    }

    fun selectLibraryFolder(path: String) {
        currentLibraryFolderPath = path
        libraryPreferences.edit().putString(LAST_LIBRARY_FOLDER_PATH_KEY, path).apply()
    }

    fun leavePlayer() {
        controller.closePlayback()
    }

    /**
     * A video that plays to its end while the app is the picture-in-picture window leaves a dead
     * mini player on screen: nothing is playing, and the window's controls cannot act on it.
     * Sending the task to the back dismisses the PiP window without destroying the activity, so
     * the controller and the ended video's state survive the next open. Only the mini player's
     * own window is dismissed — an ended video in the foreground player stays where the user left
     * it.
     */
    LaunchedEffect(controller.videoEnded, isInPictureInPicture) {
        if (controller.videoEnded && isInPictureInPicture) {
            activity?.moveTaskToBack(true)
        }
    }

    val openVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            selectVideo(uri.toString(), context.displayName(uri))
        }
    }
    val requestVideoAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        libraryRefreshVersion += 1
    }
    val pickExternalSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            val subtitle = ExternalSubtitle(uri.toString(), context.displayName(uri).orEmpty())
            controller.updateTrackPreferences { preferences ->
                preferences.copy(
                    subtitleTrackKey = EXTERNAL_SUBTITLE_TRACK_KEY,
                    subtitlesDisabled = false,
                    externalSubtitleUri = subtitle.uriString,
                    externalSubtitleName = subtitle.displayName,
                )
            }
            controller.reloadWithExternalSubtitle(
                subtitle = subtitle,
                startPositionMs = controller.player.currentPosition,
            )
        }
    }
    val chooseSubtitleFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.persistReadPermission(uri)
            val uriString = uri.toString()
            subtitlePreferences.edit().putString(SUBTITLE_FOLDER_URI_KEY, uriString).apply()
            subtitleFolderUriString = uriString
            val currentPositionMs = controller.player.currentPosition
            val currentVideoName = controller.selectedName
            scope.launch {
                val matchedSubtitle = withContext(Dispatchers.IO) {
                    context.findMatchingSubtitle(uriString, currentVideoName)
                }
                if (matchedSubtitle != null && controller.selectedName == currentVideoName) {
                    controller.reloadWithExternalSubtitle(matchedSubtitle, currentPositionMs)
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
        resolvedShareToken = pendingShareToken
    }
    LaunchedEffect(controller.selectedUriString) {
        if (controller.selectedUriString == null) onSystemBarsVisible(true)
    }
    // Open surfaces handle Back first. Any library folder leaves Back to Android.
    BackHandler(enabled = showSettings || controller.selectedUriString != null) {
        if (showSettings) {
            showUpdatesOnEntry = false
            showSettings = false
        } else {
            leavePlayer()
        }
    }

    /**
     * The screen the app is in derives from the settings sheet and the controller's selection, so
     * a tap on a row, a handoff, or closing playback flips it in the same frame the user acts.
     */
    val targetScreen = when {
        showSettings -> AppScreen.SETTINGS
        controller.selectedUriString != null -> AppScreen.PLAYER
        else -> AppScreen.LIBRARY
    }
    val isLibraryInForeground = targetScreen == AppScreen.LIBRARY &&
        lifecycleState == Lifecycle.State.RESUMED
    LaunchedEffect(isLibraryInForeground, libraryRefreshVersion) {
        if (!isLibraryInForeground) return@LaunchedEffect

        val canReadVideos =
            context.checkSelfPermission(videoLibraryPermission()) == PackageManager.PERMISSION_GRANTED
        hasVideoAccess = canReadVideos

        isLibraryLoading = canReadVideos && libraryVideos.isEmpty()
        val savedProgress = progressRepository.all()
        mostRecentProgress = savedProgress.firstOrNull()
        libraryVideos = if (canReadVideos) {
            try {
                context.libraryVideos(savedProgress)
            } catch (_: SecurityException) {
                // Access can change between the permission check and the MediaStore query.
                hasVideoAccess = false
                emptyList()
            }
        } else {
            emptyList()
        }
        if (hasVideoAccess && currentLibraryFolderPath.isNotEmpty() && libraryVideos.none { video ->
                video.relativePath == currentLibraryFolderPath || video.relativePath.startsWith("$currentLibraryFolderPath/")
            }
        ) {
            selectLibraryFolder("")
        }
        isLibraryLoading = false
    }
    val launchUpdateVersion = updateController.launchUpdateVersion
    LaunchedEffect(showSettings, launchUpdateVersion) {
        if (showSettings && launchUpdateVersion != null) updateController.dismissLaunchUpdate()
    }
    if (launchUpdateVersion != null &&
        targetScreen == AppScreen.LIBRARY &&
        resolvedShareToken == pendingShareToken &&
        lifecycleState == Lifecycle.State.RESUMED &&
        !isInPictureInPicture
    ) {
        AlertDialog(
            onDismissRequest = updateController::dismissLaunchUpdate,
            title = { Text("Update available") },
            text = { Text("Butter Player $launchUpdateVersion is available.") },
            confirmButton = {
                TextButton(onClick = {
                    updateController.dismissLaunchUpdate()
                    showUpdatesOnEntry = true
                    showSettings = true
                }) { Text("Open Updates") }
            },
            dismissButton = {
                TextButton(onClick = updateController::dismissLaunchUpdate) { Text("Later") }
            },
        )
    }

    /**
     * The handoff between the library and the player is a short crossfade that only the library
     * layer carries. The player layer is never alpha-animated — fading the video surface together
     * with its controls is what flickers — so it composes the moment the user asks for a video,
     * starts decoding without waiting for the fade, and stays composed under the library that
     * fades back in, which keeps the last frame visible through the close. When the fade lands
     * the played-out layer leaves composition and disposes, so no second playback or decoder is
     * ever composed for the motion.
     */
    val libraryLayerAlpha = remember { Animatable(if (targetScreen == AppScreen.PLAYER) 0f else 1f) }
    LaunchedEffect(targetScreen) {
        libraryLayerAlpha.animateTo(
            targetValue = if (targetScreen == AppScreen.PLAYER) 0f else 1f,
            animationSpec = tween(durationMillis = SCREEN_TRANSITION_MS),
        )
    }
    val libraryLayerModifier = if (libraryLayerAlpha.value < 1f) {
        Modifier.fillMaxSize().alpha(libraryLayerAlpha.value)
    } else {
        Modifier.fillMaxSize()
    }
    val isPlayerLayerComposed = targetScreen == AppScreen.PLAYER || libraryLayerAlpha.value < 1f
    val isLibraryLayerComposed = targetScreen != AppScreen.PLAYER || libraryLayerAlpha.value > 0f
    /**
     * Holds the library's search query, sort choice, and list scroll across every visit to the
     * player and back: the layer leaves composition while playback runs, so its saveable state is
     * kept here and restored exactly — including a scroll position whose row no longer exists,
     * which the list clamps to the rows that do.
     */
    val libraryStateHolder = rememberSaveableStateHolder()

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isPlayerLayerComposed) {
                PlayerScreen(
                    player = controller.player,
                    fileName = controller.selectedName.orEmpty(),
                    playbackError = controller.playbackError,
                    softwareDecodingActive = controller.softwareDecodingActive,
                    softwarePlaybackOffer = controller.softwarePlaybackOffer,
                    onPlayOnceWithSoftwareDecoding = controller::playOnceWithSoftwareDecoding,
                    onDismissSoftwarePlayback = controller::dismissSoftwarePlayback,
                    tracksVersion = controller.tracksVersion,
                    onSystemBarsVisible = onSystemBarsVisible,
                    onOpenLibrary = ::leavePlayer,
                    playerOrientation = playerOrientation,
                    onRotateTo = { target -> playerOrientationName = target.name },
                    resumeStartOverRequestId = controller.resumeStartOverRequestId,
                    onStartOver = controller::startOver,
                    externalSubtitleName = controller.externalSubtitleName,
                    hasSubtitleFolder = subtitleFolderUriString != null,
                    onPickExternalSubtitle = { pickExternalSubtitle.launch(ACCEPTED_SUBTITLE_MIME_TYPES) },
                    onChooseSubtitleFolder = { chooseSubtitleFolder.launch(null) },
                    onClearExternalSubtitle = {
                        if (controller.externalSubtitleName != null) {
                            controller.updateTrackPreferences { preferences ->
                                preferences.copy(
                                    subtitleTrackKey = null,
                                    subtitlesDisabled = false,
                                    externalSubtitleUri = null,
                                    externalSubtitleName = null,
                                )
                            }
                            controller.reloadWithExternalSubtitle(null, controller.player.currentPosition)
                        }
                    },
                    onTrackSelected = { trackType, trackKey ->
                        controller.updateTrackPreferences { preferences ->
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
                        controller.updateTrackPreferences { preferences ->
                            preferences.copy(subtitleTrackKey = null, subtitlesDisabled = true)
                        }
                    },
                    isInPictureInPicture = isInPictureInPicture,
                    isPlayerActive = targetScreen == AppScreen.PLAYER,
                )
            }

            if (isLibraryLayerComposed) {
                Box(modifier = libraryLayerModifier) {
                    libraryStateHolder.SaveableStateProvider(LIBRARY_LAYER_SAVEABLE_KEY) {
                        when {
                            showSettings -> SettingsScreen(
                                showUpdatesOnEntry = showUpdatesOnEntry,
                                onUpdatesShown = { showUpdatesOnEntry = false },
                                miniPlayerEnabled = settings.miniPlayerEnabled,
                                backgroundPlaybackEnabled = settings.backgroundPlaybackEnabled,
                                onMiniPlayerEnabledChange = settings::updateMiniPlayerEnabled,
                                onBackgroundPlaybackEnabledChange = settings::updateBackgroundPlaybackEnabled,
                                updateState = updateController.state,
                                canOpenReleasesPage = updateController.canOpenReleasesPage,
                                onCheckForUpdates = updateController::checkForUpdates,
                                onDownloadUpdate = updateController::downloadUpdate,
                                onCancelDownload = updateController::cancelDownload,
                                onInstallUpdate = updateController::installUpdate,
                                onOpenReleasesPage = updateController::openReleasesPage,
                            )

                            else -> LibraryScreen(
                                isLibraryActive = targetScreen == AppScreen.LIBRARY,
                                videos = libraryVideos,
                                mostRecent = mostRecentProgress,
                                isLoading = isLibraryLoading,
                                hasVideoAccess = hasVideoAccess,
                                currentFolderPath = currentLibraryFolderPath,
                                message = libraryMessage,
                                deletionMessage = deletionMessage,
                                deletionInProgress = deletionInProgress,
                                onDeleteVideos = ::deleteVideos,
                                onRequestVideoAccess = { requestVideoAccess.launch(videoLibraryPermission()) },
                                onRefresh = {
                                    libraryMessage = null
                                    deletionMessage = null
                                    libraryRefreshVersion += 1
                                },
                                onOpenVideo = { openVideo.launch(ACCEPTED_VIDEO_MIME_TYPES) },
                                onOpenSettings = { showSettings = true },
                                onOpenFolder = ::selectLibraryFolder,
                                onSelectVideo = { uriString, displayName -> selectVideo(uriString, displayName) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Context.persistReadPermission(uri: Uri) {
    runCatching {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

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
                extension in SUBTITLE_MIME_TYPES_LOOKUP &&
                    name.substringBeforeLast('.', missingDelimiterValue = name).equals(videoStem, ignoreCase = true)
            }
            ?.let { file ->
                ExternalSubtitle(file.uri.toString(), file.name.orEmpty())
            }
    }.getOrNull()
}

private val SUBTITLE_MIME_TYPES_LOOKUP = setOf("srt", "vtt", "ass", "ssa")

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
