package com.sound2inat.app.ui.photos

import android.content.Context
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File

const val MAX_GIF_RECORD_MS = 10_000L
const val LONG_PRESS_THRESHOLD_MS = 300L

enum class CaptureMode { Photo, Video }

/**
 * Thin wrapper around a bound CameraX [VideoCapture]. Records muted video to [target] and
 * auto-stops at [MAX_GIF_RECORD_MS]. [onFinalized] fires once with success/failure on the main
 * thread. Single-use per [start]/[stop] cycle.
 */
class VideoRecorder(
    private val context: Context,
    private val videoCapture: VideoCapture<Recorder>,
) {
    private var recording: Recording? = null

    fun start(target: File, onElapsed: (Long) -> Unit, onFinalized: (Boolean) -> Unit) {
        val options = FileOutputOptions.Builder(target).build()
        recording = videoCapture.output
            .prepareRecording(context, options) // NO withAudioEnabled() -> muted, no RECORD_AUDIO
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Status -> {
                        val ms = event.recordingStats.recordedDurationNanos / 1_000_000L
                        onElapsed(ms)
                        if (ms >= MAX_GIF_RECORD_MS) stop()
                    }
                    is VideoRecordEvent.Finalize -> {
                        onFinalized(!event.hasError())
                        recording = null
                    }
                    else -> Unit
                }
            }
    }

    fun stop() {
        recording?.stop()
        recording = null
    }
}
