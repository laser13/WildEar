package com.sound2inat.app.ui.review

import com.sound2inat.app.ui.spectrogram.DisplayRangeSpec
import com.sound2inat.audio.SpectrogramPalette
import com.sound2inat.audio.SpectrogramVisualPipeline

/**
 * Review-screen spectrogram visual configuration.
 *
 * Both [palette] and [gainDb] are nullable; null means "follow the live-recording
 * defaults" (INK palette, 0 dB gain). The frequency range is the live view's
 * linear 0–11 kHz. Use [effectiveRangeSpec], [effectivePalette] and
 * [effectiveGainDb] when you need a concrete value for rendering.
 */
data class ReviewSpectrogramConfig(
    val palette: SpectrogramPalette? = null,
    val gainDb: Float? = null,
) {
    val effectiveRangeSpec: DisplayRangeSpec
        get() = DisplayRangeSpec(0, SpectrogramVisualPipeline.MAX_FREQUENCY_HZ)

    val effectivePalette: SpectrogramPalette
        get() = palette ?: SpectrogramPalette.INK

    val effectiveGainDb: Float
        get() = gainDb ?: 0f

    companion object {
        val BirdDefault = ReviewSpectrogramConfig()
    }
}
