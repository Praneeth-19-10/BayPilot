package com.parksmart.app.ui.components

import android.media.MediaPlayer
import android.os.Build
import android.widget.VideoView

/**
 * Deterministic seek coalescer & synchronization controller for Android VideoView / MediaPlayer.
 *
 * Root cause addressed:
 * - Calling `VideoView.seekTo(ms)` defaults to `MediaPlayer.SEEK_PREVIOUS_SYNC`, snapping ~0.5-1.0s
 *   behind to the previous keyframe and saturating Stagefright when scrubbed rapidly.
 * - `VideoSeekSynchronizer` uses `MediaPlayer.SEEK_CLOSEST` (API 26+), queues overlapping slider
 *   seeks until `OnSeekCompleteListener` completes, and synchronizes settled frame timestamps back to
 *   the BayMap / timeline state without stale playback carryover.
 */
class VideoSeekSynchronizer(
    private val onSettledPositionSeconds: (Double) -> Unit,
    private val dispatchSeek: (targetMs: Int, exact: Boolean) -> Unit
) {
    var isPrepared: Boolean = false
        private set
    var isSeekInFlight: Boolean = false
        private set
    var pendingSeekMs: Int? = null
        private set
    var activeTargetMs: Int = 0
        private set
    var seekCompletedCount: Int = 0
        private set

    fun resetForNewMedia(initialPositionSec: Double = 0.0) {
        isPrepared = false
        isSeekInFlight = false
        pendingSeekMs = null
        activeTargetMs = (initialPositionSec * 1000.0).toInt().coerceAtLeast(0)
        seekCompletedCount = 0
    }

    fun onMediaPrepared(initialPositionSec: Double? = null) {
        isPrepared = true
        val initialMs = pendingSeekMs ?: initialPositionSec?.let { (it * 1000.0).toInt().coerceAtLeast(0) }
        pendingSeekMs = null
        if (initialMs != null && initialMs > 0) {
            requestSeekSeconds(initialMs / 1000.0, exact = true)
        }
    }

    fun requestSeekSeconds(targetSeconds: Double, exact: Boolean = true) {
        val targetMs = (targetSeconds * 1000.0).toInt().coerceAtLeast(0)
        activeTargetMs = targetMs
        if (!isPrepared) {
            pendingSeekMs = targetMs
            return
        }
        if (isSeekInFlight) {
            // Coalesce rapid scrub updates into a single latest target until decoder finishes current seek
            pendingSeekMs = targetMs
            return
        }
        isSeekInFlight = true
        pendingSeekMs = null
        dispatchSeek(targetMs, exact)
    }

    fun onSeekCompleted(reportedPositionMs: Int) {
        seekCompletedCount += 1
        val nextQueued = pendingSeekMs
        if (nextQueued != null) {
            pendingSeekMs = null
            activeTargetMs = nextQueued
            dispatchSeek(nextQueued, true)
            return
        }
        isSeekInFlight = false
        val effectiveMs = if (reportedPositionMs >= 0) reportedPositionMs else activeTargetMs
        onSettledPositionSeconds(effectiveMs / 1000.0)
    }
}

/**
 * Performs frame-accurate `MediaPlayer.SEEK_CLOSEST` on API 26+ when `mediaPlayer` is bound,
 * falling back cleanly to `videoView.seekTo(targetMs)` on older devices.
 */
fun performAccurateSeek(
    videoView: VideoView?,
    mediaPlayer: MediaPlayer?,
    targetMs: Int,
    exact: Boolean = true
) {
    val clamped = targetMs.coerceAtLeast(0)
    if (mediaPlayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
            val mode = if (exact) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC
            mediaPlayer.seekTo(clamped.toLong(), mode)
            return
        } catch (_: Exception) {
        }
    }
    videoView?.seekTo(clamped)
}

/**
 * Primes Android MediaPlayer/NuPlayer2 output surfaces on prepare so paused `SEEK_CLOSEST`
 * seeks render exact decoded frames without requiring an initial user play/pause cycle.
 */
fun primePausedVideoSurface(
    videoView: VideoView,
    mediaPlayer: MediaPlayer,
    shouldBePlaying: Boolean
) {
    if (shouldBePlaying) return
    try {
        mediaPlayer.setVolume(0f, 0f)
        if (!videoView.isPlaying) {
            videoView.start()
            videoView.pause()
        }
        mediaPlayer.setVolume(1f, 1f)
    } catch (_: Exception) {
    }
}
