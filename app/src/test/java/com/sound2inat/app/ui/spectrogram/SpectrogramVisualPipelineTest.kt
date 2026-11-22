package com.sound2inat.app.ui.spectrogram

import com.google.common.truth.Truth.assertThat
import com.sound2inat.audio.SpectrogramVisualPipeline
import org.junit.Test

class SpectrogramVisualPipelineTest {

    @Test
    fun `absoluteInk maps the floor to 0, 0 dB to 1 and is linear between`() {
        assertThat(SpectrogramVisualPipeline.absoluteInk(-100f, floorDb = -100f)).isEqualTo(0f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(-120f, floorDb = -100f)).isEqualTo(0f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(-50f, floorDb = -100f)).isWithin(1e-6f).of(0.5f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(0f, floorDb = -100f)).isEqualTo(1f)
        assertThat(SpectrogramVisualPipeline.absoluteInk(6f, floorDb = -100f)).isEqualTo(1f)
    }

    @Test
    fun `binCountUpTo keeps 0 to 11025 Hz of a 1024-point FFT at 48 kHz`() {
        assertThat(SpectrogramVisualPipeline.binCountUpTo(11_025, fftSize = 1024, sampleRateHz = 48_000))
            .isEqualTo(236)
        // never more than the FFT has
        assertThat(SpectrogramVisualPipeline.binCountUpTo(30_000, fftSize = 1024, sampleRateHz = 48_000))
            .isEqualTo(513)
    }
}
