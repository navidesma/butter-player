package ir.navid.butterplayer

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener

private const val PLAYBACK_DIAGNOSTICS_TAG = "ButterPlayerPlayback"

/**
 * Emits Media3 playback metrics for physical-device performance checks. Media3 treats the
 * analytics callbacks as an unstable API surface, so the opt-in is accepted for this class.
 */
@OptIn(markerClass = [UnstableApi::class])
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

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        Log.i(
            PLAYBACK_DIAGNOSTICS_TAG,
            "Video format mime=${format.sampleMimeType} codecs=${format.codecs} " +
                "size=${format.width}x${format.height} fps=${format.frameRate} " +
                "bitrate=${format.bitrate} color=${format.colorInfo}",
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
