package com.sound2inat.app.ui.review

import android.os.SystemClock
import android.util.Log
import com.sound2inat.audio.SpectrogramDisplayPlane
import com.sound2inat.audio.SpectrogramPalette
import com.sound2inat.audio.SpectrogramPngRenderer
import com.sound2inat.audio.SpectrogramPreview
import com.sound2inat.audio.WavPcmReader
import java.io.File

/**
 * Builds the spectrogram artifacts for a draft.
 * Decoupled from Android's `Bitmap` so the VM can be unit-tested on the JVM.
 *
 * Production wiring: [ProductionVisualsProvider] streams the WAV block-by-block
 * via [streamMono16] into [SpectrogramPngRenderer.renderStreaming]. PNG generation
 * is deferred until submission/export.
 */
fun interface VisualsProvider {
    suspend fun build(
        audioPath: String,
        draftId: String,
        filesDir: File,
        config: ReviewSpectrogramConfig,
    ): Visuals
}

/**
 * Output of [VisualsProvider]. [displayPlane] is the reusable normalized and
 * smoothed spectrogram data; [spectrogramPreview] is the colorized preview
 * derived from that plane.
 */
data class Visuals(
    val displayPlane: SpectrogramDisplayPlane = SpectrogramDisplayPlane(
        width = 0,
        height = 0,
        values = emptyArray(),
    ),
    val spectrogramPreview: SpectrogramPreview = SpectrogramPreview(
        width = 0,
        height = 0,
        argb = IntArray(0),
    ),
)

/** Default sink used in tests; never builds anything. */
internal object NoopVisualsProvider : VisualsProvider {
    override suspend fun build(
        audioPath: String,
        draftId: String,
        filesDir: File,
        config: ReviewSpectrogramConfig,
    ): Visuals = error("NoopVisualsProvider should not be invoked; supply a real VisualsProvider")
}

/**
 * Production [VisualsProvider]. Streams the WAV off disk so the preview can be
 * built without loading the full file into memory.
 */
internal class ProductionVisualsProvider : VisualsProvider {

    override suspend fun build(
        audioPath: String,
        draftId: String,
        filesDir: File,
        config: ReviewSpectrogramConfig,
    ): Visuals {
        val startedAt = SystemClock.elapsedRealtime()
        val input = File(audioPath)
        Log.d("ReviewVisuals", "provider-start draft=$draftId file=${input.name}")
        val palette = config.palette ?: SpectrogramPalette.INK
        val renderStart = SystemClock.elapsedRealtime()
        val rendered = SpectrogramPngRenderer.renderStreaming(
            sampleRateHz = WavPcmReader.readHeader(input).sampleRateHz,
            palette = palette,
            gainDb = config.gainDb ?: 0f,
        ) { onBlock ->
            WavPcmReader.stream(input) { chunk, _ ->
                onBlock(FloatArray(chunk.size) { i -> chunk[i] / Short.MAX_VALUE.toFloat() })
            }
        }
        Log.d(
            "ReviewVisuals",
            "render-done draft=$draftId elapsed=${SystemClock.elapsedRealtime() - renderStart}ms preview=${rendered.preview.width}x${rendered.preview.height}",
        )
        Log.i("ReviewVisuals", "provider-done draft=$draftId total=${SystemClock.elapsedRealtime() - startedAt}ms")
        return Visuals(
            displayPlane = rendered.displayPlane,
            spectrogramPreview = rendered.preview,
        )
    }
}
