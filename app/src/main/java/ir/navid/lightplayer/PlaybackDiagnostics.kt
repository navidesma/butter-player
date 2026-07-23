package ir.navid.lightplayer

import android.util.Log
import androidx.media3.common.C
import androidx.media3.exoplayer.analytics.AnalyticsListener

private const val PLAYBACK_DIAGNOSTICS_TAG = "LightPlayerPlayback"

/** Emits Media3 playback metrics for physical-device performance checks. */
class PlaybackDiagnostics : AnalyticsListener {
    private var bufferingStartedAtRealtimeMs = C.TIME_UNSET

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        when (state) {
            androidx.media3.common.Player.STATE_BUFFERING -> {
                if (bufferingStartedAtRealtimeMs == C.TIME_UNSET) {
                    bufferingStartedAtRealtimeMs = eventTime.realtimeMs
                }
            }

            androidx.media3.common.Player.STATE_READY -> {
                if (bufferingStartedAtRealtimeMs != C.TIME_UNSET) {
                    Log.i(
                        PLAYBACK_DIAGNOSTICS_TAG,
                        "Buffering completed in ${eventTime.realtimeMs - bufferingStartedAtRealtimeMs} ms",
                    )
                    bufferingStartedAtRealtimeMs = C.TIME_UNSET
                }
            }
        }
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        Log.i(
            PLAYBACK_DIAGNOSTICS_TAG,
            "Video decoder=$decoderName initialized in ${initializationDurationMs} ms",
        )
    }

    override fun onDroppedVideoFrames(
        eventTime: AnalyticsListener.EventTime,
        droppedFrames: Int,
        elapsedMs: Long,
    ) {
        Log.w(
            PLAYBACK_DIAGNOSTICS_TAG,
            "Dropped $droppedFrames video frames over ${elapsedMs} ms",
        )
    }

    override fun onRenderedFirstFrame(
        eventTime: AnalyticsListener.EventTime,
        output: Any,
        renderTimeMs: Long,
    ) {
        Log.i(PLAYBACK_DIAGNOSTICS_TAG, "First video frame rendered")
    }
}
