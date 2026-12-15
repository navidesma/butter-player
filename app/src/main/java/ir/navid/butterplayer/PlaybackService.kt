package ir.navid.butterplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

private const val PLAYBACK_NOTIFICATION_ID = 1
private const val PLAYBACK_CHANNEL_ID = "playback"
private const val ACTION_PLAY_PAUSE = "ir.navid.butterplayer.action.PLAY_PAUSE"
private const val ACTION_STOP = "ir.navid.butterplayer.action.STOP"

/**
 * The foreground service that keeps audio playback alive after the app's window is gone: the
 * player and the media session stay with the [PlaybackController], and this service exists only
 * to hold the process in the foreground while nothing else does — with the media notification
 * that controls it.
 *
 * The controller starts it only when the app's window is gone or about to go: it is positioned in
 * [onUserLeaveHint][android.app.Activity.onUserLeaveHint], the last moment a foreground-service
 * start is guaranteed permitted, because a start from a dismissed picture-in-picture window is
 * refused on Android 12 and later. Coming back to the app stops it again — the visible activity
 * holds the process itself, so the service and its notification go idle instead of staying up
 * while the user watches in the app. [onTaskRemoved] is the one remaining decision point: the
 * task going away is also what closing the PiP window does, so whether playback outlives it is
 * the controller's call.
 *
 * Media3 marks the session's platform token as an unstable API surface, so the opt-in covers the
 * notification builder alone.
 */
internal class PlaybackService : Service() {

    private val controller: PlaybackController?
        get() = PlaybackController.getOrNull()

    private val notificationManager: NotificationManager
        get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            refreshNotification()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The play/pause action's title must follow the player, and a state transition alone
            // can carry it — the service may attach this listener in the middle of the audio
            // handoff, after an isPlaying change it will never see again, and a notification built
            // in that gap would keep a stale title until the next change.
            refreshNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createPlaybackChannel()
        controller?.player?.addListener(playerListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> controller?.togglePlayPauseFromNotification()

            ACTION_STOP -> {
                controller?.stopPlaybackAndRelease()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            else -> {
                val notification = buildNotification() ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForeground(PLAYBACK_NOTIFICATION_ID, notification)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (controller?.shouldSurviveTaskRemoval() != true) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        controller?.markPlaybackServiceStopped()
        controller?.player?.removeListener(playerListener)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun refreshNotification() {
        val notification = buildNotification() ?: return
        // Re-posting through startForeground rather than NotificationManager.notify: a
        // mediaPlayback foreground-service notification displays without the POST_NOTIFICATIONS
        // runtime permission, which the app never requests, while notify() would both be refused
        // on a device that has notifications disabled and trip that requirement in lint.
        startForeground(PLAYBACK_NOTIFICATION_ID, notification)
    }

    @OptIn(markerClass = [UnstableApi::class])
    private fun buildNotification(): Notification? {
        val controller = controller ?: return null
        val isPlaying = controller.player.isPlaying
        val title = controller.selectedName?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)

        val contentIntent = PendingIntent.getActivity(
            this,
            /* requestCode = */ 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
            getString(if (isPlaying) R.string.notification_pause else R.string.notification_play),
            PendingIntent.getService(
                this,
                /* requestCode = */ 1,
                Intent(this, PlaybackService::class.java).setAction(ACTION_PLAY_PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            getString(R.string.notification_stop),
            PendingIntent.getService(
                this,
                /* requestCode = */ 2,
                Intent(this, PlaybackService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()

        return Notification.Builder(this, PLAYBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_playback_notification)
            .setContentTitle(title)
            .setContentText(getString(R.string.app_name))
            .setContentIntent(contentIntent)
            .addAction(playPauseAction)
            .addAction(stopAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(controller.mediaSession.getPlatformToken())
                    // Android renders a media notification as its compact media control wherever it
                    // surfaces — the shade, the lock screen — and that control shows only the
                    // actions listed here. Play/pause alone would leave Stop unreachable from the
                    // notification, and the only way to stop would be to open the app.
                    .setShowActionsInCompactView(0, 1),
            )
            .build()
    }

    private fun createPlaybackChannel() {
        val channel = NotificationChannel(
            PLAYBACK_CHANNEL_ID,
            getString(R.string.notification_channel_playback),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_playback_description)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }
}
