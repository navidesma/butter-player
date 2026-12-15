package ir.navid.butterplayer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.util.Rational
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
private const val MINIMUM_RESUME_POSITION_MS = 10_000L
private const val RESUME_END_MARGIN_MS = 10_000L
private const val RESUME_DURATION_TOLERANCE_MS = 5_000L

/**
 * A video's selected external subtitle file, kept next to the media item it belongs to so a
 * reload — picking a subtitle, clearing one — rebuilds the [MediaItem] with it attached.
 */
internal data class ExternalSubtitle(
    val uriString: String,
    val displayName: String,
)

private fun TrackPreferences.externalSubtitle(): ExternalSubtitle? =
    externalSubtitleUri?.let { uriString ->
        ExternalSubtitle(uriString, externalSubtitleName.orEmpty())
    }

private fun TrackPreferences.hasSubtitleChoice(): Boolean =
    subtitlesDisabled || subtitleTrackKey != null

/**
 * The process-scoped owner of playback: the [ExoPlayer], the [MediaSession], and every piece of
 * playback state that has to survive the activity going away — the selected file, the
 * one-session software-decoding approval, the saved-position resume bookkeeping.
 *
 * The composition reads and drives the controller instead of holding this state itself, so
 * leaving the picture-in-picture window with background playback enabled destroys the activity
 * while playback, position, track selection, and the decoder approval all carry on: the player
 * this class owns was never tied to the activity in the first place.
 *
 * Background audio is the audio-only half: the video track is disabled while the video is not
 * visible, which releases the video decoder — and restored from the saved parameters on return,
 * without ever reloading the media item.
 *
 * Media3 marks the renderers factory, the seek parameters, and the analytics callback type as an
 * unstable API surface, so the opt-in covers this class.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class PlaybackController private constructor(private val appContext: Context) {

    private val progressRepository = PlaybackProgressRepository(appContext)
    private val trackPreferencesRepository = TrackPreferencesRepository(appContext)
    private val diagnostics = PlaybackDiagnostics()
    private val sessionPlaybackBlocker = SessionPlaybackBlocker()
    private val decoderPolicy = VideoDecoderPolicy()
    private val videoDecoderSelector = VideoDecoderSelector(decoderPolicy)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val player: ExoPlayer = buildExoPlayer(appContext, videoDecoderSelector)
    val mediaSession: MediaSession = MediaSession.Builder(
        appContext,
        buildSessionPlayer(player, sessionPlaybackBlocker),
    ).setSessionActivity(mainActivityPendingIntent()).build()

    /**
     * The observable playback state. Compose reads these directly — the fields are snapshot
     * state, so the player screen recomposes exactly when they change, wherever they change.
     */
    var selectedUriString: String? by mutableStateOf(null)
        private set
    var selectedName: String? by mutableStateOf(null)
        private set
    var externalSubtitleName: String? by mutableStateOf(null)
        private set
    var playbackError: String? by mutableStateOf(null)
        private set
    var softwarePlaybackOffer: SoftwarePlaybackOffer? by mutableStateOf(null)
        private set
    var softwareVideoDecoderName: String? by mutableStateOf(null)
        private set
    var tracksVersion by mutableIntStateOf(0)
        private set
    var resumeStartOverRequestId by mutableIntStateOf(0)
        private set
    /** True while an approved software decoder is decoding video, for the on-screen badge. */
    val softwareDecodingActive: Boolean get() = softwareVideoDecoderName != null

    private var externalSubtitle: ExternalSubtitle? = null
    private var currentTrackPreferences: TrackPreferences? = null
    private var decodingMode: VideoDecodingMode = VideoDecodingMode.HardwareOnly
    private var softwareBadgeRestoreName: String? = null
    private var mediaRequestId: Int = 0
    private var videoSelectionRequestId: Int = 0
    private var requestedStartPositionMs: Long = 0L
    private var shouldResumeSavedPosition: Boolean = true
    private var resumeCheckedRequestId: Int = -1

    /**
     * The media request whose saved-position decision is still in flight, or -1 when none is.
     * Progress saves are blocked while the current request's decision has not run yet or is still
     * in flight: the decision's Room read is async, and a save launched in that window would
     * commit the fresh load's position 0 before the read lands, clobbering the very row the
     * resume is about to seek back to — which showed up as a half-watched video restarting at 0.
     */
    @Volatile
    private var pendingResumeRequestId: Int = -1
    private var appliedTrackPreferencesRequestId: Int = -1
    private var currentTrackSelectionParameters: TrackSelectionParameters? = null

    /**
     * Whether the app's window is the picture-in-picture window. Set by the activity; foreground
     * loss must not pause playback while the activity is the visible PiP window.
     */
    var isInPictureInPicture: Boolean = false

    /** The settings the activity pushed in; the controller reads its own defaults until then. */
    var miniPlayerEnabled: Boolean = PlaybackSettings(appContext).miniPlayerEnabled
        private set
    var backgroundPlaybackEnabled: Boolean = PlaybackSettings(appContext).backgroundPlaybackEnabled
        private set

    /**
     * True while the controller's lifetime belongs to the playback service instead of the
     * composition: the activity is gone but audio keeps running, so the composition's disposal
     * must not release the player.
     */
    var heldForBackgroundPlayback: Boolean = false
        private set

    /**
     * True while the activity is started — visible, including as the picture-in-picture window.
     * The session's system commands and the media-notification toggle read this to keep an
     * invisible app from starting audio when background playback is off: nothing would hold the
     * process in the foreground for it.
     */
    var isActivityStarted by mutableStateOf(true)
        private set

    /**
     * True while the current media has played to its end. The activity watches this to leave
     * picture-in-picture when the video finishes there instead of leaving a dead mini-player
     * window on screen; a new load clears it through the state listener.
     */
    var videoEnded by mutableStateOf(false)
        private set

    /** True while the video track is disabled because only the audio is being played. */
    private var audioOnlyBackgroundMode: Boolean = false
    /**
     * True once the audio handed to the background reached the end of its file: nothing is playing
     * and nothing is about to, so the playback service has nothing to hold the process for. A
     * later replay — a media button, a notification still showing Play — clears it again.
     */
    private var backgroundAudioEnded: Boolean = false
    private var playbackServiceRunning: Boolean = false
    /**
     * True after [release]: teardown can reach the controller twice — the playback service's own
     * stop and the composition's disposal — and must not double-release the session. Observable
     * because a release can outrun the composition that owns it: the notification's Stop runs
     * while the activity hosting that composition is stopped, not destroyed, so the surviving
     * composition must see the release and re-attach to a fresh controller instead of driving
     * one whose player and session are gone — every call on a released ExoPlayer is a silent
     * no-op, which would otherwise leave a black screen no later selection can revive.
     */
    var isReleased by mutableStateOf(false)
        private set

    /**
     * Whether the activity should enter picture-in-picture on the user leaving it: the feature is
     * on and available, a video is playing, and playback is not stopped on a decoding offer or
     * error a small window cannot act on.
     */
    fun shouldEnterPictureInPicture(): Boolean = shouldEnterPictureInPicture(
        miniPlayerEnabled = miniPlayerEnabled,
        hasPictureInPictureFeature = appContext.packageManager
            .hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
        selectedUriString = selectedUriString,
        isPlaying = player.isPlaying,
        softwarePlaybackOffer = softwarePlaybackOffer,
        playbackError = playbackError,
    )

    /** The aspect ratio for the PiP window of the video currently playing, if one is known. */
    fun pictureInPictureAspectRatio(): Rational? {
        val size: VideoSize = player.videoSize
        return pipAspectRatio(size.width, size.height)
    }

    /**
     * The activity stops while the app loses the foreground: keep playing inside PiP, keep the
     * audio going when background playback is on and the video is no longer visible, or pause —
     * the app's only behavior before these settings existed.
     *
     * [inPictureInPicture] is the activity's *live* windowing mode, not the latched callback flag:
     * dismissing the PiP window (its X, or dragging it away) un-pins the task and stops the
     * activity without destroying it and without the dismissal hook in [onDestroy] ever running,
     * so reading the live mode is the only way that path pauses at all. A latched false that
     * predates an ON_STOP would pause the mini player the user is still watching.
     */
    fun handleForegroundLoss(inPictureInPicture: Boolean) {
        isActivityStarted = false
        if (inPictureInPicture) return
        if (backgroundPlaybackEnabled && selectedUriString != null && player.isPlaying) {
            enterBackgroundAudioOnly()
        } else {
            player.pause()
        }
        refreshPlaybackService()
    }

    /** The activity starts again; the video is visible once more, so video decoding resumes. */
    fun handleActivityStarted() {
        isActivityStarted = true
        heldForBackgroundPlayback = false
        backgroundAudioEnded = false
        // The app's own window holds the process again, so the playback service — and the media
        // notification it posts — has nothing to keep alive. Stopping it here is what keeps a
        // returned-to app from leaving a foreground service and a notification up while the user
        // watches the video in the app.
        if (!isInPictureInPicture) stopPlaybackService()
        if (!audioOnlyBackgroundMode) return
        audioOnlyBackgroundMode = false
        currentTrackSelectionParameters?.let { parameters -> player.trackSelectionParameters = parameters }
        currentTrackSelectionParameters = null
    }

    /**
     * The activity left picture-in-picture back to its own fullscreen window. The video is visible
     * again, so the service that pre-positioned itself for a possible dismissal goes idle; a
     * [handleActivityStarted] does not necessarily arrive on an expand, because the activity
     * stays started while it is the mini window.
     */
    fun handlePictureInPictureExpanded() {
        refreshPlaybackService()
    }

    /**
     * The user is leaving the activity on their own — Home, Recents, or a gesture — while the app
     * is still in the foreground, which is the last moment a foreground-service start is
     * guaranteed permitted: dismissing the picture-in-picture window removes the task, and a
     * start from that state is refused on Android 12 and later. So when the settings let audio
     * continue after the leave, the service is already in place and the foreground-loss path that
     * follows finds it running.
     */
    fun prepareForUserLeave() {
        if (backgroundPlaybackEnabled && selectedUriString != null && player.isPlaying) {
            startPlaybackService()
        }
    }

    /**
     * The activity finished while it was the picture-in-picture window, which is the user
     * dismissing the small window. With background playback on, the running video hands itself to
     * the audio service — [enterBackgroundAudioOnly] releases the video decoder on the way — and
     * everything else stops under the composition's disposal. The activity calls this before its
     * composition is disposed so the service's hold is in place first.
     */
    fun handlePictureInPictureDismissed() {
        isInPictureInPicture = false
        if (
            shouldContinueAudioAfterPictureInPictureDismissal(
                backgroundPlaybackEnabled = backgroundPlaybackEnabled,
                selectedUriString = selectedUriString,
                isPlaying = player.isPlaying,
            )
        ) {
            enterBackgroundAudioOnly()
        }
    }

    /**
     * Whether the playback service must survive the app's task being removed. Closing the PiP
     * window and swiping the task away from recents are the same event from the service's point
     * of view, and the activity's own foreground-loss handling may not have run yet, so this
     * rule reads the outcome the settings describe rather than a flag one path sets.
     */
    fun shouldSurviveTaskRemoval(): Boolean {
        if (isInPictureInPicture) return true
        if (backgroundPlaybackEnabled && selectedUriString != null && player.isPlaying) return true
        stopPlaybackAndRelease()
        return false
    }

    /** Toggled from the media notification: no decoding offer or error can be pending while it. */
    fun togglePlayPauseFromNotification() {
        if (softwarePlaybackOffer != null || playbackError != null) return
        if (!isActivityStarted && !backgroundPlaybackEnabled) return
        if (player.isPlaying) player.pause() else player.play()
    }

    /** Stops playback the user ended from the notification, then releases everything. */
    fun stopPlaybackAndRelease() {
        saveProgress()
        player.pause()
        release()
    }

    fun startOver() {
        player.seekTo(0L)
        player.play()
    }

    /**
     * Leaves the player for the library: progress saved, playback paused, the one-session
     * software approval cleared, and no media item left behind for the playback service.
     */
    fun closePlayback() {
        saveProgress()
        player.pause()
        resetVideoDecoding()
        exitBackgroundAudioOnly()
        backgroundAudioEnded = false
        selectedUriString = null
        selectedName = null
        externalSubtitle = null
        externalSubtitleName = null
        refreshPlaybackService()
    }

    fun selectVideo(uriString: String, displayName: String?, subtitleFolderUriString: String?) {
        saveProgress()
        val requestId = videoSelectionRequestId + 1
        videoSelectionRequestId = requestId
        resetVideoDecoding()
        playbackError = null
        selectedUriString = uriString
        selectedName = displayName
        externalSubtitle = null
        currentTrackPreferences = null
        requestedStartPositionMs = 0L
        shouldResumeSavedPosition = true
        scope.launch {
            val savedTrackPreferences = trackPreferencesRepository.find(uriString)
            val matchedSubtitle = withContext(Dispatchers.IO) {
                appContext.findMatchingSubtitle(subtitleFolderUriString, displayName)
            }
            if (requestId == videoSelectionRequestId && selectedUriString == uriString) {
                currentTrackPreferences = savedTrackPreferences
                val subtitle = savedTrackPreferences?.externalSubtitle() ?: matchedSubtitle
                externalSubtitle = subtitle
                externalSubtitleName = subtitle?.displayName
                applyMediaLoad()
            }
        }
    }

    /** Reloads the same file with a different external subtitle, keeping the current position. */
    fun reloadWithExternalSubtitle(subtitle: ExternalSubtitle?, startPositionMs: Long) {
        externalSubtitle = subtitle
        externalSubtitleName = subtitle?.displayName
        requestedStartPositionMs = startPositionMs.coerceAtLeast(0L)
        shouldResumeSavedPosition = false
        applyMediaLoad()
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
        applyMediaLoad()
    }

    fun dismissSoftwarePlayback() {
        if (softwarePlaybackOffer == null) return
        softwarePlaybackOffer = null
        playbackError = UNSUPPORTED_HARDWARE_VIDEO_MESSAGE
    }

    /** Marks the service the controller stopped from its own side, so it can be started again. */
    fun markPlaybackServiceStopped() {
        playbackServiceRunning = false
    }

    /** Releases the player, the session, and the controller itself; nothing plays after this. */
    fun release() {
        if (isReleased) return
        isReleased = true
        audioOnlyBackgroundMode = false
        backgroundAudioEnded = false
        heldForBackgroundPlayback = false
        stopPlaybackService()
        mediaSession.release()
        player.release()
        scope.cancel()
        clearInstance(this)
    }

    private fun applyMediaLoad() {
        val uriString = selectedUriString ?: return
        mediaRequestId += 1
        playbackError = null
        softwarePlaybackOffer = null
        softwareVideoDecoderName = null
        softwareBadgeRestoreName = null
        resumeCheckedRequestId = -1
        pendingResumeRequestId = -1
        appliedTrackPreferencesRequestId = -1
        player.pause()
        player.setMediaItem(
            Uri.parse(uriString).mediaItemWithExternalSubtitle(externalSubtitle, selectedName),
            requestedStartPositionMs,
        )
        player.prepare()
        refreshPlaybackService()
    }

    /**
     * Stops everything, including audio, after hardware or approved software video decoding
     * failed, then either offers a one-session software retry or shows the final error.
     */
    private fun handleVideoDecodingFailure(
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
        saveProgress()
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
                    playbackError = if (hardwareMessage == UNSUPPORTED_HARDWARE_VIDEO_MESSAGE) {
                        NO_VIDEO_DECODER_MESSAGE
                    } else {
                        hardwareMessage
                    }
                } else {
                    softwarePlaybackOffer = offer
                }
            }

            is VideoDecodingMode.SoftwareApproved -> playbackError = softwareMessage
        }
    }

    private fun resetVideoDecoding() {
        decodingMode = VideoDecodingMode.HardwareOnly
        decoderPolicy.allowsSoftwareVideoDecoding = false
        softwarePlaybackOffer = null
        softwareVideoDecoderName = null
        softwareBadgeRestoreName = null
    }

    private fun enterBackgroundAudioOnly() {
        if (audioOnlyBackgroundMode) return
        audioOnlyBackgroundMode = true
        backgroundAudioEnded = false
        heldForBackgroundPlayback = true
        currentTrackSelectionParameters = player.trackSelectionParameters
        // Disabling the video track disables its renderer, which releases the video decoder while
        // the audio keeps playing. The saved parameters restore it on return without a reload.
        player.trackSelectionParameters = currentTrackSelectionParameters!!
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, /* disabled = */ true)
            .build()
    }

    private fun exitBackgroundAudioOnly() {
        if (!audioOnlyBackgroundMode) return
        audioOnlyBackgroundMode = false
        currentTrackSelectionParameters?.let { parameters -> player.trackSelectionParameters = parameters }
        currentTrackSelectionParameters = null
    }

    /**
     * Whether the playback service must be running right now: only while audio is actually playing
     * (or the audio-only handoff is live, so a notification pause can resume) without the app's
     * own window to hold the process. The visible activity already keeps the process alive, so a
     * running service there would only be a foreground promotion and a media notification nobody
     * asked for; a paused video left in the background needs nothing either. The picture-in-picture
     * window is the exception: dismissing it decides the audio handoff from a state whose task is
     * already gone, so the service must be in place before that moment — see [prepareForUserLeave].
     */
    private fun playbackServiceRequired(): Boolean =
        backgroundPlaybackEnabled &&
            selectedUriString != null &&
            (!isActivityStarted || isInPictureInPicture) &&
            (player.isPlaying || audioOnlyBackgroundMode) &&
            !backgroundAudioEnded

    private fun refreshPlaybackService() {
        if (playbackServiceRequired() == playbackServiceRunning) return
        if (playbackServiceRequired()) startPlaybackService() else stopPlaybackService()
    }

    private fun startPlaybackService() {
        if (playbackServiceRunning) return
        // A refused start must not latch the running flag, or every later transition would believe
        // the service is in place and never try again. A failure is logged rather than swallowed
        // silently: the symptom of a refused start is background audio that dies on the first
        // memory pressure, which is otherwise invisible.
        playbackServiceRunning = runCatching {
            appContext.startForegroundService(Intent(appContext, PlaybackService::class.java))
        }.isSuccess
        if (!playbackServiceRunning) {
            Log.w("ButterPlayerPlayback", "The playback service could not be started.")
        }
    }

    private fun stopPlaybackService() {
        if (!playbackServiceRunning) return
        playbackServiceRunning = false
        runCatching { appContext.stopService(Intent(appContext, PlaybackService::class.java)) }
    }

    private fun mainActivityPendingIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java)
        return PendingIntent.getActivity(
            appContext,
            /* requestCode = */ 0,
            intent,
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun saveProgress() {
        val uriString = selectedUriString
        val durationMs = player.duration
        val currentMediaUriString = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (
            uriString == null ||
            currentMediaUriString != uriString ||
            durationMs <= 0L ||
            resumeCheckedRequestId != mediaRequestId ||  // this load's resume decision hasn't run
            pendingResumeRequestId == mediaRequestId     // ...or is still in flight
        ) {
            return
        }

        scope.launch {
            progressRepository.save(
                PlaybackProgress(
                    uri = uriString,
                    displayName = selectedName.orEmpty(),
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = durationMs,
                    lastPlayedAtEpochMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Resumes a freshly ready media item from its saved position, exactly once per media load.
     * Called from [onPlaybackStateChanged], which the old composition-side effect keyed off —
     * the per-requestId guard is what keeps replays and subtitle reloads from re-seeking.
     */
    private fun evaluateResume() {
        val uriString = selectedUriString ?: return
        val requestId = mediaRequestId
        val currentMediaUriString = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (
            playbackError != null ||
            softwarePlaybackOffer != null ||
            player.playbackState != Player.STATE_READY ||
            currentMediaUriString != uriString ||
            resumeCheckedRequestId == requestId
        ) {
            return
        }

        resumeCheckedRequestId = requestId
        pendingResumeRequestId = requestId
        scope.launch {
            val progress = if (shouldResumeSavedPosition) progressRepository.find(uriString) else null
            if (requestId == mediaRequestId) {
                if (progress?.isResumableFor(player.duration) == true) {
                    player.seekTo(progress.positionMs)
                    resumeStartOverRequestId += 1
                }
                player.play()
            }
            // A superseded load never clears a newer request's in-flight flag; a fresh load's own
            // flag is reset in applyMediaLoad.
            if (pendingResumeRequestId == requestId) pendingResumeRequestId = -1
        }
    }

    private val playerListener = object : Player.Listener {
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

        override fun onTracksChanged(tracks: Tracks) {
            val unsupportedVideoFormat = if (audioOnlyBackgroundMode) null else {
                tracks.unsupportedVideoFormat { format ->
                    videoDecoderSelector.canTryBeyondAdvertisedLimits(appContext, format)
                }
            }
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
            videoEnded = playbackState == Player.STATE_ENDED
            if (playbackState == Player.STATE_ENDED) {
                if (audioOnlyBackgroundMode && !isActivityStarted && !isInPictureInPicture) {
                    // A clip that finished while only its audio was being played has nothing left
                    // to hold the foreground service for, so the service and its notification go
                    // now instead of staying up for finished content until the user returns. The
                    // mini player has its own end path: moving the task to back is what leads the
                    // service to the same decision through onTaskRemoved.
                    backgroundAudioEnded = true
                    refreshPlaybackService()
                }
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
            if (playbackState == Player.STATE_READY) evaluateResume()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                // A replay of a session whose background audio ended (a media button, system Play)
                // retires the retirement flag before anything re-evaluates the service.
                backgroundAudioEnded = false
            } else {
                saveProgress()
            }
            // Media-button or system-Play replays restart audio while the app is not in the
            // foreground, and that audio needs the service back — a start the active session
            // permits. In the foreground this is always a no-op.
            refreshPlaybackService()
        }
    }

    /**
     * Runs after the listeners above exist, so the player is wired to them from the moment the
     * controller is constructed.
     */
    init {
        player.addAnalyticsListener(diagnostics)
        player.addAnalyticsListener(
            SoftwareDecoderInitializedListener { name -> softwareVideoDecoderName = name },
        )
        player.addListener(playerListener)
        scope.launch {
            snapshotFlow {
                softwarePlaybackOffer != null ||
                    playbackError != null ||
                    // A system Play dispatched to an invisible activity — a media button, or the
                    // session controller a system UI holds — would start audio with no foreground
                    // service to hold the process, so it is gated just like the decoding offer.
                    (!isActivityStarted && !backgroundPlaybackEnabled && selectedUriString != null)
            }
                .distinctUntilChanged()
                .collect { blocked -> sessionPlaybackBlocker.isBlocked = blocked }
        }
        scope.launch {
            while (isActive) {
                delay(PROGRESS_SAVE_INTERVAL_MS)
                saveProgress()
            }
        }
    }

    /** The settings surface changed; the mini-player flag takes effect on the next entry attempt. */
    fun setSettings(miniPlayerEnabled: Boolean, backgroundPlaybackEnabled: Boolean) {
        this.miniPlayerEnabled = miniPlayerEnabled
        if (this.backgroundPlaybackEnabled != backgroundPlaybackEnabled) {
            this.backgroundPlaybackEnabled = backgroundPlaybackEnabled
            refreshPlaybackService()
        }
    }

    companion object {
        private var instance: PlaybackController? = null

        internal fun get(context: Context): PlaybackController =
            instance ?: synchronized(this) {
                instance ?: PlaybackController(context.applicationContext).also { instance = it }
            }

        internal fun getOrNull(): PlaybackController? = instance

        private fun clearInstance(controller: PlaybackController) {
            synchronized(this) { if (instance === controller) instance = null }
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
private fun buildExoPlayer(context: Context, videoDecoderSelector: VideoDecoderSelector): ExoPlayer =
    ExoPlayer.Builder(context)
        .setRenderersFactory(
            VideoDecoderFallbackRenderersFactory(context, videoDecoderSelector),
        )
        .build()
        .apply {
            setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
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

/**
 * Gate for the MediaSession's forwarding player. While blocked, system Play and Seek commands
 * must not restart playback, which would otherwise resume audio-only after a video decoding
 * failure while the in-app actions are disabled.
 */
private class SessionPlaybackBlocker {
    @Volatile
    var isBlocked: Boolean = false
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

private val SUBTITLE_MIME_TYPES = mapOf(
    "srt" to "application/x-subrip",
    "vtt" to "text/vtt",
    "ass" to "text/x-ssa",
    "ssa" to "text/x-ssa",
)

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
