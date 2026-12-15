package ir.navid.butterplayer

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val PLAYBACK_PREFERENCES = "playback_settings"
private const val MINI_PLAYER_ENABLED_KEY = "mini_player_enabled"
private const val BACKGROUND_PLAYBACK_ENABLED_KEY = "background_playback_enabled"

/**
 * The app's playback settings: the picture-in-picture mini player (on by default) and audio-only
 * background playback (off by default). Both persist immediately to SharedPreferences, so a
 * toggle survives a force-stop or a fresh process, and both stay readable as Compose state while
 * the app runs.
 *
 * The mini player keeps the video running in Android's picture-in-picture window while the app is
 * in the background; background playback keeps the audio going whenever the video itself is not
 * visible, with the foreground service a visible video would not need.
 */
internal class PlaybackSettings(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PLAYBACK_PREFERENCES, Context.MODE_PRIVATE)

    var miniPlayerEnabled: Boolean by mutableStateOf(
        preferences.getBoolean(MINI_PLAYER_ENABLED_KEY, /* default = */ true),
    )
        private set

    var backgroundPlaybackEnabled: Boolean by mutableStateOf(
        preferences.getBoolean(BACKGROUND_PLAYBACK_ENABLED_KEY, /* default = */ false),
    )
        private set

    fun updateMiniPlayerEnabled(enabled: Boolean) {
        miniPlayerEnabled = enabled
        preferences.edit().putBoolean(MINI_PLAYER_ENABLED_KEY, enabled).apply()
    }

    fun updateBackgroundPlaybackEnabled(enabled: Boolean) {
        backgroundPlaybackEnabled = enabled
        preferences.edit().putBoolean(BACKGROUND_PLAYBACK_ENABLED_KEY, enabled).apply()
    }
}
